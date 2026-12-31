package com.logicielpourtous.site.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.thymeleaf.extras.springsecurity6.dialect.SpringSecurityDialect;

import com.logicielpourtous.site.features.auth.CustomTenantSuccessHandler;
import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.auth.OidcSocialLoginUserService;
import com.logicielpourtous.site.features.auth.SelectionSocieteFilter;
import com.logicielpourtous.site.features.auth.SocialLoginUserService;
import com.logicielpourtous.site.features.licence.LicenceApiKeyAuthFilter;
import com.logicielpourtous.site.features.licence.LicenceServeurRepository;
import com.logicielpourtous.site.features.licence.SecondaryServerRepository;
import com.logicielpourtous.site.features.licence.SyncApiKeyAuthFilter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.Http403ForbiddenEntryPoint;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import java.util.LinkedHashMap;

import java.util.List;
import java.util.Set;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    /**
     * Cle du remember-me de la chaine web. Publique pour que le selecteur de societe puisse remplacer une
     * authentification remember-me par une autre de meme nature (sans la promouvoir en authentification complete).
     */
    public static final String CLE_REMEMBER_ME = "Logi2025";

    private final CustomUserDetailsService customUserDetailsService;
    private final CustomTenantSuccessHandler successHandler;
    private final JwtTokenProvider jwtTokenProvider;
    private final SocialLoginUserService socialLoginUserService;
    private final OidcSocialLoginUserService oidcSocialLoginUserService;
    private final CaptchaFilter captchaFilter;
    private final com.logicielpourtous.site.features.audit.AuthFailureHandler authFailureHandler;

    public SecurityConfig(CustomUserDetailsService customUserDetailsService,
                          CustomTenantSuccessHandler successHandler,
                          JwtTokenProvider jwtTokenProvider,
                          SocialLoginUserService socialLoginUserService,
                          OidcSocialLoginUserService oidcSocialLoginUserService,
                          CaptchaFilter captchaFilter,
                          com.logicielpourtous.site.features.audit.AuthFailureHandler authFailureHandler) {
        this.customUserDetailsService    = customUserDetailsService;
        this.successHandler              = successHandler;
        this.jwtTokenProvider            = jwtTokenProvider;
        this.socialLoginUserService      = socialLoginUserService;
        this.oidcSocialLoginUserService  = oidcSocialLoginUserService;
        this.captchaFilter               = captchaFilter;
        this.authFailureHandler          = authFailureHandler;
    }

    // ── Sync API chain (stateless, cle API) — /api/sync/** : enrolement seul ──
    // Authentification entierement portee par X-Sync-Api-Key (SyncApiKeyAuthFilter), ni JWT
    // ni session ni formulaire. Appels serveur-a-serveur : pas de CORS. Echec -> 401 (pas de
    // redirection /login).

    @Bean
    @Order(0)
    public SecurityFilterChain syncApiFilterChain(HttpSecurity http,
                                                  SecondaryServerRepository secondaryServerRepository) throws Exception {
        http
            .securityMatcher("/api/sync/**")
            .csrf(csrf -> csrf.disable())
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.POST, "/api/sync/enroll").permitAll()
                .anyRequest().denyAll()
            )
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .addFilterBefore(
                new SyncApiKeyAuthFilter(secondaryServerRepository),
                UsernamePasswordAuthenticationFilter.class
            );
        return http.build();
    }

    // ── Licence API chain (stateless, cle API dediee) — /api/licence/** ──────────
    // Authentification entierement portee par X-Licence-Api-Key (LicenceApiKeyAuthFilter) sauf pour
    // les deux routes d'enrolement (la preuve y est dans le corps de la requete, comme
    // /api/sync/enroll). Deliberement SEPAREE de syncApiFilterChain : une cle de ce module ne doit
    // jamais authentifier /api/sync/**, et reciproquement (voir LicenceCles). Meme patron a 3 niveaux
    // que syncApiFilterChain : permitAll() sur les 2 routes d'enrolement, hasRole(...) sur les routes
    // specifiques qui en ont besoin (POST /api/licence/jetons, reservee aux cles actives — le
    // controleur verifie en plus que l'appelant est bien un PARTNER), anyRequest().denyAll()
    // en repli PAR DEFAUT (pas hasRole) : une future route ajoutee sous /api/licence/** sans etre
    // explicitement matchee reste refusee plutot que silencieusement ouverte a toute cle active.
    //
    // @Order(-1) et PAS @Order(4) : @Order(3) (filterChain, juste en-dessous) n'a PAS de
    // securityMatcher — son matcher est "any request" — donc TOUT chain d'ordre superieur a 3 est
    // structurellement inatteignable (Spring Security refuse meme de demarrer : "A filter chain
    // that matches any request ... will never get invoked", verifie en lancant les tests). Toute
    // nouvelle chaine a securityMatcher doit donc avoir un ordre strictement inferieur a 3 ; 0/1/2
    // etant deja pris, -1 est la valeur libre la plus proche. L'ordre relatif entre -1, 0, 1 et 2
    // n'a sinon aucune importance ici : leurs securityMatcher respectifs sont mutuellement exclusifs.
    @Bean
    @Order(-1)
    public SecurityFilterChain licenceApiFilterChain(HttpSecurity http,
                                                      LicenceServeurRepository licenceServeurRepository) throws Exception {
        http
            .securityMatcher("/api/licence/**")
            .csrf(csrf -> csrf.disable())
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.POST, "/api/licence/enregistrer", "/api/licence/cle").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/licence/jetons").hasRole(LicenceApiKeyAuthFilter.ROLE)
                // Task 6 : sondage de decouverte (GET) et push-back du code local (POST), tous deux
                // reserves aux cles actives — le controleur verifie en plus que l'appelant est bien un
                // PARTNER (meme patron que /jetons).
                .requestMatchers(HttpMethod.GET, "/api/licence/nouveaux-serveurs").hasRole(LicenceApiKeyAuthFilter.ROLE)
                .requestMatchers(HttpMethod.POST, "/api/licence/code-partenaire").hasRole(LicenceApiKeyAuthFilter.ROLE)
                // Task 3 : l'Agent de deploiement (via la cle API de CE serveur) sonde son ordre de
                // deploiement en attente — meme garde que les autres routes reservees aux cles actives.
                .requestMatchers(HttpMethod.GET, "/api/licence/ordre-deploiement").hasRole(LicenceApiKeyAuthFilter.ROLE)
                // convergence : l'Agent compare sa version a celle du Maitre
                .requestMatchers(HttpMethod.GET, "/api/licence/version-cible").hasRole(LicenceApiKeyAuthFilter.ROLE)
                // Plateforme de plugins (SP2) : un serveur tire le catalogue et les paires jar + .sig du Maitre et
                // rapporte l'etat de chaque installation. Le controleur (plateforme.DistributionController) n'existe
                // que sur un Maitre a plateforme active ; ailleurs ces routes repondent 404 apres authentification.
                .requestMatchers(HttpMethod.GET, "/api/licence/plugins/catalogue").hasRole(LicenceApiKeyAuthFilter.ROLE)
                .requestMatchers(HttpMethod.GET, "/api/licence/plugins/*/*/jar", "/api/licence/plugins/*/*/sig").hasRole(LicenceApiKeyAuthFilter.ROLE)
                .requestMatchers(HttpMethod.POST, "/api/licence/plugins/etat").hasRole(LicenceApiKeyAuthFilter.ROLE)
                // Connexion unique : aiguillage d'une identite Authelia vers le serveur de sa societe.
                .requestMatchers(HttpMethod.POST, "/api/licence/aiguillage").hasRole(LicenceApiKeyAuthFilter.ROLE)
                // Administrateurs federes : tout serveur actif relit la liste de son compte.
                .requestMatchers(HttpMethod.GET, "/api/licence/administrateurs").hasRole(LicenceApiKeyAuthFilter.ROLE)
                // Unicite de l'e-mail : un serveur enrole demande la creation d'un compte et relit l'etat de son
                // rattachement (ComptesApiController, Maitre seulement ; ailleurs 404 apres authentification).
                .requestMatchers(HttpMethod.POST, "/api/licence/comptes").hasRole(LicenceApiKeyAuthFilter.ROLE)
                .requestMatchers(HttpMethod.GET, "/api/licence/comptes/*").hasRole(LicenceApiKeyAuthFilter.ROLE)
                // Partenaire principal : un serveur tire le SIREN que le Maitre lui a designe (deduit de sa cle).
                .requestMatchers(HttpMethod.GET, "/api/licence/partenaire-principal").hasRole(LicenceApiKeyAuthFilter.ROLE)
                // Demande de nouveau serveur : un serveur PARTNER signale son besoin au Maitre (DemandeServeurController ;
                // serveur deduit de la cle, role PARTNER verifie par le service).
                .requestMatchers(HttpMethod.POST, "/api/licence/demandes-serveur").hasRole(LicenceApiKeyAuthFilter.ROLE)
                .anyRequest().denyAll()
            )
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .addFilterBefore(
                new LicenceApiKeyAuthFilter(licenceServeurRepository),
                UsernamePasswordAuthenticationFilter.class
            );
        return http.build();
    }

    // ── API chain (stateless JWT) — /api/auth/** + plateforme de plugins ────────

    @Bean
    @Order(1)
    public SecurityFilterChain angularApiFilterChain(HttpSecurity http,
            com.logicielpourtous.site.features.commun.ServerRoleProperties serverRole) throws Exception {
        // Jeton d'un compte sans droit du Maitre : aucune API (meme regle que la chaine web).
        confinerComptesSansDroit(http, serverRole);
        http
            .securityMatcher("/api/auth/**", "/api/plateforme/**", "/api/plugins/**", "/api/navigation/**")
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/auth/login", "/api/auth/providers", "/api/auth/google").permitAll()
                // Choix de la societe active : tout compte authentifie, y compris en attente de choix (seule
                // route qu'ouvre le jeton de selection, voir JwtAuthenticationFilter).
                .requestMatchers(HttpMethod.POST, JwtAuthenticationFilter.CHOIX_SOCIETE).authenticated()
                // Plateforme de plugins : administration reservee a ADMIN ; API des plugins ouvertes a tout compte
                // authentifie, sauf un jeton "choix de societe en attente".
                .requestMatchers("/api/plateforme/**").hasRole("ADMIN")
                // Front d'un plugin : un <script type="module"> ne peut pas porter de jeton. Seule exception de
                // /api/plugins/** : GET sur UN fichier d'un dossier ui/ versionne (code statique js/css/json du plugin
                // actif, valide par PluginUiController ; ni sous-dossier ni listing). Tout le reste exige un jeton.
                .requestMatchers(HttpMethod.GET, "/api/plugins/{nom}/ui/{version}/{fichier}").permitAll()
                .requestMatchers("/api/plugins/**", "/api/navigation/**").access(authentifieHorsSelection())
                .anyRequest().access(authentifieHorsSelection())
            )
            // 401 sans jeton pour les API de la plateforme de plugins uniquement. Toutes les autres routes de la
            // chaine gardent le comportement precedent (Http403ForbiddenEntryPoint, 403) : le point d'entree par
            // defaut est donc rendu explicite, car un delegue a un seul mapping serait applique a toute la chaine.
            .exceptionHandling(ex -> ex.authenticationEntryPoint(pointEntreeAngularApi()))
            .addFilterBefore(
                new JwtAuthenticationFilter(jwtTokenProvider, customUserDetailsService),
                UsernamePasswordAuthenticationFilter.class
            );
        return http.build();
    }

    private static AuthenticationEntryPoint pointEntreeAngularApi() {
        LinkedHashMap<RequestMatcher, AuthenticationEntryPoint> parChemin = new LinkedHashMap<>();
        parChemin.put(
            new OrRequestMatcher(
                PathPatternRequestMatcher.pathPattern("/api/plateforme/**"),
                PathPatternRequestMatcher.pathPattern("/api/plugins/**"),
                PathPatternRequestMatcher.pathPattern("/api/navigation/**")),
            new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED));
        DelegatingAuthenticationEntryPoint delegue = new DelegatingAuthenticationEntryPoint(parChemin);
        delegue.setDefaultEntryPoint(new Http403ForbiddenEntryPoint());
        return delegue;
    }

    // ── Mobile REST API chain (stateless JWT) ─────────────────────────────────

    @Bean
    @Order(2)
    public SecurityFilterChain mobileApiFilterChain(HttpSecurity http,
            com.logicielpourtous.site.features.commun.ServerRoleProperties serverRole) throws Exception {
        confinerComptesSansDroit(http, serverRole);
        http
            .securityMatcher("/api/v1/mobile/**")
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/v1/mobile/auth/**").permitAll()
                // Jamais un compte en attente de choix de societe (defense en profondeur : le filtre JWT ne
                // l'authentifie deja pas ici).
                .anyRequest().access(authentifieHorsSelection())
            )
            .addFilterBefore(
                new JwtAuthenticationFilter(jwtTokenProvider, customUserDetailsService),
                UsernamePasswordAuthenticationFilter.class
            );
        return http.build();
    }

    /**
     * Maitre seulement : un compte de la connexion unique sans aucun role effectif (compte d'une identite, voir
     * {@code ComptesIdentites}) n'atteint que la page d'acceptation, la deconnexion et les ressources statiques
     * ({@link com.logicielpourtous.site.features.auth.ComptesSansDroitFiltre}). Juste avant l'autorisation, apres toutes
     * les authentifications (session, formulaire, remember-me, jeton).
     */
    private static void confinerComptesSansDroit(HttpSecurity http,
            com.logicielpourtous.site.features.commun.ServerRoleProperties serverRole) {
        if (serverRole.getRole() == com.logicielpourtous.site.features.commun.ServerRole.MASTER) {
            http.addFilterBefore(new com.logicielpourtous.site.features.auth.ComptesSansDroitFiltre(),
                    AuthorizationFilter.class);
        }
    }

    /**
     * Authentifie ET pas en attente de choix de societe ({@code ROLE_SELECTION_SOCIETE}) : regle par defaut des
     * chaines API, pour qu'un compte en attente n'atteigne aucune route ouverte "a tout compte authentifie".
     */
    private static AuthorizationManager<RequestAuthorizationContext> authentifieHorsSelection() {
        return AuthorizationManagers.allOf(
                AuthenticatedAuthorizationManager.authenticated(),
                AuthorizationManagers.not(AuthorityAuthorizationManager.hasRole("SELECTION_SOCIETE")));
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of(
            "http://localhost:4200",
            "http://localhost:4201",
            "https://app.logicielpourtous.com",
            "https://espace.logicielpourtous.com",
            // App mobile Capacitor (iOS/Android + dev local)
            "https://localhost",
            "capacitor://localhost",
            "ionic://localhost"
        ));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }

    @Bean
    public AuthenticationManager authenticationManager() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(customUserDetailsService);
        provider.setPasswordEncoder(passwordEncoder());
        return new ProviderManager(provider);
    }

    // ── Web session chain ─────────────────────────────────────────────────────

    private static final Set<String> METHODES_SANS_EFFET = Set.of("GET", "HEAD", "TRACE", "OPTIONS");

    /**
     * Requetes de la chaine web qui DOIVENT porter un jeton CSRF : methode modifiante (POST, PUT, PATCH,
     * DELETE) sur la licence et la federation des serveurs, le reglage de la
     * societe, le selecteur de societe (choix de la societe active), les ecrans de gestion de l'intranet,
     * l'espace client et le compte personnel. Chaque formulaire de ces ecrans doit etre ecrit avec {@code th:action} (Thymeleaf ajoute
     * alors le jeton) ou porter un champ {@code _csrf} ; tout appel JavaScript y enverrait le jeton en
     * en-tete. Pour proteger un autre ecran, ajouter son chemin ici une fois ses formulaires verifies.
     */
    static RequestMatcher csrfCible() {
        PathPatternRequestMatcher.Builder chemins = PathPatternRequestMatcher.withDefaults();
        RequestMatcher ecransSensibles = new OrRequestMatcher(
                chemins.matcher("/intra/licence/**"),
                chemins.matcher("/intra/settings/company/**"),
                chemins.matcher("/intra/demandes-societe-connue/**"),
                // Demandes de partenariat (saisie, acceptation, refus) : formulaires en th:action.
                chemins.matcher("/intra/demandes-partenariat/**"),
                chemins.matcher("/intra/societes/reprise/**"),
                chemins.matcher(SelectionSocieteFilter.SELECTEUR),
                // Choix du serveur apres connexion unique (formulaire ecrit avec th:action : jeton ajoute).
                chemins.matcher("/connexion/aiguillage"),
                // Gabarits du socle (HTMX) : le jeton part en en-tete depuis socle.js.
                chemins.matcher("/admin/socle/**"),
                // Ecran Apparence : ecrit les reglages de theme servis a tous.
                chemins.matcher("/admin/apparence/**"),
                // Ecran Plugins : publication au depot et desinstallation (ecrivent sur le Maitre).
                chemins.matcher("/admin/plugins/**"),
                // Ecran du compte unique : reglages, test de connexion, generation du secret client.
                chemins.matcher("/admin/sso-config/**"),
                // Ecran de l'annuaire lldap (Maitre) : reglages, effacement du mot de passe, test de connexion.
                chemins.matcher("/admin/lldap-config/**"),
                // Reponse a une demande de rattachement (Maitre) : accepter ou refuser.
                chemins.matcher("/compte/acceptation/**"),
                // Reponse a une invitation de membre (Maitre) : accepter ou refuser.
                chemins.matcher("/compte/invitation/**"),
                // Pages de plugin : TOUTE methode modifiante exige le jeton, par prefixe (aucune liste de chemins).
                chemins.matcher("/p/**"),
                // /pub/** est volontairement ABSENT : les POST de la passerelle publique (anonymes, sans session) ne
                // portent jamais de jeton CSRF de session ; le jeton HMAC signe de ProtectionWidgetPublic le remplace. Ne pas l'ajouter ici.
                // Ecrans de gestion de l'intranet (formulaires en th:action ; HTMX et fetch() envoient le jeton en
                // en-tete via socle.js, charge par les layouts avec les balises meta du jeton).
                chemins.matcher("/intra/users/**"),
                chemins.matcher("/intra/roles/**"),
                // Roles systeme de l'administration (meme table que /intra/roles).
                chemins.matcher("/admin/settings/roles/**"),
                chemins.matcher("/intra/teams/**"),
                // Fiches clients, leurs contacts, sites et equipe (controleurs de customers).
                chemins.matcher("/intra/customers/**"),
                // Comptes de messagerie, modeles, boite personnelle (les retours OAuth sont en GET).
                chemins.matcher("/intra/mail/**"),
                chemins.matcher("/intra/pages/**"),
                chemins.matcher("/intra/menu/**"),
                chemins.matcher("/intra/images/**"),
                chemins.matcher("/intra/settings/site/**"),
                // Espace client, compte personnel et changement de mot de passe.
                chemins.matcher("/espace/**"),
                chemins.matcher("/mon-compte/**"),
                chemins.matcher("/change-password/**"));
        RequestMatcher methodeModifiante = request -> !METHODES_SANS_EFFET.contains(request.getMethod());
        return new AndRequestMatcher(methodeModifiante, ecransSensibles);
    }

    @Bean
    @Order(3)
    public SecurityFilterChain filterChain(HttpSecurity http,
            org.springframework.security.oauth2.client.registration.ClientRegistrationRepository registrations,
            com.logicielpourtous.site.features.commun.ConfigurationCompteUnique compteUnique,
            com.logicielpourtous.site.features.commun.ComptesAdministrateurs comptesAdministrateurs,
            com.logicielpourtous.site.features.commun.ServerRoleProperties serverRole,
            com.logicielpourtous.site.features.user.AppartenanceRepository appartenancesRepo,
            com.logicielpourtous.site.features.user.UserRepository usersRepo) throws Exception {
        http
            // CSRF CIBLE : exige uniquement sur les ecrans sensibles listes dans csrfCible() ; le reste de
            // l'interface web est inchange pour l'instant (extension par lots, apres audit des formulaires).
            .csrf(csrf -> csrf.requireCsrfProtectionMatcher(csrfCible()))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/css/**", "/js/**", "/images/**", "/webjars/**", "/uploads/**").permitAll()
                .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll()
                .requestMatchers("/", "/register", "/register/email-sent", "/register/societe-connue","/register/verify", "/register/resend", "/login", "/login/secours", "/deconnecte", "/public/**", "/error", "/access-denied").permitAll()
                // Aiguillage apres connexion unique (compte absent ici) : l'utilisateur n'est pas connecte.
                .requestMatchers("/connexion/aiguillage").permitAll()
                .requestMatchers("/auth/session-token").permitAll()
                // Selecteur de societe : avant la regle generique /{slug} (permitAll), qui l'ouvrirait aux anonymes.
                .requestMatchers(SelectionSocieteFilter.SELECTEUR).authenticated()
                // Accueil a tuiles : un seul segment, donc la regle /{slug} (permitAll) l'ouvrirait aux anonymes.
                .requestMatchers("/accueil").authenticated()
                // Controle de sante (agent de deploiement bleu-vert) : seul /actuator/health est expose.
                .requestMatchers("/actuator/health").permitAll()
                .requestMatchers("/reset-password", "/reset-password/**").permitAll()
                .requestMatchers("/sitemap.xml", "/robots.txt").permitAll()
                .requestMatchers("/blog", "/blog/**").permitAll()
                // Intranet : droits fixes du code (plus aucune table de modules). /intra seul
                // renvoie a l'accueil ; avant la regle /{slug} (permitAll), qui l'ouvrirait aux anonymes.
                .requestMatchers("/intra", "/intra/").hasAnyRole("ADMIN", "USER", "COMMERCIAL", "TECHNICIEN", "MARKETING", "COMPTABLE")
                .requestMatchers("/intra/customers", "/intra/customers/**").hasAnyRole("ADMIN", "USER", "GESTIONNAIRE")
                .requestMatchers("/intra/pages/**", "/intra/menu/**", "/intra/images/**").hasAnyRole("ADMIN", "MARKETING")
                // Boite mail personnelle (raccordement OAuth depuis « Mon compte ») : tout role ESN.
                .requestMatchers("/intra/mail/personal/**", "/intra/mail/oauth/**").hasAnyRole("ADMIN", "USER", "COMMERCIAL", "TECHNICIEN", "MARKETING", "COMPTABLE")
                .requestMatchers("/{slug:[a-z0-9][a-z0-9\\-]*}").permitAll()
                .requestMatchers("/admin/**").hasRole("ADMIN")
                // Pages et fragments des plugins (RoutagePlugins) : session authentifiee obligatoire ; les droits
                // metier sont verifies par le plugin. Sans plateforme active, aucun gestionnaire : 404.
                .requestMatchers("/p/**").authenticated()
                // Invitation de membre (Maitre) : accepter/refuser exigent une connexion ; la page de resultat
                // (qui ne lit rien de la session, celle de l'invite pouvant etre fermee apres l'ajout) et l'ouverture du lien sans session (ci-dessous) sont ouvertes.
                .requestMatchers("/compte/invitation").permitAll()
                // Ouverture du lien SANS session : mini-ecran (GET) et creation de l'identite (POST, CSRF exige) ; le
                // controleur ne renvoie aucune donnee de l'invitation. Accepter et refuser restent derriere la connexion.
                .requestMatchers(HttpMethod.GET, "/compte/invitation/*").permitAll()
                .requestMatchers(HttpMethod.POST, "/compte/invitation/*/continuer").permitAll()
                .requestMatchers("/compte/invitation/**").authenticated()
                // Passerelle publique des widgets de plugin (RoutagePlugins, liste blanche du manifeste) : ouverte SANS
                // connexion, pour TOUTE methode afin que seul le routage decide (methode ou chemin non declare : le meme
                // 404 qu'un chemin inconnu, jamais une redirection vers la connexion qui trahirait la route). Ce n'est
                // PAS /p/** : un chemin declare "pub" n'ouvre jamais une page. Sans plateforme active : aucun gestionnaire, 404.
                .requestMatchers("/pub/**").permitAll()
                // Ecran de federation (Maitre) : reserve au role ADMIN Serveur, un ROLE_ADMIN seul n'y suffit pas.
                .requestMatchers("/intra/licence/federation", "/intra/licence/federation/**").hasRole("ADMIN_SERVEUR")
                // Societe globale du Maitre : meme reserve (ADMIN Serveur).
                .requestMatchers("/intra/licence/societe-globale", "/intra/licence/societe-globale/**").hasRole("ADMIN_SERVEUR")
                // Demandes de nouveau serveur recues par le Maitre : meme reserve (ADMIN Serveur).
                .requestMatchers("/intra/licence/demandes-serveur", "/intra/licence/demandes-serveur/**").hasRole("ADMIN_SERVEUR")
                // Ecrans du partenaire principal : ADMIN ou gestionnaire du principal (role dedie) ; les controleurs
                // exigent en plus la societe principale (le role seul ne suffit jamais).
                .requestMatchers("/intra/demandes-partenariat", "/intra/demandes-partenariat/**",
                        "/intra/licence/nouveau-serveur", "/intra/licence/nouveau-serveur/**")
                    .hasAnyRole("ADMIN", "GESTIONNAIRE_PRINCIPAL")
                // Tout autre ecran de l'intranet : administrateurs seulement.
                .requestMatchers("/intra/**").hasRole("ADMIN")
                // Membres de la societe : gestionnaires ; les droits reels sont relus en base par le service a chaque requete.
                .requestMatchers("/espace/membres", "/espace/membres/**").hasAnyRole("ADMIN", "GESTIONNAIRE")
                .requestMatchers("/espace", "/espace/**").hasAnyRole("ADMIN", "CLIENT", "GESTIONNAIRE")
                .anyRequest().authenticated()
            )
            .addFilterBefore(captchaFilter, UsernamePasswordAuthenticationFilter.class)
            // Personne de plusieurs societes sans societe choisie : rien d'autre que le selecteur (voir le filtre).
            // Avant l'autorisation pour rediriger plutot que refuser, apres toutes les authentifications.
            .addFilterBefore(new SelectionSocieteFilter(), AuthorizationFilter.class)
            // Administrateur federe : role et etat actif relus en base a chaque requete (session fermee sinon).
            .addFilterBefore(new com.logicielpourtous.site.features.auth.RevalidationAdministrateurFiltre(comptesAdministrateurs),
                AuthorizationFilter.class)
            // Autres comptes : appartenances et roles relus en base a chaque requete (une personne retiree ou
            // retrogradee perd ses acces a la requete suivante, sans attendre la fin de sa session).
            .addFilterBefore(new com.logicielpourtous.site.features.auth.RevalidationAppartenancesFiltre(appartenancesRepo, usersRepo),
                AuthorizationFilter.class);
        // Compte sans droit du Maitre : confine a la page d'acceptation (apres la revalidation, avant l'autorisation).
        confinerComptesSansDroit(http, serverRole);
        http
            .formLogin(form -> form
                .loginPage("/login")
                .successHandler(successHandler)
                .failureHandler(authFailureHandler)
                .permitAll())
            .addFilterBefore(new AutheliaIndisponibleFilter(registrations),
                org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter.class)
            .oauth2Login(oauth2 -> oauth2
                .loginPage("/login")
                // Compte inconnu ici (serveur secondaire) : aiguillage ; sinon retour a /login?error comme avant.
                .failureHandler(new com.logicielpourtous.site.features.auth.AiguillageEchecHandler())
                .authorizationEndpoint(ae -> ae.authorizationRequestResolver(new AutheliaAuthorizationRequestResolver(registrations)))
                .successHandler(successHandler)
                .userInfoEndpoint(ui -> ui
                    .userService(socialLoginUserService)
                    .oidcUserService(oidcSocialLoginUserService)
                )
            )
            .logout(logout -> logout
                .permitAll()
                // Le mode d'affichage suit le compte : le cookie du navigateur est efface a la deconnexion.
                .deleteCookies("mode-affichage")
                // Lit le marqueur de compte unique avant l'invalidation de la session (handlers ajoutes en premier).
                .addLogoutHandler(new CompteUniqueLogoutHandler())
                // Compte unique : page du site proposant de fermer aussi la session du portail Authelia.
                .logoutSuccessHandler(new AutheliaLogoutSuccessHandler(compteUnique)))
            .rememberMe(remember -> remember
                .key(CLE_REMEMBER_ME)
                .tokenValiditySeconds(86400 * 30)
                .userDetailsService(customUserDetailsService)
                .rememberMeParameter("remember-me")
            )
            .exceptionHandling(exception -> exception
                .authenticationEntryPoint((request, response, authException) -> {
                    // HTMX envoie "HX-Request: true" : session expiree pendant un appel partiel -> redirection
                    // complete cote navigateur (HX-Redirect) au lieu d'injecter la page de connexion dans un fragment.
                    if ("true".equals(request.getHeader("HX-Request"))) {
                        response.setHeader("HX-Redirect", "/login");
                        response.setStatus(200);
                    } else {
                        response.sendRedirect("/login");
                    }
                })
                .accessDeniedHandler(refusHtmx())
            );
        return http.build();
    }

    /**
     * Refus d'acces de la chaine web. Le jeton CSRF vit dans la session : apres expiration, un POST HTMX
     * echoue au filtre CSRF (avant l'autorisation, donc sans passer par le point d'entree). Pour un appel
     * HTMX d'un visiteur ANONYME, on repond comme le point d'entree (200 + HX-Redirect vers /login). Tout
     * autre cas (compte authentifie, jeton invalide ou absent, role insuffisant) garde le 403 par defaut.
     */
    private static AccessDeniedHandler refusHtmx() {
        AccessDeniedHandler parDefaut = new AccessDeniedHandlerImpl();
        AuthenticationTrustResolver resolveur = new AuthenticationTrustResolverImpl();
        return (request, response, accessDeniedException) -> {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            boolean anonyme = auth == null || resolveur.isAnonymous(auth);
            if (anonyme && "true".equals(request.getHeader("HX-Request"))) {
                response.setHeader("HX-Redirect", "/login");
                response.setStatus(200);
            } else {
                parDefaut.handle(request, response, accessDeniedException);
            }
        };
    }

    /**
     * Cookie « se souvenir de moi » (nom par defaut de Spring Security) : meme attribut SameSite=Lax que le cookie
     * de session (server.servlet.session.cookie.same-site), applique par Tomcat a l'ecriture du cookie.
     */
    @Bean
    public org.springframework.boot.web.server.servlet.CookieSameSiteSupplier sameSiteSeSouvenirDeMoi() {
        return org.springframework.boot.web.server.servlet.CookieSameSiteSupplier.ofLax().whenHasName("remember-me");
    }

    @Bean
    public SpringSecurityDialect springSecurityDialect() {
        return new SpringSecurityDialect();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
