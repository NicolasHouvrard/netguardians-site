package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;

import com.logicielpourtous.site.features.commun.ChiffrementSecrets;
import com.logicielpourtous.site.features.licence.ConfigurationLldap.ReglagesModifies;
import com.sun.net.httpserver.HttpServer;

/**
 * De bout en bout (vraie configuration, vraie base) : le mot de passe de l'environnement n'est jamais envoye a une
 * origine differente de celle pour laquelle il a ete fourni. Valeurs factices.
 */
@SpringBootTest
class AnnuaireLldapOrigineTest {

    @Autowired private ReglagesLldapRepository repository;
    @Autowired private ChiffrementSecrets chiffreur;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private org.springframework.transaction.PlatformTransactionManager tm;

    private HttpServer serveur;
    private final List<String> requetes = new CopyOnWriteArrayList<>();

    @BeforeEach
    void init() throws IOException {
        jdbc.update("DELETE FROM public.reglages_lldap");
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/", ex -> {
            requetes.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath());
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        serveur.start();
    }

    @AfterEach
    void nettoyer() {
        serveur.stop(0);
        jdbc.update("DELETE FROM public.reglages_lldap");
    }

    @Test
    void motDePasseDeLEnvironnement_neVaJamaisVersUneAutreOrigine() {
        String adresseServeur = "http://127.0.0.1:" + serveur.getAddress().getPort();
        MockEnvironment env = new MockEnvironment();
        ConfigurationLldap config = new ConfigurationLldap(repository, env, chiffreur);
        // Adresse en base = le serveur factice, avec son propre mot de passe, puis mot de passe efface.
        new TransactionTemplate(tm).executeWithoutResult(
                s -> config.enregistrer(new ReglagesModifies(adresseServeur, "svc", "mdp-base-factice"), "admin"));
        new TransactionTemplate(tm).executeWithoutResult(s -> config.effacerMotDePasse("admin"));
        // L'environnement fournit un mot de passe pour une AUTRE origine.
        env.setProperty(ConfigurationLldap.P_URL, "http://autre-origine.exemple.test:17170");
        env.setProperty(ConfigurationLldap.P_MOT_DE_PASSE, "mdp-env-factice");
        config.invalider();

        AnnuaireLldap annuaire = new AnnuaireLldap(config, new LldapProperties());

        assertThat(annuaire.tester()).isEqualTo(ResultatTest.NON_CONFIGURE);
        assertThat(requetes).isEmpty();
    }
}
