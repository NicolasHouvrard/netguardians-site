package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.logicielpourtous.site.features.commun.TenantContext;
import com.logicielpourtous.site.sdk.ManifestePlugin;
import jakarta.servlet.ServletException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import com.logicielpourtous.site.support.BaseDeDonneesDeTest;

/**
 * Routage des plugins : contexte web minimal (cœur) + plugin de test « testnotes » démarré sur la base PostgreSQL
 * locale (schéma jetable {@code plugin_testnotes}).
 */
class RoutagePluginsTest {

	@Configuration
	@EnableWebMvc
	static class CoeurWeb {

		@Bean
		RoutagePlugins routagePlugins() {
			return new RoutagePlugins();
		}

	}

	private Path dossier;

	private DriverManagerDataSource ds;

	private AnnotationConfigWebApplicationContext coeur;

	private RoutagePlugins routage;

	private DemarreurContexte demarreur;

	private MockMvc mvc;

	private final List<ConfigurableApplicationContext> contextes = new ArrayList<>();

	private final List<PluginClassLoader> loaders = new ArrayList<>();

	@BeforeEach
	void preparer() throws Exception {
		dossier = Files.createTempDirectory("routage-test");
		BaseDeDonneesDeTest base = BaseDeDonneesDeTest.courante();
		ds = base.source();
		nettoyer();
		coeur = new AnnotationConfigWebApplicationContext();
		coeur.setServletContext(new MockServletContext());
		coeur.register(CoeurWeb.class);
		coeur.refresh();
		routage = coeur.getBean(RoutagePlugins.class);
		demarreur = new DemarreurContexte(ds, coeur);
		mvc = MockMvcBuilders.webAppContextSetup(coeur).addFilters(new FiltreEnVol(routage)).build();
	}

	@AfterEach
	void apres() throws Exception {
		try {
			for (ConfigurableApplicationContext c : contextes) {
				c.close();
			}
			for (PluginClassLoader l : loaders) {
				l.close();
			}
			coeur.close();
		}
		finally {
			nettoyer();
			try (Stream<Path> s = Files.walk(dossier)) {
				for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(p);
				}
			}
		}
	}

	private void nettoyer() {
		new JdbcTemplate(ds).execute("DROP SCHEMA IF EXISTS plugin_testnotes CASCADE");
	}

	/** Génération démarrée du plugin de test (migrations idempotentes entre générations). */
	private PluginGeneration demarrerGeneration(String version) throws Exception {
		Path jar = JarDePluginDeTest.pluginNotes(dossier.resolve("v" + version), version,
				Map.of("V1__note.sql", JarDePluginDeTest.MIGRATION_NOTES_V1));
		ManifestePlugin m = LecteurManifeste.lire(jar);
		Path copie = Files.createTempFile(dossier, "gen-", ".jar");
		Files.copy(jar, copie, StandardCopyOption.REPLACE_EXISTING);
		PluginGeneration gen = new PluginGeneration(m.nom(), m.version(), copie);
		gen.loader = new PluginClassLoader(gen.etiquette(), copie.toUri().toURL(), getClass().getClassLoader());
		loaders.add(gen.loader);
		demarreur.migrer(gen, m);
		contextes.add(demarreur.demarrer(gen, m));
		RoutagePlugins.creerMapping(gen);
		return gen;
	}

	@Test
	void route_vers_le_plugin_actif() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);

		mvc.perform(get("/api/plugins/testnotes/notes"))
			.andExpect(status().isOk())
			.andExpect(header().string("X-Plugin", gen.etiquette()));
	}

	/** Contrôleur chargé par le chargeur du cœur : ne doit jamais devenir une route de plugin. */
	@org.springframework.web.bind.annotation.RestController
	public static class ControleurDuCoeur {

		@org.springframework.web.bind.annotation.GetMapping("/fuite-du-coeur")
		public String fuite() {
			return "coeur";
		}

	}

	@Test
	void un_controleur_charge_par_le_coeur_n_est_jamais_route_par_le_plugin() throws Exception {
		Path jar = JarDePluginDeTest.creer(dossier.resolve("mixte"), "mixte", "1.0.0", Map.of(), Map.of(),
				Map.of("x.Bonjour", """
						package x;
						@org.springframework.web.bind.annotation.RestController
						public class Bonjour {
						    @org.springframework.web.bind.annotation.GetMapping("/bonjour")
						    public String bonjour() { return "plugin"; }
						}
						"""));
		Path copie = Files.createTempFile(dossier, "gen-", ".jar");
		Files.copy(jar, copie, StandardCopyOption.REPLACE_EXISTING);
		PluginGeneration gen = new PluginGeneration("mixte", "1.0.0", copie);
		gen.loader = new PluginClassLoader(gen.etiquette(), copie.toUri().toURL(), getClass().getClassLoader());
		loaders.add(gen.loader);
		org.springframework.context.annotation.AnnotationConfigApplicationContext ctx = new org.springframework.context.annotation.AnnotationConfigApplicationContext();
		ctx.setParent(coeur);
		ctx.setClassLoader(gen.loader);
		ctx.register(gen.loader.loadClass("x.Bonjour"), ControleurDuCoeur.class);
		ctx.refresh();
		contextes.add(ctx);
		gen.contexte = ctx;

		RoutagePlugins.creerMapping(gen);
		routage.router("mixte", gen);

		assertThat(gen.mapping.getHandlerMethods().values())
			.allSatisfy(h -> assertThat(h.getBeanType().getClassLoader()).isSameAs(gen.loader));
		mvc.perform(get("/api/plugins/mixte/bonjour")).andExpect(status().isOk());
		mvc.perform(get("/api/plugins/mixte/fuite-du-coeur")).andExpect(status().isNotFound());
	}

	@Test
	void nom_du_plugin_reconnait_les_deux_prefixes() {
		assertThat(RoutagePlugins.nomDuPlugin("/api/plugins/clients/liste")).isEqualTo("clients");
		assertThat(RoutagePlugins.nomDuPlugin("/api/plugins/clients")).isEqualTo("clients");
		assertThat(RoutagePlugins.nomDuPlugin("/p/clients/liste")).isEqualTo("clients");
		assertThat(RoutagePlugins.nomDuPlugin("/p/clients")).isEqualTo("clients");
		assertThat(RoutagePlugins.nomDuPlugin("/pub/clients/formulaire")).isEqualTo("clients");
		assertThat(RoutagePlugins.nomDuPlugin("/pub/clients")).isEqualTo("clients");
		assertThat(RoutagePlugins.nomDuPlugin("/pub/")).isNull();
		assertThat(RoutagePlugins.nomDuPlugin("/pub")).isNull();
		assertThat(RoutagePlugins.nomDuPlugin("/public/x")).isNull();
		assertThat(RoutagePlugins.nomDuPlugin("/p")).isNull();
		assertThat(RoutagePlugins.nomDuPlugin("/p/")).isNull();
		assertThat(RoutagePlugins.nomDuPlugin("/pages/x")).isNull();
		assertThat(RoutagePlugins.nomDuPlugin("/p-x/y")).isNull();
		assertThat(RoutagePlugins.nomDuPlugin("/api/plugins/")).isNull();
		assertThat(RoutagePlugins.nomDuPlugin(null)).isNull();
	}

	/** Plugin « pages » : un {@code @RestController} (JSON) et un {@code @Controller} (page) sur le même chemin relatif. */
	private PluginGeneration demarrerPlugin(String nom, Map<String, String> sources, Class<?>... duCoeur)
			throws Exception {
		Path jar = JarDePluginDeTest.creer(dossier.resolve(nom), nom, "1.0.0", Map.of(), Map.of(), sources);
		Path copie = Files.createTempFile(dossier, "gen-", ".jar");
		Files.copy(jar, copie, StandardCopyOption.REPLACE_EXISTING);
		PluginGeneration gen = new PluginGeneration(nom, "1.0.0", copie);
		gen.loader = new PluginClassLoader(gen.etiquette(), copie.toUri().toURL(), getClass().getClassLoader());
		loaders.add(gen.loader);
		org.springframework.context.annotation.AnnotationConfigApplicationContext ctx = new org.springframework.context.annotation.AnnotationConfigApplicationContext();
		ctx.setParent(coeur);
		ctx.setClassLoader(gen.loader);
		List<Class<?>> classes = new ArrayList<>();
		for (String c : sources.keySet()) {
			classes.add(gen.loader.loadClass(c));
		}
		classes.addAll(List.of(duCoeur));
		ctx.register(classes.toArray(Class<?>[]::new));
		ctx.refresh();
		contextes.add(ctx);
		gen.contexte = ctx;
		RoutagePlugins.creerMapping(gen);
		return gen;
	}

	private static final Map<String, String> SOURCES_PAGES = Map.of("x.Api", """
			package x;
			@org.springframework.web.bind.annotation.RestController
			public class Api {
			    @org.springframework.web.bind.annotation.GetMapping("/json")
			    public String json() { return "api"; }
			}
			""", "x.Page", """
			package x;
			@org.springframework.stereotype.Controller
			public class Page {
			    @org.springframework.web.bind.annotation.GetMapping("/page")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String page() { return "page"; }
			}
			""");

	@Test
	void un_rest_controller_n_est_joignable_que_sous_api_plugins() throws Exception {
		PluginGeneration gen = demarrerPlugin("pages", SOURCES_PAGES);
		routage.router("pages", gen);

		mvc.perform(get("/api/plugins/pages/json")).andExpect(status().isOk());
		mvc.perform(get("/p/pages/json")).andExpect(status().isNotFound());
	}

	@Test
	void un_controller_n_est_joignable_que_sous_p() throws Exception {
		PluginGeneration gen = demarrerPlugin("pages", SOURCES_PAGES);
		routage.router("pages", gen);

		mvc.perform(get("/p/pages/page"))
			.andExpect(status().isOk())
			.andExpect(header().string("X-Plugin", gen.etiquette()));
		mvc.perform(get("/api/plugins/pages/page")).andExpect(status().isNotFound());
	}

	/** Contrôleur (page) chargé par le chargeur du cœur. */
	@org.springframework.stereotype.Controller
	public static class PageDuCoeur {

		@org.springframework.web.bind.annotation.GetMapping("/fuite-page")
		@org.springframework.web.bind.annotation.ResponseBody
		public String fuite() {
			return "coeur";
		}

	}

	@Test
	void un_controleur_du_coeur_dans_le_contexte_du_plugin_n_est_route_sous_aucun_prefixe() throws Exception {
		PluginGeneration gen = demarrerPlugin("pages", SOURCES_PAGES, ControleurDuCoeur.class, PageDuCoeur.class);
		routage.router("pages", gen);

		mvc.perform(get("/p/pages/page")).andExpect(status().isOk());
		for (String chemin : new String[] { "/p/pages/fuite-page", "/api/plugins/pages/fuite-page",
				"/p/pages/fuite-du-coeur", "/api/plugins/pages/fuite-du-coeur", "/fuite-page" }) {
			mvc.perform(get(chemin)).andExpect(status().isNotFound());
		}
	}

	@Test
	void maintenance_donne_503_sous_p() throws Exception {
		PluginGeneration gen = demarrerPlugin("pages", SOURCES_PAGES);
		routage.router("pages", gen);
		routage.maintenance("pages", true);

		mvc.perform(get("/p/pages/page"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(header().string("Retry-After", "2"));
	}

	@Test
	void le_filtre_en_vol_compte_aussi_les_pages() throws Exception {
		PluginGeneration gen = demarrerPlugin("pages", SOURCES_PAGES);
		routage.router("pages", gen);
		org.springframework.mock.web.MockHttpServletRequest requete = new org.springframework.mock.web.MockHttpServletRequest(
				"GET", "/p/pages/page");
		new FiltreEnVol(routage).doFilter(requete, new org.springframework.mock.web.MockHttpServletResponse(),
				(req, rep) -> assertThat(gen.enVol.get()).isEqualTo(1));
		assertThat(gen.enVol.get()).isZero();
	}

	@Test
	void plugin_inconnu_donne_404() throws Exception {
		mvc.perform(get("/api/plugins/inconnu/notes")).andExpect(status().isNotFound());
	}

	@Test
	void plugin_retire_donne_404() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);
		routage.retirerRoute("testnotes", gen);

		mvc.perform(get("/api/plugins/testnotes/notes")).andExpect(status().isNotFound());
	}

	@Test
	void maintenance_donne_503_avec_retry_after() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);

		routage.maintenance("testnotes", true);

		assertThat(routage.enMaintenance("testnotes")).isTrue();
		mvc.perform(get("/api/plugins/testnotes/notes"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(header().string("Retry-After", "2"));
	}

	@Test
	void fin_de_maintenance_redonne_200() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);
		routage.maintenance("testnotes", true);
		routage.maintenance("testnotes", false);

		assertThat(routage.enMaintenance("testnotes")).isFalse();
		mvc.perform(get("/api/plugins/testnotes/notes")).andExpect(status().isOk());
	}

	@Test
	void bascule_vers_nouvelle_generation_sans_erreur() throws Exception {
		PluginGeneration g1 = demarrerGeneration("1.0.0");
		PluginGeneration g2 = demarrerGeneration("2.0.0");
		routage.router("testnotes", g1);
		mvc.perform(get("/api/plugins/testnotes/notes"))
			.andExpect(status().isOk())
			.andExpect(header().string("X-Plugin", g1.etiquette()));

		routage.router("testnotes", g2);

		mvc.perform(get("/api/plugins/testnotes/notes"))
			.andExpect(status().isOk())
			.andExpect(header().string("X-Plugin", g2.etiquette()));
	}

	@Test
	void en_vol_compte_pendant_la_requete_et_revient_a_zero() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);

		CompletableFuture<Integer> requete = CompletableFuture.supplyAsync(() -> {
			try {
				return mvc.perform(get("/api/plugins/testnotes/notes/lent").param("ms", "1500"))
					.andReturn()
					.getResponse()
					.getStatus();
			}
			catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
		long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (gen.enVol.get() == 0 && System.nanoTime() < limite) {
			Thread.sleep(10);
		}
		assertThat(gen.enVol.get()).isEqualTo(1);

		assertThat(requete.get(10, TimeUnit.SECONDS)).isEqualTo(200);
		assertThat(gen.enVol.get()).isZero();
	}

	@Test
	void en_vol_revient_a_zero_meme_si_le_plugin_leve_une_exception() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);

		assertThatThrownBy(() -> mvc.perform(get("/api/plugins/testnotes/notes/boom")))
			.isInstanceOf(ServletException.class)
			.hasRootCauseMessage("boom");

		assertThat(gen.enVol.get()).isZero();
	}

	@Test
	void le_coeur_n_a_aucune_route_de_plugin() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);

		mvc.perform(get("/notes")).andExpect(status().isNotFound());
	}

	@Test
	void sans_generation_annoncee_par_le_filtre_la_requete_n_est_jamais_servie() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);

		// Fenetre de course : le filtre n'avait trouve aucune generation (marqueur), puis router() a lieu.
		org.springframework.mock.web.MockHttpServletRequest marquee = new org.springframework.mock.web.MockHttpServletRequest(
				"GET", "/api/plugins/testnotes/notes");
		marquee.setAttribute(RoutagePlugins.ATTRIBUT_GENERATION, RoutagePlugins.AUCUNE_GENERATION);
		assertThat(routage.getHandler(marquee)).isNull();

		// Meme resultat sans aucun attribut : le routage ne consulte jamais lui-meme la table des routes.
		assertThat(routage.getHandler(new org.springframework.mock.web.MockHttpServletRequest("GET",
				"/api/plugins/testnotes/notes")))
			.isNull();
		assertThat(gen.enVol.get()).isZero();
	}

	@Test
	void le_contexte_de_tenant_est_nettoye_apres_une_requete_de_plugin() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);

		TenantContext.setCurrentTenant("schema_fuyant");
		mvc.perform(get("/api/plugins/testnotes/notes")).andExpect(status().isOk());
		assertThat(TenantContext.getCurrentTenant()).isNull();

		TenantContext.setCurrentTenant("schema_fuyant");
		assertThatThrownBy(() -> mvc.perform(get("/api/plugins/testnotes/notes/boom")))
			.isInstanceOf(ServletException.class);
		assertThat(TenantContext.getCurrentTenant()).isNull();
	}

	@Test
	void en_vol_reste_a_un_pendant_un_traitement_asynchrone_puis_revient_a_zero() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);

		org.springframework.test.web.servlet.MvcResult resultat = mvc
			.perform(get("/api/plugins/testnotes/notes/async").param("ms", "300"))
			.andReturn();

		// Le premier dispatch est termine mais le traitement asynchrone est en cours : toujours en vol.
		assertThat(resultat.getRequest().isAsyncStarted()).isTrue();
		assertThat(gen.enVol.get()).isEqualTo(1);

		resultat.getAsyncResult(10_000);
		mvc.perform(asyncDispatch(resultat)).andExpect(status().isOk());
		// Le conteneur termine le cycle asynchrone apres la redistribution.
		resultat.getRequest().getAsyncContext().complete();

		assertThat(gen.enVol.get()).isZero();
	}

	@Test
	void ecouteur_async_ne_decremente_qu_a_on_complete_et_une_seule_fois() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		routage.router("testnotes", gen);
		org.springframework.test.web.servlet.MvcResult resultat = mvc
			.perform(get("/api/plugins/testnotes/notes/async").param("ms", "100"))
			.andReturn();
		assertThat(gen.enVol.get()).isEqualTo(1);
		org.springframework.mock.web.MockAsyncContext contexte = (org.springframework.mock.web.MockAsyncContext) resultat
			.getRequest()
			.getAsyncContext();
		jakarta.servlet.AsyncListener ecouteur = contexte.getListeners()
			.stream()
			.filter(l -> l instanceof FiltreEnVol.EcouteurFinAsync)
			.findFirst()
			.orElseThrow();
		jakarta.servlet.AsyncEvent evenement = new jakarta.servlet.AsyncEvent(contexte);
		TenantContext.setCurrentTenant("schema_en_cours");

		ecouteur.onTimeout(evenement);
		ecouteur.onError(evenement);

		assertThat(gen.enVol.get()).isEqualTo(1);
		assertThat(TenantContext.getCurrentTenant()).isEqualTo("schema_en_cours");

		ecouteur.onComplete(evenement);
		ecouteur.onComplete(evenement);

		assertThat(gen.enVol.get()).isZero();
		assertThat(TenantContext.getCurrentTenant()).isNull();
	}

	@Test
	void cycle_async_deja_termine_a_l_enregistrement_decremente_tout_de_suite() throws Exception {
		PluginGeneration gen = demarrerGeneration("1.0.0");
		// Cycle deja termine : comme un conteneur reel, getAsyncContext() leve IllegalStateException.
		org.springframework.mock.web.MockHttpServletRequest requete = new org.springframework.mock.web.MockHttpServletRequest(
				"GET", "/api/plugins/testnotes/notes") {
			@Override
			public jakarta.servlet.AsyncContext getAsyncContext() {
				throw new IllegalStateException("cycle asynchrone termine");
			}
		};

		assertThat(FiltreEnVol.differerJusquALaFinAsynchrone(requete, gen)).isFalse();
	}

}
