package com.logicielpourtous.site.features.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import com.logicielpourtous.site.features.theme.ThemeValeurs;

/**
 * Les barres secondaires (intra, espace) et le menu d'administration doivent reprendre les couleurs du theme
 * d'Apparence, sans couleur sombre ecrite en dur qui ne serait pas une valeur de repli.
 */
class BarresSecondairesThemeTest {

    private static final List<String> GABARITS = List.of("intra-layout.html", "admin-layout.html", "espace-layout.html");
    private static final List<String> COULEURS_SOMBRES = List.of("#0f172a", "#1a1a2e", "#1e293b");

    private static String lire(String gabarit) throws Exception {
        return new String(new ClassPathResource("templates/" + gabarit).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
    }

    @Test
    void chaqueGabarit_utiliseLesVariablesDuTheme() throws Exception {
        for (String gabarit : GABARITS) {
            String html = lire(gabarit);
            assertThat(html).as(gabarit).contains("var(--socle-topbar-fond").contains("var(--socle-topbar-texte");
        }
    }

    @Test
    void plusAucuneCouleurSombreEnDurSansVarianteDuTheme() throws Exception {
        List<String> fautes = new ArrayList<>();
        for (String gabarit : GABARITS) {
            String[] lignes = lire(gabarit).split("\n", -1);
            for (int i = 0; i < lignes.length; i++) {
                for (String couleur : COULEURS_SOMBRES) {
                    int pos = lignes[i].toLowerCase().indexOf(couleur);
                    while (pos >= 0) {
                        if (!estValeurDeRepli(lignes[i], pos) && !estSuivieDUneVarianteThemee(lignes, i)) {
                            fautes.add(gabarit + ":" + (i + 1) + " " + lignes[i].trim());
                        }
                        pos = lignes[i].toLowerCase().indexOf(couleur, pos + 1);
                    }
                }
            }
        }
        assertThat(fautes).as("couleurs sombres en dur sans variante du theme").isEmpty();
    }

    /** Vrai si la couleur situee a la position donnee est le repli d'un var(--socle-xxx, #couleur). */
    private static boolean estValeurDeRepli(String ligne, int pos) {
        return Pattern.compile("var\\(--socle-[a-z0-9-]+,\\s*$").matcher(ligne.substring(0, pos)).find();
    }

    /** Vrai si la ligne suivante declare la meme propriete avec une variable --socle-. */
    private static boolean estSuivieDUneVarianteThemee(String[] lignes, int i) {
        Matcher m = Pattern.compile("^\\s*([a-z-]+)\\s*:").matcher(lignes[i]);
        if (!m.find() || i + 1 >= lignes.length) {
            return false;
        }
        Matcher suivante = Pattern.compile("^\\s*([a-z-]+)\\s*:(.*)$").matcher(lignes[i + 1]);
        return suivante.find() && suivante.group(1).equals(m.group(1)) && suivante.group(2).contains("var(--socle-");
    }

    @Test
    void variablesUtiliseesSontDesClesDuTheme() throws Exception {
        List<String> permises = ThemeValeurs.cles();
        for (String gabarit : GABARITS) {
            Matcher m = Pattern.compile("var\\(--socle-([a-z0-9-]+)").matcher(lire(gabarit));
            while (m.find()) {
                assertThat(permises).as(gabarit + " : --socle-" + m.group(1) + " inconnue du theme")
                        .contains(m.group(1));
            }
        }
    }

    @Test
    void lesTextesEnLigneNeSontPlusEnBlancEnDur() throws Exception {
        String html = lire("intra-layout.html");
        assertThat(Pattern.compile("style=\"[^\"]*rgba\\(255,\\s*255,\\s*255").matcher(html).find())
                .as("style en ligne avec du blanc translucide").isFalse();
    }
}
