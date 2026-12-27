package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.sdk.ModeMiseAJour;
import com.logicielpourtous.site.sdk.WidgetPublicDeclare;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Passerelle publique {@code /pub/<plugin>/...} : liste blanche de chemins déclarés dans le manifeste, sans connexion.
 *
 * <p>Méthode de test : application complète ({@code @SpringBootTest}, plateforme active) donc VRAIE chaîne de sécurité
 * (permitAll, CSRF ciblé, pare-feu strict), VRAI {@link RoutagePlugins} et VRAI {@link FiltreEnVol}. Le plugin d'essai
 * n'est pas un jar réel installé par le {@link PluginManager} (lourd : signature, migrations) : ses contrôleurs sont
 * compilés à la volée dans un jar d'essai, chargés par un vrai {@link PluginClassLoader} et montés dans un contexte
 * enfant, exactement comme le font les tests de câblage ({@link RoutagePluginsTest}).
 */
@SpringBootTest
@AutoConfigureMockMvc
class PasserelleWidgetsPublicsTest {

	@DynamicPropertySource
	static void proprietes(DynamicPropertyRegistry registre) {
		registre.add("app.plateforme.actif", () -> "true");
		registre.add("app.plateforme.repertoire-plugins",
				() -> java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "pub-it-" + UUID.randomUUID())
						.toString());
		registre.add("app.role", () -> "MASTER");
		registre.add("captcha.enabled", () -> "false");
		registre.add("app.jwt.secret", () -> UUID.randomUUID() + "-" + UUID.randomUUID().toString().substring(0, 27));
	}

	private static final String CONTROLEUR_PUBLIC = """
			package x;
			@org.springframework.stereotype.Controller
			@com.logicielpourtous.site.sdk.WidgetPublic
			public class Formulaire {
			    @org.springframework.web.bind.annotation.GetMapping("/formulaire")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String afficher() { return "<form id=\\"w\\">fragment-public</form>"; }

			    @org.springframework.web.bind.annotation.PostMapping("/envoi")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String envoyer() { return "envoi-recu"; }

			    // Atteignable si la verification de methode de la passerelle disparait.
			    @org.springframework.web.bind.annotation.RequestMapping(value = "/formulaire",
			            method = { org.springframework.web.bind.annotation.RequestMethod.PUT,
			                       org.springframework.web.bind.annotation.RequestMethod.DELETE })
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String modifier() { return "modification-recue"; }

			    @org.springframework.web.bind.annotation.GetMapping("/casse")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String casse() { throw new IllegalStateException("secret-interne-du-plugin"); }

			    // Declare, mais exige un Content-Type JSON et un parametre : sinon le mapping leve 415/400.
			    @org.springframework.web.bind.annotation.PostMapping(value = "/strict", consumes = "application/json",
			            params = "a=1")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String strict() { return "strict-servi"; }

			    @org.springframework.web.bind.annotation.GetMapping("/tenant")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String tenant() {
			        return "tenant=" + com.logicielpourtous.site.features.commun.TenantContext.getCurrentTenant();
			    }

			    // Pose un tenant et le laisse sur le thread (un plugin negligent).
			    @org.springframework.web.bind.annotation.PostMapping("/laisse-tenant")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String laisseTenant() {
			        com.logicielpourtous.site.features.commun.TenantContext.setCurrentTenant("p_du_plugin");
			        return "pose";
			    }

			    @org.springframework.web.bind.annotation.GetMapping("/non-declare")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String nonDeclare() { return "non-declare-servi"; }
			}
			""";

	/** Contrôleur NON annoté : page {@code /p/x/...}, jamais montée sous {@code /pub}. */
	private static final String CONTROLEUR_PAGE = """
			package x;
			@org.springframework.stereotype.Controller
			public class Liste {
			    @org.springframework.web.bind.annotation.GetMapping("/liste")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String liste() { return "page-privee"; }
			}
			""";

	private static final String CONTROLEUR_MAINTENANCE = """
			package y;
			@org.springframework.stereotype.Controller
			@com.logicielpourtous.site.sdk.WidgetPublic
			public class Widget {
			    @org.springframework.web.bind.annotation.GetMapping("/w")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String w() { return "widget-y"; }
			}
			""";

	@TempDir
	static Path dossier;

	@Autowired
	private MockMvc mvc;

	@Autowired
	private ApplicationContext coeur;

	@Autowired
	private RoutagePlugins routage;

	private PluginGeneration x;

	private PluginGeneration y;

	private final List<ConfigurableApplicationContext> contextes = new ArrayList<>();

	private final List<PluginClassLoader> loaders = new ArrayList<>();

	@BeforeEach
	void monter() throws Exception {
		x = monter("x", Map.of("x.Formulaire", CONTROLEUR_PUBLIC, "x.Liste", CONTROLEUR_PAGE),
				List.of(new WidgetPublicDeclare("formulaire", "Formulaire", "/formulaire", "/envoi"),
						new WidgetPublicDeclare("casse", "Casse", "/casse", null),
						new WidgetPublicDeclare("strict", "Strict", "/strict-vue", "/strict"),
						new WidgetPublicDeclare("tenant", "Tenant", "/tenant", "/laisse-tenant"),
						// Chemin déclaré mais porté par un contrôleur NON annoté : doit rester introuvable sous /pub.
						new WidgetPublicDeclare("liste", "Liste", "/liste", null)));
		y = monter("y", Map.of("y.Widget", CONTROLEUR_MAINTENANCE),
				List.of(new WidgetPublicDeclare("w", "W", "/w", null)));
	}

	@AfterEach
	void demonter() throws Exception {
		routage.maintenance("y", false);
		routage.retirerRoute("x", x);
		routage.retirerRoute("y", y);
		for (ConfigurableApplicationContext c : contextes) {
			c.close();
		}
		for (PluginClassLoader l : loaders) {
			l.close();
		}
	}

	private PluginGeneration monter(String nom, Map<String, String> sources, List<WidgetPublicDeclare> widgets)
			throws Exception {
		Path jar = JarDePluginDeTest.creer(dossier.resolve(nom + UUID.randomUUID()), nom, "1.0.0", Map.of(), Map.of(),
				sources);
		PluginGeneration gen = new PluginGeneration(nom, "1.0.0", jar);
		gen.loader = new PluginClassLoader(gen.etiquette(), jar.toUri().toURL(), getClass().getClassLoader());
		loaders.add(gen.loader);
		AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
		ctx.setParent(coeur);
		ctx.setClassLoader(gen.loader);
		List<Class<?>> classes = new ArrayList<>();
		for (String c : sources.keySet()) {
			classes.add(gen.loader.loadClass(c));
		}
		ctx.register(classes.toArray(Class<?>[]::new));
		ctx.refresh();
		contextes.add(ctx);
		gen.contexte = ctx;
		gen.manifeste = new ManifestePlugin(nom, "1.0.0", "0.0.0", null, ModeMiseAJour.CHAUD, nom, nom + ".Conf",
				List.of(), List.of(), List.of(), List.of(), List.of(), widgets);
		RoutagePlugins.creerMapping(gen);
		routage.router(nom, gen);
		return gen;
	}

	private static void aucuneSession(MvcResult r) {
		assertThat(r.getRequest().getSession(false)).as("aucune session ne doit etre creee").isNull();
		assertThat(r.getResponse().getHeaders("Set-Cookie")).isEmpty();
	}

	private MvcResult jouer(MockHttpServletRequestBuilder requete) throws Exception {
		return mvc.perform(requete).andReturn();
	}

	/** Requête directe au mapping (sans pare-feu ni filtres), avec la génération annoncée comme le fait le filtre. */
	private Object handler(String methode, String uri) throws Exception {
		MockHttpServletRequest requete = new MockHttpServletRequest(methode, uri);
		requete.setAttribute(RoutagePlugins.ATTRIBUT_GENERATION, uri.startsWith("/pub/y/") ? y : x);
		return routage.getHandler(requete);
	}

	// ---- chemins déclarés ----

	@Test
	void get_declare_anonyme_renvoie_le_fragment() throws Exception {
		MvcResult res = jouer(get("/pub/x/formulaire"));
		aucuneSession(res);
		MockHttpServletResponse r = res.getResponse();
		assertThat(r.getStatus()).isEqualTo(200);
		assertThat(r.getContentAsString()).contains("fragment-public");
		assertThat(r.getHeader("X-Plugin")).isEqualTo(x.etiquette());
	}

	@Test
	void post_declare_anonyme_sans_jeton_session_joint_le_plugin() throws Exception {
		// Le POST n'exige PAS le jeton CSRF de session (le jeton HMAC de la tache 4 le remplacera).
		MockHttpServletResponse r = jouer(post("/pub/x/envoi")).getResponse();
		assertThat(r.getStatus()).isEqualTo(200);
		assertThat(r.getContentAsString()).isEqualTo("envoi-recu");
	}

	@Test
	void la_reponse_ne_cree_aucun_cookie_et_n_est_jamais_mise_en_cache() throws Exception {
		for (MockHttpServletRequestBuilder b : List.of(get("/pub/x/formulaire"), post("/pub/x/envoi"))) {
			MvcResult res = jouer(b);
			aucuneSession(res);
			MockHttpServletResponse r = res.getResponse();
			assertThat(r.getStatus()).isEqualTo(200);
			assertThat(r.getHeaders("Set-Cookie")).isEmpty();
			assertThat(r.getCookies()).isEmpty();
			assertThat(r.getHeader("Cache-Control")).isEqualTo("no-store");
		}
	}

	// ---- liste blanche ----

	@Test
	void un_chemin_non_declare_est_404_meme_s_il_existe_dans_le_plugin() throws Exception {
		for (String uri : List.of("/pub/x/non-declare", "/pub/x/autre", "/pub/x", "/pub/x/", "/pub/inconnu/formulaire")) {
			MvcResult res = jouer(get(uri));
			assertThat(res.getResponse().getStatus()).as(uri).isEqualTo(404);
			aucuneSession(res); // le TenantInterceptor du coeur ne doit pas s'appliquer a /pub
		}
	}

	@Test
	void une_methode_non_declaree_est_404() throws Exception {
		List<MockHttpServletRequestBuilder> refus = List.of(post("/pub/x/formulaire"), get("/pub/x/envoi"),
				put("/pub/x/formulaire"), delete("/pub/x/formulaire"), head("/pub/x/formulaire"),
				options("/pub/x/formulaire"), put("/pub/x/envoi"), head("/pub/x/envoi"), options("/pub/x/envoi"),
				post("/pub/x/casse"), post("/pub/x/liste"));
		for (MockHttpServletRequestBuilder b : refus) {
			MvcResult res = jouer(b);
			aucuneSession(res);
			MockHttpServletResponse r = res.getResponse();
			assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(404);
			assertThat(r.getContentAsString()).doesNotContain("modification-recue").doesNotContain("fragment-public")
					.doesNotContain("envoi-recu");
		}
	}

	@Test
	void methodes_non_declarees_le_mapping_ne_donne_aucun_gestionnaire() throws Exception {
		assertThat(handler("GET", "/pub/x/formulaire")).isNotNull();
		assertThat(handler("POST", "/pub/x/envoi")).isNotNull();
		for (String[] cas : new String[][] { { "POST", "/pub/x/formulaire" }, { "GET", "/pub/x/envoi" },
				{ "PUT", "/pub/x/formulaire" }, { "DELETE", "/pub/x/formulaire" }, { "HEAD", "/pub/x/formulaire" },
				{ "OPTIONS", "/pub/x/formulaire" }, { "PATCH", "/pub/x/envoi" } }) {
			assertThat(handler(cas[0], cas[1])).as(cas[0] + " " + cas[1]).isNull();
		}
	}

	@Test
	void plugin_inconnu_donne_le_meme_404_qu_un_chemin_inconnu() throws Exception {
		MockHttpServletResponse inconnu = jouer(get("/pub/inconnu/formulaire")).getResponse();
		MockHttpServletResponse chemin = jouer(get("/pub/x/absent")).getResponse();
		MockHttpServletResponse methode = jouer(post("/pub/x/formulaire")).getResponse();
		assertThat(inconnu.getStatus()).isEqualTo(404);
		assertThat(chemin.getStatus()).isEqualTo(404);
		assertThat(inconnu.getContentAsString()).isEqualTo(chemin.getContentAsString());
		assertThat(methode.getContentAsString()).isEqualTo(chemin.getContentAsString());
		assertThat(inconnu.getHeader("X-Plugin")).isNull();
		assertThat(chemin.getHeader("X-Plugin")).isNull();
	}

	// ---- maintenance ----

	@Test
	void maintenance_donne_503_avec_retry_after() throws Exception {
		routage.maintenance("y", true);
		MockHttpServletResponse r = jouer(get("/pub/y/w")).getResponse();
		assertThat(r.getStatus()).isEqualTo(503);
		assertThat(r.getHeader("Retry-After")).isEqualTo("2");
		assertThat(r.getContentAsString()).doesNotContain("widget-y");
		assertThat(r.getHeaders("Set-Cookie")).isEmpty();
		routage.maintenance("y", false);
		assertThat(jouer(get("/pub/y/w")).getResponse().getStatus()).isEqualTo(200);
	}

	@Test
	void maintenance_reelle_la_route_est_retiree_apres_l_activation_donne_503_pour_le_declare_seulement()
			throws Exception {
		// Comme PluginManager.miseAJour : maintenance ACTIVEE puis route RETIREE (le filtre annonce AUCUNE_GENERATION).
		routage.maintenance("y", true);
		routage.retirerRoute("y", y);
		MvcResult declare = jouer(get("/pub/y/w"));
		assertThat(declare.getResponse().getStatus()).isEqualTo(503);
		assertThat(declare.getResponse().getHeader("Retry-After")).isEqualTo("2");
		assertThat(declare.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
		aucuneSession(declare);
		for (MockHttpServletRequestBuilder b : List.of(get("/pub/y/autre"), post("/pub/y/w"), put("/pub/y/w"),
				get("/pub/y/w/"), get("/pub/inconnu/w"))) {
			MvcResult res = jouer(b);
			assertThat(res.getResponse().getStatus()).isEqualTo(404);
			aucuneSession(res);
		}
		// Fin de maintenance avec la nouvelle generation routee.
		PluginGeneration neuve = monter("y", Map.of("y.Widget", CONTROLEUR_MAINTENANCE),
				List.of(new WidgetPublicDeclare("w", "W", "/w", null)));
		routage.maintenance("y", false);
		MockHttpServletResponse apres = jouer(get("/pub/y/w")).getResponse();
		assertThat(apres.getStatus()).isEqualTo(200);
		assertThat(apres.getHeader("X-Plugin")).isEqualTo(neuve.etiquette());
		routage.retirerRoute("y", neuve);
	}

	@Test
	void desinstallation_reelle_apres_maintenance_ne_laisse_plus_de_503() throws Exception {
		routage.maintenance("y", true);
		routage.retirerRoute("y", y);
		routage.maintenance("y", false);
		assertThat(jouer(get("/pub/y/w")).getResponse().getStatus()).isEqualTo(404);
	}

	@Test
	void maintenance_ne_revele_pas_un_chemin_non_declare() throws Exception {
		routage.maintenance("y", true);
		assertThat(jouer(get("/pub/y/autre")).getResponse().getStatus()).isEqualTo(404);
	}

	// ---- prefixes disjoints ----

	@Test
	void un_controleur_public_n_est_pas_joignable_sous_p_ni_sous_api_plugins() throws Exception {
		assertThat(x.mapping.getHandlerMethods().keySet().stream().map(Object::toString))
				.anyMatch(s -> s.contains("/pub/x/formulaire")).noneMatch(s -> s.contains("/p/x/formulaire"))
				.noneMatch(s -> s.contains("/api/plugins/x/formulaire"));
		assertThat(handler("GET", "/p/x/formulaire")).isNull();
		assertThat(handler("GET", "/api/plugins/x/formulaire")).isNull();
		assertThat(handler("GET", "/p/x/non-declare")).isNull();
	}

	@Test
	void un_controleur_non_annote_n_est_jamais_monte_sous_pub_meme_si_le_chemin_est_declare() throws Exception {
		assertThat(x.mapping.getHandlerMethods().keySet().stream().map(Object::toString))
				.anyMatch(s -> s.contains("/p/x/liste")).noneMatch(s -> s.contains("/pub/x/liste"));
		MockHttpServletResponse r = jouer(get("/pub/x/liste")).getResponse();
		assertThat(r.getStatus()).isEqualTo(404);
		assertThat(r.getContentAsString()).doesNotContain("page-privee");
		assertThat(handler("GET", "/pub/x/liste")).isNull();
	}

	@Test
	void un_chemin_declare_pub_n_ouvre_jamais_une_route_p() throws Exception {
		// /p/** reste reserve aux sessions ouvertes : sans connexion, redirection vers la connexion (jamais le fragment).
		for (String uri : List.of("/p/x/formulaire", "/p/x/liste", "/p/x/envoi", "/p/y/w")) {
			MockHttpServletResponse r = jouer(get(uri)).getResponse();
			assertThat(r.getStatus()).as(uri).isEqualTo(302);
			assertThat(r.getRedirectedUrl()).as(uri).endsWith("/login");
			assertThat(r.getContentAsString()).doesNotContain("fragment-public").doesNotContain("page-privee");
		}
		// Connecte mais SANS jeton CSRF : /p/** exige toujours le jeton (403), il n'est pas suspendu par /pub.
		assertThat(jouer(post("/p/x/envoi").with(user("u").roles("USER"))).getResponse().getStatus()).isEqualTo(403);
		assertThat(jouer(post("/p/x/envoi")).getResponse().getStatus()).isEqualTo(403);
		// Pendant : avec le jeton CSRF, le meme utilisateur n'est plus refuse (le 403 ci-dessus vient bien du CSRF).
		assertThat(jouer(post("/p/x/envoi").with(user("u").roles("USER")).with(
				org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
				.getResponse().getStatus()).isNotEqualTo(403);
	}

	@Test
	void api_plugins_sans_connexion_reste_refuse() throws Exception {
		for (String uri : List.of("/api/plugins/x/formulaire", "/api/plugins/x/liste", "/api/plugins/x/envoi")) {
			assertThat(jouer(get(uri)).getResponse().getStatus()).as(uri).isEqualTo(401);
		}
		assertThat(jouer(post("/api/plugins/x/envoi")).getResponse().getStatus()).isEqualTo(401);
	}

	// ---- adresses piegees ----

	@Test
	void les_adresses_piegees_ne_joignent_jamais_le_plugin() throws Exception {
		List<String> pieges = List.of("/pub/x/../p/x/liste", "/pub/x//formulaire", "/pub/x/%2e%2e/p/x/liste",
				"/pub/x/%2E%2E/liste", "/pub/x/formulaire;a=b", "/pub/x/formulaire%3Bx", "/pub/x/Formulaire",
				"/pub/x/FORMULAIRE", "/pub/x/formulaire/", "/pub/x/formulaire%2f", "/pub/x/%66ormulaire",
				"/pub/x/formulaire%00", "/pub/x/.%2e/formulaire", "/pub/x/formulaire/.", "/pub/x/./formulaire",
				"/pub//x/formulaire", "/pub/X/formulaire", "/pub/x\\formulaire", "/pub/x/formulaire%5c",
				"/pub/x/formulaire.", "/pub/x/formulaire%20");
		for (String uri : pieges) {
			MockHttpServletResponse r;
			try {
				r = jouer(get(URI.create(uri.replace("\\", "%5C").replace(" ", "%20")))).getResponse();
			}
			catch (org.springframework.security.web.firewall.RequestRejectedException e) {
				continue; // refus du pare-feu avant tout gestionnaire : acceptable
			}
			assertThat(r.getStatus()).as(uri).isIn(400, 404);
			assertThat(r.getContentAsString()).as(uri).doesNotContain("fragment-public").doesNotContain("page-privee");
		}
	}

	@Test
	void le_mapping_refuse_lui_meme_les_adresses_piegees_sans_compter_sur_le_pare_feu() throws Exception {
		assertThat(handler("GET", "/pub/x/formulaire")).isNotNull();
		List<String> pieges = List.of("/pub/x/../p/x/liste", "/pub/x//formulaire", "/pub/x/%2e%2e/formulaire",
				"/pub/x/%2E%2E/formulaire", "/pub/x/formulaire;a=b", "/pub/x/formulaire;", "/pub/x/Formulaire",
				"/pub/x/FORMULAIRE", "/pub/x/formulaire/", "/pub/x/%66ormulaire", "/pub/x/formulaire%00",
				"/pub/x/./formulaire", "/pub/x/formulaire/..", "/pub/x/formulaire\\", "/pub/x\\formulaire",
				"/pub/x/form..ulaire", "/pub/x/formulaire/x/../.");
		for (String uri : pieges) {
			assertThat(handler("GET", uri)).as(uri).isNull();
		}
		assertThat(handler("POST", "/pub/x/envoi/")).isNull();
		assertThat(handler("POST", "/pub/x/Envoi")).isNull();
		assertThat(handler("POST", "/pub/x/envoi;jsessionid=1")).isNull();
	}

	@Test
	void meme_declare_tel_quel_un_chemin_ambigu_n_est_jamais_servi() throws Exception {
		// Ceinture et bretelles : si un manifeste declarait (par erreur ou malveillance) un chemin ambigu, qu'une
		// normalisation de Spring ramenerait sur /formulaire, la passerelle le refuse quand meme sur le chemin brut.
		x.manifeste = new ManifestePlugin("x", "1.0.0", "0.0.0", null, ModeMiseAJour.CHAUD, "x", "x.Conf", List.of(),
				List.of(), List.of(), List.of(), List.of(),
				List.of(new WidgetPublicDeclare("a", "A", "/formulaire;a=b", "/%66ormulaire"),
						new WidgetPublicDeclare("b", "B", "/formulaire/.", "/envoi/")));
		for (String[] cas : new String[][] { { "GET", "/pub/x/formulaire;a=b" }, { "POST", "/pub/x/%66ormulaire" },
				{ "GET", "/pub/x/formulaire/." }, { "POST", "/pub/x/envoi/" } }) {
			assertThat(handler(cas[0], cas[1])).as(cas[0] + " " + cas[1]).isNull();
		}
	}

	@Test
	void une_exception_du_mapping_consumes_params_donne_le_meme_404_neutre() throws Exception {
		MvcResult neutre = jouer(get("/pub/x/absent"));
		for (MockHttpServletRequestBuilder b : List.of(post("/pub/x/strict"),
				post("/pub/x/strict").contentType("text/plain").param("a", "1"),
				post("/pub/x/strict").contentType("application/json"))) {
			MvcResult r = jouer(b);
			assertThat(r.getResponse().getStatus()).isEqualTo(404);
			assertThat(r.getResponse().getContentAsString()).isEqualTo(neutre.getResponse().getContentAsString());
			aucuneSession(r);
		}
		assertThat(jouer(post("/pub/x/strict").contentType("application/json").param("a", "1")).getResponse()
				.getContentAsString()).isEqualTo("strict-servi");
	}

	@Test
	void une_erreur_de_programmation_du_mapping_donne_404_neutre_et_une_trace_warn() throws Exception {
		MvcResult neutre = jouer(get("/pub/x/absent"));
		x.mapping = new org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping() {
			@Override
			protected org.springframework.web.method.HandlerMethod getHandlerInternal(
					jakarta.servlet.http.HttpServletRequest requete) {
				throw new IllegalStateException("bug-du-mapping");
			}
		};
		ch.qos.logback.classic.Logger journal = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory
				.getLogger(RoutagePlugins.class);
		ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> capture = new ch.qos.logback.core.read.ListAppender<>();
		capture.start();
		journal.addAppender(capture);
		try {
			MvcResult r = jouer(get("/pub/x/formulaire"));
			assertThat(r.getResponse().getStatus()).isEqualTo(404);
			assertThat(r.getResponse().getContentAsString()).isEqualTo(neutre.getResponse().getContentAsString());
			aucuneSession(r);
			assertThat(capture.list).anySatisfy(e -> {
				assertThat(e.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
				assertThat(e.getThrowableProxy()).isNotNull();
				assertThat(e.getThrowableProxy().getMessage()).isEqualTo("bug-du-mapping");
				assertThat(e.getFormattedMessage()).doesNotContain("formulaire");
			});
		}
		finally {
			journal.detachAppender(capture);
		}
	}

	@Test
	void seule_la_generation_annoncee_par_le_filtre_sert_la_requete() throws Exception {
		MockHttpServletRequest sans = new MockHttpServletRequest("GET", "/pub/x/formulaire");
		assertThat(routage.getHandler(sans)).isNull();
		MockHttpServletRequest aucune = new MockHttpServletRequest("GET", "/pub/x/formulaire");
		aucune.setAttribute(RoutagePlugins.ATTRIBUT_GENERATION, RoutagePlugins.AUCUNE_GENERATION);
		assertThat(routage.getHandler(aucune)).isNull();
		MockHttpServletRequest autre = new MockHttpServletRequest("GET", "/pub/x/formulaire");
		autre.setAttribute(RoutagePlugins.ATTRIBUT_GENERATION, y);
		assertThat(routage.getHandler(autre)).isNull();
		assertThat(handler("GET", "/pub/x/formulaire")).isNotNull();
	}

	@Test
	void le_contexte_de_tenant_laisse_sur_le_thread_n_est_jamais_vu_par_le_widget() throws Exception {
		// (a) /pub n'a jamais de contexte de tenant, meme si une requete precedente a laisse une valeur sur le thread.
		com.logicielpourtous.site.features.commun.TenantContext.setCurrentTenant("p_autre");
		try {
			MockHttpServletResponse r = jouer(get("/pub/x/tenant")).getResponse();
			assertThat(r.getStatus()).isEqualTo(200);
			assertThat(r.getContentAsString()).isEqualTo("tenant=null");
		}
		finally {
			com.logicielpourtous.site.features.commun.TenantContext.clear();
		}
	}

	@Test
	void un_widget_qui_pose_un_tenant_ne_le_laisse_pas_sur_le_thread() throws Exception {
		// (b)
		com.logicielpourtous.site.features.commun.TenantContext.clear();
		assertThat(jouer(post("/pub/x/laisse-tenant")).getResponse().getContentAsString()).isEqualTo("pose");
		assertThat(com.logicielpourtous.site.features.commun.TenantContext.getCurrentTenant()).isNull();
	}

	@Autowired
	private com.logicielpourtous.site.config.JwtTokenProvider jetons;

	@Test
	void un_jeton_bearer_n_apporte_aucun_tenant_au_widget() throws Exception {
		// (c) La chaine web (/pub) n'a pas le filtre JWT (reserve aux chaines /api) : un Bearer n'y pose rien, et le
		// ThreadLocal est de toute facon vide avant le plugin (voir le test (a)). /pub n'a JAMAIS de contexte de tenant.
		String jeton = jetons.generate(new org.springframework.security.core.userdetails.User("quelquun", "x",
				List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_USER"))));
		MockHttpServletResponse r = jouer(get("/pub/x/tenant").header("Authorization", "Bearer " + jeton))
				.getResponse();
		assertThat(r.getStatus()).isEqualTo(200);
		assertThat(r.getContentAsString()).isEqualTo("tenant=null");
	}

	@Test
	void le_tenant_interceptor_du_coeur_reste_actif_hors_pub() throws Exception {
		// Non-regression : l'exclusion de /pub/** ne retire pas l'intercepteur des autres routes (404 d'un chemin public).
		MvcResult r = jouer(get("/public/inexistant-abc"));
		assertThat(r.getResponse().getStatus()).isEqualTo(404);
		assertThat(r.getRequest().getSession(false)).isNotNull();
	}

	// ---- erreurs du plugin ----

	@Test
	void une_exception_du_plugin_donne_503_sans_detail_ni_trace() throws Exception {
		MvcResult res = jouer(get("/pub/x/casse"));
		aucuneSession(res);
		MockHttpServletResponse r = res.getResponse();
		assertThat(r.getStatus()).isEqualTo(503);
		String corps = r.getContentAsString();
		assertThat(corps).doesNotContain("secret-interne-du-plugin").doesNotContain("IllegalStateException")
				.doesNotContain("Exception").doesNotContain("at ").doesNotContain("x.Formulaire");
		assertThat(r.getHeader("Cache-Control")).isEqualTo("no-store");
		assertThat(r.getHeaders("Set-Cookie")).isEmpty();
	}

}
