package com.logicielpourtous.site.features.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.ComptesIdentites;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/** Compte local du Maitre assure pour une identite : sans droit, connexion unique seulement. Transaction annulee. */
@SpringBootTest
@Transactional
class ComptesIdentitesImplTest {

    @Autowired private ComptesIdentites comptesIdentites;
    @Autowired private UserRepository users;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TenantRepository tenantRepository;

    /** Le code teste rattache les comptes qu'il cree au tenant du serveur : il en faut un, meme sur une base vide. */
    @BeforeEach
    void tenantDuServeur() {
        TenantsDeTest.premier(tenantRepository);
    }

    private static String email() {
        return "identite-" + UUID.randomUUID() + "@exemple.org";
    }

    @Test
    void cree_un_compte_actif_sans_role_ouvert_seulement_par_la_connexion_unique() {
        String email = email();

        comptesIdentites.assurerCompteLocal("  " + email.toUpperCase(java.util.Locale.ROOT) + " ", "  Marie Curie ");

        User u = users.findAllByEmailIgnoreCase(email).get(0);
        assertThat(u.getEmail()).isEqualTo(email);
        assertThat(u.getFullName()).isEqualTo("Marie Curie");
        assertThat(u.isActive()).isTrue();
        assertThat(u.isSsoSeulement()).isTrue();
        assertThat(u.getEmailVerifiedAt()).isNotNull();
        assertThat(u.isMustChangePassword()).isFalse();
        assertThat(u.getRoles()).isEmpty();
        assertThat(u.getTenant()).isNotNull();
        assertThat(appartenances.findByUserIdOrderById(u.getId())).isEmpty();
        // Aucun mot de passe utilisable : ni vide, ni l'adresse, ni le nom.
        assertThat(u.getPassword()).isNotBlank();
        assertThat(passwordEncoder.matches("", u.getPassword())).isFalse();
        assertThat(passwordEncoder.matches(email, u.getPassword())).isFalse();
    }

    @Test
    void le_bean_n_existe_que_sur_le_maitre() {
        ApplicationContextRunner contexte = new ApplicationContextRunner()
                .withBean(UserRepository.class, () -> Mockito.mock(UserRepository.class))
                .withBean(TenantRepository.class, () -> Mockito.mock(TenantRepository.class))
                .withBean(PasswordEncoder.class, () -> Mockito.mock(PasswordEncoder.class))
                .withUserConfiguration(ComptesIdentitesImpl.class);
        contexte.run(c -> assertThat(c).hasSingleBean(ComptesIdentites.class));
        contexte.withPropertyValues("app.role=MASTER").run(c -> assertThat(c).hasSingleBean(ComptesIdentites.class));
        contexte.withPropertyValues("app.role=PARTNER").run(c -> assertThat(c).doesNotHaveBean(ComptesIdentites.class));
        contexte.withPropertyValues("app.role=CLIENT").run(c -> assertThat(c).doesNotHaveBean(ComptesIdentites.class));
    }

    @Test
    void une_adresse_invalide_est_refusee() {
        assertThatThrownBy(() -> comptesIdentites.assurerCompteLocal("pas une adresse", "X"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sans_nom_le_nom_affiche_est_l_adresse() {
        String email = email();

        comptesIdentites.assurerCompteLocal(email, "   ");

        assertThat(users.findAllByEmailIgnoreCase(email).get(0).getFullName()).isEqualTo(email);
    }

    @Test
    void un_compte_existant_n_est_jamais_modifie_ni_double() {
        String email = email();
        comptesIdentites.assurerCompteLocal(email, "Premier");
        User avant = users.findAllByEmailIgnoreCase(email).get(0);
        String empreinte = avant.getPassword();

        comptesIdentites.assurerCompteLocal(email.toUpperCase(java.util.Locale.ROOT), "Second");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email) = ?", Long.class, email))
                .isEqualTo(1L);
        User apres = users.findAllByEmailIgnoreCase(email).get(0);
        assertThat(apres.getFullName()).isEqualTo("Premier");
        assertThat(apres.getPassword()).isEqualTo(empreinte);
    }
}
