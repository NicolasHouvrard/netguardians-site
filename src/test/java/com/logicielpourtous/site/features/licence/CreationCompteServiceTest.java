package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.logicielpourtous.site.features.commun.AnnuaireIdentites;
import com.logicielpourtous.site.features.commun.AnnuaireIndisponibleException;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.ComptesIdentites;
import com.logicielpourtous.site.features.commun.DemandeCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation.Statut;
import com.logicielpourtous.site.features.commun.ServerRole;

/**
 * Creation d'identites et de rattachements par le Maitre, sur la vraie base (transactions reellement validees, puis
 * nettoyees), avec un annuaire et des notifications en memoire.
 */
@SpringBootTest
class CreationCompteServiceTest {

    @Autowired private IdentiteCompteRepository identites;
    @Autowired private RattachementCompteRepository rattachements;
    @Autowired private LicenceServeurRepository serveurs;
    @Autowired private CompteLicenceRepository comptesLicence;
    @Autowired private AdministrateurFedereRepository administrateursFederes;
    @Autowired private ComptesAdministrateurs comptesAdministrateurs;
    @Autowired private ComptesIdentites comptesIdentites;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbc;

    private final List<String> adresses = new ArrayList<>();
    private final List<Long> comptesCrees = new ArrayList<>();
    private final List<Long> serveursCrees = new ArrayList<>();
    private final List<Long> administrateursCrees = new ArrayList<>();

    private AnnuaireEnMemoire annuaire;
    private NotificationsEnMemoire notifications;
    private HorlogeReglable horloge;
    private CreationCompteService service;
    private Long serveur;

    @BeforeEach
    void preparer() {
        annuaire = new AnnuaireEnMemoire();
        notifications = new NotificationsEnMemoire();
        horloge = new HorlogeReglable(Instant.parse("2026-12-02T10:00:00Z"));
        service = new CreationCompteService(identites, rattachements, serveurs, administrateursFederes,
                comptesAdministrateurs, comptesIdentites, () -> annuaire, () -> notifications,
                new PlafondRoles(PlafondRoles.ROLES_PAR_DEFAUT), new TransactionTemplate(transactionManager), horloge,
                Duration.ofMinutes(15));
        serveur = creerServeur();
    }

    @AfterEach
    void nettoyer() {
        for (String a : adresses) {
            jdbc.update("DELETE FROM identite_compte WHERE lower(email) = ?", a);
            jdbc.update("DELETE FROM users_roles WHERE user_id IN (SELECT id FROM users WHERE lower(email) = ?)", a);
            jdbc.update("DELETE FROM appartenances WHERE user_id IN (SELECT id FROM users WHERE lower(email) = ?)", a);
            jdbc.update("DELETE FROM users WHERE lower(email) = ?", a);
        }
        for (Long id : administrateursCrees) {
            administrateursFederes.deleteById(id);
        }
        for (Long id : serveursCrees) {
            serveurs.deleteById(id);
        }
        for (Long compte : comptesCrees) {
            comptesLicence.deleteById(compte);
        }
    }

    // ----------------------------------------------------------------------------------------------------------------

    @Test
    void adresse_inconnue_cree_l_identite_envoie_l_invitation_et_un_rattachement_en_attente_d_activation() {
        String email = adresse();

        ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));

        assertThat(r.statut()).isEqualTo(Statut.INVITATION_ENVOYEE);
        assertThat(r.rattachementId()).isNotNull();
        assertThat(annuaire.creations.get()).isEqualTo(1);
        assertThat(annuaire.invitations).containsExactly(email);
        IdentiteCompte identite = identites.findByEmail(email).orElseThrow();
        assertThat(identite.getLldapUid()).isEqualTo("uid-" + email);
        assertThat(identite.getEtat()).isEqualTo(IdentiteCompte.Etat.ACTIVE);
        RattachementCompte rattachement = rattachements.findById(r.rattachementId()).orElseThrow();
        assertThat(rattachement.getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACTIVATION);
        assertThat(rattachement.getIdentiteId()).isEqualTo(identite.getId());
        assertThat(rattachement.getLicenceServeurId()).isEqualTo(serveur);
        assertThat(rattachement.getSocieteIdServeur()).isEqualTo(7L);
        assertThat(rattachement.getRole()).isEqualTo("ROLE_USER");
        assertThat(notifications.appels).isEmpty();
        assertThat(comptesAdministrateurs.trouver(email)).isPresent();
    }

    @Test
    void adresse_deja_dans_lldap_cree_un_rattachement_en_attente_d_acceptation_sans_nouvelle_identite() {
        String email = adresse();
        annuaire.existante(email);

        ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, "ROLE_COLLABORATEUR"));

        assertThat(r.statut()).isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(annuaire.creations.get()).isZero();
        assertThat(annuaire.invitations).isEmpty();
        assertThat(identites.findByEmail(email)).hasValueSatisfying(i -> assertThat(i.getLldapUid()).isEqualTo("uid-" + email));
        RattachementCompte rattachement = rattachements.findById(r.rattachementId()).orElseThrow();
        assertThat(rattachement.getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        assertThat(rattachement.getExpireA()).isEqualTo(horloge.instant().plus(Duration.ofDays(7)));
        assertThat(notifications.appels).hasSize(1);
        String jetonClair = notifications.appels.get(0).jetonClair();
        assertThat(notifications.appels.get(0).rattachementId()).isEqualTo(r.rattachementId());
        assertThat(notifications.appels.get(0).nomSociete()).isEqualTo("societe-test.exemple.org");
        // Au moins 256 bits aleatoires ; seule l'empreinte SHA-256 est stockee.
        assertThat(jetonClair.length()).isGreaterThanOrEqualTo(43);
        assertThat(rattachement.getJetonHash()).isEqualTo(LicenceCles.hash(jetonClair)).isNotEqualTo(jetonClair);
    }

    @Test
    void un_compte_local_sans_droit_est_assure_au_maitre_pour_une_identite_existante_dans_lldap() {
        String email = adresse();
        annuaire.existante(email);

        service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));

        ComptesAdministrateurs.StatutCompte compte = comptesAdministrateurs.trouver(email).orElseThrow();
        assertThat(compte.actif()).isTrue();
        assertThat(compte.ssoSeulement()).isTrue();
        assertThat(compte.emailVerifie()).isTrue();
        assertThat(compte.administrateur()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users_roles WHERE user_id = ?", Long.class, compte.userId()))
                .isZero();

        // Ce compte est celui de l'identite : une autre societe peut encore demander cette personne.
        ResultatCreation autre = service.demanderCreation(serveur, demande(email, 8L, "ROLE_USER"));
        assertThat(autre.statut()).isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email) = ?", Long.class, email))
                .isEqualTo(1L);
    }

    @Test
    void casse_et_blancs_differents_donnent_la_meme_identite() {
        String email = adresse();

        ResultatCreation premier = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
        ResultatCreation second = service.demanderCreation(serveur,
                demande("  " + email.toUpperCase(Locale.ROOT) + " \t", 8L, "ROLE_USER"));

        assertThat(premier.statut()).isEqualTo(Statut.INVITATION_ENVOYEE);
        assertThat(second.statut()).isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identite_compte WHERE lower(email) = ?", Long.class, email))
                .isEqualTo(1L);
        assertThat(annuaire.creations.get()).isEqualTo(1);
        Long identite = identites.findByEmail(email).orElseThrow().getId();
        assertThat(rattachements.findById(second.rattachementId()).orElseThrow().getIdentiteId()).isEqualTo(identite);
    }

    @Test
    void deux_demandes_concurrentes_ne_creent_qu_une_identite_et_une_invitation() throws Exception {
        String email = adresse();
        Long autreServeur = creerServeur();
        annuaire.latence = 150;
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService executeur = Executors.newFixedThreadPool(2);
        try {
            Future<ResultatCreation> a = executeur.submit(() -> {
                depart.await();
                return service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
            });
            Future<ResultatCreation> b = executeur.submit(() -> {
                depart.await();
                return service.demanderCreation(autreServeur, demande(" " + email.toUpperCase(Locale.ROOT), 9L,
                        "ROLE_USER"));
            });
            depart.countDown();
            List<Statut> statuts = List.of(a.get(30, TimeUnit.SECONDS).statut(), b.get(30, TimeUnit.SECONDS).statut());

            assertThat(statuts).containsExactlyInAnyOrder(Statut.INVITATION_ENVOYEE, Statut.ACCEPTATION_DEMANDEE);
        } finally {
            executeur.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identite_compte WHERE lower(email) = ?", Long.class, email))
                .isEqualTo(1L);
        assertThat(annuaire.creations.get()).isEqualTo(1);
        assertThat(annuaire.invitations).hasSize(1);
        assertThat(annuaire.appelsSimultanesMax.get()).isEqualTo(1);
    }

    @Test
    void adresse_d_un_administrateur_federe_est_refusee() {
        String email = adresse();
        AdministrateurFedere admin = new AdministrateurFedere();
        admin.setCompteLicenceId(comptesCrees.get(0));
        admin.setEmail(email);
        administrateursCrees.add(administrateursFederes.save(admin).getId());

        ResultatCreation r = service.demanderCreation(serveur, demande(email.toUpperCase(Locale.ROOT), 7L, "ROLE_USER"));

        assertThat(r).isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        assertRienCree(email);
    }

    @Test
    void adresse_d_un_compte_local_du_Maitre_est_refusee() {
        String secours = adresse();
        compteLocal(secours, "ROLE_ADMIN", false);
        String ordinaire = adresse();
        compteLocal(ordinaire, "ROLE_USER", false);
        String ssoSansIdentite = adresse();
        compteLocal(ssoSansIdentite, null, true);

        for (String email : List.of(secours, ordinaire, ssoSansIdentite)) {
            ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));

            assertThat(r).isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
            assertThat(identites.findByEmail(email)).isEmpty();
        }
        assertThat(annuaire.creations.get()).isZero();
        assertThat(annuaire.invitations).isEmpty();
        assertThat(notifications.appels).isEmpty();
    }

    @Test
    void identite_bloquee_est_refusee() {
        String email = adresse();
        service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
        IdentiteCompte identite = identites.findByEmail(email).orElseThrow();
        identite.setEtat(IdentiteCompte.Etat.BLOQUEE);
        identites.save(identite);

        ResultatCreation r = service.demanderCreation(serveur, demande(email, 8L, "ROLE_USER"));

        assertThat(r).isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        assertThat(rattachements.findByIdentiteIdAndLicenceServeurIdAndSocieteIdServeur(identite.getId(), serveur, 8L))
                .isEmpty();
        assertThat(notifications.appels).isEmpty();
    }

    @Test
    void role_admin_ou_inconnu_est_refuse() {
        String email = adresse();

        for (String role : new String[] {"ROLE_ADMIN", "ROLE_SUPER", "role_user", "", null}) {
            ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, role));
            assertThat(r).isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        }
        assertRienCree(email);
        assertThat(new PlafondRoles(List.of("ROLE_USER", "ROLE_ADMIN")).autorise("ROLE_ADMIN")).isFalse();
        assertThat(new PlafondRoles(List.of("ROLE_USER")).autorise("ROLE_GESTIONNAIRE")).isFalse();
        assertThat(new PlafondRoles(PlafondRoles.ROLES_PAR_DEFAUT).autorise("ROLE_CLIENT")).isTrue();
    }

    @Test
    void une_demande_invalide_est_refusee() {
        String email = adresse();

        assertThat(service.demanderCreation(serveur, demande("pas une adresse", 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.REFUSEE);
        assertThat(service.demanderCreation(serveur, demande(email, null, "ROLE_USER")).statut())
                .isEqualTo(Statut.REFUSEE);
        assertThat(service.demanderCreation(serveur, null).statut()).isEqualTo(Statut.REFUSEE);
        assertThat(service.demanderCreation(-1L, demande(email, 7L, "ROLE_USER")).statut()).isEqualTo(Statut.REFUSEE);
        LicenceServeur revoque = serveurs.findById(serveur).orElseThrow();
        revoque.setStatut(LicenceServeur.LicenceServeurStatut.REVOQUE);
        serveurs.save(revoque);
        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.REFUSEE);
        assertRienCree(email);
    }

    @Test
    void lldap_indisponible_ne_cree_rien_chez_le_maitre() {
        String email = adresse();

        annuaire.panneRecherche = true;
        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        assertRienCree(email);

        annuaire.panneRecherche = false;
        annuaire.panneCreation = true;
        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        assertRienCree(email);

        // Annuaire absent (non configure) : meme echec ferme.
        CreationCompteService sansAnnuaire = new CreationCompteService(identites, rattachements, serveurs,
                administrateursFederes, comptesAdministrateurs, comptesIdentites, () -> null, () -> notifications,
                new PlafondRoles(PlafondRoles.ROLES_PAR_DEFAUT), new TransactionTemplate(transactionManager), horloge,
                Duration.ofMinutes(15));
        assertThatThrownBy(() -> sansAnnuaire.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        assertRienCree(email);

        // La demande est rejouable une fois l'annuaire revenu.
        annuaire.panneCreation = false;
        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.INVITATION_ENVOYEE);
    }

    @Test
    void une_invitation_en_echec_est_renvoyee_a_la_demande_suivante() {
        String email = adresse();
        annuaire.panneInvitation = true;

        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);

        annuaire.panneInvitation = false;
        ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
        assertThat(r.statut()).isEqualTo(Statut.INVITATION_ENVOYEE);
        assertThat(annuaire.creations.get()).isEqualTo(1);
        assertThat(annuaire.invitations).containsExactly(email);
    }

    @Test
    void une_demande_rejouee_ne_renvoie_pas_d_invitation_avant_le_delai() {
        String invite = adresse();
        String connu = adresse();
        annuaire.existante(connu);

        ResultatCreation i1 = service.demanderCreation(serveur, demande(invite, 7L, "ROLE_USER"));
        ResultatCreation a1 = service.demanderCreation(serveur, demande(connu, 7L, "ROLE_USER"));
        String premierHash = rattachements.findById(a1.rattachementId()).orElseThrow().getJetonHash();
        horloge.avancer(Duration.ofMinutes(14));
        ResultatCreation i2 = service.demanderCreation(serveur, demande(invite, 7L, "ROLE_USER"));
        ResultatCreation a2 = service.demanderCreation(serveur, demande(connu, 7L, "ROLE_USER"));

        assertThat(i2).isEqualTo(i1);
        assertThat(a2).isEqualTo(a1);
        assertThat(annuaire.invitations).hasSize(1);
        assertThat(notifications.appels).hasSize(1);
        assertThat(rattachements.findById(a1.rattachementId()).orElseThrow().getJetonHash()).isEqualTo(premierHash);

        // Apres le delai : renvoi, et nouveau jeton pour la demande d'acceptation (l'ancien lien ne vaut plus).
        horloge.avancer(Duration.ofMinutes(2));
        assertThat(service.demanderCreation(serveur, demande(invite, 7L, "ROLE_USER"))).isEqualTo(i1);
        assertThat(service.demanderCreation(serveur, demande(connu, 7L, "ROLE_USER"))).isEqualTo(a1);
        assertThat(annuaire.invitations).hasSize(2);
        assertThat(notifications.appels).hasSize(2);
        RattachementCompte relance = rattachements.findById(a1.rattachementId()).orElseThrow();
        assertThat(relance.getJetonHash()).isNotEqualTo(premierHash)
                .isEqualTo(LicenceCles.hash(notifications.appels.get(1).jetonClair()));
        assertThat(relance.getExpireA()).isEqualTo(horloge.instant().plus(Duration.ofDays(7)));
    }

    @Test
    void un_rattachement_deja_actif_renvoie_DEJA_ACTIF() {
        String email = adresse();
        ResultatCreation premier = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
        RattachementCompte r = rattachements.findById(premier.rattachementId()).orElseThrow();
        r.setEtat(RattachementCompte.Etat.ACTIF);
        rattachements.save(r);
        horloge.avancer(Duration.ofDays(1));

        ResultatCreation encore = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));

        assertThat(encore).isEqualTo(new ResultatCreation(Statut.DEJA_ACTIF, premier.rattachementId()));
        assertThat(annuaire.invitations).hasSize(1);
        assertThat(notifications.appels).isEmpty();
    }

    @Test
    void un_rattachement_suspendu_est_refuse() {
        String email = adresse();
        ResultatCreation premier = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
        RattachementCompte r = rattachements.findById(premier.rattachementId()).orElseThrow();
        r.setEtat(RattachementCompte.Etat.SUSPENDU);
        rattachements.save(r);
        horloge.avancer(Duration.ofDays(1));

        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        assertThat(rattachements.findById(premier.rattachementId()).orElseThrow().getEtat())
                .isEqualTo(RattachementCompte.Etat.SUSPENDU);
    }

    @Test
    void une_demande_refusee_ou_expiree_peut_etre_refaite_apres_le_delai() {
        String email = adresse();
        annuaire.existante(email);
        ResultatCreation premier = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
        RattachementCompte r = rattachements.findById(premier.rattachementId()).orElseThrow();
        r.setEtat(RattachementCompte.Etat.REFUSE);
        r.setDecideA(horloge.instant());
        rattachements.save(r);

        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(rattachements.findById(premier.rattachementId()).orElseThrow().getEtat())
                .isEqualTo(RattachementCompte.Etat.REFUSE);
        assertThat(notifications.appels).hasSize(1);

        horloge.avancer(Duration.ofMinutes(16));
        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_GESTIONNAIRE")))
                .isEqualTo(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, premier.rattachementId()));
        RattachementCompte relance = rattachements.findById(premier.rattachementId()).orElseThrow();
        assertThat(relance.getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        assertThat(relance.getDecideA()).isNull();
        assertThat(relance.getRole()).isEqualTo("ROLE_GESTIONNAIRE");
        assertThat(notifications.appels).hasSize(2);
    }

    // ----------------------------------------------------------------------------------------------------------------

    private void assertRienCree(String email) {
        assertThat(identites.findByEmail(email)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email) = ?", Long.class, email)).isZero();
        assertThat(annuaire.invitations).isEmpty();
        assertThat(notifications.appels).isEmpty();
    }

    private String adresse() {
        String a = "creation-" + UUID.randomUUID() + "@exemple.org";
        adresses.add(a);
        return a;
    }

    private static DemandeCreation demande(String email, Long societe, String role) {
        return new DemandeCreation(email, "Personne Test", societe, role);
    }

    private void compteLocal(String email, String role, boolean ssoSeulement) {
        Long tenantId = jdbc.queryForObject("SELECT min(id) FROM tenants", Long.class);
        Long id = jdbc.queryForObject("INSERT INTO users (email, password, full_name, tenant_id, active, "
                + "must_change_password, email_verified_at, created_at, sso_seulement) VALUES (?, ?, 'P', ?, true, false, "
                + "now(), now(), ?) RETURNING id", Long.class, email, passwordEncoder.encode("mot-de-passe-local"),
                tenantId, ssoSeulement);
        if (role != null) {
            jdbc.update("INSERT INTO users_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?", id, role);
        }
    }

    private Long creerServeur() {
        CompteLicence compte = new CompteLicence();
        compte.setLogin("compte-creation-" + UUID.randomUUID());
        compte.setMotDePasseHash(passwordEncoder.encode("x"));
        compte.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        compte.setFrequence(CompteLicence.Frequence.MENSUEL);
        compte.setNombreServeursAutorises(2);
        Long compteId = comptesLicence.save(compte).getId();
        comptesCrees.add(compteId);
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(compteId);
        s.setRole(ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        s.setUrlPublique("https://societe-test.exemple.org");
        Long id = serveurs.save(s).getId();
        serveursCrees.add(id);
        return id;
    }

    /** Annuaire en memoire : compte les creations et invitations, pannes et latence reglables. */
    static final class AnnuaireEnMemoire implements AnnuaireIdentites {
        final Map<String, IdentiteAnnuaire> parEmail = new ConcurrentHashMap<>();
        final AtomicInteger creations = new AtomicInteger();
        final List<String> invitations = new CopyOnWriteArrayList<>();
        final AtomicInteger appelsEnCours = new AtomicInteger();
        final AtomicInteger appelsSimultanesMax = new AtomicInteger();
        volatile long latence;
        volatile boolean panneRecherche;
        volatile boolean panneCreation;
        volatile boolean panneInvitation;

        void existante(String email) {
            parEmail.put(email, new IdentiteAnnuaire("uid-" + email, email, true));
        }

        @Override
        public Optional<IdentiteAnnuaire> chercher(String email) throws AnnuaireIndisponibleException {
            int enCours = appelsEnCours.incrementAndGet();
            appelsSimultanesMax.accumulateAndGet(enCours, Math::max);
            try {
                if (latence > 0) {
                    Thread.sleep(latence);
                }
                if (panneRecherche) {
                    throw new AnnuaireIndisponibleException("panne simulee");
                }
                return Optional.ofNullable(parEmail.get(email.toLowerCase(Locale.ROOT)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AnnuaireIndisponibleException("interrompu");
            } finally {
                appelsEnCours.decrementAndGet();
            }
        }

        @Override
        public IdentiteAnnuaire creer(String email, String nom) throws AnnuaireIndisponibleException {
            if (panneCreation) {
                throw new AnnuaireIndisponibleException("panne simulee");
            }
            String mail = email.toLowerCase(Locale.ROOT);
            if (parEmail.containsKey(mail)) {
                throw new AnnuaireIndisponibleException("doublon");
            }
            creations.incrementAndGet();
            IdentiteAnnuaire i = new IdentiteAnnuaire("uid-" + mail, mail, true);
            parEmail.put(mail, i);
            return i;
        }

        @Override
        public boolean envoyerInvitation(String email) throws AnnuaireIndisponibleException {
            if (panneInvitation) {
                throw new AnnuaireIndisponibleException("panne simulee");
            }
            if (!parEmail.containsKey(email.toLowerCase(Locale.ROOT))) {
                return false;
            }
            invitations.add(email);
            return true;
        }
    }

    record Notification(Long rattachementId, String jetonClair, String nomSociete) {
    }

    static final class NotificationsEnMemoire implements NotificationsCreation {
        final List<Notification> appels = new CopyOnWriteArrayList<>();

        @Override
        public void demanderAcceptation(RattachementCompte r, String jetonClair, String nomSociete) {
            appels.add(new Notification(r.getId(), jetonClair, nomSociete));
        }
    }

    static final class HorlogeReglable extends Clock {
        private volatile Instant maintenant;

        HorlogeReglable(Instant depart) {
            this.maintenant = depart;
        }

        void avancer(Duration d) {
            maintenant = maintenant.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return maintenant;
        }
    }
}
