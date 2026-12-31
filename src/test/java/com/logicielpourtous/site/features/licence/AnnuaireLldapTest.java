package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.logicielpourtous.site.features.commun.AnnuaireIndisponibleException;
import com.logicielpourtous.site.features.licence.ConfigurationLldap.Effectif;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** Annuaire rechargeable a chaud : indisponible tant que non configure, suit la configuration sans redemarrage. */
@ExtendWith(OutputCaptureExtension.class)
class AnnuaireLldapTest {

    private static final String MDP = "mdp-factice-0123456789";

    private final ConfigurationLldap config = mock(ConfigurationLldap.class);
    private HttpServer a;
    private HttpServer b;
    private final List<String> appelsA = new CopyOnWriteArrayList<>();
    private final List<String> appelsB = new CopyOnWriteArrayList<>();
    private final AtomicInteger fabrications = new AtomicInteger();

    @BeforeEach
    void demarrer() throws IOException {
        a = serveur(appelsA);
        b = serveur(appelsB);
    }

    @AfterEach
    void arreter() {
        a.stop(0);
        b.stop(0);
    }

    private static HttpServer serveur(List<String> appels) throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/auth/simple/login", ex -> {
            appels.add("LOGIN");
            repondre(ex, "{\"token\":\"jeton-1\"}");
        });
        s.createContext("/api/graphql", ex -> {
            appels.add("GQL");
            repondre(ex, "{\"data\":{\"users\":[]}}");
        });
        s.start();
        return s;
    }

    private static void repondre(HttpExchange ex, String corps) throws IOException {
        byte[] octets = corps.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(200, octets.length);
        ex.getResponseBody().write(octets);
        ex.close();
    }

    private static String url(HttpServer s) {
        return "http://127.0.0.1:" + s.getAddress().getPort();
    }

    private AnnuaireLldap annuaire() {
        return new AnnuaireLldap(config, e -> {
            fabrications.incrementAndGet();
            return new LldapClient(e.url(), e.utilisateur(), e.motDePasse(), 2000, 2000);
        });
    }

    private void configurer(String adresse, long version) {
        when(config.effectif()).thenReturn(Optional.of(new Effectif(adresse, "svc", MDP)));
        when(config.version()).thenReturn(version);
    }

    @Test
    void nonConfigure_estIndisponibleEtLesOperationsLevent() {
        when(config.effectif()).thenReturn(Optional.empty());
        when(config.version()).thenReturn(0L);
        AnnuaireLldap annuaire = annuaire();

        assertThat(annuaire.disponible()).isFalse();
        assertThatThrownBy(() -> annuaire.chercher("x@exemple.test"))
                .isInstanceOf(AnnuaireIndisponibleException.class).hasMessage("Annuaire non configure");
        assertThatThrownBy(() -> annuaire.creer("x@exemple.test", "X"))
                .isInstanceOf(AnnuaireIndisponibleException.class).hasMessage("Annuaire non configure");
        assertThatThrownBy(() -> annuaire.envoyerInvitation("x@exemple.test"))
                .isInstanceOf(AnnuaireIndisponibleException.class).hasMessage("Annuaire non configure");
        assertThat(fabrications).hasValue(0);
    }

    @Test
    void configure_delegueAuServeur() throws Exception {
        configurer(url(a), 1);
        AnnuaireLldap annuaire = annuaire();

        assertThat(annuaire.disponible()).isTrue();
        assertThat(annuaire.chercher("x@exemple.test")).isEmpty();
        assertThat(appelsA).containsExactly("LOGIN", "GQL");
    }

    @Test
    void changementDeVersion_basculeSurLeNouveauServeurSansRedemarrage() throws Exception {
        configurer(url(a), 1);
        AnnuaireLldap annuaire = annuaire();
        annuaire.chercher("x@exemple.test");

        configurer(url(b), 2);
        annuaire.chercher("x@exemple.test");

        assertThat(appelsA).containsExactly("LOGIN", "GQL");
        assertThat(appelsB).containsExactly("LOGIN", "GQL");
    }

    @Test
    void changementDeContenuSansChangementDeVersion_reconstruitAussi() throws Exception {
        configurer(url(a), 1);
        AnnuaireLldap annuaire = annuaire();
        annuaire.chercher("x@exemple.test");

        // Changement d'environnement : meme version, autre adresse.
        configurer(url(b), 1);
        annuaire.chercher("x@exemple.test");

        assertThat(appelsB).containsExactly("LOGIN", "GQL");
    }

    @Test
    void sansChangement_leClientNEstPasReconstruit() throws Exception {
        configurer(url(a), 1);
        AnnuaireLldap annuaire = annuaire();
        for (int i = 0; i < 5; i++) {
            annuaire.chercher("x@exemple.test");
            assertThat(annuaire.disponible()).isTrue();
        }
        assertThat(fabrications).hasValue(1);
    }

    @Test
    void passageDeConfigureANonConfigure_redevientIndisponible() throws Exception {
        configurer(url(a), 1);
        AnnuaireLldap annuaire = annuaire();
        assertThat(annuaire.disponible()).isTrue();

        when(config.effectif()).thenReturn(Optional.empty());
        when(config.version()).thenReturn(2L);

        assertThat(annuaire.disponible()).isFalse();
        assertThatThrownBy(() -> annuaire.chercher("x@exemple.test")).isInstanceOf(AnnuaireIndisponibleException.class);
    }

    @Test
    void urlInvalide_estIndisponibleSansExceptionNiValeurDansLeJournal(CapturedOutput sortie) {
        String invalide = "pas-une-adresse-secrete://utilisateur:" + MDP + "@";
        when(config.effectif()).thenReturn(Optional.of(new Effectif(invalide, "svc", MDP)));
        when(config.version()).thenReturn(1L);
        AnnuaireLldap annuaire = new AnnuaireLldap(config, new LldapProperties());

        assertThat(annuaire.disponible()).isFalse();
        assertThatThrownBy(() -> annuaire.chercher("x@exemple.test")).isInstanceOf(AnnuaireIndisponibleException.class);
        assertThat(sortie.getAll()).doesNotContain(MDP).doesNotContain("pas-une-adresse-secrete");
    }

    @Test
    void urlInvalidePuisCorrigee_devientDisponible() throws Exception {
        when(config.effectif()).thenReturn(Optional.of(new Effectif("n'importe quoi", "svc", MDP)));
        when(config.version()).thenReturn(1L);
        AnnuaireLldap annuaire = annuaire();
        assertThat(annuaire.disponible()).isFalse();

        configurer(url(a), 2);
        assertThat(annuaire.disponible()).isTrue();
        annuaire.chercher("x@exemple.test");
        assertThat(appelsA).containsExactly("LOGIN", "GQL");
    }

    @Test
    void lectureDeLaConfigurationQuiLeve_estIndisponibleSansExceptionNiValeur(CapturedOutput sortie) {
        when(config.effectif()).thenThrow(new IllegalArgumentException("Could not resolve placeholder 'LLDAP_URL' " + MDP));
        when(config.version()).thenReturn(1L);
        AnnuaireLldap annuaire = annuaire();

        assertThat(annuaire.disponible()).isFalse();
        assertThatThrownBy(() -> annuaire.chercher("x@exemple.test")).isInstanceOf(AnnuaireIndisponibleException.class);
        assertThatThrownBy(() -> annuaire.creer("x@exemple.test", "X")).isInstanceOf(AnnuaireIndisponibleException.class);
        assertThatThrownBy(() -> annuaire.envoyerInvitation("x@exemple.test"))
                .isInstanceOf(AnnuaireIndisponibleException.class);
        assertThat(annuaire.tester()).isEqualTo(ResultatTest.NON_CONFIGURE);
        assertThat(sortie.getAll()).doesNotContain(MDP).doesNotContain("LLDAP_URL");
    }

    @Test
    void fabriqueQuiLeveUneExceptionQuelconque_estIndisponible() {
        configurer(url(a), 1);
        AnnuaireLldap annuaire = new AnnuaireLldap(config, e -> {
            throw new IllegalStateException("boom " + MDP);
        });
        assertThat(annuaire.disponible()).isFalse();
        assertThat(annuaire.tester()).isEqualTo(ResultatTest.NON_CONFIGURE);
    }

    @Test
    void tester_nonConfigure_estNonConfigureSansRequete() {
        when(config.effectif()).thenReturn(Optional.empty());
        when(config.version()).thenReturn(0L);
        assertThat(annuaire().tester()).isEqualTo(ResultatTest.NON_CONFIGURE);
        assertThat(appelsA).isEmpty();
    }

    @Test
    void tester_configure_ouvreUneSessionSeulement() {
        configurer(url(a), 1);
        assertThat(annuaire().tester()).isEqualTo(ResultatTest.OK);
        assertThat(appelsA).containsExactly("LOGIN");
    }
}
