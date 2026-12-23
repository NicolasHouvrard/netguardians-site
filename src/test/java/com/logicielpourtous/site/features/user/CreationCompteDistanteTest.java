package com.logicielpourtous.site.features.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import com.logicielpourtous.site.features.commun.CreationComptesMaitre;
import com.logicielpourtous.site.features.commun.CreationComptesMaitre.EtatRattachement;
import com.logicielpourtous.site.features.commun.DemandeCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation.Statut;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/** Creation d'un compte demandee au Maitre depuis un serveur enrole. Transaction annulee. */
@SpringBootTest
@Transactional
class CreationCompteDistanteTest {

    @Autowired private UserRepository users;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private RoleRepository roles;
    @Autowired private TenantRepository tenants;
    @Autowired private CreationCompteEnAttenteRepository enAttente;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionOperations transactions;

    /** Le code teste rattache les comptes qu'il cree au tenant du serveur : il en faut un, meme sur une base vide. */
    @BeforeEach
    void tenantDuServeur() {
        TenantsDeTest.premier(tenants);
    }

    private MaitreFactice maitre;
    private CreationCompteDistante service;
    /** Societe du registre local sans tenant proprietaire (societe du Maitre/du serveur). */
    private long societe;

    /** Maitre simule : reponse de creation et etats des rattachements choisis par le test. */
    static final class MaitreFactice implements CreationComptesMaitre {
        Optional<ResultatCreation> reponse = Optional.empty();
        final Map<Long, EtatRattachement> etats = new HashMap<>();
        final List<DemandeCreation> demandes = new ArrayList<>();
        final List<Long> lectures = new ArrayList<>();
        Long enPanne;

        @Override
        public Optional<ResultatCreation> demanderCreationCompte(DemandeCreation demande) {
            demandes.add(demande);
            return reponse;
        }

        @Override
        public EtatRattachement statutCreation(Long rattachementId) {
            lectures.add(rattachementId);
            if (rattachementId.equals(enPanne)) {
                throw new IllegalStateException("panne");
            }
            return etats.getOrDefault(rattachementId, EtatRattachement.INDISPONIBLE);
        }
    }

    @BeforeEach
    void preparer() {
        maitre = new MaitreFactice();
        service = new CreationCompteDistante(maitre, users, appartenances, roles, tenants, enAttente, passwordEncoder,
                jdbc, transactions);
        societe = societe(null);
    }

    private long societe(Long proprietaireTenantId) {
        String tva = "FRT" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
        return jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class, tva, proprietaireTenantId);
    }

    private Tenant autreTenant() {
        Tenant t = new Tenant();
        t.setName("Tenant de test");
        t.setSchemaName("test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        return tenants.saveAndFlush(t);
    }

    private static String email() {
        return "distant-" + UUID.randomUUID() + "@exemple.org";
    }

    private static long rattachementId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    }

    private User assertCompteEnAttente(String email, String nom) {
        List<User> trouves = users.findAllByEmailIgnoreCase(email);
        assertThat(trouves).hasSize(1);
        User u = trouves.get(0);
        assertThat(u.getEmail()).isEqualTo(email);
        assertThat(u.getFullName()).isEqualTo(nom);
        assertThat(u.isActive()).isFalse();
        assertThat(u.isInvitationEnAttente()).isTrue();
        assertThat(u.isSsoSeulement()).isTrue();
        assertThat(u.getEmailVerifiedAt()).isNull();
        assertThat(u.isMustChangePassword()).isFalse();
        assertThat(u.getTenant()).isNotNull();
        assertThat(u.getRoles()).extracting(r -> r.getName()).containsExactly("ROLE_USER");
        // Aucun mot de passe utilisable.
        assertThat(u.getPassword()).isNotBlank();
        assertThat(passwordEncoder.matches("", u.getPassword())).isFalse();
        assertThat(passwordEncoder.matches(email, u.getPassword())).isFalse();
        List<Appartenance> liste = appartenances.findByUserIdOrderById(u.getId());
        assertThat(liste).hasSize(1);
        assertThat(liste.get(0).getTenant().getId()).isEqualTo(u.getTenant().getId());
        assertThat(liste.get(0).getSocieteId()).isEqualTo(societe);
        assertThat(liste.get(0).getRoles()).extracting(r -> r.getName()).containsExactly("ROLE_USER");
        return u;
    }

    @Test
    void maitre_injoignable_ne_cree_aucun_compte_local() {
        String email = email();
        maitre.reponse = Optional.empty();

        assertThatThrownBy(() -> service.creer(email, "Marie", societe, "ROLE_USER"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(email);

        assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        assertThat(enAttente.findAll()).noneMatch(l -> email.equals(l.getEmail()));
    }

    @Test
    void invitation_envoyee_cree_un_compte_local_inactif_en_attente() {
        String email = email();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.INVITATION_ENVOYEE, rattachementId()));

        Statut statut = service.creer("  " + email.toUpperCase(java.util.Locale.ROOT) + " ", " Marie Curie ", societe,
                "ROLE_USER");

        assertThat(statut).isEqualTo(Statut.INVITATION_ENVOYEE);
        String libelle = ComptesLocaux.tenantDuServeur(users, tenants).getName();
        assertThat(maitre.demandes).containsExactly(
                new DemandeCreation(email, "Marie Curie", societe, "ROLE_USER", libelle));
        assertCompteEnAttente(email, "Marie Curie");
        assertThat(enAttente.findAll()).noneMatch(l -> email.equals(l.getEmail()));
    }

    @Test
    void le_libelle_de_la_societe_est_pris_sur_la_societe_locale() {
        Tenant proprietaire = autreTenant();
        long societeClient = societe(proprietaire.getId());
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, rattachementId()));

        service.creer(email(), "Marie", societeClient, "ROLE_USER");

        assertThat(maitre.demandes.get(0).nomSociete()).isEqualTo("Tenant de test");
    }

    @Test
    void une_ligne_heritee_partner_esns_prend_le_nom_du_tenant_proprietaire() {
        Tenant proprietaire = autreTenant();
        long societeHeritee = societe(proprietaire.getId());
        // La table partner_esns n'existe plus : la ligne heritee pointe vers une fiche sans ligne (etat apres la V24)
        jdbc.update("UPDATE societes_identites SET fiche_type = 'partner_esns', fiche_id = 987654321 WHERE id = ?",
                societeHeritee);
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, rattachementId()));

        service.creer(email(), "Marie", societeHeritee, "ROLE_USER");

        assertThat(maitre.demandes.get(0).nomSociete()).isEqualTo("Tenant de test");
    }

    @Test
    void le_nom_envoye_au_maitre_est_borne() {
        String email = email();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, rattachementId()));

        service.creer(email, "N".repeat(500), societe, "ROLE_USER");

        assertThat(maitre.demandes.get(0).nom()).hasSize(200);
    }

    @Test
    void acceptation_demandee_ne_cree_rien_puis_cree_apres_acceptation() {
        String email = email();
        long id = rattachementId();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, id));

        assertThat(service.creer(email, "Pierre", societe, "ROLE_USER")).isEqualTo(Statut.ACCEPTATION_DEMANDEE);

        assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        CreationCompteEnAttente ligne = enAttente.findById(id).orElseThrow();
        assertThat(ligne.getEmail()).isEqualTo(email);
        assertThat(ligne.getNom()).isEqualTo("Pierre");
        assertThat(ligne.getSocieteId()).isEqualTo(societe);
        assertThat(ligne.getRole()).isEqualTo("ROLE_USER");

        // Pas encore acceptee : rien ne change.
        maitre.etats.put(id, EtatRattachement.EN_ATTENTE_ACCEPTATION);
        service.rafraichirEnAttente();
        assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        assertThat(enAttente.findById(id)).isPresent();

        // Acceptee : le compte local en attente est cree, la ligne disparait.
        maitre.etats.put(id, EtatRattachement.EN_ATTENTE_ACTIVATION);
        service.rafraichirEnAttente();
        assertCompteEnAttente(email, "Pierre");
        assertThat(enAttente.findById(id)).isEmpty();
        assertThat(maitre.lectures).contains(id);
    }

    @Test
    void deux_acceptations_pour_deux_societes_donnent_deux_appartenances() {
        String email = email();
        long autreSociete = societe(null);
        long premier = rattachementId();
        long second = rattachementId();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, premier));
        service.creer(email, "Lea", societe, "ROLE_USER");
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, second));
        service.creer(email, "Lea", autreSociete, "ROLE_GESTIONNAIRE");
        maitre.etats.put(premier, EtatRattachement.EN_ATTENTE_ACTIVATION);
        maitre.etats.put(second, EtatRattachement.EN_ATTENTE_ACTIVATION);

        service.rafraichirEnAttente();

        List<User> trouves = users.findAllByEmailIgnoreCase(email);
        assertThat(trouves).hasSize(1);
        List<Appartenance> liste = appartenances.findByUserIdOrderById(trouves.get(0).getId());
        assertThat(liste).extracting(Appartenance::getSocieteId).containsExactlyInAnyOrder(societe, autreSociete);
        assertThat(liste).filteredOn(a -> a.getSocieteId().equals(autreSociete)).singleElement()
                .satisfies(a -> assertThat(a.getRoles()).extracting(r -> r.getName())
                        .containsExactly("ROLE_GESTIONNAIRE"));
        assertThat(enAttente.findById(premier)).isEmpty();
        assertThat(enAttente.findById(second)).isEmpty();

        // Relu une seconde fois (ligne recreee par une course) : aucune appartenance en double.
        maitre.reponse = Optional.empty();
        enAttente.flush();
        jdbc.update("INSERT INTO creation_compte_en_attente (rattachement_id, email, nom, societe_id, role) "
                + "VALUES (?, ?, null, ?, 'ROLE_GESTIONNAIRE')", second, email, autreSociete);
        service.rafraichirEnAttente();
        assertThat(appartenances.findByUserIdOrderById(trouves.get(0).getId())).hasSize(2);
    }

    @Test
    void le_compte_est_place_dans_le_tenant_proprietaire_de_la_societe() {
        Tenant proprietaire = autreTenant();
        societe = societe(proprietaire.getId());
        String email = email();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.INVITATION_ENVOYEE, rattachementId()));

        service.creer(email, "Max", societe, "ROLE_USER");

        User u = assertCompteEnAttente(email, "Max");
        assertThat(u.getTenant().getId()).isEqualTo(proprietaire.getId());
    }

    @Test
    void une_societe_absente_ou_inconnue_est_refusee_sans_appeler_le_maitre() {
        maitre.reponse = Optional.of(new ResultatCreation(Statut.INVITATION_ENVOYEE, rattachementId()));
        long inconnue = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) + 1000 FROM societes_identites", Long.class);
        for (Long s : new Long[] {null, inconnue}) {
            String email = email();
            assertThatThrownBy(() -> service.creer(email, null, s, "ROLE_USER"))
                    .as("societe %s", s).isInstanceOf(IllegalArgumentException.class);
            assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        }
        assertThat(maitre.demandes).isEmpty();
    }

    @Test
    void une_societe_disparue_avant_l_acceptation_garde_la_ligne() {
        String email = email();
        long id = rattachementId();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, id));
        service.creer(email, null, societe, "ROLE_USER");
        jdbc.update("DELETE FROM societes_identites WHERE id = ?", societe);
        maitre.etats.put(id, EtatRattachement.EN_ATTENTE_ACTIVATION);

        service.rafraichirEnAttente();

        assertThat(enAttente.findById(id)).isPresent();
        assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
    }

    @Test
    void refusee_expiree_ou_inconnue_supprime_la_ligne_sans_creer_de_compte() {
        Map<Long, String> lignes = new HashMap<>();
        for (EtatRattachement etat : List.of(EtatRattachement.REFUSE, EtatRattachement.EXPIRE, EtatRattachement.INCONNU)) {
            String email = email();
            long id = rattachementId();
            maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, id));
            service.creer(email, null, societe, "ROLE_USER");
            maitre.etats.put(id, etat);
            lignes.put(id, email);
        }

        service.rafraichirEnAttente();

        lignes.forEach((id, email) -> {
            assertThat(enAttente.findById(id)).isEmpty();
            assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        });
    }

    @Test
    void maitre_indisponible_garde_la_ligne_pour_plus_tard() {
        for (EtatRattachement etat : List.of(EtatRattachement.INDISPONIBLE, EtatRattachement.NON_AUTORISE)) {
            String email = email();
            long id = rattachementId();
            maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, id));
            service.creer(email, null, societe, "ROLE_USER");
            maitre.etats.put(id, etat);

            service.rafraichirEnAttente();

            assertThat(enAttente.findById(id)).as("etat %s", etat).isPresent();
            assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        }
    }

    @Test
    void une_erreur_sur_une_ligne_n_empeche_pas_les_autres() {
        // Ligne dont le role n'existe plus localement : la creation echoue, la ligne reste, les autres avancent.
        long cassee = rattachementId();
        jdbc.update("INSERT INTO creation_compte_en_attente (rattachement_id, email, nom, societe_id, role, cree_a) "
                + "VALUES (?, ?, null, ?, 'ROLE_INEXISTANT', now() - interval '2 hours')", cassee, email(), societe);
        maitre.etats.put(cassee, EtatRattachement.EN_ATTENTE_ACTIVATION);
        // Ligne dont la lecture leve une exception inattendue : la suite du passage continue.
        long enPanne = rattachementId();
        jdbc.update("INSERT INTO creation_compte_en_attente (rattachement_id, email, nom, societe_id, role, cree_a) "
                + "VALUES (?, ?, null, ?, 'ROLE_USER', now() - interval '1 hour')", enPanne, email(), societe);
        maitre.enPanne = enPanne;
        String email = email();
        long id = rattachementId();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, id));
        service.creer(email, "Paul", societe, "ROLE_USER");
        maitre.etats.put(id, EtatRattachement.EN_ATTENTE_ACTIVATION);

        service.rafraichirEnAttente();

        assertThat(enAttente.findById(cassee)).isPresent();
        assertThat(enAttente.findById(enPanne)).isPresent();
        assertThat(enAttente.findById(id)).isEmpty();
        assertCompteEnAttente(email, "Paul");
    }

    @Test
    void refusee_ou_deja_actif_ne_cree_rien() {
        for (Statut s : List.of(Statut.REFUSEE, Statut.DEJA_ACTIF)) {
            String email = email();
            maitre.reponse = Optional.of(new ResultatCreation(s, null));

            assertThat(service.creer(email, null, societe, "ROLE_USER")).isEqualTo(s);

            assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
            assertThat(enAttente.findAll()).noneMatch(l -> email.equals(l.getEmail()));
        }
    }

    @Test
    void un_role_administrateur_ou_inconnu_est_refuse_sans_appeler_le_maitre() {
        for (String role : new String[] {"ROLE_ADMIN", "ROLE_SUPER_ADMIN", "ROLE_INEXISTANT", "", null}) {
            String email = email();
            maitre.reponse = Optional.of(new ResultatCreation(Statut.INVITATION_ENVOYEE, rattachementId()));

            assertThatThrownBy(() -> service.creer(email, null, societe, role))
                    .as("role %s", role).isInstanceOf(IllegalArgumentException.class);

            assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        }
        assertThat(maitre.demandes).isEmpty();
    }

    @Test
    void une_adresse_invalide_ou_deja_presente_est_refusee_sans_appeler_le_maitre() {
        maitre.reponse = Optional.of(new ResultatCreation(Statut.INVITATION_ENVOYEE, rattachementId()));
        assertThatThrownBy(() -> service.creer("pas une adresse", null, societe, "ROLE_USER"))
                .isInstanceOf(IllegalArgumentException.class);

        String email = email();
        service.creer(email, null, societe, "ROLE_USER");
        maitre.demandes.clear();
        assertThatThrownBy(() -> service.creer(email.toUpperCase(java.util.Locale.ROOT), null, societe, "ROLE_USER"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(maitre.demandes).isEmpty();
        assertThat(users.findAllByEmailIgnoreCase(email)).hasSize(1);
    }

    @Test
    void le_passage_planifie_ne_laisse_sortir_aucune_exception() {
        CreationCompteDistante enEchec = Mockito.mock(CreationCompteDistante.class);
        Mockito.doThrow(new IllegalStateException("panne")).when(enEchec).rafraichirEnAttente();

        new CreationsComptesEnAttenteScheduler(enEchec).rafraichir();

        Mockito.verify(enEchec).rafraichirEnAttente();
    }

    @Test
    void le_bean_n_existe_que_sur_un_serveur_enrole_non_maitre() {
        ApplicationContextRunner contexte = new ApplicationContextRunner()
                .withBean(CreationComptesMaitre.class, () -> Mockito.mock(CreationComptesMaitre.class))
                .withBean(UserRepository.class, () -> Mockito.mock(UserRepository.class))
                .withBean(AppartenanceRepository.class, () -> Mockito.mock(AppartenanceRepository.class))
                .withBean(RoleRepository.class, () -> Mockito.mock(RoleRepository.class))
                .withBean(TenantRepository.class, () -> Mockito.mock(TenantRepository.class))
                .withBean(CreationCompteEnAttenteRepository.class,
                        () -> Mockito.mock(CreationCompteEnAttenteRepository.class))
                .withBean(PasswordEncoder.class, () -> Mockito.mock(PasswordEncoder.class))
                .withBean(JdbcTemplate.class, () -> Mockito.mock(JdbcTemplate.class))
                .withBean(TransactionOperations.class, () -> TransactionOperations.withoutTransaction())
                .withUserConfiguration(CreationCompteDistante.class, CreationsComptesEnAttenteScheduler.class);
        contexte.run(c -> assertThat(c).doesNotHaveBean(CreationCompteDistante.class));
        contexte.withPropertyValues("app.licence.master-url=http://maitre", "app.role=MASTER")
                .run(c -> assertThat(c).doesNotHaveBean(CreationCompteDistante.class)
                        .doesNotHaveBean(CreationsComptesEnAttenteScheduler.class));
        contexte.withPropertyValues("app.role=PARTNER")
                .run(c -> assertThat(c).doesNotHaveBean(CreationCompteDistante.class));
        contexte.withPropertyValues("app.licence.master-url=http://maitre", "app.role=PARTNER")
                .run(c -> assertThat(c).hasSingleBean(CreationCompteDistante.class)
                        .hasSingleBean(CreationsComptesEnAttenteScheduler.class));
        contexte.withPropertyValues("app.licence.master-url=http://maitre", "app.role=CLIENT")
                .run(c -> assertThat(c).hasSingleBean(CreationCompteDistante.class));
    }

    @Test
    void une_societe_convertie_en_partenaire_ne_recoit_aucune_creation_de_compte() {
        Tenant proprietaire = autreTenant();
        long convertie = societe(proprietaire.getId());
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", convertie);
        // Membre historique, resté dans le tenant du serveur (différent du tenant propriétaire).
        Tenant tenantServeur = TenantsDeTest.premier(tenants);
        User membre = new User();
        membre.setEmail(email());
        membre.setPassword("test");
        membre.setFullName("Membre");
        membre.setActive(true);
        membre.setTenant(tenantServeur);
        membre = users.saveAndFlush(membre);
        jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?)", membre.getId(),
                tenantServeur.getId(), convertie);
        String email = email();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.INVITATION_ENVOYEE, rattachementId()));

        assertThatThrownBy(() -> service.creer(email, "Marie", convertie, "ROLE_USER"))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining(email);

        assertThat(maitre.demandes).isEmpty();
        assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
    }
}
