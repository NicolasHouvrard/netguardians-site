package com.logicielpourtous.site.features.theme;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** Garde-fou de derive : socle.css et les cles du theme doivent rester alignes. */
class ThemeSocleCssTest {

    /** Les trois reglages a choix ne sont pas des variables CSS : ils sont consommes via les variables DERIVEES (ThemeValeurs.variablesDerivees). */
    private static final Set<String> CLES_SANS_USAGE_CSS = Set.of(
            "liste-densite", "liste-lignes-alternees", "fiche-statut-style");

    /**
     * Cles ajoutees par le chantier des themes clair et sombre. Les cles {@code sombre-*} ne sont jamais des variables
     * CSS sous leur nom : le bloc sombre de theme.css redefinit les variables de la cle claire. {@code mode-defaut} est
     * lu par le serveur. {@code couleur-surface} sera consommee par socle.css lors de la reprise des feuilles de style.
     */
    private static boolean sansUsageCssPourLInstant(String cle) {
        return cle.equals("mode-defaut") || cle.equals("couleur-surface") || cle.startsWith("sombre-");
    }

    private static String socleCss() throws Exception {
        try (InputStream in = ThemeSocleCssTest.class.getResourceAsStream("/static/css/socle.css")) {
            assertThat(in).as("socle.css introuvable sur le classpath").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String barreCss() throws Exception {
        try (InputStream in = ThemeSocleCssTest.class.getResourceAsStream("/static/css/barre.css")) {
            assertThat(in).as("barre.css introuvable sur le classpath").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String ressource(String chemin) throws Exception {
        try (InputStream in = ThemeSocleCssTest.class.getResourceAsStream(chemin)) {
            assertThat(in).as(chemin + " introuvable sur le classpath").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Set<String> variablesUtilisees(String css) {
        Matcher m = Pattern.compile("var\\(--socle-([a-z0-9-]+)").matcher(css);
        Set<String> noms = new LinkedHashSet<>();
        while (m.find()) {
            noms.add(m.group(1));
        }
        return noms;
    }

    @Test
    void toutesLesVariablesUtiliseesSontDesClesDuThemeOuDesVariablesDerivees() throws Exception {
        Set<String> permises = new LinkedHashSet<>(ThemeValeurs.cles());
        permises.addAll(ThemeValeurs.nomsVariablesDerivees());
        for (String nom : variablesUtilisees(socleCss())) {
            assertThat(permises).as("variable --socle-" + nom + " utilisee dans socle.css mais inconnue du theme").contains(nom);
        }
        for (String nom : variablesUtilisees(barreCss())) {
            assertThat(permises).as("variable --socle-" + nom + " utilisee dans barre.css mais inconnue du theme").contains(nom);
        }
    }

    @Test
    void barre_toutesLesReglesSontCadreesSousLaBarre() throws Exception {
        String css = barreCss().replaceAll("(?s)/\\*.*?\\*/", "");
        Matcher m = Pattern.compile("([^{}]+)\\{[^{}]*\\}").matcher(css);
        int regles = 0;
        while (m.find()) {
            regles++;
            for (String sel : m.group(1).split(",")) {
                String s = sel.trim();
                assertThat(s.matches("\\.socle-topbar(?:[\\s.:>+~\\[].*)?") || s.matches("body\\.avec-barre(?:[\\s.:>+~\\[].*)?"))
                        .as("selecteur non cadre sous la barre dans barre.css : " + s).isTrue();
            }
        }
        assertThat(regles).isGreaterThan(5);
    }

    @Test
    void chaqueCleDuThemeEstConsommeeOuExplicitementExemptee() throws Exception {
        Set<String> utilisees = variablesUtilisees(socleCss());
        utilisees.addAll(variablesUtilisees(barreCss()));
        for (String cle : ThemeValeurs.cles()) {
            if (!CLES_SANS_USAGE_CSS.contains(cle) && !sansUsageCssPourLInstant(cle)) {
                assertThat(utilisees).as("la cle de theme --socle-" + cle + " n'est utilisee nulle part dans socle.css ni barre.css").contains(cle);
            }
        }
        for (String nom : ThemeValeurs.nomsVariablesDerivees()) {
            assertThat(utilisees).as("la variable derivee --socle-" + nom + " n'est utilisee nulle part").contains(nom);
        }
    }

    @Test
    void socleCssNeDefinitAucuneVariableDuThemeEtLesPolicesSontRelatives() throws Exception {
        String css = socleCss();
        assertThat(css).doesNotContain("--socle-couleur-primaire:").doesNotContain("--socle-primaire");
        assertThat(css).doesNotContain("url('/css/fonts/").doesNotContain("@font-face");
    }

    @Test
    void pontTheme_variablesDuThemeSeulement() throws Exception {
        Set<String> permises = new LinkedHashSet<>(ThemeValeurs.cles());
        permises.addAll(ThemeValeurs.nomsVariablesDerivees());
        Set<String> utilisees = variablesUtilisees(ressource("/static/css/pont-theme.css"));
        assertThat(utilisees).isNotEmpty();
        for (String nom : utilisees) {
            assertThat(permises).as("variable --socle-" + nom + " utilisee dans pont-theme.css mais inconnue du theme").contains(nom);
        }
    }

    @Test
    void pontTheme_toutesLesReglesSousLeCorpsAvecBarre() throws Exception {
        String css = ressource("/static/css/pont-theme.css").replaceAll("(?s)/\\*.*?\\*/", "");
        Matcher m = Pattern.compile("([^{}]+)\\{[^{}]*\\}").matcher(css);
        int regles = 0;
        while (m.find()) {
            regles++;
            for (String sel : m.group(1).split(",(?![^(]*\\))")) {
                String s = sel.trim();
                assertThat(s.matches("body\\.avec-barre(?:[\\s.:>+~\\[].*)?"))
                        .as("selecteur non cadre sous body.avec-barre dans pont-theme.css : " + s).isTrue();
            }
        }
        assertThat(regles).isGreaterThan(1);
        assertThat(css).as("couleur des liens posee directement")
                .containsPattern("body\\.avec-barre a:where\\(:not\\([^{]*\\.btn[^{]*\\.socle-topbar \\*\\)\\)\\s*\\{[^}]*color:\\s*var\\(--socle-couleur-primaire")
                .containsPattern(":hover\\s*\\{[^}]*color-mix");
        for (String variable : new String[] {"--bs-body-font-family", "--bs-body-font-size", "--bs-body-color", "--bs-body-bg",
                "--bs-border-color", "--bs-border-radius", "--bs-link-color", "--bs-btn-bg", "--bs-btn-border-color",
                "--bs-btn-hover-bg", "--bs-btn-hover-border-color", "--bs-btn-active-bg", "--bs-btn-border-radius"}) {
            assertThat(css).as("variable Bootstrap non reglee : " + variable).contains(variable + ":");
        }
    }

    @Test
    void polices_lesSixFontFaceSontDansPolicesCss_etPlusDansSocleCss() throws Exception {
        String polices = ressource("/static/css/polices.css");
        assertThat(socleCss()).doesNotContain("@font-face");
        Matcher m = Pattern.compile("@font-face\\s*\\{[^}]*url\\('(fonts/[^']+)'\\)").matcher(polices);
        int n = 0;
        while (m.find()) {
            n++;
            assertThat(ThemeSocleCssTest.class.getResource("/static/css/" + m.group(1)))
                    .as("fichier de police manquant : " + m.group(1)).isNotNull();
        }
        assertThat(n).isEqualTo(6);
        assertThat(polices.split("@font-face", -1).length - 1).isEqualTo(6);
    }
}
