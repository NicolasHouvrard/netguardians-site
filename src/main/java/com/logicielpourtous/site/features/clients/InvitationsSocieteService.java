package com.logicielpourtous.site.features.clients;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import com.logicielpourtous.site.features.clients.MembresSocieteService.Session;
import com.logicielpourtous.site.features.commun.AdressesEmail;
import com.logicielpourtous.site.features.commun.CreationIdentiteInvitee;
import com.logicielpourtous.site.features.commun.SurMaitre;
import com.logicielpourtous.site.features.licence.LicenceCles;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Invitation d'un membre dans la societe de la session par son gestionnaire (sur le Maitre seulement). La societe et le
 * tenant viennent de la session, jamais d'un parametre ; seul un gestionnaire de la societe peut inviter, lister,
 * annuler ou renvoyer ({@link AccesMembresRefuseException} sinon, y compris pour une invitation d'une autre societe).
 * <p>
 * {@link #inviter} repond TOUJOURS {@link ResultatInvitation#NEUTRE}, quelle que soit la suite (adresse inconnue, compte
 * existant, deja membre, identite refusee, plafond atteint, envoi en echec) : aucun renseignement sur l'adresse.
 * Etapes : (1) sous le verrou de la ligne de la societe, une transaction courte controle, compte les plafonds en base
 * et enregistre l'invitation (seule l'empreinte du jeton est conservee) ; (2) hors verrou, l'identite d'une adresse sans
 * compte est creee ; (3) hors verrou, le courriel part ; un echec passe l'invitation a ANNULEE sans le dire a
 * l'inviteur. L'appartenance n'est creee qu'a l'acceptation.
 */
@Service
@Conditional(SurMaitre.class)
public class InvitationsSocieteService {

    /** Roles invitables : liste fermee, jamais d'administration. */
    public enum RoleInvite {
        COLLABORATEUR(ManagersService.ROLE_CLIENT),
        GESTIONNAIRE(ManagersService.ROLE_MANAGER);

        private final String roleBase;

        RoleInvite(String roleBase) {
            this.roleBase = roleBase;
        }
    }

    /** Seul resultat visible de l'inviteur. */
    public enum ResultatInvitation { NEUTRE }

    /** Issue d'une acceptation : toute impossibilite donne la meme reponse {@link #INTROUVABLE}, sans motif. */
    public enum ResultatAcceptation { ACCEPTEE, INTROUVABLE }

    /** Ce que voit l'invite avant de decider (le role en clair, jamais d'identifiant ni de jeton). */
    public record InvitationVue(String role, String nomInviteur, Instant expireA) {
    }

    /** Une invitation en attente telle qu'affichee a son inviteur (jamais de jeton). */
    public record InvitationEnAttente(Long id, String nom, String email, String role, Instant expireA, String etat) {
    }

    /** Forme d'un jeton emis par {@link LicenceCles#generate()} (base64url sans remplissage). */
    private static final Pattern FORME_JETON = Pattern.compile("^[A-Za-z0-9_-]{20,128}$");

    /**
     * Roles qu'une appartenance creee par une acceptation peut porter : les deux roles invitables et le marqueur que le
     * service des managers pose lui-meme sur le gestionnaire d'une societe partenaire. Tout autre role annule l'acceptation.
     */
    private static final Set<String> ROLES_ADMIS_A_L_ACCEPTATION = Set.of(ManagersService.ROLE_CLIENT,
            ManagersService.ROLE_MANAGER, ManagersService.ROLE_MANAGER_PARTENAIRE);

    static final int PLAFOND_EN_ATTENTE_PAR_SOCIETE = 20;
    static final int PLAFOND_PAR_HEURE_ET_INVITEUR = 10;
    static final Duration DELAI_RENVOI = Duration.ofMinutes(15);
    static final Duration VALIDITE = Duration.ofDays(7);
    private static final int NOM_MAX = 200;
    private static final Logger log = LoggerFactory.getLogger(InvitationsSocieteService.class);

    /** Ce qu'il reste a faire hors verrou une fois l'invitation enregistree. */
    private record Preparation(InvitationSociete invitation, String jetonClair, String nomInviteur, boolean renvoi) {
    }

    private final MembresSocieteService membres;
    private final InvitationSocieteRepository invitations;
    private final UserRepository users;
    private final AppartenanceRepository appartenances;
    private final CreationIdentiteInvitee creationIdentite;
    private final NotificationInvitation notification;
    private final TransactionOperations transactions;
    private final ManagersService managers;
    private final JdbcTemplate jdbc;

    public InvitationsSocieteService(MembresSocieteService membres, InvitationSocieteRepository invitations,
                                     UserRepository users, AppartenanceRepository appartenances,
                                     CreationIdentiteInvitee creationIdentite, NotificationInvitation notification,
                                     TransactionOperations transactions, ManagersService managers, JdbcTemplate jdbc) {
        this.managers = managers;
        this.jdbc = jdbc;
        this.membres = membres;
        this.invitations = invitations;
        this.users = users;
        this.appartenances = appartenances;
        this.creationIdentite = creationIdentite;
        this.notification = notification;
        this.transactions = transactions;
    }

    /** Invite une personne dans la societe de la session ; reponse toujours {@link ResultatInvitation#NEUTRE}. */
    public ResultatInvitation inviter(String email, String nom, RoleInvite role) {
        Session s = membres.session();
        Preparation preparation;
        try {
            preparation = transactions.execute(etat -> preparerInvitation(s, email, nom, role));
        }
        catch (DataIntegrityViolationException e) {
            // Course perdue sur l'index unique : une invitation existe deja pour cette adresse.
            preparation = null;
        }
        if (preparation != null) {
            terminer(preparation);
        }
        return ResultatInvitation.NEUTRE;
    }

    /** Annule une invitation en attente de la societe de la session (sans effet si elle est deja decidee). */
    public void annuler(Long invitationId) {
        Session s = membres.session();
        transactions.executeWithoutResult(etat -> {
            membres.verrouiller(s);
            membres.exigerGestionnaire(s);
            InvitationSociete i = invitationDeLaSociete(s, invitationId);
            if (i.getEtat() == InvitationSociete.Etat.EN_ATTENTE && i.getJetonHash() != null) {
                invitations.decider(i.getId(), i.getJetonHash(), InvitationSociete.Etat.EN_ATTENTE,
                        InvitationSociete.Etat.ANNULEE, Instant.now());
            }
        });
    }

    /**
     * Renvoie une invitation en attente avec un nouveau jeton (l'ancien lien ne vaut plus), au plus une fois par
     * {@link #DELAI_RENVOI} ; hors delai, rien n'est fait.
     */
    public ResultatInvitation renvoyer(Long invitationId) {
        Session s = membres.session();
        Preparation preparation = transactions.execute(etat -> {
            membres.verrouiller(s);
            membres.exigerGestionnaire(s);
            InvitationSociete i = invitationDeLaSociete(s, invitationId);
            Instant maintenant = Instant.now();
            invitations.expirerAvantPourSociete(s.societeId(), InvitationSociete.Etat.EN_ATTENTE,
                    InvitationSociete.Etat.EXPIREE, maintenant);
            return renouveler(i.getId(), s, maintenant);
        });
        if (preparation != null) {
            terminer(preparation);
        }
        return ResultatInvitation.NEUTRE;
    }

    /** Invitations en attente et non expirees de la societe et du tenant de la session. */
    public List<InvitationEnAttente> enAttente() {
        Session s = membres.session();
        return transactions.execute(etat -> {
            membres.exigerGestionnaire(s);
            Instant maintenant = Instant.now();
            return invitations.findBySocieteIdAndTenantIdAndEtatOrderByCreeADesc(s.societeId(), s.tenantId(),
                            InvitationSociete.Etat.EN_ATTENTE).stream()
                    .filter(i -> i.getExpireA().isAfter(maintenant))
                    .map(i -> new InvitationEnAttente(i.getId(), i.getNom(), i.getEmail(), libelle(i.getRole()),
                            i.getExpireA(), i.getEtat().name()))
                    .toList();
        });
    }

    // ---- acceptation par l'invite (lien recu par courriel) ----

    /**
     * Invitation designee par ce jeton, destinee a la personne connectee ({@code emailSession}) et encore acceptable ;
     * vide dans tous les autres cas, sans distinction (forme du jeton, inconnu, deja utilise, expire, autre adresse,
     * compte inconnu, inactif ou d'administration).
     */
    public Optional<InvitationVue> consulter(String jeton, String emailSession) {
        return transactions.execute(etat -> destinataire(jeton, emailSession)
                .map(d -> new InvitationVue(libelle(d.invitation().getRole()),
                        d.invitation().getInviteParUserId() == null ? null
                                : users.findById(d.invitation().getInviteParUserId()).map(User::getFullName).orElse(null),
                        d.invitation().getExpireA())));
    }

    /**
     * Accepte l'invitation en UNE transaction : decision conditionnelle unique, societe et tenant proprietaire
     * reverifies sous le verrou de la societe, puis ajout de l'appartenance (aucune erreur si la personne est deja membre
     * de cette societe pour ce tenant). Toute impossibilite annule tout (le jeton n'est pas consomme) et donne
     * {@link ResultatAcceptation#INTROUVABLE}.
     */
    public ResultatAcceptation accepter(String jeton, String emailSession) {
        try {
            ResultatAcceptation r = transactions.execute(etat -> {
                ResultatAcceptation resultat = accepterDansLaTransaction(jeton, emailSession);
                if (resultat != ResultatAcceptation.ACCEPTEE) {
                    etat.setRollbackOnly();
                }
                return resultat;
            });
            return r == null ? ResultatAcceptation.INTROUVABLE : r;
        }
        catch (RuntimeException e) {
            log.warn("Acceptation d'invitation annulée ({})", e.getClass().getSimpleName());
            return ResultatAcceptation.INTROUVABLE;
        }
    }

    /** Refuse l'invitation (aucune appartenance) ; faux si elle n'est pas refusable par cette personne. */
    public boolean refuser(String jeton, String emailSession) {
        Boolean fait = transactions.execute(etat -> destinataire(jeton, emailSession)
                .map(d -> invitations.decider(d.invitation().getId(), d.empreinte(), InvitationSociete.Etat.EN_ATTENTE,
                        InvitationSociete.Etat.REFUSEE, Instant.now()) == 1)
                .orElse(false));
        return Boolean.TRUE.equals(fait);
    }

    private record Destinataire(InvitationSociete invitation, String empreinte, User user) {
    }

    private ResultatAcceptation accepterDansLaTransaction(String jeton, String emailSession) {
        Optional<Destinataire> trouve = destinataire(jeton, emailSession);
        if (trouve.isEmpty()) {
            return ResultatAcceptation.INTROUVABLE;
        }
        InvitationSociete i = trouve.get().invitation();
        User invite = trouve.get().user();
        // Ordre de verrouillage : la societe d'abord, l'invitation ensuite (decision conditionnelle).
        List<Long> proprietaires = jdbc.query(
                "SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ? FOR UPDATE",
                (rs, n) -> rs.getObject(1, Long.class), i.getSocieteId());
        if (proprietaires.isEmpty() || proprietaires.get(0) == null || !proprietaires.get(0).equals(i.getTenantId())) {
            return ResultatAcceptation.INTROUVABLE;
        }
        if (invitations.decider(i.getId(), trouve.get().empreinte(), InvitationSociete.Etat.EN_ATTENTE,
                InvitationSociete.Etat.ACCEPTEE, Instant.now()) != 1) {
            return ResultatAcceptation.INTROUVABLE;
        }
        if (dejaMembre(i.getSocieteId(), i.getTenantId(), invite.getId())) {
            return ResultatAcceptation.ACCEPTEE;
        }
        boolean gestionnaire = ManagersService.ROLE_MANAGER.equals(i.getRole());
        managers.ajouterUtilisateur(invite.getId(), i.getSocieteId(), Set.of(ManagersService.ROLE_CLIENT));
        if (gestionnaire) {
            managers.nommerManager(invite.getId(), i.getSocieteId(), i.getTenantId());
        }
        // Controle du resultat : seul le role choisi (et le marqueur du service des managers) doit avoir ete pose.
        List<Appartenance> creees = appartenances.findByUserIdAndSocieteId(invite.getId(), i.getSocieteId());
        if (creees.size() != 1 || creees.get(0).getTenant() == null
                || !i.getTenantId().equals(creees.get(0).getTenant().getId())) {
            throw new IllegalStateException("appartenance inattendue");
        }
        Set<String> poses = creees.get(0).getRoles().stream().map(Role::getName).collect(Collectors.toSet());
        boolean conforme = ROLES_ADMIS_A_L_ACCEPTATION.containsAll(poses)
                && poses.contains(i.getRole())
                && (gestionnaire || (poses.size() == 1 && !poses.contains(ManagersService.ROLE_MANAGER)));
        if (!conforme) {
            throw new IllegalStateException("roles inattendus");
        }
        return ResultatAcceptation.ACCEPTEE;
    }

    /** Invitation valable pour cette personne : toutes les verifications, sans ecriture. */
    private Optional<Destinataire> destinataire(String jeton, String emailSession) {
        if (jeton == null || !FORME_JETON.matcher(jeton).matches()) {
            return Optional.empty();
        }
        Optional<String> adresse = AdressesEmail.normaliser(emailSession);
        if (adresse.isEmpty()) {
            return Optional.empty();
        }
        String empreinte = LicenceCles.hash(jeton);
        Instant maintenant = Instant.now();
        Optional<InvitationSociete> invitation = invitations.findByJetonHash(empreinte)
                .filter(i -> memeEmpreinte(i.getJetonHash(), empreinte))
                .filter(i -> i.getEtat() == InvitationSociete.Etat.EN_ATTENTE)
                .filter(i -> i.getExpireA() != null && i.getExpireA().isAfter(maintenant))
                .filter(i -> i.getEmail() != null && i.getEmail().equalsIgnoreCase(adresse.get()));
        if (invitation.isEmpty()) {
            return Optional.empty();
        }
        // Un compte par adresse : plusieurs fiches pour la meme adresse ne permettent pas de designer la bonne.
        List<User> comptes = users.findAllByEmailIgnoreCase(adresse.get());
        if (comptes.size() != 1 || !comptes.get(0).isActive() || !compteOrdinaire(comptes.get(0))
                || !creationIdentite.eligible(adresse.get())) {
            return Optional.empty();
        }
        return Optional.of(new Destinataire(invitation.get(), empreinte, comptes.get(0)));
    }

    /**
     * Ni la fiche ni aucune appartenance ne porte un role d'administration ({@code ROLE_ADMIN}, {@code ROLE_ADMIN_SERVEUR},
     * ...) : l'eligibilite de l'annuaire ne voit pas tous ces roles.
     */
    private boolean compteOrdinaire(User u) {
        boolean ficheAdmin = u.getRoles().stream().anyMatch(r -> estRoleAdministration(r.getName()));
        if (ficheAdmin) {
            return false;
        }
        return appartenances.findByUserIdOrderById(u.getId()).stream()
                .flatMap(a -> a.getRoles().stream())
                .noneMatch(r -> estRoleAdministration(r.getName()));
    }

    private static boolean estRoleAdministration(String nom) {
        return nom != null && nom.startsWith("ROLE_ADMIN");
    }

    private boolean dejaMembre(Long societeId, Long tenantId, Long userId) {
        return appartenances.findByUserIdAndSocieteId(userId, societeId).stream()
                .anyMatch(a -> a.getTenant() != null && tenantId.equals(a.getTenant().getId()));
    }

    private static boolean memeEmpreinte(String stockee, String calculee) {
        return stockee != null && MessageDigest.isEqual(stockee.getBytes(StandardCharsets.US_ASCII),
                calculee.getBytes(StandardCharsets.US_ASCII));
    }

    // ---- etape 1 : sous le verrou de la societe ----

    private Preparation preparerInvitation(Session s, String email, String nom, RoleInvite role) {
        membres.verrouiller(s);
        membres.exigerGestionnaire(s);
        Optional<String> adresse = AdressesEmail.normaliser(email);
        if (adresse.isEmpty() || role == null) {
            return null;
        }
        String mail = adresse.get();
        Instant maintenant = Instant.now();
        // Une invitation depassee mais non balayee occuperait l'index unique des invitations en attente.
        invitations.expirerAvantPourSociete(s.societeId(), InvitationSociete.Etat.EN_ATTENTE,
                InvitationSociete.Etat.EXPIREE, maintenant);
        if (dejaMembre(s, mail)) {
            return null;
        }
        Optional<InvitationSociete> existante = invitations.findBySocieteIdAndEmailAndEtat(s.societeId(), mail,
                InvitationSociete.Etat.EN_ATTENTE);
        if (existante.isPresent() && role.roleBase.equals(existante.get().getRole())) {
            return renouveler(existante.get().getId(), s, maintenant);
        }
        if (invitations.countBySocieteIdAndEtat(s.societeId(), InvitationSociete.Etat.EN_ATTENTE)
                - (existante.isPresent() ? 1 : 0) >= PLAFOND_EN_ATTENTE_PAR_SOCIETE
                || quotaHoraireAtteint(s, maintenant)) {
            return null;
        }
        if (existante.isPresent()) {
            // Autre role demande : l'ancien lien est invalide aussitot, une nouvelle invitation le remplace.
            InvitationSociete ancienne = existante.get();
            if (invitations.decider(ancienne.getId(), ancienne.getJetonHash(), InvitationSociete.Etat.EN_ATTENTE,
                    InvitationSociete.Etat.ANNULEE, maintenant) != 1) {
                return null;
            }
        }
        String jeton = LicenceCles.generate();
        InvitationSociete i = new InvitationSociete();
        i.setSocieteId(s.societeId());
        i.setTenantId(s.tenantId());
        i.setEmail(mail);
        i.setNom(nomPropre(nom));
        i.setRole(role.roleBase);
        i.setInviteParUserId(s.userId());
        i.setJetonHash(LicenceCles.hash(jeton));
        i.setEtat(InvitationSociete.Etat.EN_ATTENTE);
        i.setCreeA(maintenant);
        i.setDernierEnvoiA(maintenant);
        i.setExpireA(maintenant.plus(VALIDITE));
        invitations.saveAndFlush(i);
        return new Preparation(i, jeton, nomInviteur(s), false);
    }

    /** Nouveau jeton pour une invitation en attente, si le delai de renvoi est ecoule ; sinon rien. */
    private Preparation renouveler(Long id, Session s, Instant maintenant) {
        InvitationSociete i = invitations.findById(id).orElse(null);
        if (i == null || i.getEtat() != InvitationSociete.Etat.EN_ATTENTE || i.getJetonHash() == null
                || !s.societeId().equals(i.getSocieteId()) || !s.tenantId().equals(i.getTenantId())) {
            return null;
        }
        Instant dernier = i.getDernierEnvoiA() != null ? i.getDernierEnvoiA() : i.getCreeA();
        if (dernier != null && maintenant.isBefore(dernier.plus(DELAI_RENVOI))) {
            return null;
        }
        // Un renvoi compte dans le plafond horaire de celui qui le fait.
        if (quotaHoraireAtteint(s, maintenant)) {
            return null;
        }
        String jeton = LicenceCles.generate();
        String hash = LicenceCles.hash(jeton);
        Instant expireA = maintenant.plus(VALIDITE);
        if (invitations.renouveler(i.getId(), i.getJetonHash(), hash, InvitationSociete.Etat.EN_ATTENTE, maintenant,
                expireA, s.userId()) != 1) {
            return null;
        }
        i.setJetonHash(hash);
        i.setDernierEnvoiA(maintenant);
        i.setExpireA(expireA);
        i.setInviteParUserId(s.userId());
        return new Preparation(i, jeton, nomInviteur(s), true);
    }

    /** Invitations de l'inviteur creees ou (re)envoyees depuis moins d'une heure : au plus {@value #PLAFOND_PAR_HEURE_ET_INVITEUR}. */
    private boolean quotaHoraireAtteint(Session s, Instant maintenant) {
        return invitations.compterEnvoisRecents(s.userId(), maintenant.minus(Duration.ofHours(1)))
                >= PLAFOND_PAR_HEURE_ET_INVITEUR;
    }

    private InvitationSociete invitationDeLaSociete(Session s, Long invitationId) {
        if (invitationId == null) {
            throw new AccesMembresRefuseException();
        }
        return invitations.findById(invitationId)
                .filter(i -> s.societeId().equals(i.getSocieteId()) && s.tenantId().equals(i.getTenantId()))
                .orElseThrow(AccesMembresRefuseException::new);
    }

    /** Vrai si une personne portant cette adresse a deja une appartenance dans cette societe ET ce tenant. */
    private boolean dejaMembre(Session s, String mail) {
        for (User u : users.findAllByEmailIgnoreCase(mail)) {
            for (Appartenance a : appartenances.findByUserIdAndSocieteId(u.getId(), s.societeId())) {
                if (a.getTenant() != null && s.tenantId().equals(a.getTenant().getId())) {
                    return true;
                }
            }
        }
        return false;
    }

    private String nomInviteur(Session s) {
        return users.findById(s.userId()).map(User::getFullName).orElse(null);
    }

    // ---- etapes 2 et 3 : hors verrou ----

    /**
     * Un refus d'eligibilite ou d'identite ne change rien de visible pour l'inviteur : l'invitation reste en attente,
     * sans courriel (le lien n'a jamais ete communique ; elle expirera). Seul l'echec de l'envoi l'annule.
     */
    private void terminer(Preparation p) {
        InvitationSociete i = p.invitation();
        boolean envoye = false;
        try {
            if (!creationIdentite.eligible(i.getEmail())) {
                return;
            }
            if (users.findAllByEmailIgnoreCase(i.getEmail()).isEmpty()
                    && !creationIdentite.assurer(i.getEmail(), i.getNom())) {
                return;
            }
            envoye = notification.envoyer(i, p.jetonClair(), null, p.nomInviteur());
        }
        catch (RuntimeException e) {
            // Ni adresse ni lien dans le journal : seule la classe de l'erreur. Echec technique : annulee comme un echec d'envoi.
            log.warn("Invitation non envoyée ({})", e.getClass().getSimpleName());
            envoye = false;
        }
        if (!envoye) {
            try {
                invitations.decider(i.getId(), i.getJetonHash(), InvitationSociete.Etat.EN_ATTENTE,
                        InvitationSociete.Etat.ANNULEE, Instant.now());
            }
            catch (RuntimeException e) {
                log.warn("Invitation non annulée après un échec d'envoi ({})", e.getClass().getSimpleName());
            }
        }
    }

    private static String nomPropre(String nom) {
        if (nom == null || nom.isBlank()) {
            return null;
        }
        String n = nom.strip();
        return n.length() > NOM_MAX ? n.substring(0, NOM_MAX) : n;
    }

    private static String libelle(String roleBase) {
        return ManagersService.ROLE_MANAGER.equals(roleBase) ? RoleInvite.GESTIONNAIRE.name()
                : RoleInvite.COLLABORATEUR.name();
    }
}
