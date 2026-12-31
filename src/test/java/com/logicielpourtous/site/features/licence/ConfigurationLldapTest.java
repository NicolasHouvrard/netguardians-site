package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;

import com.logicielpourtous.site.features.commun.ChiffrementSecrets;
import com.logicielpourtous.site.features.licence.ConfigurationLldap.Effectif;
import com.logicielpourtous.site.features.licence.ConfigurationLldap.ReglagesModifies;

/**
 * Reglages lldap en base : priorite sur l'environnement, chiffrement, version, validation, absence de fuite.
 * Valeurs factices. Les instances sont construites a la main (environnement simule) sur la vraie base ; la ligne
 * unique est videe avant et apres chaque test.
 */
@SpringBootTest
class ConfigurationLldapTest {

    private static final String URL = "http://lldap.exemple.test:17170";
    private static final String UTILISATEUR = "service-factice";
    private static final String MOT_DE_PASSE = "mdp-factice-0123456789";

    @Autowired private ReglagesLldapRepository repository;
    @Autowired private ChiffrementSecrets chiffreur;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private org.springframework.transaction.PlatformTransactionManager tm;

    private MockEnvironment env;
    private ConfigurationLldap config;

    @BeforeEach
    void init() {
        jdbc.update("DELETE FROM public.reglages_lldap");
        env = new MockEnvironment();
        config = new ConfigurationLldap(repository, env, chiffreur);
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("DELETE FROM public.reglages_lldap");
    }

    private void ecrire(ReglagesModifies m, String auteur) {
        new TransactionTemplate(tm).executeWithoutResult(s -> config.enregistrer(m, auteur));
    }

    private void environnement() {
        env.setProperty(ConfigurationLldap.P_URL, "http://env.exemple.test:17170");
        env.setProperty(ConfigurationLldap.P_UTILISATEUR, "utilisateur-env");
        env.setProperty(ConfigurationLldap.P_MOT_DE_PASSE, "mdp-env-factice");
    }

    @Test
    void baseVide_retombeSurLEnvironnement() {
        assertThat(config.effectif()).isEmpty();
        environnement();
        config.invalider();
        Effectif e = config.effectif().orElseThrow();
        assertThat(e.url()).isEqualTo("http://env.exemple.test:17170");
        assertThat(e.utilisateur()).isEqualTo("utilisateur-env");
        assertThat(e.motDePasse()).isEqualTo("mdp-env-factice");
    }

    @Test
    void laBasePrimeSurLEnvironnement() {
        environnement();
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        Effectif e = config.effectif().orElseThrow();
        assertThat(e.url()).isEqualTo(URL);
        assertThat(e.utilisateur()).isEqualTo(UTILISATEUR);
        assertThat(e.motDePasse()).isEqualTo(MOT_DE_PASSE);
    }

    @Test
    void champVideEnBase_retombeSurLEnvironnement() {
        environnement();
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        ecrire(new ReglagesModifies("", null, null), "admin");
        Effectif e = config.effectif().orElseThrow();
        assertThat(e.url()).isEqualTo("http://env.exemple.test:17170");
        assertThat(e.utilisateur()).isEqualTo(UTILISATEUR);
        assertThat(config.lireReglagesEnBase().url()).isEmpty();
    }

    @Test
    void absentSiUnChampManque() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, null), "admin");
        assertThat(config.effectif()).isEmpty();
    }

    @Test
    void motDePasseChiffreEnBase() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        String brut = jdbc.queryForObject("SELECT service_password FROM public.reglages_lldap WHERE id = 1",
                String.class);
        assertThat(brut).isNotBlank().doesNotContain(MOT_DE_PASSE);
        assertThat(config.effectif().orElseThrow().motDePasse()).isEqualTo(MOT_DE_PASSE);
        assertThat(config.lireReglagesEnBase().motDePasseDefini()).isTrue();
    }

    @Test
    void motDePasseVideOuNull_estInchange_etEffacerLEfface() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        ecrire(new ReglagesModifies(null, null, ""), "admin");
        assertThat(config.effectif().orElseThrow().motDePasse()).isEqualTo(MOT_DE_PASSE);
        new TransactionTemplate(tm).executeWithoutResult(s -> config.effacerMotDePasse("admin"));
        assertThat(config.effectif()).isEmpty();
        assertThat(config.lireReglagesEnBase().motDePasseDefini()).isFalse();
    }

    @Test
    void motDePasseIllisible_estTraiteCommeAbsent() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        jdbc.update("UPDATE public.reglages_lldap SET service_password = 'texte-altere-illisible' WHERE id = 1");
        config.invalider();
        assertThat(config.effectif()).isEmpty();
    }

    @Test
    void motDePasseIllisible_retombePasSurLEnvironnement() {
        environnement();
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        jdbc.update("UPDATE public.reglages_lldap SET service_password = 'texte-altere-illisible' WHERE id = 1");
        config.invalider();
        assertThat(config.effectif()).isEmpty();
    }

    @Test
    void versionCroitAChaqueEcriture() {
        assertThat(config.version()).isZero();
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        assertThat(config.version()).isEqualTo(1);
        ecrire(new ReglagesModifies(URL, "autre", null), "admin");
        assertThat(config.version()).isEqualTo(2);
        new TransactionTemplate(tm).executeWithoutResult(s -> config.effacerMotDePasse("admin"));
        assertThat(config.version()).isEqualTo(3);
    }

    @Test
    void deuxEcrituresSimultanees_versionStrictementCroissante() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch depart = new CountDownLatch(1);
            List<Future<?>> taches = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                final int n = i;
                taches.add(pool.submit(() -> {
                    depart.await();
                    ecrire(new ReglagesModifies(URL, "utilisateur-" + n, MOT_DE_PASSE), "admin-" + n);
                    return null;
                }));
            }
            depart.countDown();
            for (Future<?> f : taches) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        Long v = jdbc.queryForObject("SELECT version FROM public.reglages_lldap WHERE id = 1", Long.class);
        assertThat(v).isEqualTo(2L);
        assertThat(config.version()).isEqualTo(2L);
    }

    @Test
    void urlInvalides_sontRefuseesSansLaValeur() {
        List<String> invalides = List.of("pas-une-url", "ftp://lldap.exemple.test", "http://", "/chemin/relatif",
                "http://identifiant:secret@lldap.exemple.test", "http://lldap.exemple.test/#fragment",
                "http://lldap.exemple.test/?a=b", "http://lldap.exemple.test/" + "x".repeat(300));
        for (String u : invalides) {
            assertThatThrownBy(() -> ecrire(new ReglagesModifies(u, UTILISATEUR, MOT_DE_PASSE), "admin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> {
                        assertThat(e.getMessage()).doesNotContain("secret").doesNotContain("fragment-")
                                .doesNotContain("pas-une-url").doesNotContain("identifiant:");
                    });
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public.reglages_lldap", Long.class)).isZero();
    }

    @Test
    void identifiantEtMotDePasseTropLongs_sontRefuses() {
        assertThatThrownBy(() -> ecrire(new ReglagesModifies(URL, "u".repeat(201), null), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ecrire(new ReglagesModifies(URL, UTILISATEUR, "m".repeat(501)), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        // Limite exacte de l'identifiant acceptee (le mot de passe de 500 caracteres n'est pas ecrit ici : la base
        // d'essai locale peut avoir ete creee par Hibernate en varchar(255), voir rapport).
        ecrire(new ReglagesModifies(URL, "u".repeat(200), "m".repeat(50)), "admin");
    }

    @Test
    void toStringsNeFuitentPas() {
        String urlSaisie = "http://identifiant:mdp-tres-secret@hote-saisi.exemple.test";
        ReglagesModifies m = new ReglagesModifies(urlSaisie, UTILISATEUR, MOT_DE_PASSE);
        assertThat(m.toString()).doesNotContain(MOT_DE_PASSE).doesNotContain("hote-saisi");
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        Effectif e = config.effectif().orElseThrow();
        assertThat(e.toString()).doesNotContain(MOT_DE_PASSE).doesNotContain("lldap.exemple.test");
        assertThat(config.toString()).doesNotContain(MOT_DE_PASSE);
        assertThatThrownBy(() -> ecrire(m, "admin")).isInstanceOf(IllegalArgumentException.class)
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(MOT_DE_PASSE)
                        .doesNotContain("mdp-tres-secret").doesNotContain("hote-saisi"));
        assertThatThrownBy(() -> ecrire(new ReglagesModifies(URL, "u".repeat(201), MOT_DE_PASSE), "admin"))
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(MOT_DE_PASSE).doesNotContain(URL));
    }
}
