package com.logicielpourtous.site.features.theme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ThemeParDefautFichierTest {

    private static ThemeParDefautFichier depuis(String texte) {
        return new ThemeParDefautFichier(new ByteArrayInputStream(texte.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void fichierLivreContientToutesLesClesAvecDesValeursValides() {
        Map<String, String> v = new ThemeParDefautFichier().valeurs();
        assertThat(v.keySet()).containsExactlyInAnyOrderElementsOf(ThemeValeurs.cles());
        v.forEach((c, val) -> ThemeValeurs.validerDefaut(c, val));
    }

    @Test
    void fichierLivreContientLes44Cles() {
        Map<String, String> v = new ThemeParDefautFichier().valeurs();
        assertThat(v).hasSize(44).containsKeys("couleur-surface", "mode-defaut");
        assertThat(v.keySet()).containsAll(ThemeValeurs.clesSombres());
        assertThat(v.get("couleur-surface")).isEqualTo("#ffffff");
        assertThat(v.get("mode-defaut")).isEqualTo("clair");
        assertThat(v.get("tuile-fond")).isEqualTo("ref:couleur-surface");
        assertThat(v.get("sombre-tuile-fond")).isEqualTo("ref:sombre-couleur-surface");
    }

    /** Luminance relative WCAG d'une couleur #rrggbb. */
    private static double luminance(String hex) {
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) {
            double x = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            c[i] = x <= 0.03928 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }

    private static double contraste(String a, String b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    /** Valeur effective d'une cle : une reference est suivie vers sa cible. */
    private static String effective(Map<String, String> v, String cle) {
        String val = v.get(cle);
        return ThemeValeurs.estReference(val) ? v.get(ThemeValeurs.cibleReference(val)) : val;
    }

    @Test
    void paletteSombre_contrastesWcagAA() {
        Map<String, String> v = new ThemeParDefautFichier().valeurs();
        String texte = effective(v, "sombre-couleur-texte");
        assertThat(contraste(texte, effective(v, "sombre-couleur-fond"))).as("texte/fond").isGreaterThanOrEqualTo(4.5);
        assertThat(contraste(texte, effective(v, "sombre-couleur-surface"))).as("texte/surface").isGreaterThanOrEqualTo(4.5);
        assertThat(contraste(texte, effective(v, "sombre-tuile-fond"))).as("texte/tuile").isGreaterThanOrEqualTo(4.5);
        assertThat(contraste(texte, effective(v, "sombre-liste-entete-fond"))).as("texte/entete de liste").isGreaterThanOrEqualTo(4.5);
        assertThat(contraste(effective(v, "topbar-texte"), effective(v, "topbar-fond"))).as("barre claire").isGreaterThanOrEqualTo(4.5);
        assertThat(contraste(effective(v, "sombre-topbar-texte"), effective(v, "sombre-topbar-fond"))).as("barre sombre").isGreaterThanOrEqualTo(4.5);
        assertThat(contraste("#ffffff", effective(v, "sombre-bouton-primaire-fond"))).as("bouton primaire").isGreaterThanOrEqualTo(4.5);
        assertThat(contraste("#ffffff", effective(v, "sombre-fiche-statut-actif-fond"))).as("statut actif").isGreaterThanOrEqualTo(4.5);
        // les liens (couleur primaire) restent lisibles sur le fond et la surface sombres
        assertThat(contraste(effective(v, "sombre-couleur-primaire"), effective(v, "sombre-couleur-fond"))).as("lien/fond").isGreaterThanOrEqualTo(4.5);
        assertThat(contraste(effective(v, "sombre-couleur-primaire"), effective(v, "sombre-couleur-surface"))).as("lien/surface").isGreaterThanOrEqualTo(4.5);
    }

    /** Melange sRGB de deux couleurs #rrggbb ({@code part} de a, le reste de b), comme color-mix(in srgb, ...). */
    private static String melange(String a, double part, String b) {
        StringBuilder sb = new StringBuilder("#");
        for (int i = 0; i < 3; i++) {
            int x = Integer.parseInt(a.substring(1 + 2 * i, 3 + 2 * i), 16);
            int y = Integer.parseInt(b.substring(1 + 2 * i, 3 + 2 * i), 16);
            sb.append(String.format("%02x", Math.round(x * part + y * (1 - part))));
        }
        return sb.toString();
    }

    /**
     * Les boutons de mode sont dans un menu deroulant dont le fond est la surface : texte = couleur-texte (normal et
     * survol a 92 % surface / 8 % texte), bouton enfonce = texte blanc sur le fond du bouton principal.
     */
    @Test
    void boutonsDeMode_contrastesWcagAA_dansLesDeuxPalettes() {
        Map<String, String> v = new ThemeParDefautFichier().valeurs();
        for (String prefixe : new String[] {"", "sombre-"}) {
            String surface = effective(v, prefixe + "couleur-surface");
            String texte = effective(v, prefixe + "couleur-texte");
            String survol = melange(surface, 0.92, texte);
            String palette = prefixe.isEmpty() ? "claire" : "sombre";
            assertThat(contraste(texte, surface)).as(palette + " : normal").isGreaterThanOrEqualTo(4.5);
            assertThat(contraste(texte, survol)).as(palette + " : survol").isGreaterThanOrEqualTo(4.5);
            assertThat(contraste("#ffffff", effective(v, prefixe + "bouton-primaire-fond"))).as(palette + " : enfonce")
                    .isGreaterThanOrEqualTo(4.5);
        }
    }

    private static String complet(String cle, String valeurRemplacee) {
        Map<String, String> v = new LinkedHashMap<>(new ThemeParDefautFichier().valeurs());
        if (valeurRemplacee == null) {
            v.remove(cle);
        } else {
            v.put(cle, valeurRemplacee);
        }
        StringBuilder sb = new StringBuilder();
        v.forEach((c, val) -> sb.append(c).append('=').append(val).append('\n'));
        return sb.toString();
    }

    @Test
    void defautInvalideFaitEchouerLeDemarrage() {
        assertThatThrownBy(() -> depuis(complet("couleur-fond", "red;}body{display:none")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("couleur-fond")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("body{"));
    }

    @Test
    void cleManquanteOuInconnueFaitEchouerLeDemarrage() {
        assertThatThrownBy(() -> depuis(complet("couleur-fond", null))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> depuis(complet("couleur-fond", "#ffffff") + "inconnue=#ffffff\n"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void referenceVersCleInexistanteFaitEchouerLeDemarrage() {
        assertThatThrownBy(() -> depuis(complet("topbar-fond", "ref:nexistepas"))).isInstanceOf(IllegalStateException.class);
    }
}
