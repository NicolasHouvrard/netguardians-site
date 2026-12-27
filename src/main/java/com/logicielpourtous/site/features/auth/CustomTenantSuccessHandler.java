package com.logicielpourtous.site.features.auth;

import com.logicielpourtous.site.config.CompteUniqueLogoutHandler;
import com.logicielpourtous.site.config.JwtTokenProvider;
import com.logicielpourtous.site.features.audit.AuditLogService;
import com.logicielpourtous.site.features.commun.PageAccueilCompte;
import com.logicielpourtous.site.features.commun.TenantContext;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

@Component
public class CustomTenantSuccessHandler implements AuthenticationSuccessHandler {

    /**
     * Drapeau de session « la personne vient de se connecter » : lu et retiré par l'accueil, qui peut alors
     * rediriger vers la page d'accueil choisie par le compte. Posé par la connexion, par le choix de société et par
     * le changement de mot de passe imposé ({@code PasswordChangeController}, via {@link #marquerAccueilApresConnexion}),
     * jamais pour une destination autre que {@code /accueil}. Alias de {@link PageAccueilCompte#DRAPEAU_APRES_CONNEXION}.
     */
    public static final String ACCUEIL_APRES_CONNEXION = PageAccueilCompte.DRAPEAU_APRES_CONNEXION;

    private final UserRepository          userRepository;
    private final CustomUserDetailsService userDetailsService;
    private final JwtTokenProvider        jwtTokenProvider;
    private final AuditLogService         auditLogService;
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();
    private final SecurityContextHolderStrategy holderStrategy = SecurityContextHolder.getContextHolderStrategy();

    public CustomTenantSuccessHandler(UserRepository userRepository,
                                      CustomUserDetailsService userDetailsService,
                                      JwtTokenProvider jwtTokenProvider,
                                      AuditLogService auditLogService) {
        this.userRepository    = userRepository;
        this.userDetailsService = userDetailsService;
        this.jwtTokenProvider  = jwtTokenProvider;
        this.auditLogService   = auditLogService;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException {

        // Une connexion reussie ne laisse pas le jeton d'identite de l'aiguillage dans la session authentifiee.
        AiguillageRequis.retirer(request.getSession(false));

        // Connexion par le compte unique (fournisseur authelia) : marqueur de session pour la page de fin de
        // deconnexion, y compris apres un choix de societe qui remplace l'authentification. Jamais pose sinon.
        if (authentication instanceof OAuth2AuthenticationToken jeton
                && "authelia".equals(jeton.getAuthorizedClientRegistrationId())) {
            request.getSession().setAttribute(CompteUniqueLogoutHandler.COMPTE_UNIQUE, Boolean.TRUE);
        } else if (request.getSession(false) != null) {
            // Une connexion qui ne passe pas par Authelia ne herite pas du marqueur d'une connexion precedente.
            request.getSession(false).removeAttribute(CompteUniqueLogoutHandler.COMPTE_UNIQUE);
        }

        String username = authentication.getName();

        User user = userRepository.findByEmail(username)
                .orElseThrow(() -> new UsernameNotFoundException("Utilisateur non trouvé après authentification"));

        // Enregistre l'IP de connexion (supporte les proxies via X-Forwarded-For)
        String ip = request.getHeader("X-Forwarded-For");
        if (ip == null || ip.isBlank()) ip = request.getRemoteAddr();
        else ip = ip.split(",")[0].trim();
        user.setLastLoginIp(ip);
        userRepository.save(user);

        // Log de connexion réussie (avec GeoIP asynchrone)
        auditLogService.logLogin(user.getId(), user.getEmail(), ip,
                request.getHeader("User-Agent"), true);

        // Compte rechargé (rôles complets, appartenances). Le principal de la session fait foi s'il connaît
        // les appartenances (connexion par formulaire) ; un principal historique qui les ignore (OAuth2/OIDC)
        // cède la place au compte rechargé dès que celui-ci est en attente de choix de société.
        CustomUserDetails recharge = (CustomUserDetails) userDetailsService.loadUserByUsername(username);
        CustomUserDetails principal =
                authentication.getPrincipal() instanceof CustomUserDetails c && !c.appartenances().isEmpty()
                        ? c : null;
        CustomUserDetails userDetails = principal != null ? principal : recharge;

        // ── Plusieurs sociétés, aucune choisie : sélecteur d'abord ─────────────
        // Avant toute redirection par rôle, sans schéma de tenant ni jeton : la personne n'a encore aucun droit.
        if (userDetails.selectionRequise()) {
            if (!(authentication.getPrincipal() instanceof CustomUserDetails c && c.selectionRequise())) {
                remplacerAuthentification(request, response,
                        ChoixSocieteController.authentificationPour(authentication, userDetails));
            }
            request.getSession().removeAttribute("CURRENT_TENANT_ID");
            TenantContext.clear();
            if (user.isMustChangePassword()) {
                // L'obligation demeure : elle s'appliquera une fois la société choisie.
                request.getSession().setAttribute("MUST_CHANGE_PASSWORD", Boolean.TRUE);
            }
            response.sendRedirect(SelectionSocieteFilter.SELECTEUR);
            return;
        }

        // Schéma de la société du compte (société active s'il y en a une), et non plus celui de la fiche User.
        String schemaToSwitch = userDetails.getTenant().getSchemaName();
        TenantContext.setCurrentTenant(schemaToSwitch);
        request.getSession().setAttribute("CURRENT_TENANT_ID", schemaToSwitch);

        if (user.isMustChangePassword()) {
            request.getSession().setAttribute("MUST_CHANGE_PASSWORD", Boolean.TRUE);
        }
        boolean compteUnique = Boolean.TRUE.equals(
                request.getSession().getAttribute(CompteUniqueLogoutHandler.COMPTE_UNIQUE));
        String destination = destinationApresConnexion(response, userDetails, user.isMustChangePassword(),
                compteUnique);
        if ("/accueil".equals(destination)) {
            marquerAccueilApresConnexion(request);
        }
        response.sendRedirect(destination);
    }

    /** Pose le drapeau « arrivée juste après la connexion » en session (voir {@link #ACCUEIL_APRES_CONNEXION}). */
    public static void marquerAccueilApresConnexion(HttpServletRequest requete) {
        marquerAccueilApresConnexion(requete.getSession());
    }

    /** Variante pour un appelant qui n'a que la session (changement de mot de passe imposé). */
    public static void marquerAccueilApresConnexion(jakarta.servlet.http.HttpSession session) {
        session.setAttribute(PageAccueilCompte.DRAPEAU_APRES_CONNEXION, Boolean.TRUE);
    }

    /** Comme la variante a quatre arguments, pour une session qui n'a pas ete ouverte par Authelia. */
    public String destinationApresConnexion(HttpServletResponse response, CustomUserDetails userDetails,
                                            boolean doitChangerMotDePasse) {
        return destinationApresConnexion(response, userDetails, doitChangerMotDePasse, false);
    }

    /**
     * Destination d'un compte qui a une societe (connexion, ou choix de societe par le selecteur) : la page de
     * changement de mot de passe si elle est obligatoire, sinon la page d'accueil commune ; pose le cookie
     * {@code _intra_jwt} pour un admin ou un ESN.
     * Les jetons portent la societe active d'une personne de plusieurs societes, et la revendication de connexion
     * unique si la session a ete ouverte par Authelia ({@code compteUnique}).
     *
     * @return l'URL vers laquelle rediriger
     */
    public String destinationApresConnexion(HttpServletResponse response, CustomUserDetails userDetails,
                                            boolean doitChangerMotDePasse,
                                            boolean compteUnique) {
        if (doitChangerMotDePasse) {
            return "/change-password";
        }

        // userDetails : UserDetails complets (rechargés, ou principal à appartenances) pour hasEsnRole()
        // et hasPortalRole() (couvre les rôles custom par tenant, pas seulement les noms hardcodés).
        boolean isAdmin   = userDetails.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        boolean isEsnUser = !isAdmin && userDetails.hasEsnRole();

        // Pose un cookie JWT court (5 min) lisible par le navigateur (connexion unique)
        if (isAdmin || isEsnUser) {
            String token = jwtTokenProvider.jetonDuCompte(userDetails, compteUnique);
            Cookie jwtCookie = new Cookie("_intra_jwt", token);
            jwtCookie.setPath("/");
            jwtCookie.setMaxAge(300);
            jwtCookie.setHttpOnly(false);
            response.addCookie(jwtCookie);
        }

        return "/accueil";
    }

    /** Remplace l'authentification de la requête et de la session (survit à la requête suivante). */
    private void remplacerAuthentification(HttpServletRequest request, HttpServletResponse response,
                                           Authentication nouvelle) {
        SecurityContext contexte = holderStrategy.createEmptyContext();
        contexte.setAuthentication(nouvelle);
        holderStrategy.setContext(contexte);
        securityContextRepository.saveContext(contexte, request, response);
    }
}
