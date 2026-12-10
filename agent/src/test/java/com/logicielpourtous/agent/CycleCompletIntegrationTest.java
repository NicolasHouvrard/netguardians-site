package com.logicielpourtous.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Cycle complet de convergence, de bout en bout, SANS Docker reel : vrais {@link MaitreClient}
 * (contre un Maitre simule en HTTP), {@link DockerControl}, {@link BasculeNginx}, {@link
 * ControleSante} (contre un vrai petit serveur HTTP), {@link GardeApresEchec}, {@link
 * OrchestrateurDeploiement} et {@link ReveilController} (executor synchrone). Seul le {@link
 * CommandeExecuteur} est une doublure ({@link ExecuteurSimule}) qui enregistre chaque commande et
 * tient un petit etat de conteneurs.
 *
 * <p>Aucun port fixe (ports libres), horloge injectee pour la pause apres echec (la seule attente
 * reelle est la fenetre de sante de 2 s des scenarios ou la sante echoue).
 */
class CycleCompletIntegrationTest {

    private static final String CLE_FACTICE = "cle-factice-pour-les-tests";
    private static final String OWNER = "owner";

    @TempDir
    Path tmpDir;

    private HttpServer maitre;
    private HttpServer sante;
    private int portA;
    private int portB;
    private Path upstream;
    private final AtomicReference<Reponse> reponseOrdre = new AtomicReference<>(new Reponse(200, "{\"version\":null}"));
    private final AtomicReference<Reponse> reponseCible = new AtomicReference<>(new Reponse(200, "{\"version\":null}"));
    private final List<String> clesRecues = new ArrayList<>();

    private ExecuteurSimule docker;
    private HorlogeReglable horloge;
    private ReveilController reveil;

    record Reponse(int code, String corps) {}

    @BeforeEach
    void monter() throws IOException {
        portA = portLibre();
        portB = portLibre();
        while (portB == portA) {
            portB = portLibre();
        }

        maitre = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        maitre.createContext("/api/licence/ordre-deploiement", echange -> repondre(echange, reponseOrdre.get()));
        maitre.createContext("/api/licence/version-cible", echange -> repondre(echange, reponseCible.get()));
        maitre.start();

        Path cle = tmpDir.resolve("cle-api-licence");
        Files.writeString(cle, CLE_FACTICE);
        upstream = tmpDir.resolve("upstream.conf");
        ecrireUpstream(portA);

        docker = new ExecuteurSimule();
        horloge = new HorlogeReglable(Instant.parse("2026-12-10T08:00:00Z"));

        MaitreClient client = new MaitreClient(cle, "http://localhost:" + maitre.getAddress().getPort());
        DockerControl dockerControl = new DockerControl(docker);
        BasculeNginx nginx = new BasculeNginx(upstream, docker);
        OrchestrateurDeploiement orchestrateur = new OrchestrateurDeploiement(client, dockerControl,
                new ControleSante(), nginx, OWNER, portA, portB, Duration.ofSeconds(2),
                new GardeApresEchec(horloge, 30), true);
        reveil = new ReveilController(orchestrateur, Runnable::run);
    }

    @AfterEach
    void arreter() {
        if (maitre != null) {
            maitre.stop(0);
        }
        if (sante != null) {
            sante.stop(0);
        }
    }

    // ------------------------------------------------------------------ scenarios

    @Test
    void convergence_deLaVersionEnPlaceALaCible() throws IOException {
        enPlace("v1.35");
        cibleMaitre("v1.36");
        demarrerSante(portB);

        reveil.demanderCycle();

        assertThat(docker.commandes).containsExactly(
                inspect(portA),
                "docker ps --filter publish=" + portB + " -q",
                "docker rm -f site-" + portB,
                run(portB, "v1.36"),
                "nginx -s reload",
                "docker stop site-" + portA);
        assertThat(Files.readString(upstream)).contains("server 127.0.0.1:" + portB + ";");
        assertThat(docker.enMarche("site-" + portB)).isTrue();
        assertThat(docker.enMarche("site-" + portA)).isFalse();
        assertThat(clesRecues).isNotEmpty().allMatch(CLE_FACTICE::equals);
    }

    @Test
    void cycleSuivant_versionsEgales_aucuneCommandeDocker() throws IOException {
        enPlace("v1.35");
        cibleMaitre("v1.36");
        demarrerSante(portB);
        reveil.demanderCycle();
        docker.commandes.clear();

        horloge.avancer(Duration.ofMinutes(10));
        reveil.demanderCycle();

        // Le conteneur actif est maintenant site-B (v1.36) : seule la lecture de la version en place.
        assertThat(docker.commandes).containsExactly(inspect(portB));
        assertThat(Files.readString(upstream)).contains("server 127.0.0.1:" + portB + ";");
    }

    @Test
    void santeEnEchec_aucunReload_puisPauseAuCycleSuivant() throws IOException {
        enPlace("v1.35");
        cibleMaitre("v1.36");
        // Aucun serveur de sante sur le port B : la fenetre de 2 s s'ecoule sans instance saine.

        reveil.demanderCycle();

        assertThat(docker.commandes).containsExactly(
                inspect(portA),
                "docker ps --filter publish=" + portB + " -q",
                "docker rm -f site-" + portB,
                run(portB, "v1.36"),
                "docker stop id-site-" + portB);
        assertThat(docker.commandes).doesNotContain("nginx -s reload");
        assertThat(Files.readString(upstream)).contains("server 127.0.0.1:" + portA + ";");
        assertThat(docker.enMarche("site-" + portA)).isTrue();

        // +10 min : la version est en pause, seul le conteneur actif est lu, aucun docker run.
        docker.commandes.clear();
        horloge.avancer(Duration.ofMinutes(10));
        reveil.demanderCycle();
        assertThat(docker.commandes).containsExactly(inspect(portA));

        // +31 min apres l'echec : la pause est finie, nouvel essai (qui echoue encore : pas de sante).
        docker.commandes.clear();
        horloge.avancer(Duration.ofMinutes(21));
        reveil.demanderCycle();
        assertThat(docker.commandes).contains(run(portB, "v1.36"));
        assertThat(docker.commandes).doesNotContain("nginx -s reload");
    }

    @Test
    void ordreEtCibleIdentiques_unSeulDockerRun() throws IOException {
        enPlace("v1.35");
        cibleMaitre("v1.36");
        ordreMaitre("v1.36");
        demarrerSante(portB);

        reveil.demanderCycle();

        assertThat(docker.commandes.stream().filter(c -> c.startsWith("docker run "))).hasSize(1);
        assertThat(docker.commandes).containsExactly(
                inspect(portA),
                "docker ps --filter publish=" + portB + " -q",
                "docker rm -f site-" + portB,
                run(portB, "v1.36"),
                "nginx -s reload",
                "docker stop site-" + portA);
    }

    @Test
    void ancienMaitreSansRoute_ordreSeul() throws IOException {
        enPlace("v1.35");
        reponseCible.set(new Reponse(403, "{\"error\":\"interdit\"}"));
        ordreMaitre("v1.36");
        demarrerSante(portB);

        reveil.demanderCycle();

        // Comportement d'avant : l'ordre seul fait foi, sans lecture de la version en place.
        assertThat(docker.commandes).containsExactly(
                "docker ps --filter publish=" + portB + " -q",
                "docker rm -f site-" + portB,
                run(portB, "v1.36"),
                "nginx -s reload",
                "docker stop site-" + portA);
        assertThat(Files.readString(upstream)).contains("server 127.0.0.1:" + portB + ";");
    }

    @Test
    void maitreArrete_aucuneExceptionNiCommande() {
        enPlace("v1.35");
        cibleMaitre("v1.36");
        maitre.stop(0);
        docker.commandes.clear();

        reveil.demanderCycle();

        assertThat(docker.commandes).isEmpty();
    }

    @Test
    void rechargementNginxEnEchec_upstreamRestaure_nouvelleInstanceArretee() throws IOException {
        enPlace("v1.35");
        cibleMaitre("v1.36");
        demarrerSante(portB);
        docker.codeReload = 1;

        reveil.demanderCycle();

        assertThat(docker.commandes).containsExactly(
                inspect(portA),
                "docker ps --filter publish=" + portB + " -q",
                "docker rm -f site-" + portB,
                run(portB, "v1.36"),
                "nginx -s reload",
                "docker stop id-site-" + portB);
        assertThat(Files.readString(upstream)).contains("server 127.0.0.1:" + portA + ";");
        assertThat(docker.enMarche("site-" + portA)).isTrue();
    }

    // ------------------------------------------------------------------ aides

    private void enPlace(String version) {
        docker.creer("site-" + portA, portA, "ghcr.io/" + OWNER + "/site:" + version);
    }

    private void cibleMaitre(String version) {
        reponseCible.set(new Reponse(200, "{\"version\":\"" + version + "\"}"));
    }

    private void ordreMaitre(String version) {
        reponseOrdre.set(new Reponse(200, "{\"version\":\"" + version + "\"}"));
    }

    private String inspect(int port) {
        return "docker inspect --type container --format {{.State.Running}} {{.Config.Image}} site-" + port;
    }

    private String run(int port, String version) {
        return "docker run --name site-" + port + " --restart unless-stopped -d -p 127.0.0.1:" + port
                + ":8080 ghcr.io/" + OWNER + "/site:" + version;
    }

    private void ecrireUpstream(int port) throws IOException {
        Files.writeString(upstream, "upstream site_actif {\n    server 127.0.0.1:" + port + ";\n}\n");
    }

    private void repondre(HttpExchange echange, Reponse reponse) throws IOException {
        synchronized (clesRecues) {
            clesRecues.add(echange.getRequestHeaders().getFirst("X-Licence-Api-Key"));
        }
        byte[] octets = reponse.corps().getBytes(StandardCharsets.UTF_8);
        echange.getResponseHeaders().add("Content-Type", "application/json");
        echange.sendResponseHeaders(reponse.code(), octets.length);
        try (OutputStream sortie = echange.getResponseBody()) {
            sortie.write(octets);
        }
    }

    private void demarrerSante(int port) throws IOException {
        sante = HttpServer.create(new InetSocketAddress("localhost", port), 0);
        sante.createContext("/actuator/health", echange -> {
            byte[] octets = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            echange.getResponseHeaders().add("Content-Type", "application/json");
            echange.sendResponseHeaders(200, octets.length);
            try (OutputStream sortie = echange.getResponseBody()) {
                sortie.write(octets);
            }
        });
        sante.start();
    }

    private static int portLibre() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    /** Horloge dont l'instant est avance a la main : aucune dependance au temps reel. */
    static final class HorlogeReglable extends Clock {
        private Instant instant;

        HorlogeReglable(Instant depart) {
            this.instant = depart;
        }

        void avancer(Duration duree) {
            instant = instant.plus(duree);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    /**
     * Doublure du seul point de contact avec le systeme : enregistre chaque commande et tient un
     * etat minimal de conteneurs (nom, port publie, image, en marche).
     */
    static final class ExecuteurSimule implements CommandeExecuteur {

        private record Conteneur(int port, String image, boolean enMarche) {}

        final List<String> commandes = new ArrayList<>();
        private final Map<String, Conteneur> conteneurs = new LinkedHashMap<>();
        volatile int codeReload = 0;

        void creer(String nom, int port, String image) {
            conteneurs.put(nom, new Conteneur(port, image, true));
        }

        boolean enMarche(String nom) {
            Conteneur c = conteneurs.get(nom);
            return c != null && c.enMarche();
        }

        @Override
        public synchronized ResultatCommande executer(List<String> commande) {
            commandes.add(String.join(" ", commande));
            if (commande.get(0).equals("nginx")) {
                return new ResultatCommande(codeReload, "", codeReload == 0 ? "" : "reload refuse");
            }
            String dernier = commande.get(commande.size() - 1);
            switch (commande.get(1)) {
                case "inspect" -> {
                    Conteneur c = conteneurs.get(dernier);
                    if (c == null) {
                        return new ResultatCommande(1, "", "No such container");
                    }
                    return new ResultatCommande(0, c.enMarche() + " " + c.image() + "\n", "");
                }
                case "ps" -> {
                    int port = Integer.parseInt(commande.get(3).substring("publish=".length()));
                    StringBuilder sortie = new StringBuilder();
                    conteneurs.forEach((nom, c) -> {
                        if (c.port() == port && c.enMarche()) {
                            sortie.append("id-").append(nom).append('\n');
                        }
                    });
                    return new ResultatCommande(0, sortie.toString(), "");
                }
                case "rm" -> {
                    conteneurs.keySet().removeIf(nom -> nom.equals(dernier) || ("id-" + nom).equals(dernier));
                    return new ResultatCommande(0, dernier + "\n", "");
                }
                case "run" -> {
                    String nom = commande.get(commande.indexOf("--name") + 1);
                    String mapping = commande.get(commande.indexOf("-p") + 1);
                    int port = Integer.parseInt(mapping.split(":")[1]);
                    conteneurs.put(nom, new Conteneur(port, dernier, true));
                    return new ResultatCommande(0, "id-" + nom + "\n", "");
                }
                case "stop" -> {
                    conteneurs.replaceAll((nom, c) ->
                            nom.equals(dernier) || ("id-" + nom).equals(dernier)
                                    ? new Conteneur(c.port(), c.image(), false)
                                    : c);
                    return new ResultatCommande(0, dernier + "\n", "");
                }
                default -> throw new IllegalStateException("commande inattendue : " + commande);
            }
        }
    }
}
