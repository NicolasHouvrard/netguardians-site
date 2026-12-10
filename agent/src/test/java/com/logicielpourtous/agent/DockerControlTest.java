package com.logicielpourtous.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class DockerControlTest {
    @Test
    void demarrerVersionAppelleDockerRunAvecLeBonPort() {
        var executeur = mock(CommandeExecuteur.class); // wrapper autour de ProcessBuilder, injecte
        when(executeur.executer(any())).thenReturn(new ResultatCommande(0, "abc123\n", ""));

        var control = new DockerControl(executeur);
        String id = control.demarrerVersion("ghcr.io/owner/site:v1.2.3", 8081);

        assertThat(id).isEqualTo("abc123");
        verify(executeur).executer(List.of("docker", "run", "--name", "site-8081",
                "--restart", "unless-stopped", "-d", "-p", "127.0.0.1:8081:8080",
                "ghcr.io/owner/site:v1.2.3"));
    }

    @Test
    void demarrerVersionSupprimeLeConteneurDuPortAvantDeLancerLeNouveau() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(any())).thenReturn(new ResultatCommande(0, "abc123\n", ""));

        new DockerControl(executeur).demarrerVersion("ghcr.io/owner/site:v1.2.3", 8080);

        InOrder ordre = inOrder(executeur);
        ordre.verify(executeur).executer(List.of("docker", "rm", "-f", "site-8080"));
        ordre.verify(executeur).executer(List.of("docker", "run", "--name", "site-8080",
                "--restart", "unless-stopped", "-d", "-p", "127.0.0.1:8080:8080",
                "ghcr.io/owner/site:v1.2.3"));
    }

    @Test
    void lEchecDeDockerRmEstIgnoreMaisDockerRunDoitReussir() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(List.of("docker", "ps", "--filter", "publish=8080", "-q")))
                .thenReturn(new ResultatCommande(0, "", ""));
        when(executeur.executer(List.of("docker", "rm", "-f", "site-8080")))
                .thenReturn(new ResultatCommande(1, "", "No such container: site-8080"));
        when(executeur.executer(List.of("docker", "run", "--name", "site-8080",
                "--restart", "unless-stopped", "-d", "-p", "127.0.0.1:8080:8080",
                "ghcr.io/owner/site:v1.2.3")))
                .thenReturn(new ResultatCommande(0, "def456\n", ""));

        String id = new DockerControl(executeur).demarrerVersion("ghcr.io/owner/site:v1.2.3", 8080);

        assertThat(id).isEqualTo("def456");
    }

    @Test
    void optionsDeRunConfigureesSontInjecteesAvantLImage() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(any())).thenReturn(new ResultatCommande(0, "abc123\n", ""));

        var control = new DockerControl(executeur,
                "--env-file /etc/site/.env  --network site-network -v /data:/app/data");
        control.demarrerVersion("ghcr.io/owner/site:v1.2.3", 8081);

        verify(executeur).executer(List.of("docker", "run", "--name", "site-8081",
                "--restart", "unless-stopped", "-d", "-p", "127.0.0.1:8081:8080",
                "--env-file", "/etc/site/.env", "--network", "site-network",
                "-v", "/data:/app/data", "ghcr.io/owner/site:v1.2.3"));
    }

    @Test
    void modeReseauHoteFixeLeportParVariablesEtNePublieAucunPort() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(any())).thenReturn(new ResultatCommande(0, "abc123\n", ""));

        new DockerControl(executeur, "-e DATABASE_USERNAME=site", true)
                .demarrerVersion("ghcr.io/owner/site:v1.2.3", 18081);

        verify(executeur).executer(List.of("docker", "run", "--name", "site-18081",
                "--restart", "unless-stopped", "-d", "--network", "host",
                "-e", "SERVER_PORT=18081", "-e", "SERVER_ADDRESS=127.0.0.1",
                "-e", "DATABASE_USERNAME=site", "ghcr.io/owner/site:v1.2.3"));
    }

    @Test
    void optionsDeRunVidesNAjoutentAucunJeton() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(any())).thenReturn(new ResultatCommande(0, "abc123\n", ""));

        new DockerControl(executeur, "   ").demarrerVersion("ghcr.io/owner/site:v1.2.3", 8081);

        verify(executeur).executer(List.of("docker", "run", "--name", "site-8081",
                "--restart", "unless-stopped", "-d", "-p", "127.0.0.1:8081:8080",
                "ghcr.io/owner/site:v1.2.3"));
    }

    @Test
    void conteneurNonNommeLiePortEstSupprimeParSonId() {
        var executeur = mock(CommandeExecuteur.class);
        // Conteneur lance par compose : pas de nom site-8080, mais lie au port 8080.
        when(executeur.executer(List.of("docker", "ps", "--filter", "publish=8080", "-q")))
                .thenReturn(new ResultatCommande(0, "compose123\n", ""));
        when(executeur.executer(List.of("docker", "rm", "-f", "compose123")))
                .thenReturn(new ResultatCommande(0, "compose123\n", ""));
        when(executeur.executer(List.of("docker", "run", "--name", "site-8080",
                "--restart", "unless-stopped", "-d", "-p", "127.0.0.1:8080:8080",
                "ghcr.io/owner/site:v1.2.3")))
                .thenReturn(new ResultatCommande(0, "def456\n", ""));

        new DockerControl(executeur).demarrerVersion("ghcr.io/owner/site:v1.2.3", 8080);

        InOrder ordre = inOrder(executeur);
        ordre.verify(executeur).executer(List.of("docker", "ps", "--filter", "publish=8080", "-q"));
        ordre.verify(executeur).executer(List.of("docker", "rm", "-f", "compose123"));
        ordre.verify(executeur).executer(List.of("docker", "run", "--name", "site-8080",
                "--restart", "unless-stopped", "-d", "-p", "127.0.0.1:8080:8080",
                "ghcr.io/owner/site:v1.2.3"));
    }

    @Test
    void psVideNAppelleAucunRmPourLePortEtLanceLeRun() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(List.of("docker", "ps", "--filter", "publish=8080", "-q")))
                .thenReturn(new ResultatCommande(0, "", ""));
        when(executeur.executer(List.of("docker", "run", "--name", "site-8080",
                "--restart", "unless-stopped", "-d", "-p", "127.0.0.1:8080:8080",
                "ghcr.io/owner/site:v1.2.3")))
                .thenReturn(new ResultatCommande(0, "def456\n", ""));

        String id = new DockerControl(executeur).demarrerVersion("ghcr.io/owner/site:v1.2.3", 8080);

        assertThat(id).isEqualTo("def456");
        ArgumentCaptor<List<String>> appels = ArgumentCaptor.forClass(List.class);
        verify(executeur, times(3)).executer(appels.capture());
        assertThat(appels.getAllValues()).containsExactly(
                List.of("docker", "ps", "--filter", "publish=8080", "-q"),
                List.of("docker", "rm", "-f", "site-8080"),
                List.of("docker", "run", "--name", "site-8080",
                        "--restart", "unless-stopped", "-d", "-p", "127.0.0.1:8080:8080",
                        "ghcr.io/owner/site:v1.2.3"));
    }

    // --- Lecture de l'image en place (convergence vers la version du Maitre) ---

    private static final List<String> INSPECT_18081 = List.of("docker", "inspect", "--type", "container", "--format",
            "{{.State.Running}} {{.Config.Image}}", "site-18081");

    @Test
    void imageEnMarche_conteneurEnMarche_renvoieLImage() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(INSPECT_18081))
                .thenReturn(new ResultatCommande(0, "true ghcr.io/owner/site:v1.35\n", ""));

        assertThat(new DockerControl(executeur).imageEnMarche("site-18081"))
                .contains("ghcr.io/owner/site:v1.35");
    }

    @Test
    void imageEnMarche_conteneurArrete_vide() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(INSPECT_18081))
                .thenReturn(new ResultatCommande(0, "false ghcr.io/owner/site:v1.35\n", ""));

        assertThat(new DockerControl(executeur).imageEnMarche("site-18081")).isEmpty();
    }

    @Test
    void imageEnMarche_conteneurInexistant_vide() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(INSPECT_18081))
                .thenReturn(new ResultatCommande(1, "", "Error: No such object: site-18081"));

        assertThat(new DockerControl(executeur).imageEnMarche("site-18081")).isEmpty();
    }

    @Test
    void imageEnMarche_executeurEnErreur_vide() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(any())).thenThrow(new IllegalStateException("Delai depasse"));

        assertThat(new DockerControl(executeur).imageEnMarche("site-18081")).isEmpty();

        // Sortie inattendue (vide, un seul mot, plusieurs images) : vide aussi, jamais d'exception.
        var executeurBavard = mock(CommandeExecuteur.class);
        when(executeurBavard.executer(any())).thenReturn(new ResultatCommande(0, "", ""));
        assertThat(new DockerControl(executeurBavard).imageEnMarche("site-18081")).isEmpty();
        when(executeurBavard.executer(any())).thenReturn(new ResultatCommande(0, "true\n", ""));
        assertThat(new DockerControl(executeurBavard).imageEnMarche("site-18081")).isEmpty();
        when(executeurBavard.executer(any())).thenReturn(new ResultatCommande(0, "true a b\n", ""));
        assertThat(new DockerControl(executeurBavard).imageEnMarche("site-18081")).isEmpty();
    }

    @Test
    void imageEnMarche_commandeExacte() {
        var executeur = mock(CommandeExecuteur.class);
        when(executeur.executer(any())).thenReturn(new ResultatCommande(0, "true ghcr.io/owner/site:v1.35", ""));

        new DockerControl(executeur).imageEnMarche("site-18081");

        // Liste d'arguments (jamais une chaine shell) ; lecture seule, aucune autre commande.
        verify(executeur, times(1)).executer(any());
        verify(executeur).executer(INSPECT_18081);
    }
}
