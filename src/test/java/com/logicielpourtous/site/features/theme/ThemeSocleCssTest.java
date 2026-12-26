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
     * lu par le serveur (mode d'affichage initial), jamais par une feuille de style.
     */
    private static boolean sansUsageCssPourLInstant(String cle) {
        return cle.equals("mode-defaut") || cle.startsWith("sombre-");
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
        for (String nom : variablesUtilisees(ressource("/static/css/pont-theme.css"))) {
            assertThat(permises).as("variable --socle-" + nom + " utilisee dans pont-theme.css mais inconnue du theme").contains(nom);
        }
    }

    @Test
    void socleCss_plusDeBlancDePanneauEnDurHorsRepli() throws Exception {
        String css = socleCss().replaceAll("(?s)/\\*.*?\\*/", "");
        assertThat(verifierBlancsEnDur(css)).isGreaterThan(0);
        assertThat(css).contains("color-mix(in srgb, var(--socle-couleur-surface, #ffffff) 92%, var(--socle-couleur-texte, #000000))");
        assertThat(css).contains("var(--socle-liste-ligne-paire");
        assertThat(css).doesNotContain("nth-child(even) > * { background-color: color-mix");
    }

    @Test
    void barreCss_plusDeBlancEnDurHorsRepli() throws Exception {
        String css = barreCss().replaceAll("(?s)/\\*.*?\\*/", "");
        assertThat(verifierBlancsEnDur(css)).isGreaterThan(0);
        assertThat(css).contains("color-mix(in srgb, var(--socle-couleur-surface, #ffffff) 92%, var(--socle-couleur-texte, #000000))");
    }

    /** Chaque fond ecrit en dur doit etre suivi d'une declaration de fond qui le reprend depuis la surface du theme. */
    private static int verifierBlancsEnDur(String css) {
        Matcher m = Pattern.compile("([^;{}]*?)(#ffffff|#eef2f7|#e9ecef)\\s*;").matcher(css);
        int surfaces = 0;
        while (m.find()) {
            String declaration = m.group(0).trim();
            if (declaration.startsWith("color:") || declaration.contains("var(")) {
                continue; // texte clair sur fond colore, ou valeur de repli d'une variable
            }
            String suite = css.substring(m.end()).stripLeading();
            surfaces++;
            assertThat(suite).as("fond en dur sans declaration suivante themee : " + declaration)
                    .matches("(?s)(background(-color)?:[^;]*(var\\(--socle-couleur-surface|color-mix)[^;]*;).*");
        }
        return surfaces;
    }

    @Test
    void barre_boutonsDeModeDerivesDuTheme() throws Exception {
        String css = barreCss();
        assertThat(css).contains("color-mix(in srgb, var(--socle-topbar-texte, #ffffff) 15%, transparent)");
    }

    private static final String[] RACINES = {"body.avec-barre", "body.socle", ".apercu-socle"};

    @Test
    void pont_racinesAutorisees() throws Exception {
        String css = pontSansCommentaires();
        for (String racine : RACINES) {
            assertThat(css).as("racine absente : " + racine).contains(racine);
        }
    }

    @Test
    void pont_variablesBootstrapDeComposants_presentes() throws Exception {
        String css = ressource("/static/css/pont-theme.css");
        for (String v : new String[] {"--bs-card-bg", "--bs-card-cap-bg", "--bs-card-border-color", "--bs-table-bg",
                "--bs-table-color", "--bs-table-border-color", "--bs-table-striped-bg", "--bs-table-hover-bg",
                "--bs-modal-bg", "--bs-modal-color", "--bs-modal-border-color", "--bs-dropdown-bg", "--bs-dropdown-color",
                "--bs-dropdown-border-color", "--bs-dropdown-link-hover-bg", "--bs-list-group-bg", "--bs-list-group-color",
                "--bs-list-group-border-color", "--bs-secondary-color", "--bs-secondary-bg", "--bs-tertiary-bg"}) {
            assertThat(css).as("variable Bootstrap non reglee : " + v).contains(v + ":");
        }
        for (String champ : new String[] {".form-control", ".form-select"}) {
            assertThat(css).as("champ de formulaire non couvert : " + champ).contains(champ);
        }
    }

    @Test
    void pont_utilitairesEtRepli() throws Exception {
        String css = pontSansCommentaires();
        for (String u : new String[] {".bg-white", ".bg-light", ".text-muted"}) {
            Matcher m = Pattern.compile(Pattern.quote(u) + "[^{}]*\\{([^{}]*)\\}").matcher(css);
            assertThat(m.find()).as("utilitaire absent : " + u).isTrue();
            assertThat(m.group(1)).as("utilitaire " + u + " sans variable du theme").contains("var(--socle-couleur-");
            assertThat(m.group(1)).as("utilitaire " + u + " sans couleur de repli").containsPattern("#[0-9a-fA-F]{6}|rgba\\(");
        }
    }

    @Test
    void pont_textDark_nEstPlusRemplace() throws Exception {
        assertThat(pontSansCommentaires()).doesNotContain(".text-dark");
    }

    private static String pontSansCommentaires() throws Exception {
        return ressource("/static/css/pont-theme.css").replaceAll("(?s)/\\*.*?\\*/", "");
    }

    private static final String CONDITION_SOMBRE = ":where(:root[data-bs-theme=dark] *)";

    @Test
    void pont_ancienEcrans_composantsSeulementEnSombre() throws Exception {
        Matcher m = Pattern.compile("([^{}]+)\\{[^{}]*\\}").matcher(pontSansCommentaires());
        int composants = 0;
        while (m.find()) {
            for (String sel : m.group(1).split(",(?![^(]*\\))")) {
                String s = sel.trim();
                if (!s.startsWith("body.avec-barre")) {
                    continue;
                }
                boolean base = s.equals("body.avec-barre") || s.startsWith("body.avec-barre .btn")
                        || s.startsWith("body.avec-barre a:where(:not(");
                if (base) {
                    continue; // reglages de base du theme, valables dans les deux modes
                }
                composants++;
                assertThat(s).as("composant des anciens ecrans sans la condition de mode sombre : " + s).endsWith(CONDITION_SOMBRE);
            }
        }
        assertThat(composants).isGreaterThan(8);
    }

    @Test
    void pont_champs_neSurchargentPasLesEtats() throws Exception {
        Matcher m = Pattern.compile("([^{}]+)\\{([^{}]*)\\}").matcher(pontSansCommentaires());
        int regles = 0;
        while (m.find()) {
            String selecteurs = m.group(1);
            if (!selecteurs.matches("(?s).*\\.(form-control|form-select|input-group-text).*")) {
                continue;
            }
            regles++;
            for (String declaration : m.group(2).split(";")) {
                String d = declaration.trim();
                assertThat(d.isEmpty() || d.startsWith("--bs-")).as("propriete directe sur un champ de formulaire : " + d).isTrue();
            }
        }
        assertThat(regles).as("regle des champs absente").isGreaterThan(0);
        assertThat(pontSansCommentaires()).contains("--bs-body-bg:").contains("--bs-body-color:");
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
