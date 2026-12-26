package com.logicielpourtous.site.features.theme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Service de theme sur la vraie base. La table des reglages est partagee : son contenu est sauvegarde avant
 * chaque test et remis a l'identique apres ; les lignes de journal du test sont supprimees.
 */
@SpringBootTest
class ThemeServiceTest {

    private static final long ADMIN_A = 910001L;
    private static final long ADMIN_B = 910002L;

    @Autowired private ThemeParDefautSource source;
    @Autowired private ThemeReglageRepository reglages;
    @Autowired private ThemeJournalRepository journal;
    @Autowired private JdbcTemplate jdbc;

    private ThemeService service;
    private Map<String, String> sauvegarde;

    /** Source simulee dont les valeurs peuvent changer entre deux appels. */
    private static class SourceMutable implements ThemeParDefautSource {
        final Map<String, String> valeurs = new HashMap<>();
        @Override public Map<String, String> valeurs() { return valeurs; }
    }

    @BeforeEach
    void preparer() {
        sauvegarde = new HashMap<>();
        jdbc.query("SELECT cle, valeur FROM theme_reglages", rs -> { sauvegarde.put(rs.getString(1), rs.getString(2)); });
        jdbc.update("DELETE FROM theme_reglages");
        service = new ThemeService(source, reglages, journal);
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("DELETE FROM theme_journal WHERE modifie_par IN (910001, 910002)");
        jdbc.update("DELETE FROM theme_reglages");
        sauvegarde.forEach((c, v) -> jdbc.update("INSERT INTO theme_reglages (cle, valeur) VALUES (?, ?)", c, v));
    }

    @Test
    void parDefautToutEstHerite() {
        Map<String, ThemeService.Etat> etat = service.reglages();
        assertThat(etat.keySet()).containsExactlyElementsOf(ThemeValeurs.cles());
        assertThat(etat.values()).allMatch(e -> e.origine() == ThemeService.Origine.HERITE);
    }

    @Test
    void definirEcritJournaliseEtPasseAModifie() {
        service.definir(ADMIN_A, "couleur-primaire", "#AABBCC");
        ThemeService.Etat e = service.reglages().get("couleur-primaire");
        assertThat(e.valeur()).isEqualTo("#aabbcc");
        assertThat(e.origine()).isEqualTo(ThemeService.Origine.MODIFIE);
        List<Map<String, Object>> lignes = jdbc.queryForList(
                "SELECT cle, ancienne_valeur, nouvelle_valeur, modifie_par FROM theme_journal WHERE modifie_par = 910001");
        assertThat(lignes).hasSize(1);
        assertThat(lignes.get(0)).containsEntry("cle", "couleur-primaire").containsEntry("ancienne_valeur", null)
                .containsEntry("nouvelle_valeur", "#aabbcc").containsEntry("modifie_par", ADMIN_A);
        service.definir(ADMIN_A, "couleur-primaire", "#112233");
        assertThat(jdbc.queryForObject(
                "SELECT ancienne_valeur FROM theme_journal WHERE nouvelle_valeur = '#112233' AND modifie_par = 910001", String.class))
                .isEqualTo("#aabbcc");
    }

    @Test
    void valeurInvalideNEcritNiReglageNiJournal() {
        assertThatThrownBy(() -> service.definir(ADMIN_A, "couleur-primaire", "red;}body{display:none"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.definir(ADMIN_A, "inconnue", "#ffffff")).isInstanceOf(IllegalArgumentException.class);
        assertThat(reglages.count()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM theme_journal WHERE modifie_par = 910001", Integer.class)).isZero();
    }

    @Test
    void reinitialiserRendLaValeurParDefautEtJournalise() {
        String defaut = service.reglages().get("couleur-fond").valeur();
        service.definir(ADMIN_A, "couleur-fond", "#010203");
        service.reinitialiser(ADMIN_B, "couleur-fond");
        ThemeService.Etat e = service.reglages().get("couleur-fond");
        assertThat(e.valeur()).isEqualTo(defaut);
        assertThat(e.origine()).isEqualTo(ThemeService.Origine.HERITE);
        assertThat(jdbc.queryForObject(
                "SELECT ancienne_valeur FROM theme_journal WHERE modifie_par = 910002 AND nouvelle_valeur IS NULL", String.class))
                .isEqualTo("#010203");
    }

    @Test
    void toutReinitialiserJournaliseUneLigneParReglageSupprime() {
        service.definir(ADMIN_A, "couleur-fond", "#010203");
        service.definir(ADMIN_A, "arrondi", "5");
        service.toutReinitialiser(ADMIN_B);
        assertThat(reglages.count()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM theme_journal WHERE modifie_par = 910002", Integer.class)).isEqualTo(2);
        assertThat(service.reglages().values()).allMatch(e -> e.origine() == ThemeService.Origine.HERITE);
    }

    @Test
    void sourceParDefautQuiChange_lesHeritesSuiventLesModifiesRestent() {
        SourceMutable simulee = new SourceMutable();
        simulee.valeurs.putAll(source.valeurs());
        ThemeService s = new ThemeService(simulee, reglages, journal);
        s.definir(ADMIN_A, "couleur-fond", "#010203");
        simulee.valeurs.put("couleur-fond", "#fefefe");
        simulee.valeurs.put("couleur-texte", "#0a0a0a");
        Map<String, ThemeService.Etat> etat = s.reglages();
        assertThat(etat.get("couleur-fond").valeur()).isEqualTo("#010203");
        assertThat(etat.get("couleur-texte").valeur()).isEqualTo("#0a0a0a");
        assertThat(etat.get("couleur-texte").origine()).isEqualTo(ThemeService.Origine.HERITE);
        assertThat(s.css()).contains("--socle-couleur-texte:#0a0a0a;").contains("--socle-couleur-fond:#010203;");
    }

    @Test
    void referenceRendueEnVar() {
        String css = service.css();
        assertThat(css).contains("--socle-topbar-fond:var(--socle-couleur-primaire);");
        assertThat(css).startsWith(":root{").endsWith("}\n");
    }

    @Test
    void referenceEffectiveSuitLaCible() {
        service.definir(ADMIN_A, "couleur-primaire", "#123456");
        ThemeService.Etat e = service.reglages().get("topbar-fond");
        assertThat(e.reference()).isEqualTo("couleur-primaire");
        assertThat(e.valeur()).isEqualTo("#123456");
    }

    private static final String BLOC_SOMBRE = ":root[data-bs-theme=dark]{\n";
    private static final Pattern LIGNE = Pattern.compile("--socle-([a-z0-9-]+):[A-Za-z0-9#(),.' \\-]+;");

    @Test
    void cssNeContientQueLesVariablesDeLaListe() {
        service.definir(ADMIN_A, "couleur-primaire", "#AABBCC");
        service.definir(ADMIN_A, "police", "roboto");
        String css = service.css();
        String entreBlocs = "}\n" + BLOC_SOMBRE;
        int coupure = css.indexOf(entreBlocs);
        assertThat(coupure).isPositive();
        String corpsClair = css.substring(":root{".length(), coupure);
        String corpsSombre = css.substring(coupure + entreBlocs.length(), css.length() - "}\n".length());
        List<String> cles = new ArrayList<>();
        for (String l : corpsClair.split("\n")) {
            if (l.isEmpty()) {
                continue;
            }
            Matcher m = LIGNE.matcher(l);
            assertThat(m.matches()).as(l).isTrue();
            cles.add(m.group(1));
        }
        List<String> attendues = new ArrayList<>(ThemeValeurs.cles());
        attendues.removeAll(ThemeValeurs.clesSombres());
        attendues.addAll(ThemeValeurs.nomsVariablesDerivees());
        assertThat(cles).containsExactlyElementsOf(attendues);
        List<String> clesSombres = new ArrayList<>();
        for (String l : corpsSombre.split("\n")) {
            if (l.isEmpty()) {
                continue;
            }
            Matcher m = LIGNE.matcher(l);
            assertThat(m.matches()).as(l).isTrue();
            clesSombres.add(m.group(1));
        }
        List<String> attenduesSombres = new ArrayList<>(ThemeValeurs.clesSombres().stream().map(ThemeValeurs::cleClaire).toList());
        attenduesSombres.add("liste-ligne-paire");
        assertThat(clesSombres).containsExactlyElementsOf(attenduesSombres);
        assertThat(css).doesNotContain("<").doesNotContain("url(").doesNotContain("@import").doesNotContain("/*");
    }

    @Test
    void valeurHostileEnBaseEstIgnoreeEtJamaisEmise() {
        // ligne ecrite hors du service (acces direct a la base) : le CSS n'emet jamais une valeur non validee
        jdbc.update("INSERT INTO theme_reglages (cle, valeur) VALUES ('couleur-fond', 'red;}a{x:url(1)')");
        String css = service.css();
        assertThat(css).doesNotContain("red").doesNotContain("url(").doesNotContain("}a{");
        assertThat(css).contains("--socle-couleur-fond:#");
        assertThat(service.reglages().get("couleur-fond").origine()).isEqualTo(ThemeService.Origine.HERITE);
    }

    @Test
    void aucuneValeurSaisieNePeutIntroduireDeSyntaxeCss() {
        String[] hostiles = {"#ffffff;}", "#ffffff}", "{#ffffff", "#ffffff<", "url(x)", "#fff;color:red", "5;}", "oui;}"};
        for (String h : hostiles) {
            for (String cle : List.of("couleur-primaire", "arrondi", "liste-densite", "police")) {
                assertThatThrownBy(() -> service.definir(ADMIN_A, cle, h)).isInstanceOf(IllegalArgumentException.class);
            }
        }
        String css = service.css();
        assertThat(css).doesNotContain("url(").doesNotContain("<");
        assertThat(css.chars().filter(c -> c == '{').count()).isEqualTo(2);
        assertThat(css.chars().filter(c -> c == '}').count()).isEqualTo(2);
    }

    @Test
    void sourceParDefautHostileServLeFichierVideSansJamaisLeRecopier() {
        SourceMutable simulee = new SourceMutable();
        simulee.valeurs.putAll(source.valeurs());
        simulee.valeurs.put("couleur-fond", "red;}body{display:none");
        ThemeService s = new ThemeService(simulee, reglages, journal);
        assertThat(s.css()).isEqualTo(":root{}\n");
        assertThat(s.versionCss()).isEqualTo("vide");
    }

    @Test
    void pannePendantLaLectureDesReglages_serviLesDefautsSeuls() {
        ThemeReglageRepository casse = org.mockito.Mockito.mock(ThemeReglageRepository.class);
        org.mockito.Mockito.when(casse.findAll()).thenThrow(new IllegalStateException("base indisponible"));
        ThemeService s = new ThemeService(source, casse, journal);
        String css = s.css();
        assertThat(css).startsWith(":root{\n").contains("--socle-couleur-primaire:#6d4c9f;");
        assertThat(css).isEqualTo(new ThemeService(source, reglages, journal).css());
    }

    @Test
    void chaqueChoixDonneSaVariableDerivee() {
        String[][] cas = {
            {"liste-densite", "compact", "--socle-liste-cellule-padding:.25rem .5rem;"},
            {"liste-densite", "normal", "--socle-liste-cellule-padding:.5rem .75rem;"},
            {"liste-densite", "aere", "--socle-liste-cellule-padding:.9rem 1rem;"},
            {"liste-lignes-alternees", "oui", "--socle-liste-ligne-paire:#f8f9fa;"},
            {"liste-lignes-alternees", "non", "--socle-liste-ligne-paire:transparent;"},
            {"fiche-statut-style", "chevron", "--socle-statut-rayon:0;\n--socle-statut-pointe:10px;"},
            {"fiche-statut-style", "pilule", "--socle-statut-rayon:999px;\n--socle-statut-pointe:0px;"},
        };
        for (String[] c : cas) {
            service.definir(ADMIN_A, c[0], c[1]);
            assertThat(service.css()).as(c[0] + "=" + c[1]).contains(c[2]);
            assertThat(service.css()).doesNotContain("calc(").doesNotContain("polygon(");
        }
    }

    @Test
    void choixInvalideEnBaseRetombeSurLaDeriveeDuDefaut() {
        jdbc.update("INSERT INTO theme_reglages (cle, valeur) VALUES ('liste-densite', 'enorme;}')");
        String css = service.css();
        assertThat(css).contains("--socle-liste-cellule-padding:.5rem .75rem;").doesNotContain("enorme");
    }

    @Test
    void versionCssChangeApresChaqueModification() {
        String v0 = service.versionCss();
        assertThat(service.versionCss()).isEqualTo(v0);
        service.definir(ADMIN_A, "couleur-fond", "#010203");
        String v1 = service.versionCss();
        assertThat(v1).isNotEqualTo(v0);
        service.definir(ADMIN_A, "couleur-fond", "#040506");
        String v2 = service.versionCss();
        assertThat(v2).isNotEqualTo(v1);
        service.reinitialiser(ADMIN_A, "couleur-fond");
        assertThat(service.versionCss()).isEqualTo(v0);
    }

    // ---------- deux blocs : palette claire puis palette sombre ----------

    @Test
    void themeCss_contientLesDeuxBlocsDansLOrdre() {
        String css = service.css();
        int clair = css.indexOf(":root{\n");
        int sombre = css.indexOf(BLOC_SOMBRE);
        assertThat(clair).isZero();
        assertThat(sombre).isGreaterThan(clair);
        assertThat(css.indexOf(":root{", 1)).isEqualTo(-1);
        assertThat(css.indexOf(BLOC_SOMBRE, sombre + 1)).isEqualTo(-1);
        assertThat(css).endsWith("}\n").doesNotContain("\"");
    }

    @Test
    void blocClair_neContientAucuneVariableSombre() {
        String css = service.css();
        assertThat(css).doesNotContain("--socle-sombre-").doesNotContain("var(--socle-sombre-");
        String clair = css.substring(0, css.indexOf(BLOC_SOMBRE));
        assertThat(clair).contains("--socle-couleur-surface:#ffffff;").contains("--socle-mode-defaut:clair;")
                .contains("--socle-tuile-fond:var(--socle-couleur-surface);");
    }

    @Test
    void blocSombre_redefinitLes13Couleurs() {
        String css = service.css();
        String sombre = css.substring(css.indexOf(BLOC_SOMBRE));
        for (String cs : ThemeValeurs.clesSombres()) {
            assertThat(sombre).contains("--socle-" + ThemeValeurs.cleClaire(cs) + ":");
        }
        assertThat(sombre).doesNotContain("--socle-sombre-").doesNotContain("--socle-mode-defaut")
                .contains("--socle-tuile-fond:var(--socle-couleur-surface);");
        assertThat(sombre.lines().filter(l -> l.startsWith("--socle-")).count()).isEqualTo(ThemeValeurs.clesSombres().size() + 1);
        // un réglage sombre modifié est publié sous le nom de la clé claire, uniquement dans le bloc sombre
        service.definir(ADMIN_A, "sombre-couleur-fond", "#0a0b0c");
        String css2 = service.css();
        assertThat(css2.substring(css2.indexOf(BLOC_SOMBRE))).contains("--socle-couleur-fond:#0a0b0c;");
        assertThat(css2.substring(0, css2.indexOf(BLOC_SOMBRE))).doesNotContain("#0a0b0c");
    }

    private static final String LIGNE_OK = "--socle-couleur-fond:#ffffff;\n";
    private static final String CLAIR_OK = ":root{\n" + LIGNE_OK + "}\n";
    private static final String SOMBRE_OK = BLOC_SOMBRE + LIGNE_OK + "}\n";

    @Test
    void sain_accepteLesDeuxBlocs_etRefuseUnTroisieme() {
        assertThat(ThemeService.sain(CLAIR_OK + SOMBRE_OK)).isTrue();
        assertThat(ThemeService.sain(CLAIR_OK + SOMBRE_OK + SOMBRE_OK)).isFalse();
        assertThat(ThemeService.sain(CLAIR_OK + SOMBRE_OK + CLAIR_OK)).isFalse();
        assertThat(ThemeService.sain(CLAIR_OK + CLAIR_OK)).isFalse();
        assertThat(ThemeService.sain(SOMBRE_OK + CLAIR_OK)).isFalse();
        assertThat(ThemeService.sain(CLAIR_OK)).isFalse();
        assertThat(ThemeService.sain(SOMBRE_OK)).isFalse();
        assertThat(ThemeService.sain(CLAIR_OK + BLOC_SOMBRE + "}\n")).isFalse();
    }

    @Test
    void sain_refuseUnSelecteurInattendu() {
        for (String sel : List.of(":root[onclick=x]{", ":root[data-bs-theme=light]{", ":root[data-bs-theme=\"dark\"]{",
                ":root[data-bs-theme=dark] a{", "body[data-bs-theme=dark]{", ":root[data-bs-theme=dark][x=y]{",
                ":root[data-bs-theme=dark]{x=1;")) {
            assertThat(ThemeService.sain(CLAIR_OK + sel + "\n" + LIGNE_OK + "}\n")).as(sel).isFalse();
        }
        // la validation d'une ligne de variable ne s'est pas relâchée : ni crochet ni égale dans une valeur
        assertThat(ThemeService.sain(CLAIR_OK + BLOC_SOMBRE + "--socle-couleur-fond:#fff[a];\n}\n")).isFalse();
        assertThat(ThemeService.sain(CLAIR_OK + BLOC_SOMBRE + "--socle-couleur-fond:a=b;\n}\n")).isFalse();
        assertThat(ThemeService.sain(CLAIR_OK + BLOC_SOMBRE + "--socle-couleur-fond:url(x);\n}\n")).isFalse();
        assertThat(ThemeService.sain(CLAIR_OK + BLOC_SOMBRE + "--socle-couleur-fond:#fff;/*x*/\n}\n")).isFalse();
    }

    @Test
    void reglageEnregistreSansLesNouvellesCles_reprendLesDefauts() {
        // thème enregistré avant ce chantier : uniquement des clés anciennes en base
        jdbc.update("INSERT INTO theme_reglages (cle, valeur) VALUES ('couleur-primaire', '#123456')");
        jdbc.update("INSERT INTO theme_reglages (cle, valeur) VALUES ('arrondi', '5')");
        Map<String, ThemeService.Etat> etat = service.reglages();
        for (String nouvelle : List.of("couleur-surface", "mode-defaut", "sombre-couleur-fond", "sombre-couleur-texte",
                "sombre-bouton-primaire-fond", "sombre-tuile-fond")) {
            assertThat(etat.get(nouvelle).origine()).as(nouvelle).isEqualTo(ThemeService.Origine.HERITE);
        }
        assertThat(etat.get("couleur-primaire").valeur()).isEqualTo("#123456");
        String css = service.css();
        assertThat(css).contains("--socle-couleur-primaire:#123456;").contains("--socle-couleur-surface:#ffffff;")
                .contains(BLOC_SOMBRE);
        assertThat(css.substring(css.indexOf(BLOC_SOMBRE))).contains("--socle-couleur-fond:" + etat.get("sombre-couleur-fond").valeur() + ";");
        assertThat(service.modeParDefaut()).isEqualTo("clair");
    }

    @Test
    void repliParDefaut_produitLesDeuxBlocs() {
        ThemeReglageRepository casse = org.mockito.Mockito.mock(ThemeReglageRepository.class);
        org.mockito.Mockito.when(casse.findAll()).thenThrow(new IllegalStateException("base indisponible"));
        String css = new ThemeService(source, casse, journal).css();
        assertThat(css).startsWith(":root{\n").contains("\n" + BLOC_SOMBRE).endsWith("}\n");
        assertThat(ThemeService.sain(css)).isTrue();
        assertThat(css).isEqualTo(service.css());
        assertThat(css.substring(css.indexOf(BLOC_SOMBRE))).contains("--socle-couleur-fond:");
    }

    @Test
    void modeParDefaut_suitLeReglage() {
        assertThat(service.modeParDefaut()).isEqualTo("clair");
        service.definir(ADMIN_A, "mode-defaut", "sombre");
        assertThat(service.modeParDefaut()).isEqualTo("sombre");
        service.definir(ADMIN_A, "mode-defaut", "auto");
        assertThat(service.modeParDefaut()).isEqualTo("auto");
        assertThat(service.css()).contains("--socle-mode-defaut:auto;");
    }

    @Test
    void modeParDefaut_repliClairSiLectureImpossible() {
        ThemeReglageRepository casse = org.mockito.Mockito.mock(ThemeReglageRepository.class);
        org.mockito.Mockito.when(casse.findAll()).thenThrow(new IllegalStateException("base indisponible"));
        assertThat(new ThemeService(source, casse, journal).modeParDefaut()).isEqualTo("clair");
        SourceMutable cassee = new SourceMutable();
        cassee.valeurs.putAll(source.valeurs());
        cassee.valeurs.put("mode-defaut", "bleu");
        assertThat(new ThemeService(cassee, reglages, journal).modeParDefaut()).isEqualTo("clair");
    }

    @Test
    void blocSombre_redefinitLaLigneDeListePaire() {
        String css = service.css(); // defaut : lignes alternees = oui
        String clair = css.substring(0, css.indexOf(BLOC_SOMBRE));
        String sombre = css.substring(css.indexOf(BLOC_SOMBRE));
        assertThat(clair).contains("--socle-liste-ligne-paire:#f8f9fa;");
        assertThat(sombre).contains("--socle-liste-ligne-paire:#222b3c;").doesNotContain("#f8f9fa");
        // les autres variables derivees ne dependent pas des couleurs : jamais repetees dans le bloc sombre
        assertThat(sombre).doesNotContain("--socle-liste-cellule-padding").doesNotContain("--socle-statut-");
        service.definir(ADMIN_A, "liste-lignes-alternees", "non");
        String css2 = service.css();
        assertThat(css2.substring(0, css2.indexOf(BLOC_SOMBRE))).contains("--socle-liste-ligne-paire:transparent;");
        assertThat(css2.substring(css2.indexOf(BLOC_SOMBRE))).contains("--socle-liste-ligne-paire:transparent;");
    }
}
