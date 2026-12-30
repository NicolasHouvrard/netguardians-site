package com.logicielpourtous.site.features.plateforme;

import com.logicielpourtous.site.support.ComptesDeTest;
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
		return ComptesDeTest.persister(new CustomUserDetails(copie));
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
	void urlVide_retireLeChoix() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuilePartenaire()));
		long moi = nouveauCompte();
		page.enregistrer(moi, "/intra/customers");
		mvc.perform(post("/mon-compte/page-accueil").param("url", "").with(user(session(moi, "USER"))).with(csrf()))
				.andExpect(status().isOk());
		assertThat(enBase(moi)).isNull();
	}

	@Test
	void urlAbsente_400_etLeChoixExistantEstConserve() throws Exception {
		// Un JSON de hx-vals invalide fait que htmx n'envoie pas « url » : ce n'est pas une demande de retrait.
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuilePartenaire()));
		long moi = nouveauCompte();
		page.enregistrer(moi, "/intra/customers");
		mvc.perform(post("/mon-compte/page-accueil").with(user(session(moi, "USER"))).with(csrf()))
				.andExpect(status().isBadRequest());
		assertThat(enBase(moi)).isEqualTo("/intra/customers");
	}

	@Test
	void rechercheTransmise_filtreLaGrilleRenvoyee_sinonGrilleComplete() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuilePartenaire()));
		long moi = nouveauCompte();
		String filtree = mvc.perform(post("/mon-compte/page-accueil").param("url", "/p/clients/clients").param("q", "zzzintrouvable")
				.with(user(session(moi, "USER"))).with(csrf())).andExpect(status().isOk()).andReturn().getResponse()
				.getContentAsString();
		assertThat(filtree).doesNotContain("Clients du partenaire").contains("Aucune application disponible");
		assertThat(enBase(moi)).isEqualTo("/p/clients/clients");
		String complete = mvc.perform(post("/mon-compte/page-accueil").param("url", "/p/clients/clients")
				.with(user(session(moi, "USER"))).with(csrf())).andExpect(status().isOk()).andReturn().getResponse()
				.getContentAsString();
		assertThat(complete).contains("Clients du partenaire");
		String correspond = mvc.perform(post("/mon-compte/page-accueil").param("url", "/p/clients/clients").param("q", "clients")
				.with(user(session(moi, "USER"))).with(csrf())).andExpect(status().isOk()).andReturn().getResponse()
				.getContentAsString();
		assertThat(correspond).contains("Clients du partenaire");
	}

	@Test
	void adresseDeLaGrilleClient_estAcceptee_memeDepuisLaGrillePartenaire() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuilePartenaire(), tuileClient()));
		long moi = nouveauCompte();
		// Couvert aujourd'hui : une tuile de plugin (visible dans les deux grilles) et une tuile du socle de l'espace
		// client sont acceptées avec ou sans « espace ». Une adresse présente dans UNE SEULE des deux grilles n'est pas
		// fabricable avec les données actuelles : la preuve de l'union est l'accès aux deux listes dans adresseAutorisee.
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
	void tuilesEnEchec_aucuneAdresseAcceptee_et_jamais500() throws Exception {
		// Apps absorbe déjà l'erreur (liste vide) : ce test prouve « 400 sans enregistrer », pas le catch du contrôleur
		// (conservé comme défense en profondeur).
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
		assertThat(PageAccueilController.adresseAutorisee("//x.org", ok)).isFalse();
		assertThat(PageAccueilController.adresseAutorisee("/\\x.org", ok)).isFalse();
	}

	@Test
	void formeSure_regleAccueil_refuseAccueilEtSesVariantes() {
		for (String url : new String[] { "/accueil", "/accueil/", "/accueil?x=1", "/accueil;x", "/accueil#a",
				"/accueil/sous" }) {
			assertThat(PageAccueilController.formeSure(url)).as(url).isFalse();
		}
		// Autres adresses légitimes qui commencent par les mêmes lettres.
		for (String url : new String[] { "/accueilx", "/accueil-pro", "/p/clients/accueil", "/intra/customers" }) {
			assertThat(PageAccueilController.formeSure(url)).as(url).isTrue();
		}
	}

	@Test
	void formeSure_refuseToutCeQuiNEstPasAsciiImprimable() {
		for (String url : new String[] { "/a\u200bb", "/a\u202eb", "/a\ufeffb", "/a\u00a0b", "/a\u00e9b", "/a b",
				"/a\tb", "/a\nb", "/a\rb", "/a\u0000b", "/a\u007fb", "/a\\b", "//x", "x", "", "/a\u3000b" }) {
			assertThat(PageAccueilController.formeSure(url)).as(url).isFalse();
		}
		assertThat(PageAccueilController.formeSure("/p/clients/liste-1_2.x")).isTrue();
	}

	@Test
	void adresseAutorisee_refuseUneTuileAuxCaracteresInvisibles() {
		for (String c : new String[] { "\u202e", "\u200b", "\ufeff" }) {
			Apps apps = appsAvec("p", "/x" + c + "y");
			String url = apps.tuiles().stream().map(t -> t.url()).filter(u -> u != null && u.startsWith("/p/"))
					.findFirst().orElse(null);
			assertThat(url).as("tuile présente").isNotNull();
			assertThat(PageAccueilController.adresseAutorisee(url, apps)).isFalse();
		}
	}

	@Test
	void longueur_255Acceptee_256Refusee_viaLaGrille() {
		// url = "/p/p" + chemin : on règle le chemin pour obtenir la longueur voulue.
		int max = PageAccueilCompte.LONGUEUR_MAX;
		String chemin255 = "/" + "a".repeat(max - 4 - 1);
		String chemin256 = chemin255 + "a";
		Apps pile = appsAvec("p", chemin255);
		String url255 = "/p/p" + chemin255;
		assertThat(url255).hasSize(max);
		assertThat(pile.tuiles().stream().map(t -> t.url())).contains(url255);
		assertThat(PageAccueilController.adresseAutorisee(url255, pile)).isTrue();
		Apps trop = appsAvec("p", chemin256);
		String url256 = "/p/p" + chemin256;
		assertThat(url256).hasSize(max + 1);
		assertThat(trop.tuiles().stream().map(t -> t.url())).contains(url256);
		assertThat(PageAccueilController.adresseAutorisee(url256, trop)).isFalse();
	}

	@Test
	void accoladesDansLAdresse_refusees_etRienEnregistre() throws Exception {
		Tuile piege = new Tuile("x", "Piege", "box", "/{vue}", ZoneNavigation.PARTENAIRE, "1.0.0", "orange");
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(piege, tuilePartenaire()));
		long moi = nouveauCompte();
		for (String url : new String[] { "/p/x/{vue}", "/p/x/{", "/p/x/}", "/p/x/{vue}/y" }) {
			mvc.perform(post("/mon-compte/page-accueil").param("url", url).with(user(session(moi, "USER")))
					.with(csrf())).andExpect(status().isBadRequest());
		}
		assertThat(enBase(moi)).isNull();
		assertThat(PageAccueilController.formeSure("/p/x/{vue}")).isFalse();
		assertThat(PageAccueilController.formeSure("/p/x/%7Bvue%7D")).isTrue();
	}
}
