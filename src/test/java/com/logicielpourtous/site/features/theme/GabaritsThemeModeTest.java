package com.logicielpourtous.site.features.theme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import jakarta.servlet.http.Cookie;

/**
 * Chaque document HTML complet des gabarits porte {@code data-bs-theme} sur sa balise html et charge
 * {@code /js/mode.js} avant tout autre script de son {@code <head>}.
 *
 * <p>Regle d'un « document complet » (la meme que dans le rapport de la tache) : le fichier contient {@code <html} et
 * {@code <head}, ne contient pas {@code layout:decorate} (il herite alors de la balise html de son layout) et ne loge aucun
 * {@code th:fragment} dans son {@code <head>} (conteneur de fragments, jamais rendu comme page). {@code <head} s'entend
 * de la balise exacte (pas {@code <header}).
 */
@SpringBootTest
@AutoConfigureMockMvc
class GabaritsThemeModeTest {

    private static final Path RACINE = Path.of("src/main/resources/templates");

    /** Seul gabarit accepte avec la valeur fixe {@code light} : ses fonds clairs sont ecrits en dur dans la page. */
    private static final String PAGE_TOUJOURS_CLAIRE = "intra/images/picker.html";

    @Autowired private MockMvc mockMvc;

    private static final java.util.regex.Pattern HEAD = java.util.regex.Pattern.compile("<head[\\s>]");

    static boolean estDocumentComplet(String contenu) {
        java.util.regex.Matcher m = HEAD.matcher(contenu);
        if (!contenu.contains("<html") || !m.find() || contenu.contains("layout:decorate")) {
            return false;
        }
        // Un conteneur de fragments peut loger un fragment dans son <head> (ex. jeton.html) : pas une page.
        int fin = contenu.indexOf("</head>", m.start());
        String tete = fin < 0 ? contenu.substring(m.start()) : contenu.substring(m.start(), fin);
        return !tete.contains("th:fragment");
    }

    private static List<Path> documentsComplets() throws IOException {
        try (Stream<Path> s = Files.walk(RACINE)) {
            return s.filter(p -> p.toString().endsWith(".html")).filter(p -> {
                try {
                    return estDocumentComplet(Files.readString(p, StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }).sorted().collect(Collectors.toList());
        }
    }

    @Test
    void chaqueDocumentComplet_portelAttributEtChargeModeJsEnPremier() throws IOException {
        List<Path> documents = documentsComplets();
        String decouverte = documents.stream().map(p -> RACINE.relativize(p).toString().replace('\\', '/'))
                .collect(Collectors.joining(", "));
        // Les layouts connus doivent etre decouverts (garde contre une regle qui ne trouverait plus rien).
        assertThat(documents).as("documents decouverts : " + decouverte).hasSizeGreaterThanOrEqualTo(7);
        for (String attendu : List.of("layout.html", "intra-layout.html", "admin-layout.html", "espace-layout.html",
                "socle/layout.html", "change-password.html")) {
            assertThat(decouverte).as("documents decouverts").contains(attendu);
        }
        for (Path p : documents) {
            String c = Files.readString(p, StandardCharsets.UTF_8);
            String nom = RACINE.relativize(p).toString().replace('\\', '/');
            int html = c.indexOf("<html");
            String baliseHtml = c.substring(html, c.indexOf('>', html));
            if (nom.equals(PAGE_TOUJOURS_CLAIRE)) {
                // Fonds clairs ecrits en dur : la page reste en mode clair quel que soit le mode choisi.
                assertThat(baliseHtml).as(nom + " : valeur fixe light").contains("data-bs-theme=\"light\"");
            } else {
                assertThat(baliseHtml).as(nom + " : balise html (decouverte : " + decouverte + ")")
                        .contains("data-bs-theme=").contains("@themeMode.valeur()");
            }
            int head = c.indexOf("<head");
            int finHead = c.indexOf("</head>");
            String tete = c.substring(head, finHead);
            int mode = tete.indexOf("/js/mode.js");
            assertThat(mode).as(nom + " : mode.js dans le head").isGreaterThanOrEqualTo(0);
            int premierScript = tete.indexOf("<script");
            assertThat(tete.substring(premierScript, tete.indexOf('>', premierScript)))
                    .as(nom + " : premier script du head").contains("/js/mode.js").doesNotContain("defer")
                    .doesNotContain("async");
        }
    }

    @Test
    void rendu_cookieSombre_donneDark() throws Exception {
        String html = mockMvc.perform(get("/").cookie(new Cookie("mode-affichage", "sombre"))).andReturn()
                .getResponse().getContentAsString();
        assertThat(html).contains("data-bs-theme=\"dark\"").doesNotContain("data-mode=");
        assertThat(html.indexOf("/js/mode.js")).isPositive().isLessThan(html.indexOf("<script", html.indexOf("<head") + 1) + 40);
    }

    @Test
    void rendu_cookieAuto_donneLightEtDataModeAuto() throws Exception {
        String html = mockMvc.perform(get("/").cookie(new Cookie("mode-affichage", "auto"))).andReturn()
                .getResponse().getContentAsString();
        assertThat(html).contains("data-bs-theme=\"light\"").contains("data-mode=\"auto\"");
    }

    @Test
    void rendu_cookieHostile_neSortJamaisDansLeHtml() throws Exception {
        String html = mockMvc.perform(get("/").cookie(new Cookie("mode-affichage", "x\"onload=alert(1)")))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("data-bs-theme=\"light\"").doesNotContain("onload=alert");
    }

    @Test
    void pageDErreur_porteAussiLAttribut() throws Exception {
        // MockMvc ne rejoue pas l'aiguillage d'erreur du conteneur : on rend /error avec le code d'une 404.
        String html = mockMvc.perform(get("/error").requestAttr("jakarta.servlet.error.status_code", 404)
                .requestAttr("jakarta.servlet.error.request_uri", "/inconnu")
                .cookie(new Cookie("mode-affichage", "sombre"))).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("data-bs-theme=\"dark\"").contains("/js/mode.js");
    }
}
