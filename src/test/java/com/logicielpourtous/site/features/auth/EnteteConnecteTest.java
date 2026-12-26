package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** La barre des pages connectees : sa marque mene a /accueil, aucun lien en dur vers /intra ni /espace. */
class EnteteConnecteTest {

    @Test
    void barreDuSocle_aucunLienEnDurVersIntraNiEspace() throws Exception {
        for (String gabarit : new String[] { "templates/socle/fragments/topbar.html", "templates/mon-compte.html" }) {
            String html = new String(new ClassPathResource(gabarit).getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
            // /intra et /espace ne font que renvoyer a /accueil ; l'acces passe par le menu « Espaces ».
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
