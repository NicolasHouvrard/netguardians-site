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
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.RoleRepository;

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

    private MaitreFactice maitre;
    private CreationCompteDistante service;

    /** Maitre simule : reponse de creation et etats des rattachements choisis par le test. */
    static final class MaitreFactice implements CreationComptesMaitre {
        Optional<ResultatCreation> reponse = Optional.empty();
        final Map<Long, EtatRattachement> etats = new HashMap<>();
        final List<DemandeCreation> demandes = new ArrayList<>();
        final List<Long> lectures = new ArrayList<>();

        @Override
        public Optional<ResultatCreation> demanderCreationCompte(DemandeCreation demande) {
            demandes.add(demande);
            return reponse;
        }

        @Override
        public EtatRattachement statutCreation(Long rattachementId) {
            lectures.add(rattachementId);
            return etats.getOrDefault(rattachementId, EtatRattachement.INDISPONIBLE);
        }
    }

    @BeforeEach
    void preparer() {
        maitre = new MaitreFactice();
        service = new CreationCompteDistante(maitre, users, appartenances, roles, tenants, enAttente, passwordEncoder,
                jdbc, transactions);
    }

    private static String email() {
        return "distant-" + UUID.randomUUID() + "@exemple.org";
    }

    private static long rattachementId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    }

    private void assertCompteEnAttente(String email, String nom) {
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
        assertThat(liste.get(0).getRoles()).extracting(r -> r.getName()).containsExactly("ROLE_USER");
    }

    @Test
    void maitre_injoignable_ne_cree_aucun_compte_local() {
        String email = email();
        maitre.reponse = Optional.empty();

        assertThatThrownBy(() -> service.creer(email, "Marie", 7L, "ROLE_USER"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(email);

        assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        assertThat(enAttente.findAll()).noneMatch(l -> email.equals(l.getEmail()));
    }

    @Test
    void invitation_envoyee_cree_un_compte_local_inactif_en_attente() {
        String email = email();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.INVITATION_ENVOYEE, rattachementId()));

        Statut statut = service.creer("  " + email.toUpperCase(java.util.Locale.ROOT) + " ", " Marie Curie ", 7L,
                "ROLE_USER");

        assertThat(statut).isEqualTo(Statut.INVITATION_ENVOYEE);
        assertThat(maitre.demandes).containsExactly(new DemandeCreation(email, "Marie Curie", 7L, "ROLE_USER"));
        assertCompteEnAttente(email, "Marie Curie");
        assertThat(enAttente.findAll()).noneMatch(l -> email.equals(l.getEmail()));
    }

    @Test
    void acceptation_demandee_ne_cree_rien_puis_cree_apres_acceptation() {
        String email = email();
        long id = rattachementId();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, id));

        assertThat(service.creer(email, "Pierre", 7L, "ROLE_USER")).isEqualTo(Statut.ACCEPTATION_DEMANDEE);

        assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        CreationCompteEnAttente ligne = enAttente.findById(id).orElseThrow();
        assertThat(ligne.getEmail()).isEqualTo(email);
        assertThat(ligne.getNom()).isEqualTo("Pierre");
        assertThat(ligne.getSocieteId()).isEqualTo(7L);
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
    void refusee_expiree_ou_inconnue_supprime_la_ligne_sans_creer_de_compte() {
        Map<Long, String> lignes = new HashMap<>();
        for (EtatRattachement etat : List.of(EtatRattachement.REFUSE, EtatRattachement.EXPIRE, EtatRattachement.INCONNU)) {
            String email = email();
            long id = rattachementId();
            maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, id));
            service.creer(email, null, 7L, "ROLE_USER");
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
            service.creer(email, null, 7L, "ROLE_USER");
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
        jdbc.update("INSERT INTO creation_compte_en_attente (rattachement_id, email, nom, societe_id, role) "
                + "VALUES (?, ?, null, 7, 'ROLE_INEXISTANT')", cassee, email());
        maitre.etats.put(cassee, EtatRattachement.EN_ATTENTE_ACTIVATION);
        String email = email();
        long id = rattachementId();
        maitre.reponse = Optional.of(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, id));
        service.creer(email, "Paul", 7L, "ROLE_USER");
        maitre.etats.put(id, EtatRattachement.EN_ATTENTE_ACTIVATION);

        service.rafraichirEnAttente();

        assertThat(enAttente.findById(cassee)).isPresent();
        assertThat(enAttente.findById(id)).isEmpty();
        assertCompteEnAttente(email, "Paul");
    }

    @Test
    void refusee_ou_deja_actif_ne_cree_rien() {
        for (Statut s : List.of(Statut.REFUSEE, Statut.DEJA_ACTIF)) {
            String email = email();
            maitre.reponse = Optional.of(new ResultatCreation(s, null));

            assertThat(service.creer(email, null, 7L, "ROLE_USER")).isEqualTo(s);

            assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
            assertThat(enAttente.findAll()).noneMatch(l -> email.equals(l.getEmail()));
        }
    }

    @Test
    void un_role_administrateur_ou_inconnu_est_refuse_sans_appeler_le_maitre() {
        for (String role : new String[] {"ROLE_ADMIN", "ROLE_SUPER_ADMIN", "ROLE_INEXISTANT", "", null}) {
            String email = email();
            maitre.reponse = Optional.of(new ResultatCreation(Statut.INVITATION_ENVOYEE, rattachementId()));

            assertThatThrownBy(() -> service.creer(email, null, 7L, role))
                    .as("role %s", role).isInstanceOf(IllegalArgumentException.class);

            assertThat(users.findAllByEmailIgnoreCase(email)).isEmpty();
        }
        assertThat(maitre.demandes).isEmpty();
    }

    @Test
    void une_adresse_invalide_ou_deja_presente_est_refusee_sans_appeler_le_maitre() {
        maitre.reponse = Optional.of(new ResultatCreation(Statut.INVITATION_ENVOYEE, rattachementId()));
        assertThatThrownBy(() -> service.creer("pas une adresse", null, 7L, "ROLE_USER"))
                .isInstanceOf(IllegalArgumentException.class);

        String email = email();
        service.creer(email, null, 7L, "ROLE_USER");
        maitre.demandes.clear();
        assertThatThrownBy(() -> service.creer(email.toUpperCase(java.util.Locale.ROOT), null, 7L, "ROLE_USER"))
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
}
