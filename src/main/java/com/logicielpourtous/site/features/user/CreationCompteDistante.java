package com.logicielpourtous.site.features.user;

import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import com.logicielpourtous.site.features.commun.AdressesEmail;
import com.logicielpourtous.site.features.commun.CreationComptesMaitre;
import com.logicielpourtous.site.features.commun.CreationComptesMaitre.EtatRattachement;
import com.logicielpourtous.site.features.commun.DemandeCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation.Statut;
import com.logicielpourtous.site.features.commun.SurServeurNonMaitre;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;

/**
 * Serveur enrole : creation d'un compte demandee au Maitre, seul a pouvoir creer une identite.
 * <ul>
 *   <li>{@link Statut#INVITATION_ENVOYEE} : le compte local est cree en attente (voir {@link #creerCompteEnAttente}) ;
 *       la premiere connexion par la connexion unique avec l'adresse verifiee l'active.</li>
 *   <li>{@link Statut#ACCEPTATION_DEMANDEE} : la demande est gardee ({@link CreationCompteEnAttente}) sans compte ;
 *       {@link #rafraichirEnAttente()} cree le compte en attente une fois la demande acceptee (ou, si le compte existe
 *       deja, lui ajoute l'appartenance a cette societe).</li>
 *   <li>{@link Statut#DEJA_ACTIF}, {@link Statut#REFUSEE} : rien n'est cree.</li>
 *   <li>Maitre injoignable ou reponse inexploitable : {@link IllegalStateException} au message generique, rien n'est
 *       cree.</li>
 * </ul>
 * Verifies AVANT l'appel : l'adresse, le role (seulement {@link #ROLES_DEMANDABLES}, et present dans ce serveur) et la
 * societe (presente dans le registre de ce serveur).
 * <p>
 * Compte en attente : inactif, invitation en attente, ouvert seulement par la connexion unique, e-mail non verifie, mot
 * de passe local = empreinte d'un secret aleatoire jetable, le role demande sur sa fiche et dans une {@link Appartenance}
 * a la societe. Tenant (fiche et appartenance) : le tenant proprietaire de la societe
 * ({@code societes_identites.proprietaire_tenant_id}), a defaut celui de ce serveur (meme regle que {@code
 * ManagersService}).
 */
@Service
@Conditional(SurServeurNonMaitre.class)
public class CreationCompteDistante {

    /** Roles qu'un serveur peut demander (jamais un role d'administration). */
    static final Set<String> ROLES_DEMANDABLES =
            Set.of("ROLE_COLLABORATEUR", "ROLE_GESTIONNAIRE", "ROLE_USER", "ROLE_CLIENT");

    private static final Logger log = LoggerFactory.getLogger(CreationCompteDistante.class);
    private static final int NOM_MAX = 200;
    private static final String MESSAGE_INDISPONIBLE = "Création de compte impossible pour le moment : réessayez plus tard.";

    private final CreationComptesMaitre maitre;
    private final UserRepository users;
    private final AppartenanceRepository appartenances;
    private final RoleRepository roles;
    private final TenantRepository tenants;
    private final CreationCompteEnAttenteRepository enAttente;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;

    public CreationCompteDistante(CreationComptesMaitre maitre, UserRepository users, AppartenanceRepository appartenances,
                                  RoleRepository roles, TenantRepository tenants,
                                  CreationCompteEnAttenteRepository enAttente, PasswordEncoder passwordEncoder,
                                  JdbcTemplate jdbc, TransactionOperations transactions) {
        this.maitre = maitre;
        this.users = users;
        this.appartenances = appartenances;
        this.roles = roles;
        this.tenants = tenants;
        this.enAttente = enAttente;
        this.passwordEncoder = passwordEncoder;
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    /**
     * Demande au Maitre la creation du compte {@code email} pour la societe {@code societeId} de ce serveur. Aucune
     * transaction ne doit envelopper cet appel (appel reseau) : chaque ecriture locale a la sienne.
     *
     * @return la reponse du Maitre
     * @throws IllegalArgumentException adresse invalide, role non demandable, societe absente ou inconnue (aucun appel)
     * @throws IllegalStateException un compte existe deja pour cette adresse sur ce serveur (aucun appel), ou le Maitre
     *                               n'a pas pu traiter la demande (rien n'est cree)
     */
    public Statut creer(String email, String nom, Long societeId, String role) {
        String adresse = AdressesEmail.normaliser(email)
                .orElseThrow(() -> new IllegalArgumentException("Adresse invalide."));
        roleDemandable(role);
        if (societeId == null || jdbc.queryForList("SELECT id FROM societes_identites WHERE id = ?", Long.class,
                societeId).isEmpty()) {
            throw new IllegalArgumentException("Société inconnue.");
        }
        exigerSocieteSansMembreHorsDeSonTenant(societeId);
        if (!users.findAllByEmailIgnoreCase(adresse).isEmpty()) {
            throw new IllegalStateException("Un compte existe déjà pour cette adresse sur ce serveur.");
        }
        String nomNettoye = nom == null || nom.isBlank() ? null : borne(nom.strip());
        ResultatCreation resultat = maitre.demanderCreationCompte(
                        new DemandeCreation(adresse, nomNettoye, societeId, role, libelleSociete(societeId)))
                .orElseThrow(() -> new IllegalStateException(MESSAGE_INDISPONIBLE));
        switch (resultat.statut()) {
            case INVITATION_ENVOYEE -> transactions.executeWithoutResult(
                    t -> creerCompteEnAttente(adresse, nomNettoye, societeId, role));
            case ACCEPTATION_DEMANDEE -> {
                if (resultat.rattachementId() == null) {
                    throw new IllegalStateException(MESSAGE_INDISPONIBLE);
                }
                transactions.executeWithoutResult(t -> {
                    if (!enAttente.existsById(resultat.rattachementId())) {
                        enAttente.save(new CreationCompteEnAttente(resultat.rattachementId(), adresse, nomNettoye,
                                societeId, role));
                    }
                });
            }
            case DEJA_ACTIF, REFUSEE -> {
                // Rien a creer ici.
            }
        }
        return resultat.statut();
    }

    /**
     * Relit sur le Maitre l'etat de chaque demande en attente d'acceptation, de la plus ancienne a la plus recente :
     * <ul>
     *   <li>acceptee ({@link EtatRattachement#EN_ATTENTE_ACTIVATION}, ou deja {@link EtatRattachement#ACTIF}) : le compte
     *       local en attente est cree, ou, s'il existe deja, l'appartenance a cette societe lui est ajoutee si elle
     *       manque ; puis la demande est supprimee (meme transaction) ;</li>
     *   <li>refusee, expiree ou inconnue du Maitre : la demande est supprimee, sans compte ;</li>
     *   <li>toujours en attente ou suspendue : gardee ;</li>
     *   <li>Maitre indisponible ou ce serveur non autorise : gardee, et le passage s'arrete (repris au suivant).</li>
     * </ul>
     * L'echec d'une demande (lecture comprise) est journalise sans donnee personnelle et la demande est gardee ; il
     * n'empeche pas les suivantes.
     */
    public void rafraichirEnAttente() {
        for (CreationCompteEnAttente ligne : enAttente.findAllByOrderByCreeAAscRattachementIdAsc()) {
            try {
                EtatRattachement etat = maitre.statutCreation(ligne.getRattachementId());
                if (etat == null || etat == EtatRattachement.INDISPONIBLE || etat == EtatRattachement.NON_AUTORISE) {
                    return;
                }
                switch (etat) {
                    case EN_ATTENTE_ACTIVATION, ACTIF -> {
                        roleDemandable(ligne.getRole());
                        transactions.executeWithoutResult(t -> {
                            accepter(ligne);
                            enAttente.deleteById(ligne.getRattachementId());
                        });
                    }
                    case REFUSE, EXPIRE, INCONNU -> transactions.executeWithoutResult(
                            t -> enAttente.deleteById(ligne.getRattachementId()));
                    default -> {
                        // En attente d'acceptation ou suspendu : rien a faire pour l'instant.
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Création de compte en attente {} : traitement impossible ({})", ligne.getRattachementId(),
                        e.getClass().getSimpleName());
            }
        }
    }

    /** Demande acceptee : compte en attente, ou appartenance ajoutee au compte existant si elle manque. */
    private void accepter(CreationCompteEnAttente ligne) {
        List<User> existants = users.findAllByEmailIgnoreCase(ligne.getEmail());
        if (existants.isEmpty()) {
            creerCompteEnAttente(ligne.getEmail(), ligne.getNom(), ligne.getSocieteId(), ligne.getRole());
            return;
        }
        if (existants.size() > 1) {
            throw new IllegalStateException("Plusieurs comptes pour cette adresse.");
        }
        User user = existants.get(0);
        Tenant tenant = tenantDeLaSociete(ligne.getSocieteId());
        boolean dejaMembre = appartenances.findByUserIdOrderById(user.getId()).stream()
                .anyMatch(a -> ligne.getSocieteId().equals(a.getSocieteId()));
        if (!dejaMembre) {
            ajouterAppartenance(user.getId(), tenant, ligne.getSocieteId(), roleDemandable(ligne.getRole()));
        }
    }

    /** Cree le compte local en attente d'activation (voir la description de la classe). */
    private void creerCompteEnAttente(String adresse, String nom, Long societeId, String nomRole) {
        Role role = roleDemandable(nomRole);
        Tenant tenant = tenantDeLaSociete(societeId);
        String affiche = nom == null || nom.isBlank() ? adresse : borne(nom.strip());

        User user = new User();
        user.setEmail(adresse);
        user.setFullName(affiche);
        // Secret aleatoire jetable : seule son empreinte est enregistree, il n'est ni conserve ni journalise.
        user.setPassword(passwordEncoder.encode(ComptesLocaux.secretJetable()));
        user.setMustChangePassword(false);
        user.setSsoSeulement(true);
        user.setTenant(tenant);
        user.getRoles().add(role);
        user.creeEnAttenteInvitation();
        User enregistre = users.saveAndFlush(user);

        ajouterAppartenance(enregistre.getId(), tenant, societeId, role);
    }

    private void ajouterAppartenance(Long userId, Tenant tenant, Long societeId, Role role) {
        Appartenance appartenance = new Appartenance();
        appartenance.setUserId(userId);
        appartenance.setTenant(tenant);
        appartenance.setSocieteId(societeId);
        appartenance.getRoles().add(role);
        appartenances.save(appartenance);
    }

    /**
     * Role local correspondant a un role demandable.
     *
     * @throws IllegalArgumentException role absent, non demandable ou inconnu de ce serveur
     */
    private Role roleDemandable(String nom) {
        if (nom == null || !ROLES_DEMANDABLES.contains(nom)) {
            throw new IllegalArgumentException("Rôle non disponible pour une création de compte.");
        }
        return roles.findByName(nom)
                .orElseThrow(() -> new IllegalArgumentException("Rôle non disponible pour une création de compte."));
    }

    /**
     * Tenant proprietaire de la societe (ligne verrouillee en partage le temps de la transaction), a defaut celui de ce
     * serveur.
     *
     * @throws IllegalStateException societe absente du registre, ou tenant proprietaire introuvable
     */
    private Tenant tenantDeLaSociete(Long societeId) {
        List<Long> lignes = societeId == null ? List.of()
                : jdbc.query("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ? FOR SHARE",
                        (rs, i) -> rs.getObject(1, Long.class), societeId);
        if (lignes.isEmpty()) {
            throw new IllegalStateException("Société absente du registre.");
        }
        Long proprietaire = lignes.get(0);
        if (proprietaire == null) {
            return ComptesLocaux.tenantDuServeur(users, tenants);
        }
        exigerSocieteSansMembreHorsDeSonTenant(societeId);
        return tenants.findById(proprietaire)
                .orElseThrow(() -> new IllegalStateException("Tenant propriétaire de la société introuvable."));
    }

    /**
     * Garde fermee : une societe partenaire dont des membres sont restes hors de son tenant proprietaire (societe
     * convertie de client en partenaire) ne recoit aucune creation de compte ici : le nouveau membre serait rattache au
     * tenant du partenaire et en obtiendrait le perimetre.
     *
     * @throws IllegalStateException societe concernee (aucune demande n'est envoyee au Maitre)
     */
    private void exigerSocieteSansMembreHorsDeSonTenant(Long societeId) {
        Integer horsTenant = jdbc.queryForObject("""
                SELECT count(*) FROM societes_identites s
                WHERE s.id = ? AND s.proprietaire_tenant_id IS NOT NULL
                  AND EXISTS (SELECT 1 FROM societe_capacites c WHERE c.societe_id = s.id AND c.capacite = 'PARTENAIRE')
                  AND EXISTS (SELECT 1 FROM appartenances a WHERE a.societe_id = s.id
                              AND a.tenant_id <> s.proprietaire_tenant_id)
                """, Integer.class, societeId);
        if (horsTenant != null && horsTenant > 0) {
            throw new IllegalStateException("La création d'un compte n'est pas possible pour cette société.");
        }
    }

    /**
     * Libelle de la societe montre a la personne par le Maitre : nom de sa fiche client, a defaut nom du
     * tenant proprietaire, a defaut celui de ce serveur. Facultatif : {@code null} s'il est introuvable (la demande part
     * quand meme).
     */
    private String libelleSociete(Long societeId) {
        try {
            List<String> noms = jdbc.query("SELECT COALESCE("
                    + "CASE si.fiche_type WHEN 'customers' THEN (SELECT c.companyname FROM customers c WHERE c.id = si.fiche_id) END, "
                    + "(SELECT t.name FROM tenants t WHERE t.id = si.proprietaire_tenant_id)) "
                    + "FROM societes_identites si WHERE si.id = ?", (rs, i) -> rs.getString(1), societeId);
            String nom = noms.isEmpty() ? null : noms.get(0);
            if (nom == null || nom.isBlank()) {
                nom = ComptesLocaux.tenantDuServeur(users, tenants).getName();
            }
            if (nom == null || nom.isBlank() || nom.chars().anyMatch(Character::isISOControl)) {
                return null;
            }
            return borne(nom.strip());
        } catch (RuntimeException e) {
            log.warn("Libellé de société indisponible ({})", e.getClass().getSimpleName());
            return null;
        }
    }

    private static String borne(String texte) {
        return texte.length() > NOM_MAX ? texte.substring(0, NOM_MAX) : texte;
    }
}
