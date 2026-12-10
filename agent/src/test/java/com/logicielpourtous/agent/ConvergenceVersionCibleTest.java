package com.logicielpourtous.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.springframework.web.client.ResourceAccessException;

/**
 * Convergence vers la version du Maitre ({@link OrchestrateurDeploiement#traiterReveil()}, etapes
 * 1 a 6 de la specification) : choix d'une seule version voulue par cycle, lecture de la version en
 * place seulement s'il existe une cible valide, jamais de deploiement a l'aveugle, pause apres
 * echec. Memes mocks que {@link OrchestrateurDeploiementTest} ; vraie {@link GardeApresEchec} sur
 * une horloge modifiable par le test. Port actif 8080, proprietaire {@code owner}.
 */
class ConvergenceVersionCibleTest {

    private static final Duration FENETRE = Duration.ofSeconds(30);
    private static final String OWNER = "owner";
    private static final String CONTENEUR_ACTIF = "site-8080";

    private final MaitreClient maitreClient = mock(MaitreClient.class);
    private final DockerControl dockerControl = mock(DockerControl.class);
    private final ControleSante controleSante = mock(ControleSante.class);
    private final BasculeNginx basculeNginx = mock(BasculeNginx.class);
    private final GardeApresEchecTest.HorlogeMutable horloge =
            new GardeApresEchecTest.HorlogeMutable(Instant.parse("2026-12-10T08:00:00Z"));
    private final GardeApresEchec garde = new GardeApresEchec(horloge, 30);
    private final OrchestrateurDeploiement orchestrateur = new OrchestrateurDeploiement(
            maitreClient, dockerControl, controleSante, basculeNginx, OWNER, 8080, 8081, FENETRE, garde, true);

    @BeforeEach
    void portActif8080() {
        when(basculeNginx.portActifActuel()).thenReturn(8080);
    }

    private static String image(String version) {
        return "ghcr.io/owner/site:" + version;
    }

    private void enPlace(String version) {
        when(dockerControl.imageEnMarche(CONTENEUR_ACTIF)).thenReturn(Optional.of(image(version)));
    }

    private void cible(String version) {
        when(maitreClient.recupererVersionCible()).thenReturn(Optional.ofNullable(version));
    }

    private void ordre(String version) {
        when(maitreClient.recupererOrdre()).thenReturn(Optional.ofNullable(version));
    }

    private void basculeReussiePour(String version) {
        when(dockerControl.demarrerVersion(image(version), 8081)).thenReturn("nouveau");
        when(controleSante.attendreSante(8081, FENETRE)).thenReturn(true);
    }

    @Test
    void cibleDifferente_basculeVersLaCible() {
        enPlace("v1.35");
        cible("v1.36");
        basculeReussiePour("v1.36");

        orchestrateur.traiterReveil();

        verify(dockerControl).demarrerVersion("ghcr.io/owner/site:v1.36", 8081);
        verify(basculeNginx).basculerVers(8081);
        verify(dockerControl).arreterConteneur("site-8080");
    }

    @Test
    void cibleIdentique_neFaitRien() {
        enPlace("v1.36");
        cible("v1.36");

        orchestrateur.traiterReveil();

        verify(dockerControl, never()).demarrerVersion(any(), anyInt());
        verify(basculeNginx, never()).basculerVers(anyInt());
        verifyNoInteractions(controleSante);
    }

    @Test
    void cibleAbsente_sansOrdre_neLitPasLaVersionEnPlace() {
        cible(null);
        ordre(null);

        orchestrateur.traiterReveil();

        verify(maitreClient).recupererVersionCible();
        verifyNoInteractions(dockerControl, controleSante);
        verify(basculeNginx, never()).basculerVers(anyInt());
    }

    @Test
    void cibleInvalide_estIgnoree() {
        enPlace("v1.35");
        cible("../etc/passwd v1");

        orchestrateur.traiterReveil();
        orchestrateur.traiterReveil();

        // Traitee comme absente : ni lecture de la version en place, ni Docker.
        verifyNoInteractions(dockerControl, controleSante);
        verify(basculeNginx, never()).basculerVers(anyInt());
    }

    @Test
    void versionEnPlaceIllisible_neDeploiePasLaCible() {
        cible("v1.36");
        // Conteneur absent ou arrete.
        when(dockerControl.imageEnMarche(CONTENEUR_ACTIF)).thenReturn(Optional.empty());
        orchestrateur.traiterReveil();
        // Image d'un autre proprietaire, puis reference par empreinte.
        when(dockerControl.imageEnMarche(CONTENEUR_ACTIF)).thenReturn(Optional.of("ghcr.io/autre/site:v1.35"));
        orchestrateur.traiterReveil();
        when(dockerControl.imageEnMarche(CONTENEUR_ACTIF))
                .thenReturn(Optional.of("ghcr.io/owner/site@sha256:" + "a".repeat(64)));
        orchestrateur.traiterReveil();

        verify(dockerControl, never()).demarrerVersion(any(), anyInt());
        verify(dockerControl, never()).arreterConteneur(any());
        verifyNoInteractions(controleSante);
        verify(basculeNginx, never()).basculerVers(anyInt());
    }

    @Test
    void versionEnPlaceIllisible_avecUnOrdre_appliqueLOrdreCommeAvant() {
        cible("v1.36");
        ordre("v1.36");
        when(dockerControl.imageEnMarche(CONTENEUR_ACTIF)).thenReturn(Optional.empty());
        basculeReussiePour("v1.36");

        orchestrateur.traiterReveil();

        verify(dockerControl, times(1)).demarrerVersion(image("v1.36"), 8081);
        verify(basculeNginx).basculerVers(8081);
        verify(dockerControl).arreterConteneur("site-8080");
    }

    @Test
    void ordreEtCibleIdentiques_uneSeuleBascule() {
        enPlace("v1.35");
        cible("v1.36");
        ordre("v1.36");
        basculeReussiePour("v1.36");

        orchestrateur.traiterReveil();

        verify(dockerControl, times(1)).demarrerVersion(any(), anyInt());
        verify(dockerControl, times(1)).demarrerVersion(image("v1.36"), 8081);
        verify(basculeNginx, times(1)).basculerVers(8081);
    }

    @Test
    void ordreDifferentDeLaCible_seuleLaCibleEstDeployee() {
        enPlace("v1.35");
        cible("v1.36");
        ordre("v1.37");
        basculeReussiePour("v1.36");

        orchestrateur.traiterReveil();

        verify(dockerControl, times(1)).demarrerVersion(any(), anyInt());
        verify(dockerControl).demarrerVersion(image("v1.36"), 8081);
        verify(dockerControl, never()).demarrerVersion(eq(image("v1.37")), anyInt());
    }

    @Test
    void ordreSansCible_ancienComportement_sansLectureDeLaVersionEnPlace() {
        cible(null);
        ordre("v1.36");
        basculeReussiePour("v1.36");

        orchestrateur.traiterReveil();

        verify(dockerControl, never()).imageEnMarche(any());
        verify(dockerControl).demarrerVersion(image("v1.36"), 8081);
        verify(basculeNginx).basculerVers(8081);
        verify(dockerControl).arreterConteneur("site-8080");
    }

    @Test
    void echecDuControleDeSante_metLaVersionEnPause30Minutes_puisReessaie() {
        enPlace("v1.35");
        cible("v1.36");
        when(dockerControl.demarrerVersion(image("v1.36"), 8081)).thenReturn("nouveau");
        when(controleSante.attendreSante(8081, FENETRE)).thenReturn(false);

        orchestrateur.traiterReveil();
        verify(dockerControl, times(1)).demarrerVersion(image("v1.36"), 8081);
        verify(dockerControl).arreterConteneur("nouveau");
        assertThat(garde.enPause("v1.36")).isTrue();

        // 2e cycle a +10 min : en pause, rien n'est relance.
        horloge.avancer(Duration.ofMinutes(10));
        orchestrateur.traiterReveil();
        verify(dockerControl, times(1)).demarrerVersion(image("v1.36"), 8081);

        // 3e cycle a +31 min : nouvel essai.
        horloge.avancer(Duration.ofMinutes(21));
        orchestrateur.traiterReveil();
        verify(dockerControl, times(2)).demarrerVersion(image("v1.36"), 8081);
        verify(basculeNginx, never()).basculerVers(anyInt());
    }

    @Test
    void echecDuDemarrage_metLaVersionEnPause() {
        enPlace("v1.35");
        cible("v1.36");
        when(dockerControl.demarrerVersion(image("v1.36"), 8081))
                .thenThrow(new IllegalStateException("docker run a echoue"));

        orchestrateur.traiterReveil();
        horloge.avancer(Duration.ofMinutes(10));
        orchestrateur.traiterReveil();

        assertThat(garde.enPause("v1.36")).isTrue();
        verify(dockerControl, times(1)).demarrerVersion(any(), anyInt());
        verifyNoInteractions(controleSante);
    }

    @Test
    void echecDeLaBasculeNginx_metLaVersionEnPause() {
        enPlace("v1.35");
        cible("v1.36");
        basculeReussiePour("v1.36");
        doThrow(new IllegalStateException("nginx -s reload a echoue")).when(basculeNginx).basculerVers(8081);

        assertThatCode(orchestrateur::traiterReveil).doesNotThrowAnyException();
        horloge.avancer(Duration.ofMinutes(10));
        orchestrateur.traiterReveil();

        assertThat(garde.enPause("v1.36")).isTrue();
        verify(dockerControl, times(1)).demarrerVersion(any(), anyInt());
        verify(dockerControl).arreterConteneur("nouveau");
        verify(dockerControl, never()).arreterConteneur("site-8080");
    }

    @Test
    void pauseDeV_nEmpechePasLaCibleW() {
        enPlace("v1.35");
        cible("v1.36");
        when(dockerControl.demarrerVersion(image("v1.36"), 8081))
                .thenThrow(new IllegalStateException("docker run a echoue"));
        orchestrateur.traiterReveil();
        assertThat(garde.enPause("v1.36")).isTrue();

        // Le Maitre passe a v1.37 pendant la pause de v1.36 : essai immediat.
        horloge.avancer(Duration.ofMinutes(10));
        cible("v1.37");
        when(dockerControl.demarrerVersion(image("v1.37"), 8081)).thenReturn("nouveau");
        when(controleSante.attendreSante(8081, FENETRE)).thenReturn(true);
        orchestrateur.traiterReveil();

        verify(dockerControl).demarrerVersion(image("v1.37"), 8081);
        verify(basculeNginx).basculerVers(8081);
    }

    @Test
    void succes_effaceLaPause() {
        enPlace("v1.35");
        cible("v1.36");
        when(dockerControl.demarrerVersion(image("v1.36"), 8081)).thenReturn("nouveau");
        when(controleSante.attendreSante(8081, FENETRE)).thenReturn(false);
        orchestrateur.traiterReveil();
        assertThat(garde.enPause("v1.36")).isTrue();

        // Un ordre explicite (sans cible : ancien comportement, sans garde de 30 min) reussit.
        horloge.avancer(Duration.ofMinutes(5));
        cible(null);
        ordre("v1.36");
        when(controleSante.attendreSante(8081, FENETRE)).thenReturn(true);
        orchestrateur.traiterReveil();

        verify(basculeNginx).basculerVers(8081);
        assertThat(garde.enPause("v1.36")).isFalse();
        assertThat(garde.reprise("v1.36")).isNull();
    }

    @Test
    void echecSurLaVersionDUnOrdre_metLaCibleEnPauseAuCycleSuivant() {
        // Cycle 1 : pas de cible (Maitre en transition), ordre v1.36, controle de sante en echec.
        cible(null);
        ordre("v1.36");
        when(dockerControl.demarrerVersion(image("v1.36"), 8081)).thenReturn("nouveau");
        when(controleSante.attendreSante(8081, FENETRE)).thenReturn(false);
        orchestrateur.traiterReveil();
        verify(dockerControl, times(1)).demarrerVersion(image("v1.36"), 8081);

        // Cycle 2, a +10 min : la cible v1.36 apparait, l'ordre a ete consomme. Pas de nouvel essai.
        horloge.avancer(Duration.ofMinutes(10));
        ordre(null);
        enPlace("v1.35");
        cible("v1.36");
        orchestrateur.traiterReveil();

        verify(dockerControl, times(1)).demarrerVersion(image("v1.36"), 8081);
        assertThat(garde.enPause("v1.36")).isTrue();
    }

    @Test
    void ordreEgalAUneCibleEnPause_unInfoClairUneFoisParCouple() {
        enPlace("v1.35");
        cible("v1.36");
        when(dockerControl.demarrerVersion(image("v1.36"), 8081)).thenReturn("nouveau");
        when(controleSante.attendreSante(8081, FENETRE)).thenReturn(false);
        orchestrateur.traiterReveil();

        Logger journal = (Logger) LoggerFactory.getLogger(OrchestrateurDeploiement.class);
        ListAppender<ILoggingEvent> capture = new ListAppender<>();
        capture.start();
        journal.addAppender(capture);
        try {
            horloge.avancer(Duration.ofMinutes(5));
            ordre("v1.36");
            orchestrateur.traiterReveil();
            orchestrateur.traiterReveil();
        } finally {
            journal.detachAppender(capture);
        }

        List<String> infosOrdreEnPause = capture.list.stream()
                .filter(evenement -> evenement.getLevel() == Level.INFO)
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.contains("ordre de deploiement v1.36") && message.contains("en pause"))
                .toList();
        assertThat(infosOrdreEnPause).hasSize(1);
        assertThat(infosOrdreEnPause.get(0)).contains("2026-12-10T08:30:00Z");
        verify(dockerControl, times(1)).demarrerVersion(image("v1.36"), 8081);
    }

    @Test
    void maitreInjoignablePourLaCible_pasDException_ordreToujoursTraite() {
        when(maitreClient.recupererVersionCible())
                .thenThrow(new ResourceAccessException("I/O error", new java.net.ConnectException("refus")));
        ordre("v1.36");
        basculeReussiePour("v1.36");

        assertThatCode(orchestrateur::traiterReveil).doesNotThrowAnyException();

        verify(dockerControl, never()).imageEnMarche(any());
        verify(dockerControl).demarrerVersion(image("v1.36"), 8081);
        verify(basculeNginx).basculerVers(8081);
    }

    @Test
    void maitreInjoignablePourLOrdre_laCibleEstQuandMemeLue() {
        when(maitreClient.recupererOrdre())
                .thenThrow(new ResourceAccessException("I/O error", new java.net.ConnectException("refus")));
        enPlace("v1.35");
        cible("v1.36");
        basculeReussiePour("v1.36");

        assertThatCode(orchestrateur::traiterReveil).doesNotThrowAnyException();

        verify(maitreClient).recupererVersionCible();
        verify(dockerControl).demarrerVersion(image("v1.36"), 8081);
        verify(basculeNginx).basculerVers(8081);
    }

    @Test
    void convergenceDesactivee_neDemandeJamaisLaCible() {
        OrchestrateurDeploiement sansConvergence = new OrchestrateurDeploiement(
                maitreClient, dockerControl, controleSante, basculeNginx, OWNER, 8080, 8081, FENETRE, garde, false);
        ordre("v1.36");
        basculeReussiePour("v1.36");

        sansConvergence.traiterReveil();
        ordre(null);
        sansConvergence.traiterReveil();

        verify(maitreClient, never()).recupererVersionCible();
        verify(dockerControl, never()).imageEnMarche(any());
        verify(dockerControl, times(1)).demarrerVersion(image("v1.36"), 8081);
    }

    @Test
    void cyclesIdentiquesRepetes_aucuneActionDocker() {
        enPlace("v1.36");
        cible("v1.36");

        orchestrateur.traiterReveil();
        orchestrateur.traiterReveil();
        orchestrateur.traiterReveil();

        verify(dockerControl, times(3)).imageEnMarche(CONTENEUR_ACTIF);
        verifyNoMoreInteractions(dockerControl);
        verifyNoInteractions(controleSante);
        verify(basculeNginx, never()).basculerVers(anyInt());
    }
}
