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

    @BeforeEach
    void demarrer() throws IOException {
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/auth/simple/login", ex -> {
            requetes.add("LOGIN " + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            repondre(ex, 200, "{\"token\":\"jeton-1\",\"refreshToken\":\"r\"}");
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
            repondre(ex, 200, "");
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
        client(2000).envoyerInvitation("j@e.fr");
        assertThat(requetes).contains("RESET GET /auth/reset/step1/jean");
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

    @Test
    void les_identifiants_de_service_ne_sont_jamais_journalises() {
        Logger racine = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        racine.addAppender(appender);
        try {
            reponseGraphql = "pas du json";
            try { client(2000).chercher("a@b.fr"); } catch (AnnuaireIndisponibleException ignore) { }
            LldapProperties p = new LldapProperties();
            p.setServicePassword(MDP);
            List<String> sorties = new ArrayList<>();
            appender.list.forEach(e -> sorties.add(e.getFormattedMessage()));
            sorties.add(p.toString());
            assertThat(String.join("\n", sorties)).doesNotContain(MDP);
        } finally {
            racine.detachAppender(appender);
        }
    }
}
