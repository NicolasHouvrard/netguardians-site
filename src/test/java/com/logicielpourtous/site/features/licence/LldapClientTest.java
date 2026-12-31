package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.logicielpourtous.site.features.commun.AnnuaireIndisponibleException;
import com.sun.net.httpserver.HttpServer;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

class LldapClientTest {

    private static final String MDP = "secret-de-service-xyz";

    private HttpServer serveur;
    private final List<String> requetes = new CopyOnWriteArrayList<>();
    private volatile String reponseGraphql = "{\"data\":{\"users\":[]}}";
    private volatile int delaiMs = 0;
    private volatile int codeLogin = 200;
    private volatile String corpsLogin = "{\"token\":\"jeton-1\",\"refreshToken\":\"r\"}";

    @BeforeEach
    void demarrer() throws IOException {
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/auth/simple/login", ex -> {
            requetes.add("LOGIN " + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            repondre(ex, codeLogin, corpsLogin);
        });
        serveur.createContext("/api/graphql", ex -> {
            requetes.add("GQL " + ex.getRequestHeaders().getFirst("Authorization") + " "
                    + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (delaiMs > 0) {
                try { Thread.sleep(delaiMs); } catch (InterruptedException ignore) { }
            }
            repondre(ex, 200, reponseGraphql);
        });
        serveur.createContext("/auth/reset/step1/", ex -> {
            requetes.add("RESET " + ex.getRequestMethod() + " " + ex.getRequestURI().getPath());
            // Comme lldap : la route n'existe qu'en POST.
            repondre(ex, "POST".equals(ex.getRequestMethod()) ? 200 : 405, "");
        });
        serveur.start();
    }

    @AfterEach
    void arreter() {
        serveur.stop(0);
    }

    private static void repondre(com.sun.net.httpserver.HttpExchange ex, int code, String corps) throws IOException {
        byte[] b = corps.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);
        if (b.length > 0) {
            ex.getResponseBody().write(b);
        }
        ex.close();
    }

    private LldapClient client(int delaiLectureMs) {
        LldapProperties p = new LldapProperties();
        p.setUrl("http://127.0.0.1:" + serveur.getAddress().getPort());
        p.setServiceUser("svc");
        p.setServicePassword(MDP);
        p.setDelaiLectureMs(delaiLectureMs);
        return new LldapClient(p);
    }

    @Test
    void chercher_trouve_sans_tenir_compte_de_la_casse() throws Exception {
        reponseGraphql = "{\"data\":{\"users\":[{\"id\":\"jean\",\"email\":\"Jean@Exemple.fr\"}]}}";
        var r = client(2000).chercher("  JEAN@exemple.FR ");
        assertThat(r).isPresent();
        assertThat(r.get().uid()).isEqualTo("jean");
        assertThat(r.get().actif()).isTrue();
        assertThat(requetes.get(1)).contains("Bearer jeton-1").contains("jean@exemple.fr");
    }

    @Test
    void chercher_lit_la_date_de_creation() throws Exception {
        reponseGraphql = "{\"data\":{\"users\":[{\"id\":\"jean\",\"email\":\"j@e.fr\","
                + "\"creationDate\":\"2026-12-01T10:00:00.123456+00:00\"}]}}";
        var r = client(2000).chercher("j@e.fr");
        assertThat(r.get().creeeA()).isEqualTo(java.time.Instant.parse("2026-12-01T10:00:00.123456Z"));
        assertThat(requetes.get(1)).contains("creationDate");
        // Date absente ou illisible : inconnue (jamais une preuve de creation).
        reponseGraphql = "{\"data\":{\"users\":[{\"id\":\"jean\",\"email\":\"j@e.fr\",\"creationDate\":\"hier\"}]}}";
        assertThat(client(2000).chercher("j@e.fr").get().creeeA()).isNull();
    }

    @Test
    void creer_un_utilisateur_deja_present_leve_IdentiteDejaDansAnnuaireException() {
        reponseGraphql = "{\"errors\":[{\"message\":\"Database error: UNIQUE constraint failed: users.user_id\"}],"
                + "\"data\":null}";
        assertThatThrownBy(() -> client(2000).creer("a@b.fr", "A"))
                .isInstanceOf(com.logicielpourtous.site.features.commun.IdentiteDejaDansAnnuaireException.class);
        reponseGraphql = "{\"errors\":[{\"message\":\"duplicate key value violates unique constraint\"}],\"data\":null}";
        assertThatThrownBy(() -> client(2000).creer("a@b.fr", "A"))
                .isInstanceOf(com.logicielpourtous.site.features.commun.IdentiteDejaDansAnnuaireException.class);
        reponseGraphql = "{\"errors\":[{\"message\":\"autre erreur\"}],\"data\":null}";
        assertThatThrownBy(() -> client(2000).creer("a@b.fr", "A")).isInstanceOf(AnnuaireIndisponibleException.class);
    }

    @Test
    void chercher_renvoie_vide_si_inconnu() throws Exception {
        assertThat(client(2000).chercher("x@y.fr")).isEmpty();
    }

    @Test
    void creer_envoie_une_mutation_createUser_sans_mot_de_passe() throws Exception {
        reponseGraphql = "{\"data\":{\"createUser\":{\"id\":\"a@b.fr\",\"email\":\"a@b.fr\"}}}";
        var r = client(2000).creer("A@B.fr", "Alice");
        assertThat(r.uid()).isEqualTo("a@b.fr");
        String gql = requetes.get(1);
        assertThat(gql).contains("createUser").contains("Alice");
        assertThat(gql.toLowerCase()).doesNotContain("password").doesNotContain("motdepasse");
    }

    @Test
    void envoyer_invitation_declenche_la_reinitialisation_par_e_mail() throws Exception {
        reponseGraphql = "{\"data\":{\"users\":[{\"id\":\"jean\",\"email\":\"j@e.fr\"}]}}";
        assertThat(client(2000).envoyerInvitation("j@e.fr")).isTrue();
        assertThat(requetes).contains("RESET POST /auth/reset/step1/jean");
    }

    @Test
    void un_corps_invalide_ou_un_delai_depasse_leve_AnnuaireIndisponibleException() {
        reponseGraphql = "pas du json";
        assertThatThrownBy(() -> client(2000).chercher("a@b.fr")).isInstanceOf(AnnuaireIndisponibleException.class);
        reponseGraphql = "{\"errors\":[{\"message\":\"non\"}],\"data\":null}";
        assertThatThrownBy(() -> client(2000).chercher("a@b.fr")).isInstanceOf(AnnuaireIndisponibleException.class);
        reponseGraphql = "{\"data\":{\"users\":[]}}";
        delaiMs = 1500;
        assertThatThrownBy(() -> client(300).chercher("a@b.fr")).isInstanceOf(AnnuaireIndisponibleException.class);
    }

    private LldapClient clientSur(String url) {
        LldapProperties p = new LldapProperties();
        p.setUrl(url);
        p.setServiceUser("svc");
        p.setServicePassword(MDP);
        return new LldapClient(p);
    }

    @Test
    void une_url_mal_formee_ou_au_schema_non_supporte_echoue_au_demarrage_sans_secret() {
        for (String url : new String[] { "pas une url", "ftp://h:21", "file:///etc/x", "http://", "/relatif", "" }) {
            assertThatThrownBy(() -> clientSur(url)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("app.lldap.url : ").hasMessageContaining("L'adresse de l'annuaire")
                    .hasMessageNotContaining(MDP);
        }
    }

    @Test
    void le_constructeur_direct_garde_un_message_neutre_sans_nom_de_propriete() {
        for (String url : new String[] { "pas une url", "ftp://h:21", "http://", "" }) {
            assertThatThrownBy(() -> new LldapClient(url, "svc", MDP, 1000, 1000))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("L'adresse de l'annuaire").hasMessageNotContaining("app.lldap")
                    .hasMessageNotContaining(MDP);
        }
    }

    @Test
    void un_jeton_aux_caracteres_illegaux_leve_AnnuaireIndisponibleException() {
        serveur.removeContext("/auth/simple/login");
        serveur.createContext("/auth/simple/login", ex -> repondre(ex, 200, "{\"token\":\"a\\nb\"}"));
        assertThatThrownBy(() -> client(2000).chercher("a@b.fr")).isInstanceOf(AnnuaireIndisponibleException.class);
    }

    @Test
    void connexion_impossible_ou_login_refuse_leve_AnnuaireIndisponibleException() {
        LldapClient horsService = clientSur("http://127.0.0.1:1");
        assertThatThrownBy(() -> horsService.chercher("a@b.fr")).isInstanceOf(AnnuaireIndisponibleException.class);
        serveur.removeContext("/auth/simple/login");
        serveur.createContext("/auth/simple/login", ex -> repondre(ex, 401, "{\"error\":\"" + MDP + "\"}"));
        assertThatThrownBy(() -> client(2000).chercher("a@b.fr")).isInstanceOf(AnnuaireIndisponibleException.class)
                .hasMessageNotContaining(MDP);
    }

    @Test
    void creer_transmet_id_et_email_en_variables() throws Exception {
        reponseGraphql = "{\"data\":{\"createUser\":{\"id\":\"a@b.fr\",\"email\":\"a@b.fr\"}}}";
        client(2000).creer("A@B.fr", "Alice");
        assertThat(requetes.get(1)).contains("\"id\":\"a@b.fr\"").contains("\"email\":\"a@b.fr\"");
    }

    @Test
    void envoyer_invitation_pour_une_identite_inconnue_renvoie_false_sans_appel_de_reinitialisation() throws Exception {
        assertThat(client(2000).envoyerInvitation("inconnu@x.fr")).isFalse();
        assertThat(requetes).noneMatch(r -> r.startsWith("RESET"));
    }

    @Test
    void la_cause_n_embarque_pas_le_corps_de_la_reponse() {
        reponseGraphql = "{\"data\": SECRET-CORPS-jean@exemple.fr";
        assertThatThrownBy(() -> client(2000).chercher("a@b.fr")).isInstanceOf(AnnuaireIndisponibleException.class)
                .satisfies(e -> assertThat(chaine(e)).doesNotContain("SECRET-CORPS").doesNotContain("jean@exemple.fr"));
    }

    private static String chaine(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            sb.append(c.getMessage()).append(' ');
        }
        return sb.toString();
    }

    @Test
    void les_identifiants_de_service_ne_sont_jamais_journalises() {
        Logger racine = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        racine.addAppender(appender);
        StringBuilder sortie = new StringBuilder();
        try {
            reponseGraphql = "pas du json";
            try { client(2000).chercher("a@b.fr"); } catch (AnnuaireIndisponibleException e) { sortie.append(chaine(e)); }
            serveur.removeContext("/auth/simple/login");
            serveur.createContext("/auth/simple/login", ex -> repondre(ex, 401, "{\"token\":\"jeton-1\"}"));
            try { client(2000).chercher("a@b.fr"); } catch (AnnuaireIndisponibleException e) { sortie.append(chaine(e)); }
            try { clientSur("http://127.0.0.1:1").creer("a@b.fr", "A"); } catch (AnnuaireIndisponibleException e) { sortie.append(chaine(e)); }
            appender.list.forEach(e -> {
                sortie.append(e.getFormattedMessage()).append(' ');
                if (e.getThrowableProxy() != null) {
                    sortie.append(e.getThrowableProxy().getMessage()).append(' ');
                }
            });
            sortie.append(new LldapProperties().toString());
            assertThat(sortie.toString()).doesNotContain(MDP).doesNotContain("jeton-1");
        } finally {
            racine.detachAppender(appender);
        }
    }

    @Test
    void tester_jetonObtenu_estOk_sansAucuneRequeteGraphql() {
        assertThat(client(2000).tester()).isEqualTo(ResultatTest.OK);
        assertThat(requetes).hasSize(1);
        assertThat(requetes.get(0)).startsWith("LOGIN");
    }

    @Test
    void tester_refusDAuthentification_estIdentifiantsRefuses() {
        codeLogin = 401;
        corpsLogin = "{\"error\":\"" + MDP + "\"}";
        assertThat(client(2000).tester()).isEqualTo(ResultatTest.IDENTIFIANTS_REFUSES);
        codeLogin = 400;
        assertThat(client(2000).tester()).isEqualTo(ResultatTest.IDENTIFIANTS_REFUSES);
    }

    @Test
    void tester_panneOuReponseInattendue_estInjoignable() {
        assertThat(clientSur("http://127.0.0.1:1").tester()).isEqualTo(ResultatTest.INJOIGNABLE);
        codeLogin = 500;
        assertThat(client(2000).tester()).isEqualTo(ResultatTest.INJOIGNABLE);
        codeLogin = 200;
        corpsLogin = "{\"refreshToken\":\"r\"}";
        assertThat(client(2000).tester()).isEqualTo(ResultatTest.INJOIGNABLE);
        corpsLogin = "pas du json";
        assertThat(client(2000).tester()).isEqualTo(ResultatTest.INJOIGNABLE);
    }

    @Test
    void tester_delaiDepasse_estInjoignable() {
        serveur.removeContext("/auth/simple/login");
        serveur.createContext("/auth/simple/login", ex -> {
            try { Thread.sleep(1500); } catch (InterruptedException ignore) { }
            repondre(ex, 200, corpsLogin);
        });
        assertThat(client(200).tester()).isEqualTo(ResultatTest.INJOIGNABLE);
    }

    @Test
    void tester_neJournaliseRienEtNExposeAucuneValeur() {
        Logger logger = (Logger) LoggerFactory.getLogger(LldapClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            codeLogin = 401;
            corpsLogin = "{\"error\":\"" + MDP + "\"}";
            LldapClient c = client(2000);
            for (ResultatTest r : ResultatTest.values()) {
                assertThat(r.toString()).doesNotContain(MDP);
            }
            assertThat(c.tester()).isEqualTo(ResultatTest.IDENTIFIANTS_REFUSES);
            assertThat(clientSur("http://127.0.0.1:1").tester()).isEqualTo(ResultatTest.INJOIGNABLE);
            assertThat(appender.list).allSatisfy(ev -> assertThat(ev.getFormattedMessage()).doesNotContain(MDP));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void une_redirection_307_n_est_jamais_suivie_et_le_second_serveur_ne_recoit_rien() throws Exception {
        List<String> recues = new CopyOnWriteArrayList<>();
        HttpServer autre = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        autre.createContext("/", ex -> {
            recues.add(ex.getRequestMethod() + " " + ex.getRequestURI() + " "
                    + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            repondre(ex, 200, "{\"token\":\"jeton-2\"}");
        });
        autre.start();
        try {
            serveur.removeContext("/auth/simple/login");
            serveur.createContext("/auth/simple/login", ex -> {
                requetes.add("LOGIN-REDIRIGE");
                ex.getRequestBody().readAllBytes();
                ex.getResponseHeaders().add("Location",
                        "http://127.0.0.1:" + autre.getAddress().getPort() + "/auth/simple/login");
                ex.sendResponseHeaders(307, -1);
                ex.close();
            });
            assertThat(client(2000).tester()).isEqualTo(ResultatTest.INJOIGNABLE);
            assertThatThrownBy(() -> client(2000).chercher("a@example.test"))
                    .isInstanceOf(AnnuaireIndisponibleException.class);
            assertThat(recues).isEmpty();
        } finally {
            autre.stop(0);
        }
    }
}
