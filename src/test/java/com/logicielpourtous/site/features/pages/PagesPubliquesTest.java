package com.logicielpourtous.site.features.pages;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Le module {@code pages} est le seul CMS public : accueil, plan du site et robots. L'ancienne console
 * d'administration n'existe plus.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PagesPubliquesTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private PublicPageRepository pageRepository;

	@Test
	void accueil_public_repond() throws Exception {
		mvc.perform(get("/")).andExpect(status().isOk()).andExpect(content().string(not(containsString("/boutique"))));
	}

	@Test
	void accueil_affiche_la_page_d_accueil_publiee() throws Exception {
		pageRepository.clearHomePageFlags();
		PublicPage page = new PublicPage();
		page.setSlug("accueil-test-" + UUID.randomUUID());
		page.setTitle("Bienvenue chez nous");
		page.setPublished(true);
		page.setHomePage(true);
		pageRepository.saveAndFlush(page);

		mvc.perform(get("/")).andExpect(status().isOk()).andExpect(view().name("public/page"));
	}

	@Test
	void accueil_sans_page_publiee() throws Exception {
		pageRepository.clearHomePageFlags();

		mvc.perform(get("/")).andExpect(status().isOk()).andExpect(view().name("public/no-home"));
	}

	@Test
	void plan_du_site() throws Exception {
		mvc.perform(get("/sitemap.xml")).andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
				.andExpect(content().string(not(containsString("/boutique"))));
	}

	@Test
	void robots() throws Exception {
		mvc.perform(get("/robots.txt")).andExpect(status().isOk())
				.andExpect(content().string(containsString("Sitemap:")));
	}

	@Test
	void console_admin_disparue() throws Exception {
		mvc.perform(get("/admin/console").with(user(administrateur()))).andExpect(status().isNotFound());
	}

	private CustomUserDetails administrateur() {
		Tenant tenant = new Tenant();
		tenant.setName("Tenant pages publiques");
		tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
		tenant = tenantRepository.save(tenant);

		User user = new User();
		user.setEmail("pages-" + UUID.randomUUID() + "@logicielpourtous.com");
		user.setPassword("test");
		user.setFullName("Test ADMIN");
		user.setActive(true);
		user.setTenant(tenant);
		user.setRoles(Set.of(new Role("ADMIN", "ADMIN", "ESN")));
		return ComptesDeTest.persister(new CustomUserDetails(user));
	}

}
