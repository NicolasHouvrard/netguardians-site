package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.PageAccueilCompte;
import com.logicielpourtous.site.features.plateforme.AppsAdvice.Apps;
import com.logicielpourtous.site.features.plateforme.NavigationService.Tuile;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.sdk.ZoneNavigation;

/** POST /mon-compte/page-accueil sur la vraie chaîne de sécurité (CSRF, authentification, plateforme active). */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PageAccueilControllerTest {

	@DynamicPropertySource
	static void proprietes(DynamicPropertyRegistry registre) {
		registre.add("app.plateforme.actif", () -> "true");
		registre.add("app.plateforme.signature-obligatoire", () -> "false");
	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PageAccueilCompte page;

	@MockitoBean
	private NavigationService navigation;

	private long tenantId() {
		List<Long> tenants = jdbc.queryForList("SELECT id FROM tenants ORDER BY id LIMIT 1", Long.class);
		if (tenants.isEmpty()) {
			jdbc.update("INSERT INTO tenants (name, schema_name) VALUES ('t', ?)", "t_" + UUID.randomUUID());
			tenants = jdbc.queryForList("SELECT id FROM tenants ORDER BY id LIMIT 1", Long.class);
		}
		return tenants.get(0);
	}

	private long nouveauCompte() {
		return jdbc.queryForObject(
				"INSERT INTO users (email, password, tenant_id, active) VALUES (?, 'x', ?, true) RETURNING id",
				Long.class, "pa-ctrl-" + UUID.randomUUID() + "@x.org", tenantId());
	}

	private CustomUserDetails session(long id, String role) {
		User copie = new User();
		ReflectionTestUtils.setField(copie, "id", id);
		copie.setEmail("pa-" + id + "@x.org");
		copie.setPassword("x");
		copie.setActive(true);
		copie.setRoles(Set.of(new Role(role, role, "ESN")));
		return new CustomUserDetails(copie);
	}

	private String enBase(long id) {
		return jdbc.queryForObject("SELECT page_accueil FROM users WHERE id = ?", String.class, id);
	}

	private static Tuile tuilePartenaire() {
		return new Tuile("clients", "Clients du partenaire", "people", "/clients", ZoneNavigation.PARTENAIRE, "1.0.0",
				"orange");
	}

	private static Tuile tuileClient() {
		return new Tuile("devis", "Mes devis", "file-text", "/liste", ZoneNavigation.CLIENT, "1.0.0", "vert");
	}

	@Test
	void adresseD_UneTuileVisible_estEnregistree_etLaGrilleLaMarque() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuilePartenaire()));
		long moi = nouveauCompte();
		String html = mvc.perform(post("/mon-compte/page-accueil").param("url", "/p/clients/clients")
				.header("HX-Request", "true").with(user(session(moi, "USER"))).with(csrf())).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		assertThat(html).contains("id=\"grille-apps\"").contains("Clients du partenaire").doesNotContain("<html");
		assertThat(enBase(moi)).isEqualTo("/p/clients/clients");
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				session(moi, "USER"), null, session(moi, "USER").getAuthorities()));
		try {
			assertThat(page.pageDuCompteCourant()).isEqualTo("/p/clients/clients");
		}
		finally {
			SecurityContextHolder.clearContext();
		}
	}

	@Test
	void adresseDuSocleVisible_estAcceptee() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of());
		long moi = nouveauCompte();
		mvc.perform(post("/mon-compte/page-accueil").param("url", "/intra/customers")
				.with(user(session(moi, "USER"))).with(csrf())).andExpect(status().isOk());
		assertThat(enBase(moi)).isEqualTo("/intra/customers");
	}

	@Test
	void adresseInterdite_400_etRienEnregistre() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuilePartenaire()));
		long moi = nouveauCompte();
		for (String url : new String[] { "/inconnue", "//x.org", "/\\x.org", "/accueil", "/accueil?x=1",
				"/accueil/", "/p/clients/clients x", "/p/clients/clients\n", "/p/clients/clients\u0000", "x.org",
				"https://x.org", "/p/clients/clients\u00a0", "/intra/customers/" }) {
			mvc.perform(post("/mon-compte/page-accueil").param("url", url).with(user(session(moi, "USER")))
					.with(csrf())).andExpect(status().isBadRequest());
		}
		assertThat(enBase(moi)).isNull();
	}

	@Test
	void urlVideOuAbsente_retireLeChoix() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuilePartenaire()));
		long moi = nouveauCompte();
		page.enregistrer(moi, "/intra/customers");
		mvc.perform(post("/mon-compte/page-accueil").param("url", "").with(user(session(moi, "USER"))).with(csrf()))
				.andExpect(status().isOk());
		assertThat(enBase(moi)).isNull();
		page.enregistrer(moi, "/intra/customers");
		mvc.perform(post("/mon-compte/page-accueil").with(user(session(moi, "USER"))).with(csrf()))
				.andExpect(status().isOk());
		assertThat(enBase(moi)).isNull();
	}

	@Test
	void adresseDeLaGrilleClient_estAcceptee_memeDepuisLaGrillePartenaire() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuilePartenaire(), tuileClient()));
		long moi = nouveauCompte();
		// Un compte CLIENT : « Mon profil » n'existe que dans la grille client pour lui aussi, mais l'union suffit.
		mvc.perform(post("/mon-compte/page-accueil").param("url", "/p/devis/liste").param("espace", "client")
				.with(user(session(moi, "CLIENT"))).with(csrf())).andExpect(status().isOk());
		assertThat(enBase(moi)).isEqualTo("/p/devis/liste");
		mvc.perform(post("/mon-compte/page-accueil").param("url", "/espace/profile")
				.with(user(session(moi, "CLIENT"))).with(csrf())).andExpect(status().isOk());
		assertThat(enBase(moi)).isEqualTo("/espace/profile");
	}

	@Test
	void sansJetonCsrf_403() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuilePartenaire()));
		long moi = nouveauCompte();
		mvc.perform(post("/mon-compte/page-accueil").param("url", "/p/clients/clients")
				.with(user(session(moi, "USER")))).andExpect(status().isForbidden());
		assertThat(enBase(moi)).isNull();
	}

	@Test
	void anonyme_estRefuse() throws Exception {
		mvc.perform(post("/mon-compte/page-accueil").param("url", "/intra/customers"))
				.andExpect(status().isForbidden());
		mvc.perform(post("/mon-compte/page-accueil").param("url", "/intra/customers").with(csrf()))
				.andExpect(status().isFound())
				.andExpect(header().string("Location", org.hamcrest.Matchers.endsWith("/login")));
	}

	@Test
	void parametreIdD_UnAutreCompte_estIgnore() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of());
		long moi = nouveauCompte();
		long autre = nouveauCompte();
		mvc.perform(post("/mon-compte/page-accueil").param("url", "/intra/customers").param("id", String.valueOf(autre))
				.param("userId", String.valueOf(autre)).with(user(session(moi, "USER"))).with(csrf()))
				.andExpect(status().isOk());
		assertThat(enBase(moi)).isEqualTo("/intra/customers");
		assertThat(enBase(autre)).isNull();
	}

	@Test
	void lectureDesTuilesEnEchec_jamais500() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenThrow(new IllegalStateException("boum"));
		long moi = nouveauCompte();
		mvc.perform(post("/mon-compte/page-accueil").param("url", "/p/clients/clients")
				.with(user(session(moi, "USER"))).with(csrf())).andExpect(status().isBadRequest());
		assertThat(enBase(moi)).isNull();
	}

	// --- Règle pure : adresseAutorisee, indépendante de l'appartenance à la grille pour les formes dangereuses ---

	private static Apps appsAvec(String plugin, String chemin) {
		NavigationService nav = mock(NavigationService.class);
		when(nav.tuilesAutorisees(null)).thenReturn(
				List.of(new Tuile(plugin, "T", "people", chemin, ZoneNavigation.PARTENAIRE, "1.0.0", "orange")));
		return new Apps(nav, false, null);
	}

	@Test
	void adresseAutorisee_refuseLesFormesDangereusesMemeSiLaTuileLaPorte() {
		// Le plugin n'est pas validé par Tuile.url() : on fabrique des adresses de grille à forme douteuse.
		for (String plugin : new String[] { "a\u00a0b", "a\u0000b", "a\tb", "a b", "a\u2003b", "a\u0085b" }) {
			Apps apps = appsAvec(plugin, "/x");
			String url = apps.tuiles().stream().map(t -> t.url()).filter(u -> u != null && u.startsWith("/p/"))
					.findFirst().orElse(null);
			assertThat(url).as(plugin).isNotNull();
			assertThat(PageAccueilController.adresseAutorisee(url, apps)).as("forme " + plugin.length()).isFalse();
		}
		Apps ok = appsAvec("clients", "/clients");
		assertThat(PageAccueilController.adresseAutorisee("/p/clients/clients", ok)).isTrue();
		assertThat(PageAccueilController.adresseAutorisee(null, ok)).isFalse();
		assertThat(PageAccueilController.adresseAutorisee("", ok)).isFalse();
		assertThat(PageAccueilController.adresseAutorisee("/p/clients/clients ", ok)).isFalse();
		assertThat(PageAccueilController.adresseAutorisee("/accueil", ok)).isFalse();
		assertThat(PageAccueilController.adresseAutorisee("/accueil?x=1", ok)).isFalse();
		assertThat(PageAccueilController.adresseAutorisee("/accueilx", ok)).isFalse();
		assertThat(PageAccueilController.adresseAutorisee("//x.org", ok)).isFalse();
		assertThat(PageAccueilController.adresseAutorisee("/\\x.org", ok)).isFalse();
		// Trop longue : même présente dans la grille, elle est refusée.
		String longue = "/" + "a".repeat(PageAccueilCompte.LONGUEUR_MAX);
		assertThat(PageAccueilController.adresseAutorisee(longue, appsAvec("p", longue))).isFalse();
	}

}
