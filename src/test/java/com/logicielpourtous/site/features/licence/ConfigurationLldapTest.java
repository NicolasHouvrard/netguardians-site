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
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
@ExtendWith(OutputCaptureExtension.class)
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
        // Meme origine que l'environnement : effacer l'adresse (retour a l'environnement) reste permis.
        ecrire(new ReglagesModifies("http://env.exemple.test:17170/x", UTILISATEUR, MOT_DE_PASSE), "admin");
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
    void motDePasseIllisible_estTraiteCommeAbsent_journalSansValeur(CapturedOutput sortie) {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        jdbc.update("UPDATE public.reglages_lldap SET service_password = 'texte-altere-illisible' WHERE id = 1");
        config.invalider();
        assertThat(config.effectif()).isEmpty();
        assertThat(sortie.getOut() + sortie.getErr()).contains("illisible").doesNotContain(MOT_DE_PASSE)
                .doesNotContain("texte-altere-illisible");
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
                    .as("refus de %s", u.length() > 40 ? u.substring(0, 40) : u)
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> {
                        assertThat(e.getMessage()).isNotBlank().doesNotContain(u).doesNotContain(MOT_DE_PASSE)
                                .doesNotContain("secret").doesNotContain("exemple.test");
                    });
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public.reglages_lldap", Long.class)).isZero();
    }

    private static String urlDeLongueur(int n) {
        String debut = "http://lldap.exemple.test:17170/";
        return debut + "a".repeat(n - debut.length());
    }

    @Test
    void limitesExactes_300_200_500_ecrites_reellement() {
        ecrire(new ReglagesModifies(urlDeLongueur(300), "u".repeat(200), "m".repeat(500)), "a".repeat(200));
        Effectif e = config.effectif().orElseThrow();
        assertThat(e.url()).hasSize(300);
        assertThat(e.utilisateur()).hasSize(200);
        assertThat(e.motDePasse()).hasSize(500);
    }

    @Test
    void limitesPlusUn_301_201_501_sontRefusees() {
        assertThatThrownBy(() -> ecrire(new ReglagesModifies(urlDeLongueur(301), UTILISATEUR, MOT_DE_PASSE), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ecrire(new ReglagesModifies(URL, "u".repeat(201), MOT_DE_PASSE), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ecrire(new ReglagesModifies(URL, UTILISATEUR, "m".repeat(501)), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public.reglages_lldap", Long.class)).isZero();
    }

    @Test
    void colonnesAuxTypesDeLaMigration() {
        assertThat(longueurColonne("url")).isEqualTo(300);
        assertThat(longueurColonne("service_user")).isEqualTo(200);
        assertThat(longueurColonne("modifie_par")).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT data_type FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'reglages_lldap' AND column_name = 'service_password'",
                String.class)).isEqualTo("text");
    }

    private Integer longueurColonne(String colonne) {
        return jdbc.queryForObject("SELECT character_maximum_length FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'reglages_lldap' AND column_name = ?",
                Integer.class, colonne);
    }

    // --- Mot de passe lie a l'origine de l'adresse ---

    @Test
    void changementDOrigineSansMotDePasse_estRefuse_sansRienEcrire() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        String autre = "http://hote-autre.exemple.test:17170";
        assertThatThrownBy(() -> ecrire(new ReglagesModifies(autre, null, null), "admin"))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("hote-autre").doesNotContain(MOT_DE_PASSE));
        assertThat(config.version()).isEqualTo(1);
        assertThat(config.effectif().orElseThrow().url()).isEqualTo(URL);
        // Schema ou port differents : autre origine aussi.
        assertThatThrownBy(() -> ecrire(new ReglagesModifies("https://lldap.exemple.test:17170", null, null), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ecrire(new ReglagesModifies("http://lldap.exemple.test:17171", null, null), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void changementDOrigineAvecNouveauMotDePasse_estAccepte() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        ecrire(new ReglagesModifies("http://hote-autre.exemple.test:17170", null, "nouveau-mdp-factice"), "admin");
        Effectif e = config.effectif().orElseThrow();
        assertThat(e.url()).isEqualTo("http://hote-autre.exemple.test:17170");
        assertThat(e.motDePasse()).isEqualTo("nouveau-mdp-factice");
    }

    @Test
    void memeOrigineAvecCheminDifferent_estAccepte() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        ecrire(new ReglagesModifies("http://LLDAP.exemple.test:17170/chemin", null, null), "admin");
        assertThat(config.effectif().orElseThrow().motDePasse()).isEqualTo(MOT_DE_PASSE);
    }

    @Test
    void portParDefautCompteCommeLOrigine() {
        ecrire(new ReglagesModifies("http://lldap.exemple.test", UTILISATEUR, MOT_DE_PASSE), "admin");
        ecrire(new ReglagesModifies("http://lldap.exemple.test:80/x", null, null), "admin");
        assertThat(config.version()).isEqualTo(2);
    }

    @Test
    void urlEffacee_retourAEnvironnement_origineIdentique_estPermis() {
        environnement();
        ecrire(new ReglagesModifies("http://env.exemple.test:17170/autre", UTILISATEUR, MOT_DE_PASSE), "admin");
        ecrire(new ReglagesModifies("", null, null), "admin");
        assertThat(config.effectif().orElseThrow().url()).isEqualTo("http://env.exemple.test:17170");
    }

    @Test
    void urlEffacee_sansMotDePasseEnBase_estPermis() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, null), "admin");
        environnement();
        config.invalider();
        ecrire(new ReglagesModifies("", null, null), "admin");
        assertThat(config.effectif().orElseThrow().url()).isEqualTo("http://env.exemple.test:17170");
    }

    @Test
    void urlEffacee_motDePasseEnBase_etOrigineDeLEnvironnementDifferente_estRefusee() {
        environnement();
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        assertThatThrownBy(() -> ecrire(new ReglagesModifies("", null, null), "admin"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Changer l'adresse de l'annuaire demande de saisir de nouveau le mot de passe.");
        assertThat(config.version()).isEqualTo(1);
        assertThat(config.lireReglagesEnBase().url()).isEqualTo(URL);
        // Avec un nouveau mot de passe dans la meme requete : permis.
        ecrire(new ReglagesModifies("", null, "nouveau-mdp-factice"), "admin");
        assertThat(config.effectif().orElseThrow().motDePasse()).isEqualTo("nouveau-mdp-factice");
    }

    @Test
    void motDePasseDeLEnvironnement_nEstJamaisEnvoyeAUneAutreOrigine_aLEcriture() {
        environnement();
        assertThatThrownBy(() -> ecrire(new ReglagesModifies("http://hote-autre.exemple.test:17170", null, null),
                "admin")).isInstanceOf(IllegalArgumentException.class);
        // Meme origine que l'environnement : permis.
        ecrire(new ReglagesModifies("http://env.exemple.test:17170/autre", null, null), "admin");
        assertThat(config.effectif().orElseThrow().motDePasse()).isEqualTo("mdp-env-factice");
    }

    @Test
    void premiereSaisieSansAucunMotDePasse_estPermise() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, null), "admin");
        assertThat(config.lireReglagesEnBase().url()).isEqualTo(URL);
    }

    @Test
    void effectif_urlEnBaseDAutreOrigine_etMotDePasseDeLEnvironnement_estVide() {
        environnement();
        jdbc.update("INSERT INTO public.reglages_lldap (id, url, service_user, version) "
                + "VALUES (1, 'http://hote-autre.exemple.test:17170', 'svc', 1)");
        config.invalider();
        assertThat(config.effectif()).isEmpty();
    }

    @Test
    void effectif_urlEnBaseDeMemeOrigineQueLEnvironnement_gardeLeMotDePasseDeLEnvironnement() {
        environnement();
        jdbc.update("INSERT INTO public.reglages_lldap (id, url, service_user, version) "
                + "VALUES (1, 'http://env.exemple.test:17170/chemin', 'svc', 1)");
        config.invalider();
        assertThat(config.effectif().orElseThrow().motDePasse()).isEqualTo("mdp-env-factice");
    }

    @Test
    void premiereEcriture_creeLaLigneAvantDeLaVerrouiller() {
        ReglagesLldapRepository depot = org.mockito.Mockito.mock(ReglagesLldapRepository.class);
        org.mockito.Mockito.when(depot.verrouiller()).thenReturn(java.util.Optional.of(new ReglagesLldap()));
        ConfigurationLldap c = new ConfigurationLldap(depot, env, chiffreur);
        c.enregistrer(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        org.mockito.InOrder ordre = org.mockito.Mockito.inOrder(depot);
        ordre.verify(depot).creerSiAbsente();
        ordre.verify(depot).verrouiller();
    }

    @Test
    void etatEffectif_adresseDEnvironnementAvecIdentifiants_n_est_jamais_exposee() {
        env.setProperty(ConfigurationLldap.P_URL, "http://utilisateur:secret-url@env.exemple.test:17170");
        env.setProperty(ConfigurationLldap.P_UTILISATEUR, "utilisateur-env");
        env.setProperty(ConfigurationLldap.P_MOT_DE_PASSE, "mdp-env-factice");
        config.invalider();
        ConfigurationLldap.EtatEffectif e = config.etatEffectif();
        assertThat(e.urlDeEnvironnement()).isTrue();
        assertThat(e.url()).isEmpty();
        assertThat(e.toString()).doesNotContain("secret-url");
        env.setProperty(ConfigurationLldap.P_URL, "http://env.exemple.test:17170/p?jeton=abc#f");
        config.invalider();
        assertThat(config.etatEffectif().url()).isEmpty();
        env.setProperty(ConfigurationLldap.P_URL, "http://env.exemple.test:17170");
        config.invalider();
        assertThat(config.etatEffectif().url()).isEqualTo("http://env.exemple.test:17170");
    }

    @Test
    void etatEffectif_motDePasseEnBaseIllisible_estSignale() {
        ecrire(new ReglagesModifies(URL, UTILISATEUR, MOT_DE_PASSE), "admin");
        jdbc.update("UPDATE public.reglages_lldap SET service_password = 'texte-altere-illisible' WHERE id = 1");
        config.invalider();
        ConfigurationLldap.EtatEffectif e = config.etatEffectif();
        assertThat(e.motDePasseIllisible()).isTrue();
        assertThat(e.motDePasseDefini()).isFalse();
        assertThat(e.configure()).isFalse();
    }

    @Test
    void effacerMotDePasse_indiqueSiLEnvironnementReprend() {
        ecrire(new ReglagesModifies("http://env.exemple.test:17170/x", UTILISATEUR, MOT_DE_PASSE), "admin");
        environnement();
        config.invalider();
        boolean reprend = Boolean.TRUE.equals(new TransactionTemplate(tm).execute(s -> config.effacerMotDePasse("admin")));
        assertThat(reprend).isTrue();
        ecrire(new ReglagesModifies("http://autre.exemple.test:17170", UTILISATEUR, "nouveau-mdp-factice"), "admin");
        boolean reprend2 = Boolean.TRUE.equals(new TransactionTemplate(tm).execute(s -> config.effacerMotDePasse("admin")));
        assertThat(reprend2).isFalse();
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
