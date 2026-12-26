package com.logicielpourtous.site.features.theme;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.logicielpourtous.site.features.commun.ModeAffichageCompte;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Mode d'affichage de la requete courante, expose aux gabarits sous {@code @themeMode.valeur()}.
 *
 * <p>Priorite : cookie {@code mode-affichage} valant exactement {@code clair}, {@code sombre} ou {@code auto} ;
 * sinon la preference du compte connecte ; sinon le defaut du site. Le resultat est toujours {@code light},
 * {@code dark} ou {@code auto} : aucune valeur du cookie n'est jamais reprise telle quelle. Ne leve jamais ; repli
 * {@code light}.
 */
@Component("themeMode")
public class ThemeMode {

    /** Nom du cookie ecrit par le navigateur (pose cote client, lisible par le serveur pour eviter tout clignotement). */
    public static final String COOKIE = "mode-affichage";

    private static final String ATTRIBUT_REQUETE = ThemeMode.class.getName() + ".valeur";
    private static final Logger log = LoggerFactory.getLogger(ThemeMode.class);

    private final ThemeService theme;
    private final ModeAffichageCompte compte;

    public ThemeMode(ThemeService theme, ModeAffichageCompte compte) {
        this.theme = theme;
        this.compte = compte;
    }

    /** @return {@code "light"}, {@code "dark"} ou {@code "auto"} ; jamais d'exception. */
    public String valeur() {
        try {
            RequestAttributes attributs = RequestContextHolder.getRequestAttributes();
            if (attributs instanceof ServletRequestAttributes sra) {
                // Calcule une seule fois par requete (le gabarit l'appelle plusieurs fois).
                Object memo = sra.getRequest().getAttribute(ATTRIBUT_REQUETE);
                if (memo instanceof String s) {
                    return s;
                }
                String v = resoudre(sra.getRequest());
                sra.getRequest().setAttribute(ATTRIBUT_REQUETE, v);
                return v;
            }
            return "light";
        } catch (RuntimeException e) {
            log.debug("Mode d'affichage indisponible, repli sur clair", e);
            return "light";
        }
    }

    /**
     * Choix a mettre en avant dans le controle de la barre : {@code "clair"}, {@code "sombre"} ou {@code "auto"}
     * (meme resolution que {@link #valeur()}, sans changer celle-ci). Ne leve jamais ; repli {@code "auto"}.
     */
    public String choixAffiche() {
        try {
            if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes)) {
                return "auto";
            }
            return switch (valeur()) {
                case "light" -> "clair";
                case "dark" -> "sombre";
                default -> "auto";
            };
        } catch (RuntimeException e) {
            return "auto";
        }
    }

    private String resoudre(HttpServletRequest requete) {
        String choisi = depuisCookie(requete);
        if (choisi == null) {
            try {
                choisi = valide(compte.preferenceDuCompteCourant());
            } catch (RuntimeException e) {
                log.debug("Preference du compte illisible, defaut du site", e);
            }
        }
        if (choisi == null) {
            choisi = valide(theme.modeParDefaut());
        }
        return traduire(choisi);
    }

    private static String depuisCookie(HttpServletRequest requete) {
        Cookie[] cookies = requete.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (COOKIE.equals(c.getName())) {
                return valide(c.getValue());
            }
        }
        return null;
    }

    /** @return la valeur si elle vaut exactement {@code clair}, {@code sombre} ou {@code auto}, sinon {@code null} */
    private static String valide(String v) {
        return v != null && ModeAffichageCompte.VALEURS.contains(v) ? v : null;
    }

    private static String traduire(String v) {
        if (v == null) {
            return "light";
        }
        return switch (v) {
            case "sombre" -> "dark";
            case "auto" -> "auto";
            default -> "light";
        };
    }
}
