package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import com.logicielpourtous.site.features.commun.CreationComptesMaitre.EtatRattachement;
import com.logicielpourtous.site.features.commun.DemandeCreation;
import com.logicielpourtous.site.features.commun.ReessaiRetryAfter;
import com.logicielpourtous.site.features.commun.ResultatCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation.Statut;
import com.sun.net.httpserver.HttpServer;

/** Demande de creation de compte au Maitre et lecture de l'etat du rattachement : echec ferme. */
class LicenceClientComptesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer serveur;
    private volatile int statut = 200;
    private volatile String reponse = "{\"statut\":\"INVITATION_ENVOYEE\",\"rattachementId\":42}";
    private volatile String cleRecue;
    private volatile String cheminRecu;
    private volatile String typeRecu;
    private volatile String corpsRecu;
    private volatile int appels;
    private EtatLicenceLocaleRepository repo;
    private LicenceClient client;

    @BeforeEach
    void demarrer() throws IOException {
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/", ex -> {
            appels++;
            cleRecue = ex.getRequestHeaders().getFirst(LicenceApiKeyAuthFilter.HEADER);
            typeRecu = ex.getRequestHeaders().getFirst("Content-Type");
            cheminRecu = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
            corpsRecu = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] corps = reponse.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            if (statut == 429 || statut == 503) {
                ex.getResponseHeaders().set("Retry-After", "1");
            }
            ex.sendResponseHeaders(statut, corps.length);
            ex.getResponseBody().write(corps);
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

    private static DemandeCreation demande() {
        return new DemandeCreation("marie@exemple.org", "Marie", 7L, "ROLE_USER");
    }

    @Test
    void la_demande_part_avec_la_cle_api_et_le_corps_attendu() throws IOException {
        assertThat(client.demanderCreationCompte(demande()))
                .contains(new ResultatCreation(Statut.INVITATION_ENVOYEE, 42L));

        assertThat(cleRecue).isEqualTo("cle-de-test");
        assertThat(cheminRecu).isEqualTo("POST /api/licence/comptes");
        assertThat(typeRecu).startsWith("application/json");
        JsonNode corps = JSON.readTree(corpsRecu);
        assertThat(corps.size()).isEqualTo(4);
        assertThat(corps.get("email").textValue()).isEqualTo("marie@exemple.org");
        assertThat(corps.get("nom").textValue()).isEqualTo("Marie");
        assertThat(corps.get("societeId").longValue()).isEqualTo(7L);
        assertThat(corps.get("role").textValue()).isEqualTo("ROLE_USER");
    }

    @Test
    void le_libelle_de_la_societe_est_envoye() throws IOException {
        client.demanderCreationCompte(new DemandeCreation("marie@exemple.org", "Marie", 7L, "ROLE_USER", "Acme SARL"));

        assertThat(JSON.readTree(corpsRecu).get("nomSociete").textValue()).isEqualTo("Acme SARL");
    }

    @Test
    void sans_nom_le_champ_n_est_pas_envoye() throws IOException {
        client.demanderCreationCompte(new DemandeCreation("marie@exemple.org", null, 7L, "ROLE_USER"));

        assertThat(JSON.readTree(corpsRecu).has("nom")).isFalse();
        assertThat(JSON.readTree(corpsRecu).has("nomSociete")).isFalse();
    }

    @Test
    void les_quatre_statuts_sont_lus() {
        reponse = "{\"statut\":\"ACCEPTATION_DEMANDEE\",\"rattachementId\":9}";
        assertThat(client.demanderCreationCompte(demande()))
                .contains(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, 9L));
        reponse = "{\"statut\":\"DEJA_ACTIF\",\"rattachementId\":9}";
        assertThat(client.demanderCreationCompte(demande())).contains(new ResultatCreation(Statut.DEJA_ACTIF, 9L));
        reponse = "{\"statut\":\"REFUSEE\"}";
        assertThat(client.demanderCreationCompte(demande())).contains(new ResultatCreation(Statut.REFUSEE, null));
        reponse = "{\"statut\":\"INVITATION_ENVOYEE\"}";
        assertThat(client.demanderCreationCompte(demande()))
                .contains(new ResultatCreation(Statut.INVITATION_ENVOYEE, null));
    }

    @Test
    void une_demande_sans_reponse_exploitable_ne_donne_rien() {
        for (int s : new int[] {201, 400, 403, 404, 415, 429, 500, 503}) {
            statut = s;
            assertThat(client.demanderCreationCompte(demande())).as("statut %s", s).isEmpty();
        }
    }

    @Test
    void une_demande_n_est_jamais_rejouee_automatiquement() {
        statut = 503;
        client.demanderCreationCompte(demande());

        assertThat(appels).isEqualTo(1);
    }

    @Test
    void un_contenu_invalide_ne_donne_rien() {
        for (String invalide : List.of("pas du json", "", "null", "[]", "{}", "{\"statut\":\"AUTRE\"}",
                "{\"statut\":3}", "{\"statut\":\"ACCEPTATION_DEMANDEE\"}",
                "{\"statut\":\"ACCEPTATION_DEMANDEE\",\"rattachementId\":\"9\"}",
                "{\"statut\":\"ACCEPTATION_DEMANDEE\",\"rattachementId\":1.5}",
                "{\"statut\":\"ACCEPTATION_DEMANDEE\",\"rattachementId\":0}",
                "{\"statut\":\"INVITATION_ENVOYEE\",\"rattachementId\":-4}")) {
            reponse = invalide;
            assertThat(client.demanderCreationCompte(demande())).as("contenu %s", invalide).isEmpty();
        }
    }

    @Test
    void un_maitre_injoignable_ne_donne_rien() {
        serveur.stop(0);

        assertThat(client.demanderCreationCompte(demande())).isEmpty();
        assertThat(client.statutCreation(9L)).isEqualTo(EtatRattachement.INDISPONIBLE);
    }

    @Test
    void sans_cle_api_aucun_appel() {
        when(repo.findAll()).thenReturn(List.of());

        assertThat(client.demanderCreationCompte(demande())).isEmpty();
        assertThat(client.statutCreation(9L)).isEqualTo(EtatRattachement.INDISPONIBLE);
        assertThat(cheminRecu).isNull();
    }

    @Test
    void l_etat_du_rattachement_est_lu() {
        for (EtatRattachement etat : List.of(EtatRattachement.EN_ATTENTE_ACCEPTATION,
                EtatRattachement.EN_ATTENTE_ACTIVATION, EtatRattachement.ACTIF, EtatRattachement.REFUSE,
                EtatRattachement.EXPIRE, EtatRattachement.SUSPENDU)) {
            reponse = "{\"statut\":\"" + etat.name() + "\"}";
            assertThat(client.statutCreation(9L)).isEqualTo(etat);
        }
        assertThat(cleRecue).isEqualTo("cle-de-test");
        assertThat(cheminRecu).isEqualTo("GET /api/licence/comptes/9");
    }

    @Test
    void les_erreurs_de_lecture_sont_distinguees() {
        statut = 404;
        reponse = "{\"erreur\":\"introuvable\"}";
        assertThat(client.statutCreation(9L)).isEqualTo(EtatRattachement.INCONNU);
        statut = 403;
        assertThat(client.statutCreation(9L)).isEqualTo(EtatRattachement.NON_AUTORISE);
        for (int s : new int[] {400, 429, 500, 503}) {
            statut = s;
            assertThat(client.statutCreation(9L)).as("statut %s", s).isEqualTo(EtatRattachement.INDISPONIBLE);
        }
    }

    @Test
    void un_etat_illisible_est_indisponible() {
        for (String invalide : List.of("pas du json", "", "null", "{}", "{\"statut\":\"INCONNU\"}",
                "{\"statut\":\"INDISPONIBLE\"}", "{\"statut\":\"AUTRE\"}", "{\"statut\":1}")) {
            reponse = invalide;
            assertThat(client.statutCreation(9L)).as("contenu %s", invalide).isEqualTo(EtatRattachement.INDISPONIBLE);
        }
    }

    @Test
    void un_identifiant_invalide_est_refuse() {
        assertThatThrownBy(() -> client.statutCreation(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.statutCreation(0L)).isInstanceOf(IllegalArgumentException.class);
        assertThat(cheminRecu).isNull();
    }
}
