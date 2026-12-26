package com.logicielpourtous.site.features.theme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.Cookie;

import com.logicielpourtous.site.features.commun.ModeAffichageCompte;

/** Resolution du mode d'affichage de la requete : cookie valide, puis compte, puis defaut du site. */
class ThemeModeTest {

    private final ThemeService theme = mock(ThemeService.class);
    private final ModeAffichageCompte compte = mock(ModeAffichageCompte.class);
    private final ThemeMode mode = new ThemeMode(theme, compte);

    @AfterEach
    void nettoyer() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void requete(String cookie) {
        MockHttpServletRequest r = new MockHttpServletRequest();
        if (cookie != null) {
            r.setCookies(new Cookie("mode-affichage", cookie));
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(r));
    }

    @Test
    void cookieSombre_l_emporteSurLeCompteClair() {
        requete("sombre");
        when(compte.preferenceDuCompteCourant()).thenReturn("clair");
        when(theme.modeParDefaut()).thenReturn("clair");
        assertThat(mode.valeur()).isEqualTo("dark");
    }

    @Test
    void cookieInvalide_estIgnore_etLeCompteDonneLeMode() {
        requete("bleu");
        when(compte.preferenceDuCompteCourant()).thenReturn("sombre");
        when(theme.modeParDefaut()).thenReturn("clair");
        assertThat(mode.valeur()).isEqualTo("dark");
    }

    @Test
    void sansCookie_personneConnecteeSansPreference_prendLeDefautDuSite() {
        requete(null);
        when(compte.preferenceDuCompteCourant()).thenReturn(null);
        when(theme.modeParDefaut()).thenReturn("sombre");
        assertThat(mode.valeur()).isEqualTo("dark");
    }

    @Test
    void visiteurAnonymeSansCookie_prendLeDefautDuSite() {
        requete(null);
        when(compte.preferenceDuCompteCourant()).thenReturn(null);
        when(theme.modeParDefaut()).thenReturn("clair");
        assertThat(mode.valeur()).isEqualTo("light");
    }

    @Test
    void defautAuto_donneAuto() {
        requete(null);
        when(theme.modeParDefaut()).thenReturn("auto");
        assertThat(mode.valeur()).isEqualTo("auto");
    }

    @Test
    void cookieAuto_donneAuto() {
        requete("auto");
        when(theme.modeParDefaut()).thenReturn("clair");
        assertThat(mode.valeur()).isEqualTo("auto");
    }

    @Test
    void erreurDeLecture_repliLight() {
        requete(null);
        when(compte.preferenceDuCompteCourant()).thenThrow(new IllegalStateException("base indisponible"));
        when(theme.modeParDefaut()).thenThrow(new IllegalStateException("theme indisponible"));
        assertThat(mode.valeur()).isEqualTo("light");
    }

    @Test
    void compteEnErreur_laissePasserLeDefautDuSite() {
        requete(null);
        when(compte.preferenceDuCompteCourant()).thenThrow(new IllegalStateException("base indisponible"));
        when(theme.modeParDefaut()).thenReturn("sombre");
        assertThat(mode.valeur()).isEqualTo("dark");
    }

    @Test
    void valeurDeCookieAvecCaracteresSpeciaux_estIgnoree() {
        for (String hostile : new String[] { "sombre\"><script>", "SOMBRE", " sombre", "sombre;x", "clair\n", "" }) {
            requete(hostile);
            when(compte.preferenceDuCompteCourant()).thenReturn(null);
            when(theme.modeParDefaut()).thenReturn("clair");
            assertThat(mode.valeur()).as(hostile).isEqualTo("light");
        }
    }

    @Test
    void sansRequete_repliLight() {
        RequestContextHolder.resetRequestAttributes();
        assertThat(mode.valeur()).isEqualTo("light");
    }

    @Test
    void valeurInattendueDuCompte_estIgnoree() {
        requete(null);
        when(compte.preferenceDuCompteCourant()).thenReturn("<b>");
        when(theme.modeParDefaut()).thenReturn("sombre");
        assertThat(mode.valeur()).isEqualTo("dark");
    }

    @Test
    void cookieAbsent_utiliseLeCompte() {
        requete(null);
        when(compte.preferenceDuCompteCourant()).thenReturn("sombre");
        when(theme.modeParDefaut()).thenReturn("clair");
        assertThat(mode.valeur()).isEqualTo("dark");
    }

    @Test
    void cookieNull_n_ignorePasLeCompteNiLeDefaut() {
        MockHttpServletRequest r = new MockHttpServletRequest();
        Cookie c = mock(Cookie.class);
        when(c.getName()).thenReturn("mode-affichage");
        when(c.getValue()).thenReturn(null);
        r.setCookies(c);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(r));
        when(compte.preferenceDuCompteCourant()).thenReturn("sombre");
        assertThat(mode.valeur()).isEqualTo("dark");
        // Sans compte : le defaut du site est utilise.
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(r));
        r.removeAttribute(ThemeMode.class.getName() + ".valeur");
        when(compte.preferenceDuCompteCourant()).thenReturn(null);
        when(theme.modeParDefaut()).thenReturn("auto");
        assertThat(mode.valeur()).isEqualTo("auto");
    }

    @Test
    void aucunLogDErreurSurLeCheminNormal() {
        // Le repli du catch journalise en debug : on capture ce logger au niveau debug, il doit rester muet.
        ch.qos.logback.classic.Logger journal = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(ThemeMode.class);
        ch.qos.logback.classic.Level avant = journal.getLevel();
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> liste = new ch.qos.logback.core.read.ListAppender<>();
        liste.start();
        journal.addAppender(liste);
        journal.setLevel(ch.qos.logback.classic.Level.DEBUG);
        try {
            requete(null);
            when(compte.preferenceDuCompteCourant()).thenReturn(null);
            when(theme.modeParDefaut()).thenReturn("clair");
            assertThat(mode.valeur()).isEqualTo("light");
            assertThat(liste.list).isEmpty();
        } finally {
            journal.detachAppender(liste);
            journal.setLevel(avant);
        }
    }

    @Test
    void choixAffiche_distingueLesTroisChoix() {
        requete("sombre");
        assertThat(mode.choixAffiche()).isEqualTo("sombre");
        RequestContextHolder.resetRequestAttributes();
        requete("clair");
        assertThat(mode.choixAffiche()).isEqualTo("clair");
        RequestContextHolder.resetRequestAttributes();
        requete("auto");
        assertThat(mode.choixAffiche()).isEqualTo("auto");
    }

    @Test
    void choixAffiche_horsRequete_repliSurAuto() {
        RequestContextHolder.resetRequestAttributes();
        assertThat(mode.choixAffiche()).isEqualTo("auto");
    }
}
