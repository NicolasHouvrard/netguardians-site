package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.commun.ReessaiRetryAfter;
import com.sun.net.httpserver.HttpServer;

/** Envoi d'une demande de nouveau serveur au Maitre : la cle part en en-tete, jamais dans le corps. */
class LicenceClientDemandeServeurTest {

    private HttpServer serveur;
    private volatile int statut = 200;
    private volatile String cleRecue;
    private volatile String cheminRecu;
    private volatile String corpsRecu;
    private LicenceClient client;

    @BeforeEach
    void demarrer() throws IOException {
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/", ex -> {
            cleRecue = ex.getRequestHeaders().getFirst(LicenceApiKeyAuthFilter.HEADER);
            cheminRecu = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
            corpsRecu = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] corps = "{\"statut\":\"RECUE\"}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(statut, corps.length);
            ex.getResponseBody().write(corps);
            ex.close();
        });
        serveur.start();
        EtatLicenceLocaleRepository repo = mock(EtatLicenceLocaleRepository.class);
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
    void envoieLesQuatreChampsAvecLaCleEnEnTete() throws Exception {
        var resultat = client.envoyerDemandeServeur("732829320", "Acme", "a@exemple.test", "un serveur");

        assertThat(resultat).isEqualTo(LicenceClient.ResultatDemandeServeur.ENVOYEE);
        assertThat(cheminRecu).isEqualTo("POST /api/licence/demandes-serveur");
        assertThat(cleRecue).isEqualTo("cle-de-test");
        JsonNode corps = new ObjectMapper().readTree(corpsRecu);
        assertThat(corps.size()).isEqualTo(4);
        assertThat(corps.get("siren").asText()).isEqualTo("732829320");
        assertThat(corps.get("raisonSociale").asText()).isEqualTo("Acme");
        assertThat(corps.get("email").asText()).isEqualTo("a@exemple.test");
        assertThat(corps.get("motif").asText()).isEqualTo("un serveur");
        assertThat(corpsRecu).doesNotContain("cle-de-test");
    }

    @Test
    void distingueLesRefus() {
        statut = 429;
        assertThat(client.envoyerDemandeServeur("732829320", "A", "a@exemple.test", "m"))
                .isEqualTo(LicenceClient.ResultatDemandeServeur.LIMITE_ATTEINTE);
        statut = 400;
        assertThat(client.envoyerDemandeServeur("732829320", "A", "a@exemple.test", "m"))
                .isEqualTo(LicenceClient.ResultatDemandeServeur.REFUSEE);
        statut = 403;
        assertThat(client.envoyerDemandeServeur("732829320", "A", "a@exemple.test", "m"))
                .isEqualTo(LicenceClient.ResultatDemandeServeur.REFUSEE);
    }

    @Test
    void uneCleNonAccepteeNEstPasUneIndisponibilite() {
        statut = 401;
        assertThat(client.envoyerDemandeServeur("732829320", "A", "a@exemple.test", "m"))
                .isEqualTo(LicenceClient.ResultatDemandeServeur.CLE_NON_ACCEPTEE);
    }

    @Test
    void toutAutreEchecEstIndisponible() {
        statut = 500;
        assertThat(client.envoyerDemandeServeur("732829320", "A", "a@exemple.test", "m"))
                .isEqualTo(LicenceClient.ResultatDemandeServeur.INDISPONIBLE);
        statut = 503;
        assertThat(client.envoyerDemandeServeur("732829320", "A", "a@exemple.test", "m"))
                .isEqualTo(LicenceClient.ResultatDemandeServeur.INDISPONIBLE);
    }

    @Test
    void sansCleOuMaitreInjoignableEstIndisponible() {
        serveur.stop(0);
        assertThat(client.envoyerDemandeServeur("732829320", "A", "a@exemple.test", "m"))
                .isEqualTo(LicenceClient.ResultatDemandeServeur.INDISPONIBLE);
        EtatLicenceLocaleRepository vide = mock(EtatLicenceLocaleRepository.class);
        when(vide.findAll()).thenReturn(List.of());
        LicenceClient sansCle = new LicenceClient("http://127.0.0.1:1", vide, new ObjectMapper(),
                new ReessaiRetryAfter(d -> { }));
        assertThat(sansCle.envoyerDemandeServeur("732829320", "A", "a@exemple.test", "m"))
                .isEqualTo(LicenceClient.ResultatDemandeServeur.INDISPONIBLE);
    }
}
