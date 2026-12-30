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

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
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
 * et enregistre l'invitation (seule l'empreinte du jeton est conservee) ; (2) hors verrou, l'eligibilite de l'adresse est verifiee ; aucune identite n'est creee a ce stade
 * (elle l'est a l'ouverture du lien, voir {@link #ouvrirSansCompte}) ; (3) hors verrou, le courriel part ; un echec laisse l'invitation EN_ATTENTE (elle expire ou
 * s'annule a la main) sans le dire a l'inviteur. L'appartenance n'est creee qu'a l'acceptation.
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

    static final int PLAFOND_EN_ATTENTE_PAR_SOCIETE = 20;
    static final int PLAFOND_PAR_HEURE_ET_INVITEUR = 10;
    static final Duration DELAI_RENVOI = Duration.ofMinutes(15);
    static final Duration VALIDITE = Duration.ofDays(7);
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
    private final CustomUserDetailsService detailsService;

    public InvitationsSocieteService(MembresSocieteService membres, InvitationSocieteRepository invitations,
                                     UserRepository users, AppartenanceRepository appartenances,
                                     CreationIdentiteInvitee creationIdentite, NotificationInvitation notification,
                                     TransactionOperations transactions, ManagersService managers, JdbcTemplate jdbc,
                                     CustomUserDetailsService detailsService) {
        this.detailsService = detailsService;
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

    // ---- ouverture du lien par une personne sans session : l'identite est creee ici, plus a l'envoi ----

    /** Fenetre pendant laquelle l'ouverture d'un meme lien ne declenche qu'une seule creation d'identite. */
    static final Duration FENETRE_OUVERTURE = Duration.ofMinutes(10);
    private static final int OUVERTURES_MAX = 5000;
    private final java.util.Map<String, Instant> ouvertures = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Invitation designee par ce jeton, ouvrable sans session : forme du jeton, empreinte, en attente, non expiree,
     * inviteur encore gestionnaire actif, adresse eligible. Aucune donnee de l'invitation n'est renvoyee a l'appelant.
     */
    private Optional<InvitationSociete> ouvrable(String jeton) {
        if (jeton == null || !FORME_JETON.matcher(jeton).matches()) {
            return Optional.empty();
        }
        String empreinte = LicenceCles.hash(jeton);
        Instant maintenant = Instant.now();
        return invitations.findByJetonHash(empreinte)
                .filter(i -> memeEmpreinte(i.getJetonHash(), empreinte))
                .filter(i -> i.getEtat() == InvitationSociete.Etat.EN_ATTENTE)
                .filter(i -> i.getExpireA() != null && i.getExpireA().isAfter(maintenant))
                .filter(i -> i.getEmail() != null && inviteurValide(i));
    }

    /** Vrai si ce lien peut etre ouvert sans session (sert a decider entre le mini-ecran et le 404 uniforme). */
    public boolean ouvrableSansCompte(String jeton) {
        try {
            Boolean ok = transactions.execute(etat -> ouvrable(jeton)
                    .filter(i -> creationIdentite.eligible(i.getEmail())).isPresent());
            return Boolean.TRUE.equals(ok);
        }
        catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Ouverture du lien par une personne sans session : assure l'identite de l'adresse invitee (l'annuaire lui envoie
     * alors l'invitation a definir son mot de passe), au plus une fois par {@link #FENETRE_OUVERTURE} et par lien. Aucun
     * rattachement : l'appartenance n'existe qu'a l'acceptation, apres connexion avec cette adresse.
     *
     * @return {@code false} si le lien n'est pas ouvrable (404 uniforme) ; {@code true} sinon, quelle que soit l'issue de
     *         la creation (aucun renseignement sur l'adresse ni sur l'existence d'un compte)
     */
    public boolean ouvrirSansCompte(String jeton) {
        return ouvrirSansCompte(jeton, Instant.now());
    }

    /** Comme {@link #ouvrirSansCompte(String)}, a l'instant donne (fin de fenetre testable). */
    boolean ouvrirSansCompte(String jeton, Instant maintenant) {
        Optional<InvitationSociete> trouvee;
        try {
            trouvee = transactions.execute(etat -> ouvrable(jeton)
                    .filter(i -> creationIdentite.eligible(i.getEmail())));
        }
        catch (RuntimeException e) {
            return false;
        }
        if (trouvee == null || trouvee.isEmpty()) {
            return false;
        }
        InvitationSociete i = trouvee.get();
        String cle = i.getJetonHash();
        if (ouvertures.size() > OUVERTURES_MAX) {
            ouvertures.values().removeIf(t -> t.plus(FENETRE_OUVERTURE).isBefore(maintenant));
        }
        // Prise atomique de la fenetre : un seul appelant l'obtient, y compris apres la fin d'une fenetre precedente.
        Instant precedente = ouvertures.putIfAbsent(cle, maintenant);
        if (precedente != null && (precedente.plus(FENETRE_OUVERTURE).isAfter(maintenant)
                || !ouvertures.replace(cle, precedente, maintenant))) {
            return true;
        }
        boolean cree = false;
        try {
            // Hors transaction : l'annuaire est appele sans verrou de base. Le nom garde le format de personne.
            cree = creationIdentite.assurer(i.getEmail(), NomPersonne.valide(i.getNom()).orElse(null));
        }
        catch (RuntimeException e) {
            log.warn("Identité d'un invité non créée ({})", e.getClass().getSimpleName());
        }
        if (!cree) {
            // Echec : la fenetre est liberee pour permettre un nouvel essai ; la reponse reste la meme.
            ouvertures.remove(cle, maintenant);
        }
        return true;
    }

    // ---- acceptation par l'invite (lien recu par courriel) ----

    /**
     * Invitation designee par ce jeton, destinee a la personne connectee ({@code emailSession}) et encore acceptable ;
     * vide dans tous les autres cas, sans distinction (forme du jeton, inconnu, deja utilise, expire, autre adresse,
     * compte inconnu, inactif ou d'administration).
     */
    public Optional<InvitationVue> consulter(String jeton, String emailSession) {
        try {
            return transactions.execute(etat -> destinataire(jeton, emailSession)
                    .filter(d -> inviteurValide(d.invitation()))
                    .map(d -> new InvitationVue(libelle(d.invitation().getRole()),
                            users.findById(d.invitation().getInviteParUserId()).map(User::getFullName).orElse(null),
                            d.invitation().getExpireA())));
        }
        catch (RuntimeException e) {
            log.warn("Consultation d'invitation en échec ({})", e.getClass().getSimpleName());
            return Optional.empty();
        }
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
        try {
            Boolean fait = transactions.execute(etat -> destinataire(jeton, emailSession)
                    .filter(d -> inviteurValide(d.invitation()))
                    .map(d -> invitations.decider(d.invitation().getId(), d.empreinte(), InvitationSociete.Etat.EN_ATTENTE,
                            InvitationSociete.Etat.REFUSEE, Instant.now()) == 1)
                    .orElse(false));
            return Boolean.TRUE.equals(fait);
        }
        catch (RuntimeException e) {
            log.warn("Refus d'invitation en échec ({})", e.getClass().getSimpleName());
            return false;
        }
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
        // Proprietaire NULL = societe du Maitre (client inscrit seul) : le tenant de l'invitation est alors celui de la
        // session de l'inviteur, reverifie par inviteurValide ci-dessous. Un proprietaire renseigne doit etre celui de
        // l'invitation (une societe d'un autre tenant reste refusee).
        if (proprietaires.isEmpty()
                || (proprietaires.get(0) != null && !proprietaires.get(0).equals(i.getTenantId()))) {
            return ResultatAcceptation.INTROUVABLE;
        }
        // L'autorite est celle de la societe, mais l'inviteur doit encore etre gestionnaire actif de celle-ci.
        if (!inviteurValide(i)) {
            return ResultatAcceptation.INTROUVABLE;
        }
        boolean gestionnaire = ManagersService.ROLE_MANAGER.equals(i.getRole());
        // Ordre de verrous : societe d'abord (ci-dessus), puis la ligne de la personne : deux acceptations de la meme
        // personne vers deux societes sont ainsi serialisees (la fiche n'est alignee que par la premiere).
        jdbc.query("SELECT id FROM users WHERE id = ? FOR UPDATE", (rs, n) -> rs.getLong(1), invite.getId());
        boolean dejaMembre = dejaMembre(i.getSocieteId(), i.getTenantId(), invite.getId());
        boolean premiereAppartenance = appartenances.findByUserIdOrderById(invite.getId()).isEmpty();
        Long ficheSociete = ficheDeLaSociete(i.getSocieteId());
        if (premiereAppartenance && !ficheCompatible(invite, ficheSociete)) {
            // La fiche portera les droits de la session : elle ne doit appartenir ni a du personnel ni a un autre espace.
            return ResultatAcceptation.INTROUVABLE;
        }
        if (invitations.decider(i.getId(), trouve.get().empreinte(), InvitationSociete.Etat.EN_ATTENTE,
                InvitationSociete.Etat.ACCEPTEE, Instant.now()) != 1) {
            return ResultatAcceptation.INTROUVABLE;
        }
        if (dejaMembre) {
            return ResultatAcceptation.ACCEPTEE;
        }
        // La decision a vide le contexte : la fiche est relue, sous le verrou de sa ligne, et recontrolee avant toute ecriture.
        if (premiereAppartenance && !ficheCompatible(users.findById(invite.getId()).orElseThrow(), ficheSociete)) {
            return ResultatAcceptation.INTROUVABLE;
        }
        Appartenance creee = managers.ajouterUtilisateur(invite.getId(), i.getSocieteId(),
                Set.of(ManagersService.ROLE_CLIENT), i.getTenantId());
        if (gestionnaire) {
            managers.nommerManager(invite.getId(), i.getSocieteId(), i.getTenantId());
        }
        // Toujours la fiche client de la societe sur l'appartenance (comme le portail), quel que soit le nombre d'appartenances.
        Appartenance enregistree = appartenances.findById(creee.getId()).orElseThrow();
        enregistree.setCustomerId(ficheSociete);
        appartenances.save(enregistree);
        if (premiereAppartenance) {
            aligner(invite.getId(), creee.getId(), ficheSociete);
        }
        verifierDroitsEffectifs(invite, i, gestionnaire);
        return ResultatAcceptation.ACCEPTEE;
    }

    /** Fiche client de la societe du registre (nulle si elle n'en a pas). */
    private Long ficheDeLaSociete(Long societeId) {
        List<Long> l = jdbc.query("SELECT fiche_id FROM societes_identites WHERE id = ? AND fiche_type = 'customers'",
                (rs, n) -> rs.getObject(1, Long.class), societeId);
        return l.isEmpty() ? null : l.get(0);
    }

    /** Roles de la fiche limites a la liste fermee de la societe, et aucune autre fiche client que celle de la societe. */
    private static boolean ficheCompatible(User u, Long ficheSociete) {
        if (u.getCustomerId() != null && !u.getCustomerId().equals(ficheSociete)) {
            return false;
        }
        return u.getRoles().stream().map(r -> ManagersService.nomNormalise(r.getName()))
                .allMatch(n -> ManagersService.ROLE_CLIENT.equals(n) || ManagersService.ROLE_MANAGER.equals(n));
    }

    /**
     * Seule appartenance de la personne : sa fiche porte les droits de la session (tenant, roles, fiche client) ; elle
     * est alignee sur l'appartenance, comme le fait le portail apres un ajout.
     */
    private void aligner(Long userId, Long appartenanceId, Long ficheSociete) {
        User u = users.findById(userId).orElseThrow();
        Appartenance a = appartenances.findById(appartenanceId).orElseThrow();
        u.setTenant(a.getTenant());
        u.setCustomerId(ficheSociete);
        u.getRoles().clear();
        u.getRoles().addAll(a.getRoles());
        users.saveAndFlush(u);
    }

    /**
     * Droits EFFECTIFS de la session telle qu'elle sera rechargee : roles, tenant et societe choisie. Avec plusieurs
     * appartenances la personne choisira sa societe : rien d'autre a verifier ici.
     */
    private void verifierDroitsEffectifs(User invite, InvitationSociete i, boolean gestionnaire) {
        // Roles de l'appartenance creee : le role choisi seul (plus le marqueur du service des managers), jamais plus.
        for (Appartenance a : appartenances.findByUserIdAndSocieteId(invite.getId(), i.getSocieteId())) {
            Set<String> poses = a.getRoles().stream().map(r -> ManagersService.nomNormalise(r.getName())).collect(Collectors.toSet());
            boolean conforme = gestionnaire
                    ? poses.contains(ManagersService.ROLE_MANAGER)
                            && Set.of(ManagersService.ROLE_MANAGER, ManagersService.ROLE_MANAGER_PARTENAIRE).containsAll(poses)
                    : poses.equals(Set.of(ManagersService.ROLE_CLIENT));
            if (!conforme) {
                throw new IllegalStateException("roles inattendus");
            }
        }
        CustomUserDetails d = (CustomUserDetails) detailsService.loadUserByUsername(invite.getEmail());
        if (d.plusieursSocietes()) {
            return;
        }
        Set<String> roles = d.nomsDeRolesNormalises();
        boolean rolesOk = gestionnaire
                ? roles.contains(ManagersService.ROLE_MANAGER)
                        && Set.of(ManagersService.ROLE_MANAGER, ManagersService.ROLE_MANAGER_PARTENAIRE).containsAll(roles)
                : roles.equals(Set.of(ManagersService.ROLE_CLIENT));
        boolean tenantOk = d.getTenant() != null && i.getTenantId().equals(d.getTenant().getId());
        boolean societeOk = d.appartenances().size() == 1 && i.getSocieteId().equals(d.appartenances().get(0).getSocieteId())
                && d.appartenances().get(0).getTenant() != null
                && i.getTenantId().equals(d.appartenances().get(0).getTenant().getId());
        if (!rolesOk || !tenantOk || !societeOk || d.aucunRoleEffectif()) {
            throw new IllegalStateException("droits effectifs inattendus");
        }
    }

    /** L'inviteur existe encore, est actif et gestionnaire de la societe pour ce tenant. */
    private boolean inviteurValide(InvitationSociete i) {
        Long id = i.getInviteParUserId();
        if (id == null || !users.findById(id).map(User::isActive).orElse(false)) {
            return false;
        }
        return appartenances.findByUserIdAndSocieteId(id, i.getSocieteId()).stream()
                .anyMatch(a -> a.getTenant() != null && i.getTenantId().equals(a.getTenant().getId())
                        && a.getRoles().stream().anyMatch(r -> ManagersService.ROLE_MANAGER.equals(ManagersService.nomNormalise(r.getName()))));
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
        if (comptes.size() != 1 || !comptes.get(0).isActive() || comptes.get(0).getEmailVerifiedAt() == null
                || !compteOrdinaire(comptes.get(0))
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
        return nom != null && ManagersService.nomNormalise(nom).startsWith("ROLE_ADMIN");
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
        // Societe d'un autre tenant : l'invitation ne pourrait jamais etre acceptee, aucun effet.
        List<Long> proprietaires = jdbc.query("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                (rs, n) -> rs.getObject(1, Long.class), s.societeId());
        Long proprietaire = proprietaires.isEmpty() ? null : proprietaires.get(0);
        if (proprietaire != null && !proprietaire.equals(s.tenantId())) {
            return null;
        }
        Optional<InvitationSociete> existante = invitations.findBySocieteIdAndEmailAndEtat(s.societeId(), mail,
                InvitationSociete.Etat.EN_ATTENTE);
        // Invitation en attente d'un autre tenant pour cette adresse : ni annulee, ni renouvelee, ni remplacee.
        if (existante.isPresent() && !s.tenantId().equals(existante.get().getTenantId())) {
            return null;
        }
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

    /**
     * Vrai si une personne portant cette adresse a deja une appartenance dans cette societe, quel que soit le tenant :
     * le service des managers n'admet qu'une appartenance par societe, une invitation serait sans issue.
     */
    private boolean dejaMembre(Session s, String mail) {
        for (User u : users.findAllByEmailIgnoreCase(mail)) {
            if (!appartenances.findByUserIdAndSocieteId(u.getId(), s.societeId()).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private String nomInviteur(Session s) {
        return users.findById(s.userId()).map(User::getFullName).orElse(null);
    }

    // ---- etapes 2 et 3 : hors verrou ----

    /**
     * Refus d'eligibilite, echec d'envoi ou erreur technique : dans tous les cas l'invitation reste en
     * attente (la liste de l'inviteur est identique), sans autre effet ; le lien n'a pas ete communique et elle expirera,
     * ou sera renouvelee par un renvoi.
     */
    private void terminer(Preparation p) {
        InvitationSociete i = p.invitation();
        try {
            if (!creationIdentite.eligible(i.getEmail())) {
                return;
            }
            notification.envoyer(i, p.jetonClair(), null, p.nomInviteur());
        }
        catch (RuntimeException e) {
            // Ni adresse ni lien dans le journal : seule la classe de l'erreur.
            log.warn("Invitation non envoyée ({})", e.getClass().getSimpleName());
        }
    }

    private static String nomPropre(String nom) {
        // Hors format de personne : aucune erreur visible, la salutation neutre sera utilisee a l'envoi.
        return NomPersonne.valide(nom).orElse(null);
    }

    private static String libelle(String roleBase) {
        return ManagersService.ROLE_MANAGER.equals(roleBase) ? RoleInvite.GESTIONNAIRE.name()
                : RoleInvite.COLLABORATEUR.name();
    }
}
