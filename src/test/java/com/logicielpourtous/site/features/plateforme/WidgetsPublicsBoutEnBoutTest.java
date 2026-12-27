package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.logicielpourtous.site.features.commun.WidgetPublicActif;
import com.logicielpourtous.site.features.commun.WidgetsPublicsPlugins;
import com.logicielpourtous.site.features.pages.BlockType;
import com.logicielpourtous.site.features.pages.PageBlock;
import com.logicielpourtous.site.features.pages.PageType;
import com.logicielpourtous.site.features.pages.PublicPage;
import com.logicielpourtous.site.features.pages.PublicPageRepository;
import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.sdk.ModeMiseAJour;
import com.logicielpourtous.site.sdk.WidgetPublicDeclare;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Scénario de bout en bout d'un widget public de plugin, sur la vraie chaîne (sécurité, passerelle {@code /pub},
 * protection des envois, rendu des pages publiques) avec un plugin d'essai « essai » compilé à la volée et monté comme
 * dans {@link PasserelleWidgetsPublicsTest}. Horloge injectable : jamais de {@code sleep}. Aucun tenant supposé existant.
 */
@SpringBootTest
@AutoConfigureMockMvc
class WidgetsPublicsBoutEnBoutTest {

	@DynamicPropertySource
	static void proprietes(DynamicPropertyRegistry registre) {
		registre.add("app.plateforme.actif", () -> "true");
		registre.add("app.plateforme.repertoire-plugins",
				() -> Path.of(System.getProperty("java.io.tmpdir"), "pub-e2e-" + UUID.randomUUID()).toString());
		registre.add("app.role", () -> "MASTER");
		registre.add("captcha.enabled", () -> "false");
		registre.add("app.jwt.secret", () -> UUID.randomUUID() + "-" + UUID.randomUUID().toString().substring(0, 27));
	}

	@TestConfiguration
	static class HorlogeConfig {

		@Bean
		@Primary
		HorlogeMutable horlogeDeTest() {
			return new HorlogeMutable();
		}

	}

	/**
	 * Annuaire d'essai calqué sur le vrai : le widget n'est disponible que tant que le plugin n'est pas en maintenance
	 * (le plugin d'essai n'est pas installé par le PluginManager, qui nourrit l'annuaire réel).
	 */
	@TestConfiguration
	static class AnnuaireConfig {

		@Bean
		@Primary
		WidgetsPublicsPlugins annuaireDeTest(RoutagePlugins routage) {
			WidgetPublicActif w = new WidgetPublicActif("essai:formulaire", "essai", "formulaire", "Formulaire d'essai",
					"/pub/essai/formulaire", true);
			return new WidgetsPublicsPlugins() {
				public List<WidgetPublicActif> actifs() {
					return routage.enMaintenance("essai") ? List.of() : List.of(w);
				}

				public Optional<WidgetPublicActif> trouver(String id) {
					return actifs().stream().filter(a -> a.idGlobal().equals(id)).findFirst();
				}
			};
		}

	}

	private static final String VUE = """
			<form method="post" th:attr="hx-post=${urlEnvoiPublic}" hx-target="this" hx-swap="outerHTML">
			<th:block th:replace="~{socle/fragments/widget-public :: champs}"></th:block>
			<input type="text" name="nom">
			<button type="submit">Envoyer</button>
			</form>
			""";

	private static final String CONTROLEUR = """
			package essai;
			@org.springframework.stereotype.Controller
			@com.logicielpourtous.site.sdk.WidgetPublic
			public class Formulaire {
			    @org.springframework.web.bind.annotation.GetMapping("/formulaire")
			    public String afficher() { return "plugins/essai/formulaire"; }

			    @org.springframework.web.bind.annotation.PostMapping("/envoi")
			    @org.springframework.web.bind.annotation.ResponseBody
			    public String envoyer() {
			        com.logicielpourtous.site.features.plateforme.CompteurAppelsPlugin.ENVOIS.incrementAndGet();
			        return "merci-essai";
			    }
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

	@Autowired
	private HorlogeMutable horloge;

	@Autowired
	private PublicPageRepository pages;

	private PluginGeneration essai;

	private final List<ConfigurableApplicationContext> contextes = new ArrayList<>();

	private final List<PluginClassLoader> loaders = new ArrayList<>();

	@BeforeEach
	void monter() throws Exception {
		essai = monterPlugin();
	}

	@AfterEach
	void demonter() throws Exception {
		routage.maintenance("essai", false);
		routage.retirerRoute("essai", essai);
		for (ConfigurableApplicationContext c : contextes) {
			c.close();
		}
		for (PluginClassLoader l : loaders) {
			l.close();
		}
	}

	private PluginGeneration monterPlugin() throws Exception {
		Path jar = JarDePluginDeTest.creer(dossier.resolve("essai" + UUID.randomUUID()), "essai", "1.0.0", Map.of(),
				Map.of(), Map.of("essai.Formulaire", CONTROLEUR), Map.of("templates/plugins/essai/formulaire.html", VUE));
		PluginGeneration gen = new PluginGeneration("essai", "1.0.0", jar);
		gen.loader = new PluginClassLoader(gen.etiquette(), jar.toUri().toURL(), getClass().getClassLoader());
		loaders.add(gen.loader);
		AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
		ctx.setParent(coeur);
		ctx.setClassLoader(gen.loader);
		ctx.register(gen.loader.loadClass("essai.Formulaire"));
		ctx.refresh();
		contextes.add(ctx);
		gen.contexte = ctx;
		gen.manifeste = new ManifestePlugin("essai", "1.0.0", "0.0.0", null, ModeMiseAJour.CHAUD, "essai",
				"essai.Conf", List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(new WidgetPublicDeclare("formulaire", "Formulaire d'essai", "/formulaire", "/envoi")));
		RoutagePlugins.creerMapping(gen);
		routage.router("essai", gen);
		return gen;
	}

	private static String champ(String html, String nom) {
		Matcher m = Pattern.compile("name=\"" + nom + "\"[^>]*?value=\"([^\"]*)\"").matcher(html);
		return m.find() ? m.group(1) : null;
	}

	@Test
	void parcours_complet_page_fragment_envoi_refus_et_maintenance() throws Exception {
		PublicPage page = new PublicPage();
		page.setSlug("e2e-essai-" + UUID.randomUUID());
		page.setTitle("Bout en bout");
		page.setPublished(true);
		page.setPageType(PageType.PAGE);
		page = pages.saveAndFlush(page);
		try {
			PageBlock bloc = new PageBlock();
			bloc.setPage(page);
			bloc.setBlockType(BlockType.WIDGET);
			bloc.setContent("{\"widgetId\":\"essai:formulaire\"}");
			bloc.setSortOrder(0);
			page.getBlocks().add(bloc);
			page = pages.saveAndFlush(page);
			String uriPage = "/" + page.getSlug();

			// 1. La page publique est rendue avec le conteneur HTMX construit par le coeur.
			MockHttpServletResponse rendu = mvc.perform(get(uriPage)).andReturn().getResponse();
			assertThat(rendu.getStatus()).isEqualTo(200);
			Matcher hx = Pattern.compile("hx-get=\"([^\"]+)\"").matcher(rendu.getContentAsString());
			assertThat(hx.find()).as("conteneur htmx").isTrue();
			assertThat(hx.group(1)).isEqualTo("/pub/essai/formulaire");

			// 2. Le fragment : jeton emis, champ piege, URL d'envoi du coeur.
			MockHttpServletResponse fragment = mvc.perform(get(hx.group(1))).andReturn().getResponse();
			assertThat(fragment.getStatus()).isEqualTo(200);
			String html = fragment.getContentAsString();
			assertThat(html).contains("name=\"_jeton\"").contains("name=\"site_web\"")
				.contains("hx-post=\"/pub/essai/envoi\"");
			String jeton = champ(html, "_jeton");
			assertThat(jeton).hasSize(64);

			// 3. Envoi valide apres l'age minimal (horloge injectable) : 200, plugin appele UNE fois.
			horloge.avancer(Duration.ofSeconds(3));
			int avant = CompteurAppelsPlugin.ENVOIS.get();
			MockHttpServletResponse ok = mvc.perform(post("/pub/essai/envoi").with(r -> {
				r.setRemoteAddr("10.9.8.7");
				return r;
			}).contentType(MediaType.APPLICATION_FORM_URLENCODED).content("_jeton=" + jeton + "&site_web=&nom=Alice"))
				.andReturn().getResponse();
			assertThat(ok.getStatus()).isEqualTo(200);
			assertThat(ok.getContentAsString()).isEqualTo("merci-essai");
			assertThat(ok.getHeader("X-Widget-Refus")).isNull();
			assertThat(CompteurAppelsPlugin.ENVOIS.get()).isEqualTo(avant + 1);

			// 4. Envoi rejoue sans jeton : refus neutre (200 + X-Widget-Refus), plugin non rappele.
			MockHttpServletResponse refus = mvc.perform(post("/pub/essai/envoi").with(r -> {
				r.setRemoteAddr("10.9.8.7");
				return r;
			}).contentType(MediaType.APPLICATION_FORM_URLENCODED).content("site_web=&nom=Alice")).andReturn()
				.getResponse();
			assertThat(refus.getStatus()).isEqualTo(200);
			assertThat(refus.getHeader("X-Widget-Refus")).isEqualTo("jeton-absent");
			assertThat(refus.getContentAsString()).contains("alert").doesNotContain("merci-essai");
			assertThat(CompteurAppelsPlugin.ENVOIS.get()).isEqualTo(avant + 1);

			// 5. Maintenance reelle (comme PluginManager : maintenance, puis retrait de la route).
			routage.maintenance("essai", true);
			routage.retirerRoute("essai", essai);
			MockHttpServletResponse enMaintenance = mvc.perform(get(uriPage)).andReturn().getResponse();
			assertThat(enMaintenance.getStatus()).isEqualTo(200);
			assertThat(enMaintenance.getContentAsString()).contains("widget-plugin-vide")
				.doesNotContain("/pub/essai/formulaire");
			MockHttpServletResponse indispo = mvc.perform(get("/pub/essai/formulaire")).andReturn().getResponse();
			assertThat(indispo.getStatus()).isEqualTo(503);
			assertThat(indispo.getHeader("Retry-After")).isEqualTo("2");

			// 6. Fin de maintenance avec la nouvelle generation : tout revient.
			essai = monterPlugin();
			routage.maintenance("essai", false);
			assertThat(mvc.perform(get(uriPage)).andReturn().getResponse().getContentAsString())
				.contains("hx-get=\"/pub/essai/formulaire\"");
			assertThat(mvc.perform(get("/pub/essai/formulaire")).andReturn().getResponse().getStatus()).isEqualTo(200);
		}
		finally {
			pages.deleteById(page.getId());
		}
	}

}
