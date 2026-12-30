package com.logicielpourtous.site.features.pages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.commun.WidgetsPublicsPlugins;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

/** Sans fournisseur de widgets de plugin : les pages et l'éditeur fonctionnent, le widget de plugin est caché. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WidgetsPluginsSansPlateformeTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private PublicPageRepository pageRepository;

	@Autowired
	private PageRenderService rendu;

	@Test
	void fournisseur_vide_donne_conteneur_cache() {
		assertThat(rendu.renderWidget("p:w", Map.of())).isEqualTo("<div class=\"widget-plugin-vide\" hidden></div>");
	}

	@Test
	void service_sans_fournisseur_du_tout() {
		ObjectProvider<WidgetsPublicsPlugins> vide = new ObjectProvider<>() {
			public WidgetsPublicsPlugins getObject() {
				throw new IllegalStateException();
			}

			public WidgetsPublicsPlugins getObject(Object... args) {
				throw new IllegalStateException();
			}

			public WidgetsPublicsPlugins getIfAvailable() {
				return null;
			}

			public WidgetsPublicsPlugins getIfUnique() {
				return null;
			}
		};
		PageRenderService s = new PageRenderService(new com.fasterxml.jackson.databind.ObjectMapper(),
				new com.logicielpourtous.site.features.pages.widget.WidgetRegistry(java.util.List.of()), null, null,
				vide);
		assertThat(s.renderWidget("p:w", Map.of())).isEqualTo("<div class=\"widget-plugin-vide\" hidden></div>");
	}

	@Test
	void page_et_editeur_fonctionnent() throws Exception {
		PublicPage page = new PublicPage();
		page.setSlug("sp-" + UUID.randomUUID());
		page.setTitle("Sans plateforme");
		page.setPublished(true);
		page.setPageType(PageType.PAGE);
		page = pageRepository.saveAndFlush(page);
		PageBlock bloc = new PageBlock();
		bloc.setPage(page);
		bloc.setBlockType(BlockType.WIDGET);
		bloc.setContent("{\"widgetId\":\"p:w\"}");
		bloc.setSortOrder(0);
		page.getBlocks().add(bloc);
		page = pageRepository.saveAndFlush(page);

		var pub = mvc.perform(get("/" + page.getSlug())).andReturn().getResponse();
		assertThat(pub.getStatus()).isEqualTo(200);
		assertThat(pub.getContentAsString()).contains("widget-plugin-vide");

		Tenant tenant = new Tenant();
		tenant.setName("Tenant sans plateforme");
		tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
		tenant = tenantRepository.save(tenant);
		User u = new User();
		u.setEmail("sp-" + UUID.randomUUID() + "@logicielpourtous.com");
		u.setPassword("test");
		u.setFullName("Test ADMIN");
		u.setActive(true);
		u.setTenant(tenant);
		u.setRoles(Set.of(new Role("ADMIN", "ADMIN", "ESN")));
		var ed = mvc.perform(get("/intra/pages/" + page.getId() + "/edit").with(user(com.logicielpourtous.site.support.ComptesDeTest.persister(new CustomUserDetails(u)))))
				.andReturn().getResponse();
		assertThat(ed.getStatus()).isEqualTo(200);
	}

}
