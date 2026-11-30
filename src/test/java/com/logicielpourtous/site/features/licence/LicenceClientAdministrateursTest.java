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

/** Lecture de la liste des administrateurs federes aupres du Maitre : tout echec donne une absence de liste. */
class LicenceClientAdministrateursTest {

    private HttpServer serveur;
    private volatile int statut = 200;
    private volatile String reponse = "{\"version\":12,\"administrateurs\":[\"a@x.org\",\"b@x.org\"]}";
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
    void lit_la_liste_avec_la_cle_api_du_serveur() {
        Optional<LicenceClient.AdministrateursLus> lus = client.lireAdministrateurs();

        assertThat(lus).contains(new LicenceClient.AdministrateursLus(12L, List.of("a@x.org", "b@x.org")));
        assertThat(cleRecue).isEqualTo("cle-de-test");
        assertThat(cheminRecu).isEqualTo("GET /api/licence/administrateurs");
    }

    @Test
    void une_liste_vide_valide_est_rendue() {
        reponse = "{\"version\":0,\"administrateurs\":[]}";

        assertThat(client.lireAdministrateurs()).contains(new LicenceClient.AdministrateursLus(0L, List.of()));
    }

    @Test
    void un_statut_autre_que_200_ne_donne_aucune_liste() {
        for (int s : new int[] {204, 401, 403, 404, 500, 503}) {
            statut = s;
            assertThat(client.lireAdministrateurs()).as("statut %s", s).isEmpty();
        }
    }

    @Test
    void un_contenu_invalide_ne_donne_aucune_liste() {
        for (String invalide : List.of("pas du json", "", "null", "[]", "{}", "{\"version\":1}",
                "{\"administrateurs\":[\"a@x.org\"]}", "{\"version\":\"1\",\"administrateurs\":[]}",
                "{\"version\":1.5,\"administrateurs\":[]}", "{\"version\":1,\"administrateurs\":\"a@x.org\"}",
                "{\"version\":1,\"administrateurs\":[\"a@x.org\",3]}", "{\"version\":1,\"administrateurs\":[null]}",
                "{\"version\":1,\"administrateurs\":[[\"a@x.org\"]]}")) {
            reponse = invalide;
            assertThat(client.lireAdministrateurs()).as("contenu %s", invalide).isEmpty();
        }
    }

    @Test
    void un_maitre_injoignable_ne_donne_aucune_liste() {
        serveur.stop(0);

        assertThat(client.lireAdministrateurs()).isEmpty();
    }

    @Test
    void sans_cle_api_aucun_appel_et_aucune_liste() {
        when(repo.findAll()).thenReturn(List.of());

        assertThat(client.lireAdministrateurs()).isEmpty();
        assertThat(cheminRecu).isNull();
    }
}
