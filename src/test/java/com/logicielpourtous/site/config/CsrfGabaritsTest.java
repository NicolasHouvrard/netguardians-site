package com.logicielpourtous.site.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Gabarits des ecrans proteges par {@link SecurityConfig#csrfCible()} : tout formulaire POST porte le jeton
 * ({@code th:action} ou champ {@code _csrf}), tout appel HTMX modifiant et tout fetch()/XMLHttpRequest modifiant
 * passe par le mecanisme commun (balises meta du fragment socle/fragments/jeton lues par socle.js, fonction
 * {@code socleEntetesJeton()} pour fetch). Les gabarits de TOUT le site qui visent un chemin couvert sont aussi
 * controles.
 */
class CsrfGabaritsTest {

    private static final Path GABARITS = Path.of("src/main/resources/templates");

    /** Gabarits des ecrans couverts (dossiers ou fichiers, relatifs a templates/). */
    private static final List<String> ECRANS_COUVERTS = List.of(
            "intra/users/", "intra/roles/", "intra/teams/", "intra/customers/", "intra/mail/", "intra/pages/",
            "intra/menu/", "intra/images/", "intra/settings/", "espace/", "feature/customers/", "feature/contacts/",
            "feature/role/", "mon-compte.html", "change-password.html");

    /** Gabarits de modules appeles a quitter le socle, situes dans un dossier couvert. */
    private static final List<String> ECRANS_EXCLUS = List.of(
            "espace/chat/", "espace/config.html", "espace/devices.html", "feature/customers/subscriptions/");

    /** Prefixes de chemins couverts par csrfCible() pour les ecrans de gestion. */
    private static final Pattern CHEMIN_COUVERT = Pattern.compile(
            "^/(intra/(users|roles|teams|customers|mail|pages|menu|images|settings/site)|admin/settings/roles|espace|mon-compte"
            + "|change-password)(/|$|\\?)");
    private static final Pattern CHEMIN_EXCLU = Pattern.compile(
            "^/(intra/customers/[^/]+/(requests|subscriptions)|espace/(chat|config|devices))");

    /** Layouts qui posent le jeton et chargent socle.js. */
    private static final List<String> LAYOUTS_AVEC_JETON = List.of(
            "intra-layout.html", "admin-layout.html", "espace-layout.html", "layout.html", "socle/layout.html");
    private static final String INCLUSION_JETON = "socle/fragments/jeton :: jeton";

    private static final Pattern FORMULAIRE = Pattern.compile("<form\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern METHODE = Pattern.compile("\\bmethod\\s*=\\s*[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern ACTION = Pattern.compile("(?:th:action|\\baction)\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern HTMX_MODIFIANT = Pattern.compile(
            "(?:th:|data-)?hx-(post|put|patch|delete)\\s*=\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern DECORATION = Pattern.compile("layout:decorate\\s*=\\s*\"~\\{([^}]+)}\"");
    private static final Pattern VERBE_MODIFIANT = Pattern.compile(
            "method\\s*:\\s*['\"](post|put|patch|delete)['\"]", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTMX_AJAX_MODIFIANT = Pattern.compile(
            "htmx\\.ajax\\s*\\(\\s*['\"](post|put|patch|delete)['\"]\\s*,\\s*([^,)]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FORMACTION = Pattern.compile("\\bformaction\\s*=", Pattern.CASE_INSENSITIVE);
    private static final Pattern FORMULAIRE_JS = Pattern.compile("createElement\\(\\s*['\"]form['\"]", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIEN_SUPPRESSION = Pattern.compile(
            "\\bhref\\s*=\\s*\"[^\"]*/(delete|remove)\\b[^\"]*\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern VERBE_OPTIONS = Pattern.compile("method\\s*:\\s*([^,}\\s]+)");
    private static final Pattern XHR_MODIFIANT = Pattern.compile(
            "\\.open\\s*\\(\\s*['\"](post|put|patch|delete)['\"]", Pattern.CASE_INSENSITIVE);

    @Test
    void layoutsPosentLeJetonEtChargentSocleJs() throws IOException {
        for (String layout : LAYOUTS_AVEC_JETON) {
            String src = lire(GABARITS.resolve(layout));
            boolean direct = src.contains("name=\"_csrf\"") && src.contains("name=\"_csrf_header\"")
                    && src.contains("/js/socle.js");
            assertThat(direct || src.contains(INCLUSION_JETON)).as(layout).isTrue();
        }
        String fragment = lire(GABARITS.resolve("socle/fragments/jeton.html"));
        assertThat(fragment).contains("name=\"_csrf\"").contains("name=\"_csrf_header\"").contains("/js/socle.js");
    }

    @Test
    void formulairesPostDesEcransCouvertsPortentLeJeton() throws IOException {
        List<String> fautes = new ArrayList<>();
        for (Path gabarit : gabarits()) {
            String rel = relatif(gabarit);
            String src = lire(gabarit);
            boolean ecranCouvert = couvert(rel);
            Matcher m = FORMULAIRE.matcher(src);
            while (m.find()) {
                String balise = m.group();
                Matcher methode = METHODE.matcher(balise);
                if (!methode.find() || !"post".equals(methode.group(1).toLowerCase(Locale.ROOT))) {
                    continue;
                }
                String cible = cible(balise);
                boolean vise = cible != null && CHEMIN_COUVERT.matcher(cible).find() && !CHEMIN_EXCLU.matcher(cible).find();
                if (!ecranCouvert && !vise) {
                    continue;
                }
                if (balise.contains("hx-post") && !balise.contains("action")) {
                    continue; // formulaire HTMX : controle par la regle des appels HTMX
                }
                int fin = src.indexOf("</form>", m.end());
                String corps = fin < 0 ? "" : src.substring(m.end(), fin);
                if (!balise.contains("th:action") && !corps.contains("_csrf")) {
                    fautes.add(rel + ":" + ligne(src, m.start()) + " " + balise);
                }
            }
        }
        assertThat(fautes).as("formulaires POST sans th:action ni _csrf").isEmpty();
    }

    @Test
    void appelsHtmxEtFetchModifiantsPassentParLeJeton() throws IOException {
        List<String> fautes = new ArrayList<>();
        for (Path gabarit : gabarits()) {
            String rel = relatif(gabarit);
            String src = lire(gabarit);
            boolean ecranCouvert = couvert(rel);
            boolean jetonDisponible = jetonDisponible(src);

            Matcher hx = HTMX_MODIFIANT.matcher(src);
            while (hx.find()) {
                String cible = nettoyer(hx.group(2));
                boolean vise = CHEMIN_COUVERT.matcher(cible).find() && !CHEMIN_EXCLU.matcher(cible).find();
                if ((ecranCouvert || vise) && !jetonDisponible) {
                    fautes.add(rel + ":" + ligne(src, hx.start()) + " " + hx.group());
                }
            }

            for (String appel : appelsFetch(src)) {
                if (!VERBE_MODIFIANT.matcher(appel).find() && !optionsOpaques(appel)) {
                    continue;
                }
                boolean vise = CHEMIN_COUVERT.matcher(nettoyer(premierArgument(appel))).find();
                if ((ecranCouvert || vise) && (!appel.contains("socleEntetesJeton()") || !jetonDisponible)) {
                    fautes.add(rel + " " + appel);
                }
            }

            Matcher ajax = HTMX_AJAX_MODIFIANT.matcher(src);
            while (ajax.find()) {
                String cible = nettoyer(ajax.group(2));
                boolean vise = CHEMIN_COUVERT.matcher(cible).find() && !CHEMIN_EXCLU.matcher(cible).find();
                if ((ecranCouvert || vise) && !jetonDisponible) {
                    fautes.add(rel + ":" + ligne(src, ajax.start()) + " " + ajax.group());
                }
            }

            Matcher xhr = XHR_MODIFIANT.matcher(src);
            while (xhr.find()) {
                if (ecranCouvert && !src.contains("socleEntetesJeton()")) {
                    fautes.add(rel + ":" + ligne(src, xhr.start()) + " XMLHttpRequest " + xhr.group());
                }
            }
        }
        assertThat(fautes).as("appels modifiants sans le mecanisme de jeton").isEmpty();
    }

    @Test
    void ecransCouvertsSansFormactionNiFormulaireCreeEnJavaScript() throws IOException {
        List<String> fautes = new ArrayList<>();
        for (Path gabarit : gabarits()) {
            String rel = relatif(gabarit);
            if (!couvert(rel)) {
                continue;
            }
            String src = lire(gabarit);
            // Ces constructions echappent aux regles ci-dessus : preferer un formulaire dedie en th:action.
            Matcher fa = FORMACTION.matcher(src);
            while (fa.find()) {
                fautes.add(rel + ":" + ligne(src, fa.start()) + " formaction");
            }
            // Une suppression se fait par un formulaire POST, jamais par un lien.
            Matcher lien = LIEN_SUPPRESSION.matcher(src);
            while (lien.find()) {
                fautes.add(rel + ":" + ligne(src, lien.start()) + " lien de suppression " + lien.group());
            }
            Matcher js = FORMULAIRE_JS.matcher(src);
            while (js.find()) {
                fautes.add(rel + ":" + ligne(src, js.start()) + " formulaire cree en JavaScript");
            }
        }
        assertThat(fautes).as("constructions non controlables par les regles de jeton").isEmpty();
    }

    /**
     * Jeton disponible dans la page : layout qui le pose, ou fragment sans page propre (insere par HTMX dans une
     * page d'un de ces layouts).
     */
    private static boolean jetonDisponible(String src) {
        Matcher deco = DECORATION.matcher(src);
        if (deco.find()) {
            return LAYOUTS_AVEC_JETON.contains(deco.group(1).trim() + ".html");
        }
        boolean pageComplete = src.contains("<head") || src.contains("<HEAD");
        return !pageComplete || src.contains(INCLUSION_JETON);
    }

    private static List<String> appelsFetch(String src) {
        List<String> appels = new ArrayList<>();
        int i = src.indexOf("fetch(");
        while (i >= 0) {
            int debut = i + "fetch(".length();
            int profondeur = 1;
            int j = debut;
            while (j < src.length() && profondeur > 0) {
                char c = src.charAt(j);
                if (c == '(') profondeur++;
                if (c == ')') profondeur--;
                j++;
            }
            appels.add(src.substring(i, Math.min(j, src.length())));
            i = src.indexOf("fetch(", j);
        }
        return appels;
    }

    /**
     * Options de fetch() illisibles : second argument qui n'est pas un objet litteral (variable), ou verbe qui n'est
     * pas une chaine litterale. L'appel doit alors porter socleEntetesJeton().
     */
    private static boolean optionsOpaques(String appel) {
        String args = appel.endsWith(")") ? appel.substring("fetch(".length(), appel.length() - 1)
                : appel.substring("fetch(".length());
        int virgule = virguleDeNiveauZero(args);
        if (virgule < 0) {
            return false;
        }
        String options = args.substring(virgule + 1).trim();
        if (!options.startsWith("{")) {
            return true;
        }
        Matcher verbe = VERBE_OPTIONS.matcher(options);
        return verbe.find() && !verbe.group(1).matches("['\"`][A-Za-z]+['\"`]");
    }

    private static int virguleDeNiveauZero(String args) {
        int profondeur = 0;
        for (int i = 0; i < args.length(); i++) {
            char c = args.charAt(i);
            if (c == '(' || c == '{' || c == '[') profondeur++;
            if (c == ')' || c == '}' || c == ']') profondeur--;
            if (c == ',' && profondeur == 0) return i;
        }
        return -1;
    }

    private static String premierArgument(String appel) {
        String args = appel.substring("fetch(".length());
        int virgule = args.indexOf(',');
        return virgule < 0 ? args : args.substring(0, virgule);
    }

    /** Partie litterale d'une adresse (Thymeleaf @{...}, |...|, '...' + ..., guillemets). */
    private static String nettoyer(String brut) {
        String s = brut.trim();
        s = s.replaceFirst("^\\|", "").replaceFirst("^@\\{", "").replaceFirst("^['\"`]", "");
        int fin = s.length();
        for (char c : new char[] {'\'', '"', '`', '|', '(', '$', '+'}) {
            int k = s.indexOf(c);
            if (k >= 0 && k < fin) fin = k;
        }
        s = s.substring(0, fin).trim();
        // Accolade fermante de @{...} restee en fin d'adresse (les {variables} du chemin sont equilibrees).
        if (s.endsWith("}") && s.chars().filter(c -> c == '}').count() > s.chars().filter(c -> c == '{').count()) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String cible(String balise) {
        Matcher a = ACTION.matcher(balise);
        return a.find() ? nettoyer(a.group(1)) : null;
    }

    private static boolean couvert(String rel) {
        return ECRANS_COUVERTS.stream().anyMatch(rel::startsWith) && ECRANS_EXCLUS.stream().noneMatch(rel::startsWith);
    }

    private static List<Path> gabarits() throws IOException {
        try (Stream<Path> s = Files.walk(GABARITS)) {
            return s.filter(p -> p.toString().endsWith(".html")).sorted().toList();
        }
    }

    private static String relatif(Path p) {
        return GABARITS.relativize(p).toString().replace('\\', '/');
    }

    private static int ligne(String src, int position) {
        int n = 1;
        for (int i = 0; i < position; i++) {
            if (src.charAt(i) == '\n') n++;
        }
        return n;
    }

    private static String lire(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
