package com.logicielpourtous.site.features.user;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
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
 *       {@link #rafraichirEnAttente()} cree le compte en attente une fois la demande acceptee.</li>
 *   <li>{@link Statut#DEJA_ACTIF}, {@link Statut#REFUSEE} : rien n'est cree.</li>
 *   <li>Maitre injoignable ou reponse inexploitable : {@link IllegalStateException} au message generique, rien n'est
 *       cree.</li>
 * </ul>
 * Le role demande est verifie AVANT l'appel : seulement {@link #ROLES_DEMANDABLES}, et present dans ce serveur.
 * <p>
 * Compte en attente : inactif, invitation en attente, ouvert seulement par la connexion unique, e-mail non verifie, mot
 * de passe local = empreinte d'un secret aleatoire jetable (jamais conserve ni journalise), tenant de ce serveur (meme
 * regle que {@link ComptesAdministrateursImpl}), le role demande sur sa fiche et dans une {@link Appartenance} a ce
 * tenant (portant la societe si elle existe dans le registre de ce serveur).
 */
@Service
@Conditional(SurServeurNonMaitre.class)
public class CreationCompteDistante {

    /** Roles qu'un serveur peut demander (jamais un role d'administration). */
    static final Set<String> ROLES_DEMANDABLES =
            Set.of("ROLE_COLLABORATEUR", "ROLE_GESTIONNAIRE", "ROLE_USER", "ROLE_CLIENT");

    private static final Logger log = LoggerFactory.getLogger(CreationCompteDistante.class);
    private static final SecureRandom ALEA = new SecureRandom();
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
     * @throws IllegalArgumentException adresse invalide ou role non demandable (aucun appel au Maitre)
     * @throws IllegalStateException un compte existe deja pour cette adresse sur ce serveur (aucun appel), ou le Maitre
     *                               n'a pas pu traiter la demande (rien n'est cree)
     */
    public Statut creer(String email, String nom, Long societeId, String role) {
        String adresse = AdressesEmail.normaliser(email)
                .orElseThrow(() -> new IllegalArgumentException("Adresse invalide."));
        roleDemandable(role);
        if (!users.findAllByEmailIgnoreCase(adresse).isEmpty()) {
            throw new IllegalStateException("Un compte existe déjà pour cette adresse sur ce serveur.");
        }
        String nomNettoye = nom == null || nom.isBlank() ? null : nom.strip();
        ResultatCreation resultat = maitre.demanderCreationCompte(
                        new DemandeCreation(adresse, nomNettoye, societeId, role))
                .orElseThrow(() -> new IllegalStateException(MESSAGE_INDISPONIBLE));
        switch (resultat.statut()) {
            case INVITATION_ENVOYEE -> transactions.executeWithoutResult(
                    t -> creerCompteEnAttente(adresse, nomNettoye, societeId, role));
            case ACCEPTATION_DEMANDEE -> transactions.executeWithoutResult(t -> {
                if (resultat.rattachementId() == null) {
                    throw new IllegalStateException(MESSAGE_INDISPONIBLE);
                }
                if (!enAttente.existsById(resultat.rattachementId())) {
                    enAttente.save(new CreationCompteEnAttente(resultat.rattachementId(), adresse, nomNettoye,
                            societeId, role));
                }
            });
            case DEJA_ACTIF, REFUSEE -> {
                // Rien a creer ici.
            }
        }
        return resultat.statut();
    }

    /**
     * Relit sur le Maitre l'etat de chaque demande en attente d'acceptation :
     * <ul>
     *   <li>acceptee ({@link EtatRattachement#EN_ATTENTE_ACTIVATION}, ou deja {@link EtatRattachement#ACTIF}) : le compte
     *       local en attente est cree (s'il n'existe pas deja), puis la demande est supprimee ;</li>
     *   <li>refusee, expiree ou inconnue du Maitre : la demande est supprimee, sans compte ;</li>
     *   <li>toujours en attente ou suspendue : gardee ;</li>
     *   <li>Maitre indisponible ou ce serveur non autorise : gardee, et le passage s'arrete (repris au suivant).</li>
     * </ul>
     * L'echec d'une demande est journalise sans la donnee personnelle ; il n'empeche pas les suivantes.
     */
    public void rafraichirEnAttente() {
        for (CreationCompteEnAttente ligne : enAttente.findAllByOrderByCreeAAscRattachementIdAsc()) {
            EtatRattachement etat = maitre.statutCreation(ligne.getRattachementId());
            if (etat == null || etat == EtatRattachement.INDISPONIBLE || etat == EtatRattachement.NON_AUTORISE) {
                return;
            }
            try {
                switch (etat) {
                    case EN_ATTENTE_ACTIVATION, ACTIF -> {
                        roleDemandable(ligne.getRole());
                        transactions.executeWithoutResult(t -> {
                            if (users.findAllByEmailIgnoreCase(ligne.getEmail()).isEmpty()) {
                                creerCompteEnAttente(ligne.getEmail(), ligne.getNom(), ligne.getSocieteId(),
                                        ligne.getRole());
                            }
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

    /** Cree le compte local en attente d'activation (voir la description de la classe). */
    private void creerCompteEnAttente(String adresse, String nom, Long societeId, String nomRole) {
        Role role = roleDemandable(nomRole);
        Tenant tenant = tenantDuServeur();
        String affiche = nom == null || nom.isBlank() ? adresse : nom.strip();

        User user = new User();
        user.setEmail(adresse);
        user.setFullName(affiche.length() > NOM_MAX ? affiche.substring(0, NOM_MAX) : affiche);
        // Secret aleatoire jetable : seule son empreinte est enregistree, il n'est ni conserve ni journalise.
        user.setPassword(passwordEncoder.encode(secretJetable()));
        user.setMustChangePassword(false);
        user.setSsoSeulement(true);
        user.setActive(false);
        user.setInvitationEnAttente(true);
        user.setTenant(tenant);
        user.getRoles().add(role);
        User enregistre = users.saveAndFlush(user);

        Appartenance appartenance = new Appartenance();
        appartenance.setUserId(enregistre.getId());
        appartenance.setTenant(tenant);
        appartenance.setSocieteId(societeDuRegistre(societeId).orElse(null));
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

    /** La societe, seulement si elle figure dans le registre de ce serveur. */
    private Optional<Long> societeDuRegistre(Long societeId) {
        if (societeId == null) {
            return Optional.empty();
        }
        List<Long> trouvees = jdbc.queryForList("SELECT id FROM societes_identites WHERE id = ?", Long.class, societeId);
        return trouvees.stream().findFirst();
    }

    private Tenant tenantDuServeur() {
        return users.findActifsAvecRole(ComptesAdministrateursImpl.ROLE_ADMIN).stream()
                .map(User::getTenant)
                .filter(t -> t != null)
                .findFirst()
                .or(tenants::findFirstByOrderByIdAsc)
                .orElseThrow(() -> new IllegalStateException("Aucun tenant sur ce serveur."));
    }

    private static String secretJetable() {
        byte[] octets = new byte[32];
        ALEA.nextBytes(octets);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(octets);
    }
}
