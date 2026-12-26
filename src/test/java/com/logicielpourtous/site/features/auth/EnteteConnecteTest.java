package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** L'en-tete des pages connectees : « Mon Espace » mene a /accueil. */
class EnteteConnecteTest {

    @Test
    void lienMonEspace_pointeVersAccueil() throws Exception {
        String html = new String(new ClassPathResource("templates/header/connected.html").getInputStream()
                .readAllBytes(), StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("<a\\b([^>]*)>(.*?)</a>", Pattern.DOTALL).matcher(html);
        int trouves = 0;
        while (m.find()) {
            if (m.group(2).contains("Mon Espace")) {
                trouves++;
                assertThat(m.group(1)).contains("href=\"/accueil\"").doesNotContain("href=\"/espace\"");
            }
        }
        assertThat(trouves).isGreaterThanOrEqualTo(1);
    }

    @Test
    void enteteEtMonCompte_unSeulLienVersAccueil_niIntraNiEspace() throws Exception {
        for (String gabarit : new String[] { "templates/header/connected.html", "templates/mon-compte.html" }) {
            String html = new String(new ClassPathResource(gabarit).getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
            // /intra est refuse aux roles ESN personnalises ; /intra et /espace ne font que renvoyer a /accueil.
            assertThat(html).as(gabarit).doesNotContain("href=\"/intra\"").doesNotContain("href=\"/espace\"")
                    .doesNotContain("Espace ESN").doesNotContain("Console Admin").contains("href=\"/accueil\"");
        }
    }

    @Test
    void marqueDeLaBarreDuSocle_pointeVersAccueil() throws Exception {
        String html = new String(new ClassPathResource("templates/socle/fragments/topbar.html").getInputStream()
                .readAllBytes(), StandardCharsets.UTF_8);
        // Le fragment « topbar » (écrans connectés) : sa marque mène à /accueil ; celle de « topbarPublique » mène à /.
        String connecte = html.substring(html.indexOf("th:fragment=\"topbar\""),
                html.indexOf("th:fragment=\"topbarPublique\""));
        Matcher m = Pattern.compile("<a\\b([^>]*socle-marque[^>]*)>").matcher(connecte);
        assertThat(m.find()).isTrue();
        assertThat(m.group(1)).contains("href=\"/accueil\"");
    }
}
