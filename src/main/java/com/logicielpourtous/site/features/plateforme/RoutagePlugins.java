package com.logicielpourtous.site.features.plateforme;

import com.logicielpourtous.site.features.commun.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.sdk.WidgetPublic;
import com.logicielpourtous.site.sdk.WidgetPublicDeclare;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.HttpRequestHandler;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Route les requêtes des plugins vers le {@link RequestMappingHandlerMapping} propre à la génération active du
 * plugin : {@code /api/plugins/<nom>/...} (API JSON, chaîne à jeton) pour les {@code @RestController}, et
 * {@code /p/<nom>/...} (pages HTML et fragments HTMX, chaîne à session et CSRF) pour les autres {@code @Controller}.
 * Aucune route de plugin n'est jamais ajoutée au mapping du cœur : la bascule est une simple écriture dans une table
 * de génération active.
 * <p>
 * Deux espaces sont RÉSERVÉS au noyau, aucun mapping de plugin ne peut les revendiquer :
 * {@code /api/plugins/*}{@code /ui/**} ({@link PluginUiController}, ouvert sans jeton) et
 * {@code /p/*}{@code /static/**} ({@link PluginStatiquesController}).
 * <p>
 * <b>Règles pour les auteurs de plugins</b> :
 * <ul>
 * <li>{@code @RestController} : routé sous {@code /api/plugins/<nom>} (JWT, sans CSRF) ;</li>
 * <li>{@code @Controller} (page ou fragment ; noms de vue {@code plugins/<nom>/...}, gabarit
 * {@code templates/plugins/<nom>/....html} dans le jar) : routé sous {@code /p/<nom>} (session et CSRF) ;</li>
 * <li>une classe {@code @Controller} avec {@code @ResponseBody} au niveau de la classe est routée sous
 * {@code /p}, pas sous {@code /api/plugins} ;</li>
 * <li>un plugin ne doit rendre que SES PROPRES gabarits {@code plugins/<nom>/...} : rendre ceux d'un autre plugin
 * est techniquement possible mais non compté en vol (le jar peut être fermé pendant le rendu) et non supporté ;</li>
 * <li>ne jamais placer d'objet d'une classe du plugin dans la session HTTP ni dans les attributs flash : ils
 * retiendraient l'ancien chargeur de classes après une mise à jour à chaud ;</li>
 * <li>page ou fragment : le choix est celui du plugin. Les écrans du socle ne renvoient un fragment que pour une requête
 * HTMX ordinaire ({@code HtmxRequetes#fragmentSeulement} : {@code HX-Request} sans {@code HX-Boosted} ni
 * {@code HX-History-Restore-Request}). Une page de plugin qui répond par un fragment doit appliquer la même règle,
 * sinon une navigation boostée (clic sur une tuile) ou une restauration de l'historique remplacerait tout le corps de
 * la page par ce fragment ;</li>
 * <li>noms d'attributs de modèle RÉSERVÉS au socle, à ne pas réutiliser pour autre chose : {@code apps},
 * {@code uiSlots}, {@code tuiles}, {@code titre}, {@code moduleActif}, {@code menuModule}, {@code fil}, {@code espaces} ;</li>
 * <li>le cœur applique aux pages {@code /p/**} les mêmes gardes que ses écrans : contexte de tenant et obligation de
 * changer un mot de passe temporaire (redirection vers {@code /change-password}), avant tout intercepteur du plugin ;</li>
 * <li>{@code @Controller} annoté {@link WidgetPublic} : routé sous {@code /pub/<nom>} et NI page NI API (jamais sous
 * {@code /p} ni {@code /api/plugins}), joignable SANS connexion, mais seulement aux chemins et méthodes déclarés dans
 * le manifeste (voir ci-dessous).</li>
 * </ul>
 * <p>
 * <b>Passerelle publique {@code /pub/<nom>/...}</b> : liste blanche. Une requête n'est servie que si (méthode, chemin
 * exact sous {@code /pub/<nom>}) est un {@code cheminAffichage} (GET) ou un {@code cheminEnvoi} (POST) déclaré par
 * {@code widgetsPublics()} du manifeste de la génération annoncée par {@link FiltreEnVol}. Tout le reste donne
 * {@code null} (le même 404 qu'un chemin inconnu). Aucune garde de pages n'est appliquée (ni tenant, ni mot de passe,
 * ni session) : le contrôleur du plugin porte seul la validation de ses entrées. Toute adresse suspecte
 * ({@code ;}, {@code %}, {@code ..}, {@code //}, antislash) est refusée sur le chemin BRUT avant de chercher un
 * gestionnaire, et la comparaison est exacte (sensible à la casse, sans barre finale).
 * <p>
 * <b>Protection de l'envoi anonyme</b> ({@link ProtectionWidgetPublic}, {@link FiltreCorpsPublic}) : chaque POST est
 * contrôlé AVANT le plugin (taille, jeton signé lié au widget, champ piège, débit) et refusé en 200 neutre sinon. Sans
 * ce composant (contexte sans protection), un POST {@code /pub} n'est PAS servi (404) : la passerelle ne s'ouvre
 * jamais sans protection.
 */
@Component
@ConditionalOnProperty(name = "app.plateforme.actif", havingValue = "true")
public class RoutagePlugins implements HandlerMapping, Ordered {

	private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RoutagePlugins.class);

	static final String PREFIXE = "/api/plugins/";

	/** Pages HTML (et fragments HTMX) des plugins, servies sur la chaine web a session. */
	static final String PREFIXE_PAGES = "/p/";

	/** Widgets publics des plugins ({@link WidgetPublic}), servis SANS connexion, à liste blanche de chemins. */
	static final String PREFIXE_PUB = "/pub/";

	/** Attribut de requête : génération annoncée par {@link FiltreEnVol} (celle qui sera réellement servie). */
	static final String ATTRIBUT_GENERATION = RoutagePlugins.class.getName() + ".generation";

	/** Valeur de l'attribut quand le filtre n'a trouvé aucune génération active : le routage répond 404. */
	static final Object AUCUNE_GENERATION = new Object();

	private static final HttpRequestHandler MAINTENANCE = (requete, reponse) -> {
		reponse.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
		reponse.setHeader("Retry-After", "2");
		reponse.setContentType("application/json;charset=UTF-8");
		reponse.getWriter().write("{\"erreur\":\"mise a jour en cours\"}");
	};

	private static final HttpRequestHandler MAINTENANCE_PUBLIQUE = (requete, reponse) -> {
		reponse.setHeader("Cache-Control", "no-store");
		MAINTENANCE.handleRequest(requete, reponse);
	};

	/**
	 * Espace {@code /api/plugins/<nom>/ui/**} réservé au noyau ({@link PluginUiController}) : il est ouvert sans jeton
	 * par la sécurité, aucun mapping de plugin ne doit donc pouvoir le revendiquer (ni y masquer les fichiers). Le
	 * matcher travaille sur le chemin décodé et normalisé de la requête (jamais sur la chaîne brute : {@code %75i} est
	 * {@code ui} pour la sécurité comme pour lui).
	 */
	private static final RequestMatcher ESPACE_UI = PathPatternRequestMatcher
			.pathPattern("/api/plugins/*/ui/**");

	/**
	 * Espace {@code /p/<nom>/static/**} réservé au noyau ({@link PluginStatiquesController}), pour les mêmes raisons
	 * que {@link #ESPACE_UI} : aucun mapping de plugin ne peut y répondre ni y masquer les fichiers.
	 */
	private static final RequestMatcher ESPACE_STATIC = PathPatternRequestMatcher.pathPattern("/p/*/static/**");

	/** Gardes du noyau (tenant, changement de mot de passe) appliqués aux pages {@code /p/**} ; {@code null} : aucun. */
	private HandlerInterceptor gardesPages;

	@org.springframework.beans.factory.annotation.Autowired
	void setGardesPages(
			@org.springframework.beans.factory.annotation.Qualifier("interceptorPagesPlugins") org.springframework.beans.factory.ObjectProvider<HandlerInterceptor> gardes) {
		this.gardesPages = gardes.getIfAvailable();
	}

	/** Protection de l'envoi anonyme des widgets publics ; {@code null} : les POST {@code /pub} ne sont pas servis. */
	private ProtectionWidgetPublic protectionPublique;

	@org.springframework.beans.factory.annotation.Autowired
	void setProtectionPublique(org.springframework.beans.factory.ObjectProvider<ProtectionWidgetPublic> protection) {
		this.protectionPublique = protection.getIfAvailable();
	}

	private final Map<String, PluginGeneration> routes = new ConcurrentHashMap<>();

	private final Set<String> maintenance = ConcurrentHashMap.newKeySet();

	/**
	 * Par plugin, instantané des couples « METHODE chemin » de la liste blanche publique de la génération routée.
	 * Permet de répondre 503 (et non 404) pendant une mise à jour réelle, où la route est retirée alors que la
	 * maintenance est active : seuls les chemins DÉCLARÉS reçoivent 503, les autres restent 404.
	 */
	private final Map<String, Set<String>> listeBlanchePublique = new ConcurrentHashMap<>();

	/**
	 * Construit le mapping MVC propre à la génération (contexte du plugin) : préfixe {@code /api/plugins/<nom>} pour
	 * les {@code @RestController}, {@code /p/<nom>} pour les autres {@code @Controller} (prédicats disjoints).
	 * Le mapping résout lui-même les beans dans le contexte du plugin (pas dans celui du cœur).
	 */
	public static RequestMappingHandlerMapping creerMapping(PluginGeneration gen) {
		ClassLoader chargeurDuPlugin = gen.loader;
		RequestMappingHandlerMapping mapping = new RequestMappingHandlerMapping() {
			/**
			 * Seules les classes chargées par le chargeur de la génération deviennent des routes du plugin : un
			 * contrôleur du cœur (importé ou scanné par le contexte du plugin) n'est jamais exposé sous /p/<nom> ni sous
			 * {@code /api/plugins/<nom>}. Une sous-classe CGLIB d'une classe du plugin garde le chargeur du plugin.
			 */
			@Override
			protected boolean isHandler(Class<?> beanType) {
				// Doit etre un @Controller (donc recevoir l'un des deux prefixes) : une classe qui ne porterait que
				// @RequestMapping serait sinon montee sans prefixe.
				return beanType.getClassLoader() == chargeurDuPlugin
						&& AnnotatedElementUtils.hasAnnotation(beanType, Controller.class) && super.isHandler(beanType);
			}
		};
		mapping.setApplicationContext(gen.contexte);
		// Trois prefixes aux predicats STRICTEMENT DISJOINTS : une classe en recoit exactement un.
		// @WidgetPublic (y compris par meta-annotation) -> /pub, et jamais page ni API ; sinon @RestController -> API
		// JSON ; sinon @Controller -> pages HTML. Une classe non annotee n'est donc jamais montee sous /pub.
		Map<String, Predicate<Class<?>>> prefixes = new LinkedHashMap<>();
		prefixes.put(PREFIXE_PUB + gen.nom, c -> estWidgetPublic(c));
		prefixes.put(PREFIXE + gen.nom,
				c -> !estWidgetPublic(c) && AnnotatedElementUtils.hasAnnotation(c, RestController.class));
		prefixes.put(PREFIXE_PAGES + gen.nom,
				c -> !estWidgetPublic(c) && !AnnotatedElementUtils.hasAnnotation(c, RestController.class));
		mapping.setPathPrefixes(prefixes);
		mapping.afterPropertiesSet();
		gen.mapping = mapping;
		return mapping;
	}

	private static boolean estWidgetPublic(Class<?> classe) {
		return AnnotatedElementUtils.hasAnnotation(classe, WidgetPublic.class);
	}

	public void router(String nom, PluginGeneration gen) {
		routes.put(nom, gen);
		// Instantane de la liste blanche publique de CETTE generation (remplace celui de la precedente).
		listeBlanchePublique.put(nom, instantane(gen.manifeste()));
	}

	/**
	 * Retire la route seulement si elle pointe encore sur cette génération (pas sur une plus récente). L'instantané de
	 * la liste blanche publique est conservé tant que le plugin est en maintenance (voir {@link #maintenance}) : une
	 * mise à jour réelle active la maintenance PUIS retire la route.
	 */
	public void retirerRoute(String nom, PluginGeneration gen) {
		if (routes.remove(nom, gen) && !maintenance.contains(nom)) {
			listeBlanchePublique.remove(nom);
		}
	}

	public void maintenance(String nom, boolean actif) {
		if (actif) {
			maintenance.add(nom);
		}
		else {
			maintenance.remove(nom);
			// Fin de maintenance sans route (desinstallation reelle) : l'instantane ne sert plus a rien.
			if (!routes.containsKey(nom)) {
				listeBlanchePublique.remove(nom);
			}
		}
	}

	public boolean enMaintenance(String nom) {
		return maintenance.contains(nom);
	}

	/** Génération actuellement routée pour ce plugin, ou {@code null}. */
	PluginGeneration generationActive(String nom) {
		return routes.get(nom);
	}

	/**
	 * Nom du plugin visé par un chemin {@code /api/plugins/<nom>/...}, {@code /p/<nom>/...} ou {@code /pub/<nom>/...},
	 * ou {@code null} sinon. Appelants : {@link FiltreEnVol} (comptage en vol et nettoyage du tenant) et
	 * {@link #getHandler}.
	 */
	static String nomDuPlugin(String chemin) {
		if (chemin == null) {
			return null;
		}
		String prefixe = chemin.startsWith(PREFIXE) ? PREFIXE
				: chemin.startsWith(PREFIXE_PAGES) ? PREFIXE_PAGES : chemin.startsWith(PREFIXE_PUB) ? PREFIXE_PUB : null;
		if (prefixe == null) {
			return null;
		}
		int fin = chemin.indexOf('/', prefixe.length());
		String nom = fin < 0 ? chemin.substring(prefixe.length()) : chemin.substring(prefixe.length(), fin);
		return nom.isEmpty() ? null : nom;
	}

	@Override
	public HandlerExecutionChain getHandler(HttpServletRequest requete) throws Exception {
		String chemin = requete.getRequestURI().substring(requete.getContextPath().length());
		String nom = nomDuPlugin(chemin);
		if (nom == null) {
			return null;
		}
		if (chemin.startsWith(PREFIXE_PUB)) {
			return handlerPublic(requete, chemin, nom);
		}
		if (maintenance.contains(nom)) {
			return new HandlerExecutionChain(MAINTENANCE);
		}
		if (ESPACE_UI.matches(requete) || ESPACE_STATIC.matches(requete)) {
			return null; // mapping du cœur (PluginUiController, PluginStatiquesController), jamais celui du plugin
		}
		// Seule la génération annoncée (et donc comptée) par FiltreEnVol peut servir la requête : jamais de nouvelle
		// consultation des routes ici, sinon une génération non comptée pourrait être drainée en pleine requête.
		// Attribut absent ou AUCUNE_GENERATION : 404.
		PluginGeneration gen = requete.getAttribute(ATTRIBUT_GENERATION) instanceof PluginGeneration annoncee
				&& annoncee.nom.equals(nom) ? annoncee : null;
		if (gen == null || gen.mapping == null) {
			return null;
		}
		HandlerExecutionChain chaine = gen.mapping.getHandler(requete);
		if (chaine == null) {
			return null;
		}
		String etiquette = gen.etiquette();
		chaine.addInterceptor(0, new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest req, HttpServletResponse rep, Object handler) {
				rep.setHeader("X-Plugin", etiquette);
				return true;
			}
		});
		if (gardesPages != null && requete.getRequestURI().startsWith(requete.getContextPath() + PREFIXE_PAGES)) {
			// Pages : mêmes gardes que les écrans du cœur (tenant, mot de passe temporaire), avant celles du plugin.
			chaine.addInterceptor(0, gardesPages);
		}
		return chaine;
	}

	/**
	 * Passerelle publique : liste blanche (méthode, chemin exact) du manifeste de la génération annoncée, puis
	 * maintenance, puis gestionnaire du plugin. Le refus est toujours {@code null} (404 identique), jamais une erreur
	 * qui trahirait l'existence d'un plugin ou d'une route.
	 */
	private HandlerExecutionChain handlerPublic(HttpServletRequest requete, String chemin, String nom)
			throws Exception {
		if (!adresseSure(chemin)) {
			return null;
		}
		String sousChemin = chemin.substring(PREFIXE_PUB.length() + nom.length());
		// Maintenance : la route peut deja etre retiree (mise a jour reelle), donc pas de generation annoncee ; on se
		// fie a l'instantane de la liste blanche. Un chemin non declare reste un 404 (rien n'est revele).
		if (maintenance.contains(nom)) {
			Set<String> blanche = listeBlanchePublique.get(nom);
			return blanche != null && blanche.contains(requete.getMethod() + " " + sousChemin)
					? new HandlerExecutionChain(MAINTENANCE_PUBLIQUE) : null;
		}
		// Seule la generation annoncee (et comptee) par FiltreEnVol peut servir la requete (voir plus bas).
		PluginGeneration gen = requete.getAttribute(ATTRIBUT_GENERATION) instanceof PluginGeneration annoncee
				&& annoncee.nom.equals(nom) ? annoncee : null;
		WidgetPublicDeclare widget = gen == null || gen.mapping == null ? null
				: trouver(gen.manifeste(), requete.getMethod(), sousChemin);
		if (widget == null) {
			return null;
		}
		ProtectionWidgetPublic protection = protectionPublique;
		if (protection == null && "POST".equals(requete.getMethod())) {
			return null; // jamais d'envoi anonyme sans protection
		}
		HandlerExecutionChain chaine;
		try {
			chaine = gen.mapping.getHandler(requete);
		}
		catch (jakarta.servlet.ServletException e) {
			// 405/415/400/406 selon method/consumes/params/produces du plugin : meme 404 neutre qu'un chemin non declare.
			log.debug("Widget public : requete refusee par le mapping du plugin '{}' ({})", nom,
					e.getClass().getSimpleName());
			return null;
		}
		catch (RuntimeException e) {
			// Erreur de programmation (du plugin ou du coeur) : trace au journal (sans texte de requete), 404 neutre.
			log.warn("Widget public : erreur inattendue du mapping du plugin '{}'", nom, e);
			return null;
		}
		if (chaine == null) {
			return null;
		}
		if (protection != null) {
			// Protection (jeton, piege, debit, taille) : apres le nettoyage du tenant ci-dessous, avant le plugin.
			chaine.addInterceptor(0, protection.intercepteur(nom, widget));
		}
		// AUCUNE garde de pages : ni tenant, ni mot de passe temporaire, ni session. /pub n'a JAMAIS de contexte de
		// tenant : /pub/** est exclu du TenantInterceptor du coeur, donc c'est cet intercepteur (en premier) qui vide le
		// ThreadLocal avant le plugin (valeur laissee par une requete precedente du thread, ou posee plus tot dans la
		// chaine de filtres) et apres lui (un plugin ne laisse rien sur le thread).
		chaine.addInterceptor(0, new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest req, HttpServletResponse rep, Object handler) {
				TenantContext.clear();
				// Le visiteur est anonyme pour le plugin, meme s'il a une session ouverte : aucune identite transmise.
				SecurityContextHolder.clearContext();
				rep.setHeader("Cache-Control", "no-store");
				return true;
			}

			@Override
			public void afterCompletion(HttpServletRequest req, HttpServletResponse rep, Object handler,
					Exception ex) {
				TenantContext.clear();
			}
		});
		return chaine;
	}

	private static Set<String> instantane(ManifestePlugin manifeste) {
		Set<String> blanche = ConcurrentHashMap.newKeySet();
		if (manifeste != null && manifeste.widgetsPublics() != null) {
			for (WidgetPublicDeclare w : manifeste.widgetsPublics()) {
				if (w.cheminAffichage() != null) {
					blanche.add("GET " + w.cheminAffichage());
				}
				if (w.cheminEnvoi() != null) {
					blanche.add("POST " + w.cheminEnvoi());
				}
			}
		}
		return blanche;
	}

	/** Chemin brut sans rien d'ambigu : ni {@code ;}, {@code %}, {@code ..}, {@code //}, antislash ni contrôle. */
	static boolean adresseSure(String chemin) {
		if (chemin.contains("..") || chemin.contains("//")) {
			return false;
		}
		for (int i = 0; i < chemin.length(); i++) {
			char c = chemin.charAt(i);
			if (c == ';' || c == '%' || c == '\\' || Character.isISOControl(c)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Le widget dont {@code sousChemin} (commençant par {@code /}) est EXACTEMENT le chemin déclaré pour cette méthode
	 * (le premier déclaré si deux widgets partageaient un chemin), ou {@code null}.
	 */
	private static WidgetPublicDeclare trouver(ManifestePlugin manifeste, String methode, String sousChemin) {
		if (manifeste == null || manifeste.widgetsPublics() == null || sousChemin.isEmpty()) {
			return null;
		}
		for (WidgetPublicDeclare w : manifeste.widgetsPublics()) {
			if ("GET".equals(methode) && sousChemin.equals(w.cheminAffichage())
					|| "POST".equals(methode) && w.cheminEnvoi() != null && sousChemin.equals(w.cheminEnvoi())) {
				return w;
			}
		}
		return null;
	}

	@Override
	public boolean usesPathPatterns() {
		return true;
	}

	/** Juste avant le {@code RequestMappingHandlerMapping} du cœur (ordre 0). */
	@Override
	public int getOrder() {
		return -1;
	}

}
