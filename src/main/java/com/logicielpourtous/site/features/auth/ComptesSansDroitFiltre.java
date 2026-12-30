package com.logicielpourtous.site.features.auth;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Maitre : un compte ouvert seulement par la connexion unique et sans aucun role effectif (compte d'une identite,
 * cree pour qu'elle puisse repondre a une demande de rattachement) n'atteint que la page d'acceptation
 * ({@value #ACCEPTATION} et ses sous-chemins), celle des invitations ({@value #INVITATION} et ses sous-chemins), la deconnexion, les ressources statiques et la page d'erreur :
 * <ul>
 *   <li>une navigation de page (GET/HEAD acceptant du HTML, hors {@code /api/**} et {@code /p/**}) est
 *       redirigee vers le lien d'acceptation ou d'invitation que la personne avait ouvert avant de se connecter s'il y en a un, sinon
 *       vers {@value #ACCEPTATION} (en-tete {@code HX-Redirect} pour une requete HTMX) ;</li>
 *   <li>tout le reste (API, pages de plugin, ecriture, requete JSON) est refuse en 403.</li>
 * </ul>
 * Les comptes qui ont un role, les comptes a mot de passe local et les visiteurs anonymes ne sont pas concernes.
 * Place juste avant l'autorisation, une fois l'authentification connue. Pas un composant Spring : il n'est enregistre
 * que dans les chaines de securite du Maitre.
 */
public class ComptesSansDroitFiltre extends OncePerRequestFilter {

    public static final String ACCEPTATION = "/compte/acceptation";

    /** Page de reponse a une invitation de membre ({@code /compte/invitation} et le lien a jeton en dessous). */
    public static final String INVITATION = "/compte/invitation";

    private static final Set<String> METHODES_DE_NAVIGATION = Set.of("GET", "HEAD");

    /** Lien d'acceptation memorise avant la connexion : seul chemin vers lequel on renvoie (jamais une autre adresse). */
    private static final Pattern LIEN_ACCEPTATION =
            Pattern.compile("^/compte/(acceptation|invitation)/[A-Za-z0-9_-]{1,128}$");

    private static final List<RequestMatcher> AUTORISES;
    private static final List<RequestMatcher> NON_NAVIGABLES;

    static {
        PathPatternRequestMatcher.Builder chemins = PathPatternRequestMatcher.withDefaults();
        AUTORISES = List.of(
                chemins.matcher(ACCEPTATION),
                chemins.matcher(ACCEPTATION + "/**"),
                chemins.matcher(INVITATION),
                chemins.matcher(INVITATION + "/**"),
                chemins.matcher("/logout"),
                chemins.matcher("/deconnecte"),
                chemins.matcher("/css/**"),
                chemins.matcher("/js/**"),
                chemins.matcher("/images/**"),
                chemins.matcher("/webjars/**"),
                chemins.matcher("/favicon.ico"),
                chemins.matcher("/error"));
        NON_NAVIGABLES = List.of(
                chemins.matcher("/api/**"),
                chemins.matcher("/p/**"));
    }

    private final RequestCache requetesMemorisees = new HttpSessionRequestCache();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!sansDroit() || correspond(AUTORISES, request)) {
            chain.doFilter(request, response);
            return;
        }
        if (!estUneNavigation(request)) {
            response.sendError(HttpStatus.FORBIDDEN.value());
            return;
        }
        String destination = request.getContextPath() + destination(request, response);
        if (request.getHeader("HX-Request") != null) {
            response.setHeader("HX-Redirect", destination);
            response.setStatus(HttpStatus.OK.value());
            return;
        }
        response.sendRedirect(destination);
    }

    private static boolean sansDroit() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof CustomUserDetails compte
                && compte.isSsoSeulement() && compte.aucunRoleEffectif();
    }

    /**
     * Lien d'acceptation ouvert avant la connexion (memorise par la chaine web lors du renvoi vers la connexion), utilise
     * une seule fois ; sinon la page d'acceptation generale. Seul le chemin est repris, valide par un motif strict.
     */
    private String destination(HttpServletRequest request, HttpServletResponse response) {
        SavedRequest memorisee = requetesMemorisees.getRequest(request, response);
        if (memorisee == null) {
            return ACCEPTATION;
        }
        requetesMemorisees.removeRequest(request, response);
        String chemin;
        try {
            chemin = URI.create(memorisee.getRedirectUrl()).getRawPath();
        } catch (IllegalArgumentException e) {
            return ACCEPTATION;
        }
        if (chemin == null) {
            return ACCEPTATION;
        }
        String contexte = request.getContextPath();
        if (!contexte.isEmpty()) {
            if (!chemin.startsWith(contexte)) {
                return ACCEPTATION;
            }
            chemin = chemin.substring(contexte.length());
        }
        return LIEN_ACCEPTATION.matcher(chemin).matches() ? chemin : ACCEPTATION;
    }

    private static boolean estUneNavigation(HttpServletRequest request) {
        if (!METHODES_DE_NAVIGATION.contains(request.getMethod()) || correspond(NON_NAVIGABLES, request)) {
            return false;
        }
        String accept = request.getHeader("Accept");
        return accept == null || accept.isBlank() || accept.contains("text/html") || accept.contains("*/*");
    }

    private static boolean correspond(List<RequestMatcher> matchers, HttpServletRequest request) {
        return matchers.stream().anyMatch(m -> m.matches(request));
    }
}
