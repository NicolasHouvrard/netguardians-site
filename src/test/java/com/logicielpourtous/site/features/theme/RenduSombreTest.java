package com.logicielpourtous.site.features.theme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

import jakarta.servlet.http.Cookie;
import com.logicielpourtous.site.support.ComptesDeTest;

/** Rendu du mode d'affichage sur les cinq ecrans types (public, intranet, administration, espace, accueil). */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RenduSombreTest {

	@DynamicPropertySource
	static void proprietes(DynamicPropertyRegistry registre) {
		registre.add("app.plateforme.actif", () -> "true");
		registre.add("app.plateforme.signature-obligatoire", () -> "false");
	}

	/** Un ecran type : chemin, role du compte (null = visiteur) et feuilles attendues en plus du socle commun. */
	private record Ecran(String chemin, String role, boolean socle) {
	}

	private static final Ecran[] ECRANS = {
			new Ecran("/", null, false),
			new Ecran("/intra/customers", "ADMIN", false),
			new Ecran("/admin/sso-config", "ADMIN", false),
			new Ecran("/espace/profile", "CLIENT", false),
			new Ecran("/accueil", "ADMIN", true) };

	@Autowired
	private MockMvc mvc;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private RoleRepository roleRepository;

	@Autowired
	private UserRepository userRepository;

	private String rendre(Ecran e, String cookie) throws Exception {
		var requete = get(e.chemin());
		if (e.role() != null) {
			requete = requete.with(user(compte(e.role())));
		}
		if (cookie != null) {
			requete = requete.cookie(new Cookie("mode-affichage", cookie));
		}
		return mvc.perform(requete).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
	}

	private static String balisesHtml(String html) {
		int debut = html.indexOf("<html");
		return html.substring(debut, html.indexOf('>', debut) + 1);
	}

	private static void assertFeuilles(String html, Ecran e) {
		assertThat(html).as(e.chemin()).contains("/css/theme.css").contains("/css/barre.css")
				.contains("/css/pont-theme.css").contains("/js/mode.js");
		if (e.socle()) {
			assertThat(html).as(e.chemin()).contains("/css/socle.css");
		}
	}

	@Test
	void sombre_htmlPorteDataBsThemeDarkEtLesFeuillesSontChargees() throws Exception {
		for (Ecran e : ECRANS) {
			String html = rendre(e, "sombre");
			assertThat(balisesHtml(html)).as(e.chemin()).contains("data-bs-theme=\"dark\"").doesNotContain("data-mode");
			assertFeuilles(html, e);
		}
	}

	@Test
	void clair_etSansCookie_htmlPorteDataBsThemeLightAvecLesMemesFeuilles() throws Exception {
		for (Ecran e : ECRANS) {
			String sansCookie = rendre(e, null);
			String clair = rendre(e, "clair");
			assertThat(balisesHtml(sansCookie)).as(e.chemin()).contains("data-bs-theme=\"light\"")
					.doesNotContain("data-mode");
			assertThat(balisesHtml(clair)).as(e.chemin()).contains("data-bs-theme=\"light\"").doesNotContain("data-mode");
			assertFeuilles(sansCookie, e);
			assertFeuilles(clair, e);
		}
	}

	@Test
	void auto_htmlPorteLightEtDataModeAuto() throws Exception {
		for (Ecran e : ECRANS) {
			String html = rendre(e, "auto");
			assertThat(balisesHtml(html)).as(e.chemin()).contains("data-bs-theme=\"light\"")
					.contains("data-mode=\"auto\"");
			assertFeuilles(html, e);
		}
	}

	@Test
	void cookieInconnu_retombeSurLight() throws Exception {
		String html = rendre(ECRANS[0], "n'importe-quoi");
		assertThat(balisesHtml(html)).contains("data-bs-theme=\"light\"").doesNotContain("data-mode");
	}

	@Test
	void leCssDuThemeContientLeBlocSombre() throws Exception {
		String css = mvc.perform(get("/css/theme.css")).andExpect(status().isOk()).andReturn().getResponse()
				.getContentAsString();
		assertThat(css).contains(":root[data-bs-theme=dark]");
	}

	private CustomUserDetails compte(String role) {
		Tenant tenant = new Tenant();
		tenant.setName("Test Tenant");
		tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
		tenant = tenantRepository.save(tenant);

		User user = new User();
		user.setEmail("rendu-sombre-" + UUID.randomUUID() + "@logicielpourtous.com");
		user.setPassword("test");
		user.setFullName("Test " + role);
		user.setActive(true);
		user.setTenant(tenant);
		Role r = roleRepository.findByName(role).orElseGet(() -> roleRepository.save(new Role(role, role, "ESN")));
		user.setRoles(new java.util.HashSet<>(Set.of(r)));
		return ComptesDeTest.persister(new CustomUserDetails(userRepository.saveAndFlush(user)));
	}
}
