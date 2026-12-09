package com.logicielpourtous.site.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Cookie de session : l'attribut SameSite vient du fichier de configuration embarque dans l'image
 * (application.properties.example). Le test lit ce fichier, demarre un vrai serveur avec la valeur lue et
 * verifie l'en-tete Set-Cookie du cookie de session.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CookieSessionSameSiteTest {

    private static final String CLE = "server.servlet.session.cookie.same-site";
    private static final Path FICHIER = Path.of("src/main/resources/application.properties.example");

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void sameSiteDuFichierEmbarque(DynamicPropertyRegistry registry) {
        registry.add(CLE, () -> lireFichierEmbarque().getProperty(CLE));
    }

    @Test
    void fichierEmbarqueDemandeLax() {
        assertThat(lireFichierEmbarque().getProperty(CLE)).isEqualToIgnoringCase("lax");
    }

    @Test
    void cookieDeSessionPorteSameSiteLax() throws Exception {
        HttpResponse<String> reponse = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/login")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        List<String> cookies = reponse.headers().allValues("Set-Cookie");
        String session = cookies.stream().filter(c -> c.startsWith("JSESSIONID=")).findFirst().orElse(null);
        assertThat(session).as("cookie de session dans " + cookies).isNotNull();
        assertThat(session).containsIgnoringCase("SameSite=Lax");
    }

    @Test
    void cookieSeSouvenirDeMoiPorteSameSiteLax() throws Exception {
        // La deconnexion efface le cookie « se souvenir de moi » : Tomcat ecrit alors ce cookie avec ses attributs.
        HttpResponse<String> reponse = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/logout"))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        List<String> cookies = reponse.headers().allValues("Set-Cookie");
        String seSouvenir = cookies.stream().filter(c -> c.startsWith("remember-me=")).findFirst().orElse(null);
        assertThat(seSouvenir).as("cookie se souvenir de moi dans " + cookies).isNotNull();
        assertThat(seSouvenir).containsIgnoringCase("SameSite=Lax");
    }

    private static Properties lireFichierEmbarque() {
        Properties proprietes = new Properties();
        try (Reader lecteur = Files.newBufferedReader(FICHIER, StandardCharsets.UTF_8)) {
            proprietes.load(lecteur);
        } catch (IOException e) {
            throw new IllegalStateException("Lecture impossible de " + FICHIER, e);
        }
        return proprietes;
    }
}
