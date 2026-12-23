package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.commun.ReessaiRetryAfter;
import com.sun.net.httpserver.HttpServer;

/** Lecture du partenaire principal aupres du Maitre : tout echec donne une absence de lecture. */
class LicenceClientPartenairePrincipalTest {

    private HttpServer serveur;
    private volatile int statut = 200;
    private volatile String reponse = "{\"siren\":\"123456789\"}";
    private volatile String cleRecue;
    private volatile String cheminRecu;
    private EtatLicenceLocaleRepository repo;
    private LicenceClient client;

    @BeforeEach
    void demarrer() throws IOException {
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/", ex -> {
            cleRecue = ex.getRequestHeaders().getFirst(LicenceApiKeyAuthFilter.HEADER);
            cheminRecu = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
            byte[] corps = reponse.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            if (statut == 204) {
                ex.sendResponseHeaders(204, -1);
            } else {
                ex.sendResponseHeaders(statut, corps.length);
                ex.getResponseBody().write(corps);
            }
            ex.close();
        });
        serveur.start();
        repo = mock(EtatLicenceLocaleRepository.class);
        EtatLicenceLocale etat = new EtatLicenceLocale();
        etat.setCleApiLicence("cle-de-test");
        when(repo.findAll()).thenReturn(List.of(etat));
        client = new LicenceClient("http://127.0.0.1:" + serveur.getAddress().getPort(), repo, new ObjectMapper(),
                new ReessaiRetryAfter(d -> { }));
    }

    @AfterEach
    void arreter() {
        serveur.stop(0);
    }

    @Test
    void litLeSiren() {
        Optional<LicenceClient.PartenairePrincipalLu> lu = client.lirePartenairePrincipal();

        assertThat(lu).contains(new LicenceClient.PartenairePrincipalLu("123456789", null, null));
        assertThat(cleRecue).isEqualTo("cle-de-test");
        assertThat(cheminRecu).isEqualTo("GET /api/licence/partenaire-principal");
    }

    @Test
    void litNull() {
        reponse = "{\"siren\":null}";

        assertThat(client.lirePartenairePrincipal()).contains(new LicenceClient.PartenairePrincipalLu(null, null, null));
    }

    @Test
    void lecteurParseLesTroisChampsEtRefuseUnTypeInvalide() {
        reponse = "{\"siren\":\"123456789\",\"raisonSociale\":\"Société Exemple\",\"email\":\"contact@exemple.fr\"}";
        assertThat(client.lirePartenairePrincipal())
                .contains(new LicenceClient.PartenairePrincipalLu("123456789", "Société Exemple", "contact@exemple.fr"));

        reponse = "{\"siren\":\"123456789\",\"raisonSociale\":null,\"email\":null}";
        assertThat(client.lirePartenairePrincipal())
                .contains(new LicenceClient.PartenairePrincipalLu("123456789", null, null));

        for (String invalide : List.of(
                "{\"siren\":\"123456789\",\"raisonSociale\":12,\"email\":null}",
                "{\"siren\":\"123456789\",\"raisonSociale\":null,\"email\":true}",
                "{\"siren\":\"123456789\",\"raisonSociale\":[],\"email\":\"a@b.fr\"}",
                "{\"siren\":\"123456789\",\"raisonSociale\":\"X\",\"email\":{}}")) {
            reponse = invalide;
            assertThat(client.lirePartenairePrincipal()).as("contenu %s", invalide).isEmpty();
        }
    }

    @Test
    void statutsEnEchecDonnentVide() {
        for (int s : new int[] {204, 401, 403, 404, 500, 503}) {
            statut = s;
            assertThat(client.lirePartenairePrincipal()).as("statut %s", s).isEmpty();
        }
    }

    @Test
    void contenuInvalideDonneVide() {
        for (String invalide : List.of("pas du json", "", "null", "[]", "{}", "{\"autre\":\"123456789\"}",
                "{\"siren\":123456789}", "{\"siren\":[\"123456789\"]}", "{\"siren\":{}}", "{\"siren\":true}")) {
            reponse = invalide;
            assertThat(client.lirePartenairePrincipal()).as("contenu %s", invalide).isEmpty();
        }
    }

    @Test
    void unMaitreInjoignableDonneVide() {
        serveur.stop(0);

        assertThat(client.lirePartenairePrincipal()).isEmpty();
    }

    @Test
    void sansCleApiAucunAppelEtVide() {
        when(repo.findAll()).thenReturn(List.of());

        assertThat(client.lirePartenairePrincipal()).isEmpty();
        assertThat(cheminRecu).isNull();
    }
}
