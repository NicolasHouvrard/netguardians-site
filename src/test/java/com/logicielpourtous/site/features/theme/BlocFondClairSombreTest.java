package com.logicielpourtous.site.features.theme;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * Le bloc d'appel a l'action d'une page publique garde un fond clair choisi par l'editeur : en mode sombre son texte
 * doit rester fonce (sinon texte clair sur fond clair).
 */
class BlocFondClairSombreTest {

    private static String ressource(String chemin) throws Exception {
        try (InputStream in = BlocFondClairSombreTest.class.getResourceAsStream(chemin)) {
            assertThat(in).as(chemin + " introuvable sur le classpath").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void leBlocCtaPorteLaClasseQuiFixeUnTexteFonceEnSombre() throws Exception {
        assertThat(ressource("/templates/public/page.html")).containsPattern("class=\"[^\"]*\\bbloc-fond-clair\\b[^\"]*\"\\s+th:style=\"'background-color:'");
        String css = ressource("/static/css/pont-theme.css");
        assertThat(css).contains("body.avec-barre .bloc-fond-clair:where(:root[data-bs-theme=dark] *)")
                .contains("body.avec-barre .bloc-fond-clair .text-muted:where(:root[data-bs-theme=dark] *)");
    }
}
