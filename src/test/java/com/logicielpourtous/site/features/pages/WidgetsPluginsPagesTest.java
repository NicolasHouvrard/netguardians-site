package com.logicielpourtous.site.features.pages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.commun.WidgetPublicActif;
import com.logicielpourtous.site.features.commun.WidgetsPublicsPlugins;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Widgets publics de plugin dans l'éditeur de pages et dans le rendu public. Les plugins sont simulés par un faux
 * {@link WidgetsPublicsPlugins} réglable : le test ne suppose aucun tenant ni plugin en base.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WidgetsPluginsPagesTest {

	/** Faux fournisseur : la liste est réglée par chaque test. */
	static class Faux implements WidgetsPublicsPlugins {

		volatile List<WidgetPublicActif> liste = List.of();

		@Override
		public List<WidgetPublicActif> actifs() {
			return liste;
		}

		@Override
		public Optional<WidgetPublicActif> trouver(String idGlobal) {
			return liste.stream().filter(w -> w.idGlobal().equals(idGlobal)).findFirst();
		}

	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		Faux fauxWidgetsPublics() {
			return new Faux();
		}

	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private Faux faux;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private PublicPageRepository pageRepository;

	@Autowired
	private PageRenderService rendu;

	@AfterEach
	void vider() {
		faux.liste = List.of();
	}

	private static WidgetPublicActif widget(String plugin, String id, String libelle) {
		return new WidgetPublicActif(plugin + ":" + id, plugin, id, libelle, "/pub/" + plugin + "/" + id, false);
	}

	private String html(String widgetId) {
		return rendu.renderWidget(widgetId, Map.of());
	}

	private PublicPage pagePubliee(String widgetId) {
		PublicPage page = new PublicPage();
		page.setSlug("wp-" + UUID.randomUUID());
		page.setTitle("Page widgets plugin");
		page.setPublished(true);
		page.setPageType(PageType.PAGE);
		PublicPage enregistree = pageRepository.saveAndFlush(page);
		PageBlock bloc = new PageBlock();
		bloc.setPage(enregistree);
		bloc.setBlockType(BlockType.WIDGET);
		bloc.setContent("{\"widgetId\":\"" + widgetId + "\"}");
		bloc.setSortOrder(0);
		enregistree.getBlocks().add(bloc);
		return pageRepository.saveAndFlush(enregistree);
	}

	private CustomUserDetails administrateur() {
		Tenant tenant = new Tenant();
		tenant.setName("Tenant widgets plugin");
		tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
		tenant = tenantRepository.save(tenant);
		User u = new User();
		u.setEmail("wp-" + UUID.randomUUID() + "@logicielpourtous.com");
		u.setPassword("test");
		u.setFullName("Test ADMIN");
		u.setActive(true);
		u.setTenant(tenant);
		u.setRoles(Set.of(new Role("ADMIN", "ADMIN", "ESN")));
		return ComptesDeTest.persister(new CustomUserDetails(u));
	}

	private static int occurrences(String texte, String motif) {
		Matcher m = Pattern.compile(Pattern.quote(motif)).matcher(texte);
		int n = 0;
		while (m.find()) {
			n++;
		}
		return n;
	}

	// ---- éditeur ----

	@Test
	void editeur_propose_les_widgets_du_coeur_et_ceux_des_plugins_avec_libelle_echappe() throws Exception {
		faux.liste = List.of(widget("p", "w", "<script>alert(1)</script>"));
		PublicPage page = pagePubliee("client-count");

		String corps = mvc.perform(get("/intra/pages/" + page.getId() + "/edit").with(user(administrateur())))
				.andReturn().getResponse().getContentAsString();

		assertThat(corps).contains("client-count");
		assertThat(corps).contains("p:w");
		assertThat(corps).doesNotContain("<script>alert(1)</script>");
		assertThat(corps).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
	}

	// ---- rendu ----

	@Test
	void widget_de_plugin_actif_donne_le_conteneur_htmx() {
		faux.liste = List.of(widget("p", "w", "W"));
		assertThat(html("p:w")).isEqualTo("<div class=\"widget-plugin\" data-ext-echec=\"retirer\" "
				+ "hx-get=\"/pub/p/w\" hx-trigger=\"load\" hx-swap=\"outerHTML\" aria-busy=\"true\"></div>");
	}

	@Test
	void valeurs_du_conteneur_echappees() {
		faux.liste = List.of(new WidgetPublicActif("p:w", "p", "w", "W", "/pub/p/a\"b<c", false));
		String h = html("p:w");
		assertThat(h).doesNotContain("a\"b<c").contains("a&quot;b&lt;c");
	}

	@Test
	void plugin_inactif_donne_le_conteneur_cache_sans_erreur() {
		faux.liste = List.of();
		assertThat(html("p:w")).isEqualTo("<div class=\"widget-plugin-vide\" hidden></div>");
	}

	@Test
	void identifiants_forges_traites_comme_inconnus() {
		// Même un fournisseur qui répondrait « trouvé » à n'importe quoi ne doit jamais produire d'URL.
		WidgetsPublicsPlugins complaisant = new WidgetsPublicsPlugins() {
			public List<WidgetPublicActif> actifs() {
				return List.of();
			}

			public Optional<WidgetPublicActif> trouver(String id) {
				return Optional.of(new WidgetPublicActif(id, "p", "w", "W", "/pub/p/DANGER", false));
			}
		};
		PageRenderService service = serviceAvec(complaisant);
		String tropLong = "a".repeat(300) + ":" + "b".repeat(300);
		for (String forge : List.of("a:b:c", "../x:y", "p:../x", ":", "p:", ":w", "P:W", "p:w ", "p:w\n", tropLong)) {
			assertThat(service.renderWidget(forge, Map.of())).as(forge)
					.isEqualTo("<div class=\"widget-plugin-vide\" hidden></div>");
		}
		// Sans « : » : identifiant du coeur inconnu, jamais traité comme un widget de plugin.
		assertThat(html("pirate")).doesNotContain("hx-get").doesNotContain("widget-plugin");
		assertThat(html("")).doesNotContain("hx-get");
	}

	@Test
	void widget_du_coeur_inchange() {
		faux.liste = List.of(widget("p", "w", "W"));
		String h = html("client-count");
		assertThat(h).doesNotContain("widget-plugin").doesNotContain("hx-get");
	}

	@Test
	void bloc_de_plugin_ne_transmet_aucun_parametre() {
		faux.liste = List.of(widget("p", "w", "W"));
		assertThat(rendu.renderWidget("p:w", Map.of("x", "1"))).doesNotContain("x=1").doesNotContain("?");
	}

	@Test
	void identifiant_de_widget_du_coeur_inconnu_est_echappe_dans_le_message() {
		String h = rendu.renderWidget("<b>x</b>", Map.of());
		assertThat(h).contains("Widget introuvable").contains("&lt;b&gt;x&lt;/b&gt;").doesNotContain("<b>x</b>");
	}

	// ---- page publique ----

	@Test
	void page_publique_avec_widget_de_plugin_charge_htmx_une_seule_fois() throws Exception {
		faux.liste = List.of(widget("p", "w", "W"));
		PublicPage page = pagePubliee("p:w");
		String corps = mvc.perform(get("/" + page.getSlug())).andReturn().getResponse().getContentAsString();
		assertThat(corps).contains("hx-get=\"/pub/p/w\"").contains("data-ext-echec=\"retirer\"");
		assertThat(occurrences(corps, "htmx.org")).isEqualTo(1);
		assertThat(occurrences(corps, "/js/socle.js")).isEqualTo(1);
	}

	@Test
	void page_publique_sans_widget_de_plugin_ne_contient_pas_de_conteneur() throws Exception {
		PublicPage page = pagePubliee("client-count");
		String corps = mvc.perform(get("/" + page.getSlug())).andReturn().getResponse().getContentAsString();
		assertThat(corps).doesNotContain("hx-get=\"/pub/");
		assertThat(occurrences(corps, "htmx.org")).isEqualTo(1);
	}

	@Test
	void page_publique_avec_plugin_inactif_donne_un_conteneur_cache() throws Exception {
		PublicPage page = pagePubliee("p:w");
		var res = mvc.perform(get("/" + page.getSlug())).andReturn().getResponse();
		assertThat(res.getStatus()).isEqualTo(200);
		assertThat(res.getContentAsString()).contains("widget-plugin-vide").doesNotContain("hx-get=\"/pub/");
	}

	private PageRenderService serviceAvec(WidgetsPublicsPlugins f) {
		org.springframework.beans.factory.ObjectProvider<WidgetsPublicsPlugins> fournisseur = new org.springframework.beans.factory.ObjectProvider<>() {
			public WidgetsPublicsPlugins getObject() {
				return f;
			}

			public WidgetsPublicsPlugins getObject(Object... args) {
				return f;
			}

			public WidgetsPublicsPlugins getIfAvailable() {
				return f;
			}

			public WidgetsPublicsPlugins getIfUnique() {
				return f;
			}
		};
		return new PageRenderService(new com.fasterxml.jackson.databind.ObjectMapper(),
				new com.logicielpourtous.site.features.pages.widget.WidgetRegistry(List.of()), null, null,
				fournisseur);
	}

}
