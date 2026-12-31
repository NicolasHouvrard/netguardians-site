package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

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
import com.logicielpourtous.site.features.commun.IdentiteDejaDansAnnuaireException;
import com.logicielpourtous.site.features.commun.ResultatCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation.Statut;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.support.TenantsDeTest;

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
    /** Tenants crees par le test (base sans tenant), supprimes apres les comptes. */
    private final List<Long> tenantsCrees = new ArrayList<>();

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
        annuaire.maintenant = horloge::instant;
        service = nouveauService(CreationCompteService.Limites.PAR_DEFAUT);
        serveur = creerServeur();
        // Les comptes locaux crees par le Maitre sont rattaches au tenant du serveur : il en faut un.
        TenantsDeTest.premier(jdbc, tenantsCrees);
    }

    private CreationCompteService nouveauService(CreationCompteService.Limites limites) {
        return nouveauService(identites, limites);
    }

    private CreationCompteService nouveauService(IdentiteCompteRepository depotIdentites,
                                                 CreationCompteService.Limites limites) {
        return new CreationCompteService(depotIdentites, rattachements, serveurs, administrateursFederes,
                comptesAdministrateurs, comptesIdentites, () -> annuaire, () -> notifications, plafond(),
                new TransactionTemplate(transactionManager), horloge, limites);
    }

    private static PlafondRoles plafond() {
        return new PlafondRoles(PlafondRoles.PARTNER_PAR_DEFAUT, PlafondRoles.CLIENT_PAR_DEFAUT);
    }

    @AfterEach
    void nettoyer() {
        for (String a : adresses) {
            jdbc.update("DELETE FROM identite_compte WHERE lower(email) = ?", a);
            jdbc.update("DELETE FROM identite_creation_en_cours WHERE email = ?", a);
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
        TenantsDeTest.supprimer(jdbc, tenantsCrees);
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
    void la_demande_d_acceptation_nomme_la_societe_declaree_par_le_serveur_avec_son_hote() {
        String email = adresse();
        annuaire.existante(email);

        ResultatCreation r = service.demanderCreation(serveur,
                new DemandeCreation(email, "Personne Test", 7L, "ROLE_USER", "  Acme SARL  "));

        assertThat(rattachements.findById(r.rattachementId()).orElseThrow().getNomSociete()).isEqualTo("Acme SARL");
        // Hote du serveur (valeur de confiance) d'abord ; libelle entre guillemets, presente comme declare.
        assertThat(notifications.appels.get(0).nomSociete())
                .startsWith("societe-test.exemple.org").contains("« Acme SARL »").contains("déclarée par ce serveur");

        // Libelle borne ; un caractere de controle le fait ignorer (seul l'hote reste affiche).
        String autre = adresse();
        annuaire.existante(autre);
        ResultatCreation r2 = service.demanderCreation(serveur,
                new DemandeCreation(autre, null, 7L, "ROLE_USER", "Acme\u0007Cie"));
        assertThat(rattachements.findById(r2.rattachementId()).orElseThrow().getNomSociete()).isNull();
        assertThat(notifications.appels.get(1).nomSociete()).isEqualTo("societe-test.exemple.org");
        String troisieme = adresse();
        annuaire.existante(troisieme);
        ResultatCreation r3 = service.demanderCreation(serveur,
                new DemandeCreation(troisieme, null, 7L, "ROLE_USER", "L".repeat(500)));
        assertThat(rattachements.findById(r3.rattachementId()).orElseThrow().getNomSociete()).hasSize(200);
        // Caracteres de format (sens d'ecriture, largeur nulle) ou separateurs de ligne : libelle ignore.
        for (String piege : new String[] { "Acme\u202eLRAS", "Ac\u200bme", "Acme\u2028Cie", "Acme\u2029Cie" }) {
            String a = adresse();
            annuaire.existante(a);
            ResultatCreation rp = service.demanderCreation(serveur, new DemandeCreation(a, null, 7L, "ROLE_USER", piege));
            assertThat(rattachements.findById(rp.rattachementId()).orElseThrow().getNomSociete()).isNull();
        }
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
    }

    @Test
    void le_plafond_de_roles_depend_du_type_de_serveur() {
        PlafondRoles p = plafond();
        for (String role : List.of("ROLE_COLLABORATEUR", "ROLE_GESTIONNAIRE", "ROLE_USER", "ROLE_CLIENT")) {
            assertThat(p.autorise(ServerRole.PARTNER, role)).as(role).isTrue();
        }
        assertThat(p.autorise(ServerRole.CLIENT, "ROLE_GESTIONNAIRE")).isTrue();
        assertThat(p.autorise(ServerRole.CLIENT, "ROLE_USER")).isTrue();
        assertThat(p.autorise(ServerRole.CLIENT, "ROLE_COLLABORATEUR")).isFalse();
        assertThat(p.autorise(ServerRole.CLIENT, "ROLE_CLIENT")).isFalse();
        for (ServerRole autre : new ServerRole[] {ServerRole.MASTER, ServerRole.PUBLIC, null}) {
            assertThat(p.autorise(autre, "ROLE_USER")).isFalse();
        }
        PlafondRoles avecAdmin = new PlafondRoles(List.of("ROLE_USER", "ROLE_ADMIN"), List.of("ROLE_ADMIN"));
        assertThat(avecAdmin.autorise(ServerRole.PARTNER, "ROLE_ADMIN")).isFalse();
        assertThat(avecAdmin.autorise(ServerRole.CLIENT, "ROLE_ADMIN")).isFalse();

        // Applique par le service : un serveur CLIENT ne peut pas demander un collaborateur.
        Long client = creerServeur(ServerRole.CLIENT);
        String email = adresse();
        assertThat(service.demanderCreation(client, demande(email, 7L, "ROLE_COLLABORATEUR")))
                .isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        assertRienCree(email);
        assertThat(service.demanderCreation(client, demande(email, 7L, "ROLE_GESTIONNAIRE")).statut())
                .isEqualTo(Statut.INVITATION_ENVOYEE);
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
                plafond(), new TransactionTemplate(transactionManager), horloge,
                CreationCompteService.Limites.PAR_DEFAUT);
        assertThatThrownBy(() -> sansAnnuaire.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        assertRienCree(email);

        // La demande est rejouable une fois l'annuaire revenu.
        annuaire.panneCreation = false;
        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.INVITATION_ENVOYEE);
    }

    @Test
    void un_annuaire_non_configure_donne_le_meme_echec_que_l_annuaire_absent_sans_aucune_ecriture() {
        String email = adresse();
        String[] tables = { "identite_compte", "users", "identite_creation_en_cours", "rattachement_compte" };
        long[] avant = new long[tables.length];
        for (int i = 0; i < tables.length; i++) {
            avant[i] = jdbc.queryForObject("SELECT count(*) FROM " + tables[i], Long.class);
        }

        annuaire.nonConfigure = true;
        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);

        for (int i = 0; i < tables.length; i++) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + tables[i], Long.class))
                    .as(tables[i]).isEqualTo(avant[i]);
        }
        assertRienCree(email);
        assertThat(annuaire.creations.get()).isZero();

        // Rejouable des que l'annuaire est configure.
        annuaire.nonConfigure = false;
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
    void une_creation_dans_lldap_dont_la_reponse_est_perdue_se_termine_par_une_invitation_au_nouvel_essai() {
        String email = adresse();
        annuaire.perteReponseCreation = true;

        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        assertThat(identites.findByEmail(email)).isEmpty();
        assertThat(annuaire.parEmail).containsKey(email);

        annuaire.perteReponseCreation = false;
        ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));

        assertThat(r.statut()).isEqualTo(Statut.INVITATION_ENVOYEE);
        assertThat(annuaire.creations.get()).isEqualTo(1);
        assertThat(annuaire.invitations).containsExactly(email);
        assertThat(notifications.appels).isEmpty();
        assertThat(identites.findByEmail(email)).hasValueSatisfying(i -> assertThat(i.getLldapUid()).isEqualTo("uid-" + email));
        assertThat(rattachements.findById(r.rattachementId()).orElseThrow().getEtat())
                .isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACTIVATION);
    }

    @Test
    void une_creation_en_cours_ne_profite_qu_au_serveur_et_a_la_societe_qui_l_ont_lancee() {
        String email = adresse();
        Long autreServeur = creerServeur();
        annuaire.perteReponseCreation = true;
        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        annuaire.perteReponseCreation = false;

        // Autre serveur, ou autre societe du meme serveur : jamais de rattachement sans consentement, a rejouer.
        assertThatThrownBy(() -> service.demanderCreation(autreServeur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 8L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        assertThat(identites.findByEmail(email)).isEmpty();
        assertThat(annuaire.invitations).isEmpty();
        assertThat(notifications.appels).isEmpty();

        // Le demandeur d'origine termine la creation ; la note disparait avec l'enregistrement de l'identite.
        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.INVITATION_ENVOYEE);
        assertThat(notesDeCreation(email)).isZero();
        // L'autre serveur passe ensuite par la demande d'acceptation.
        assertThat(service.demanderCreation(autreServeur, demande(email, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.ACCEPTATION_DEMANDEE);
    }

    @Test
    void une_note_de_creation_de_plus_de_24_heures_est_ignoree() {
        String email = adresse();
        annuaire.perteReponseCreation = true;
        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        annuaire.perteReponseCreation = false;

        horloge.avancer(Duration.ofHours(25));
        ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));

        assertThat(r.statut()).isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(annuaire.invitations).isEmpty();
    }

    @Test
    void la_note_de_creation_n_est_gardee_que_si_l_annuaire_a_pu_creer() {
        String certain = adresse();
        annuaire.panneCreation = true;
        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(certain, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        assertThat(notesDeCreation(certain)).isZero();
        annuaire.panneCreation = false;

        String incertain = adresse();
        annuaire.perteReponseCreation = true;
        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(incertain, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        assertThat(notesDeCreation(incertain)).isEqualTo(1L);
    }

    private void note(String email, Long serveurId, long societe, Instant creeA) {
        jdbc.update("INSERT INTO identite_creation_en_cours (email, licence_serveur_id, societe_id_serveur, cree_a) "
                + "VALUES (?, ?, ?, ?)", email, serveurId, societe, java.sql.Timestamp.from(creeA));
    }

    @Test
    void une_creation_deja_reservee_par_un_autre_demandeur_n_est_pas_lancee() {
        String email = adresse();
        Long autreServeur = creerServeur();
        note(email, autreServeur, 7L, horloge.instant());

        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);

        assertThat(annuaire.creations.get()).isZero();
        assertThat(jdbc.queryForObject("SELECT licence_serveur_id FROM identite_creation_en_cours WHERE email = ?",
                Long.class, email)).isEqualTo(autreServeur);
        assertRienCree(email);
    }

    @Test
    void une_reservation_perimee_d_un_autre_demandeur_est_reprise() {
        String email = adresse();
        Long autreServeur = creerServeur();
        note(email, autreServeur, 7L, horloge.instant().minus(Duration.ofHours(25)));

        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.INVITATION_ENVOYEE);
        assertThat(notesDeCreation(email)).isZero();
    }

    @Test
    void un_utilisateur_deja_present_a_la_creation_passe_par_la_demande_d_acceptation() {
        String email = adresse();
        annuaire.creeeParAilleurs = true;

        ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));

        assertThat(r.statut()).isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(annuaire.invitations).isEmpty();
        assertThat(notifications.appels).hasSize(1);
        assertThat(notesDeCreation(email)).isZero();
    }

    @Test
    void une_identite_anterieure_a_la_note_n_est_pas_traitee_comme_creee_par_le_demandeur() {
        String email = adresse();
        annuaire.existante(email);
        note(email, serveur, 7L, horloge.instant());

        ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));

        assertThat(r.statut()).isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(annuaire.invitations).isEmpty();
        assertThat(notesDeCreation(email)).isZero();
    }

    @Test
    void une_recherche_impossible_apres_une_note_ne_conclut_rien() {
        String email = adresse();
        annuaire.perteReponseCreation = true;
        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
        annuaire.perteReponseCreation = false;
        annuaire.panneRecherche = true;

        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);

        assertThat(notesDeCreation(email)).isEqualTo(1L);
        assertThat(identites.findByEmail(email)).isEmpty();
    }

    private Long notesDeCreation(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM identite_creation_en_cours WHERE email = ?", Long.class, email);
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
        // Le delai d'une demande d'acceptation est lu en base : un Maitre redemarre ne renvoie pas plus tot.
        assertThat(nouveauService(CreationCompteService.Limites.PAR_DEFAUT)
                .demanderCreation(serveur, demande(connu, 7L, "ROLE_USER"))).isEqualTo(a1);
        assertThat(notifications.appels).hasSize(1);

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
        // Compte local retire : un refus ne doit rien ecrire, pas meme le compte sans droit.
        jdbc.update("DELETE FROM users WHERE lower(email) = ?", email);
        horloge.avancer(Duration.ofDays(1));

        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        assertThat(rattachements.findById(premier.rattachementId()).orElseThrow().getEtat())
                .isEqualTo(RattachementCompte.Etat.SUSPENDU);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email) = ?", Long.class, email)).isZero();
    }

    @Test
    void une_demande_expiree_peut_etre_refaite_avec_un_nouveau_role() {
        String email = adresse();
        annuaire.existante(email);
        ResultatCreation premier = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
        RattachementCompte r = rattachements.findById(premier.rattachementId()).orElseThrow();
        horloge.avancer(Duration.ofDays(8));
        r.setEtat(RattachementCompte.Etat.EXPIRE);
        rattachements.save(r);

        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_GESTIONNAIRE")))
                .isEqualTo(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, premier.rattachementId()));
        RattachementCompte relance = rattachements.findById(premier.rattachementId()).orElseThrow();
        assertThat(relance.getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        assertThat(relance.getDecideA()).isNull();
        assertThat(relance.getRole()).isEqualTo("ROLE_GESTIONNAIRE");
        assertThat(notifications.appels).hasSize(2);
    }

    @Test
    void une_personne_qui_a_refuse_n_est_pas_relancee_par_ce_serveur_avant_30_jours() {
        String email = adresse();
        annuaire.existante(email);
        Long autreServeur = creerServeur();
        ResultatCreation premier = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
        RattachementCompte r = rattachements.findById(premier.rattachementId()).orElseThrow();
        r.setEtat(RattachementCompte.Etat.REFUSE);
        r.setDecideA(horloge.instant());
        rattachements.save(r);

        horloge.avancer(Duration.ofDays(29));
        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        // Une autre societe du meme serveur non plus.
        assertThat(service.demanderCreation(serveur, demande(email, 8L, "ROLE_USER")))
                .isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        assertThat(rattachements.findById(premier.rattachementId()).orElseThrow().getEtat())
                .isEqualTo(RattachementCompte.Etat.REFUSE);
        assertThat(notifications.appels).hasSize(1);
        // Un autre serveur n'est pas concerne.
        assertThat(service.demanderCreation(autreServeur, demande(email, 9L, "ROLE_USER")).statut())
                .isEqualTo(Statut.ACCEPTATION_DEMANDEE);

        horloge.avancer(Duration.ofDays(1).plusMinutes(1));
        assertThat(service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isEqualTo(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, premier.rattachementId()));
        assertThat(notifications.appels).hasSize(3);
    }

    @Test
    void une_demande_en_attente_rejouee_avec_un_autre_role_est_refusee() {
        String invite = adresse();
        String connu = adresse();
        annuaire.existante(connu);
        ResultatCreation i = service.demanderCreation(serveur, demande(invite, 7L, "ROLE_USER"));
        ResultatCreation a = service.demanderCreation(serveur, demande(connu, 7L, "ROLE_USER"));
        horloge.avancer(Duration.ofHours(1));

        assertThat(service.demanderCreation(serveur, demande(invite, 7L, "ROLE_GESTIONNAIRE")))
                .isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        assertThat(service.demanderCreation(serveur, demande(connu, 7L, "ROLE_GESTIONNAIRE")))
                .isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        assertThat(rattachements.findById(i.rattachementId()).orElseThrow().getRole()).isEqualTo("ROLE_USER");
        assertThat(rattachements.findById(a.rattachementId()).orElseThrow().getRole()).isEqualTo("ROLE_USER");
        assertThat(annuaire.invitations).hasSize(1);
        assertThat(notifications.appels).hasSize(1);
    }

    @Test
    void une_notification_en_echec_est_rejouable_aussitot() {
        String email = adresse();
        annuaire.existante(email);
        notifications.panne = true;

        assertThatThrownBy(() -> service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);

        notifications.panne = false;
        ResultatCreation r = service.demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));
        assertThat(r.statut()).isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(notifications.appels).hasSize(1);
        assertThat(rattachements.findById(r.rattachementId()).orElseThrow().getJetonHash())
                .isEqualTo(LicenceCles.hash(notifications.appels.get(0).jetonClair()));
    }

    @Test
    void une_course_perdue_sur_la_contrainte_unique_reprend_le_gagnant() {
        String email = adresse();
        annuaire.existante(email);
        // Le gagnant (autre instance) a deja enregistre l'identite ; cette instance l'a lue juste avant.
        IdentiteCompte gagnante = new IdentiteCompte();
        gagnante.setEmail(email);
        gagnante.setLldapUid("uid-" + email);
        identites.save(gagnante);
        IdentiteCompteRepository lectureEnRetard = mock(IdentiteCompteRepository.class, delegatesTo(identites));
        doReturn(Optional.empty()).doAnswer(i -> identites.findByEmail(email)).when(lectureEnRetard).findByEmail(email);

        ResultatCreation r = nouveauService(lectureEnRetard, CreationCompteService.Limites.PAR_DEFAUT)
                .demanderCreation(serveur, demande(email, 7L, "ROLE_USER"));

        assertThat(r.statut()).isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identite_compte WHERE lower(email) = ?", Long.class, email))
                .isEqualTo(1L);
        assertThat(rattachements.findById(r.rattachementId()).orElseThrow().getIdentiteId()).isEqualTo(gagnante.getId());
        assertThat(notifications.appels).hasSize(1);

        // Toujours en conflit : echec rejouable, jamais l'exception brute.
        jdbc.update("DELETE FROM users WHERE lower(email) = ?", email);
        IdentiteCompteRepository toujoursEnRetard = mock(IdentiteCompteRepository.class, delegatesTo(identites));
        doReturn(Optional.empty()).when(toujoursEnRetard).findByEmail(email);
        assertThatThrownBy(() -> nouveauService(toujoursEnRetard, CreationCompteService.Limites.PAR_DEFAUT)
                .demanderCreation(serveur, demande(email, 8L, "ROLE_USER")))
                .isInstanceOf(CreationCompteIndisponibleException.class);
    }

    @Test
    void au_plus_3_demandes_d_acceptation_en_attente_par_identite_et_par_serveur() {
        String email = adresse();
        annuaire.existante(email);
        for (long societe = 1; societe <= 3; societe++) {
            assertThat(service.demanderCreation(serveur, demande(email, societe, "ROLE_USER")).statut())
                    .isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        }

        assertThat(service.demanderCreation(serveur, demande(email, 4L, "ROLE_USER")))
                .isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        assertThat(notifications.appels).hasSize(3);
        // Une demande expiree ne compte plus.
        horloge.avancer(Duration.ofDays(8));
        assertThat(service.demanderCreation(serveur, demande(email, 4L, "ROLE_USER")).statut())
                .isEqualTo(Statut.ACCEPTATION_DEMANDEE);
    }

    @Test
    void au_plus_5_courriels_d_acceptation_par_identite_sur_24_heures_tous_serveurs_confondus() {
        String email = adresse();
        annuaire.existante(email);
        Long autreServeur = creerServeur();
        for (long societe = 1; societe <= 3; societe++) {
            service.demanderCreation(serveur, demande(email, societe, "ROLE_USER"));
        }
        service.demanderCreation(autreServeur, demande(email, 1L, "ROLE_USER"));
        service.demanderCreation(autreServeur, demande(email, 2L, "ROLE_USER"));
        assertThat(notifications.appels).hasSize(5);

        horloge.avancer(Duration.ofHours(1));
        assertThat(service.demanderCreation(autreServeur, demande(email, 3L, "ROLE_USER")))
                .isEqualTo(new ResultatCreation(Statut.REFUSEE, null));
        // Une relance d'une demande en attente n'envoie rien non plus.
        ResultatCreation relance = service.demanderCreation(serveur, demande(email, 1L, "ROLE_USER"));
        assertThat(relance.statut()).isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(notifications.appels).hasSize(5);

        horloge.avancer(Duration.ofHours(24));
        assertThat(service.demanderCreation(autreServeur, demande(email, 3L, "ROLE_USER")).statut())
                .isEqualTo(Statut.ACCEPTATION_DEMANDEE);
        assertThat(notifications.appels).hasSize(6);
    }

    @Test
    void un_serveur_ne_peut_pas_demander_trop_d_adresses_differentes_par_heure() {
        CreationCompteService limite = nouveauService(
                new CreationCompteService.Limites(Duration.ofMinutes(15), 3, 5, Duration.ofDays(30), 2));
        Long autreServeur = creerServeur();
        String a = adresse();
        String b = adresse();
        String c = adresse();

        assertThat(limite.demanderCreation(serveur, demande(a, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.INVITATION_ENVOYEE);
        assertThat(limite.demanderCreation(serveur, demande(b, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.INVITATION_ENVOYEE);
        // Limite de volume du serveur appelant : signal distinct (a rejouer plus tard), pas un REFUSEE.
        assertThatThrownBy(() -> limite.demanderCreation(serveur, demande(c, 7L, "ROLE_USER")))
                .isInstanceOf(CreationCompteLimiteAtteinteException.class);
        assertThat(identites.findByEmail(c)).isEmpty();
        // Une adresse deja comptee reste permise ; un autre serveur a sa propre limite.
        assertThat(limite.demanderCreation(serveur, demande(a.toUpperCase(Locale.ROOT), 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.INVITATION_ENVOYEE);
        assertThat(limite.demanderCreation(autreServeur, demande(c, 7L, "ROLE_USER")).statut())
                .isEqualTo(Statut.INVITATION_ENVOYEE);

        horloge.avancer(Duration.ofMinutes(61));
        assertThat(limite.demanderCreation(serveur, demande(c, 8L, "ROLE_USER")).statut())
                .isEqualTo(Statut.ACCEPTATION_DEMANDEE);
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
        long tenantId = TenantsDeTest.premier(jdbc, tenantsCrees);
        Long id = jdbc.queryForObject("INSERT INTO users (email, password, full_name, tenant_id, active, "
                + "must_change_password, email_verified_at, created_at, sso_seulement) VALUES (?, ?, 'P', ?, true, false, "
                + "now(), now(), ?) RETURNING id", Long.class, email, passwordEncoder.encode("mot-de-passe-local"),
                tenantId, ssoSeulement);
        if (role != null) {
            jdbc.update("INSERT INTO users_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?", id, role);
        }
    }

    private Long creerServeur() {
        return creerServeur(ServerRole.PARTNER);
    }

    private Long creerServeur(ServerRole role) {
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
        s.setRole(role);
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
        /** Annuaire present mais non configure ({@link #disponible()} faux) : equivalent d'un annuaire absent. */
        volatile boolean nonConfigure;

        @Override
        public boolean disponible() {
            return !nonConfigure;
        }
        /** L'utilisateur est cree dans l'annuaire, mais la reponse ne parvient pas au Maitre. */
        volatile boolean perteReponseCreation;
        /** Un autre acteur cree l'utilisateur juste avant : createUser repond « existe deja ». */
        volatile boolean creeeParAilleurs;
        /** Date de creation donnee par l'annuaire aux nouvelles identites. */
        volatile java.util.function.Supplier<Instant> maintenant = Instant::now;

        void existante(String email) {
            parEmail.put(email, new IdentiteAnnuaire("uid-" + email, email, true, Instant.parse("2020-01-01T00:00:00Z")));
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
        public IdentiteAnnuaire creer(String email, String nom)
                throws AnnuaireIndisponibleException, IdentiteDejaDansAnnuaireException {
            if (panneCreation) {
                throw new AnnuaireIndisponibleException("panne simulee");
            }
            String mail = email.toLowerCase(Locale.ROOT);
            if (creeeParAilleurs) {
                existante(mail);
            }
            if (parEmail.containsKey(mail)) {
                throw new IdentiteDejaDansAnnuaireException();
            }
            creations.incrementAndGet();
            IdentiteAnnuaire i = new IdentiteAnnuaire("uid-" + mail, mail, true, maintenant.get());
            parEmail.put(mail, i);
            if (perteReponseCreation) {
                throw new AnnuaireIndisponibleException("delai depasse (simule)");
            }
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
        volatile boolean panne;

        @Override
        public void demanderAcceptation(RattachementCompte r, String jetonClair, String nomSociete) {
            if (panne) {
                throw new IllegalStateException("envoi impossible (simule)");
            }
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
