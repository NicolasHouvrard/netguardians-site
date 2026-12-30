package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Sans {@code app.plateforme.actif=true}, l'accueil à tuiles existe quand même : c'est l'entrée de l'intranet et de
 * l'espace client après la connexion. Seules les tuiles du socle y figurent (ni plugins, ni tuile « Plugins »).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccueilSansPlateformeTest {

	@DynamicPropertySource
	static void proprietes(DynamicPropertyRegistry registre) {
		registre.add("app.plateforme.actif", () -> "false");
	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private ApplicationContext context;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private RoleRepository roleRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private com.logicielpourtous.site.features.user.AppartenanceRepository appartenanceRepository;

	@Autowired
	private org.springframework.jdbc.core.JdbcTemplate jdbc;

	@Test
	void la_plateforme_est_bien_absente() {
		assertThat(context.getBeansOfType(NavigationService.class)).isEmpty();
		assertThat(context.getBeansOfType(PluginManager.class)).isEmpty();
	}

	@Test
	void l_admin_obtient_l_accueil_avec_les_tuiles_du_socle_sans_plugins() throws Exception {
		MockHttpServletResponse reponse = mvc.perform(get("/accueil").with(user(compte("ADMIN", "ESN"))))
			.andReturn()
			.getResponse();
		assertThat(reponse.getStatus()).isEqualTo(200);
		String html = reponse.getContentAsString();
		assertThat(html).contains("id=\"grille-apps\"").contains("Utilisateurs").contains("href=\"/intra/users\"")
			.contains("href=\"/admin/apparence\"").contains("class=\"socle-marque\" href=\"/accueil\"")
			.doesNotContain("href=\"/admin/plugins\"").doesNotContain("href=\"/p/");
	}

	@Test
	void le_client_obtient_l_accueil_avec_mon_profil() throws Exception {
		MockHttpServletResponse reponse = mvc.perform(get("/accueil").with(user(compte("CLIENT", "CLIENT"))))
			.andReturn()
			.getResponse();
		assertThat(reponse.getStatus()).isEqualTo(200);
		String html = reponse.getContentAsString();
		assertThat(html).contains("Mon profil").contains("href=\"/espace/profile\"")
			.doesNotContain("href=\"/espace/team\"").doesNotContain("href=\"/espace/company\"")
			.doesNotContain("href=\"/intra/users\"");
	}

	@Test
	void la_recherche_htmx_renvoie_la_grille_seule() throws Exception {
		MockHttpServletResponse reponse = mvc
			.perform(get("/accueil?q=util").header("HX-Request", "true").with(user(compte("ADMIN", "ESN"))))
			.andReturn()
			.getResponse();
		assertThat(reponse.getStatus()).isEqualTo(200);
		assertThat(reponse.getContentAsString()).contains("Utilisateurs").doesNotContain("<html")
			.doesNotContain("Médiathèque");
	}

	@Test
	void chaque_tuile_et_la_marque_de_la_barre_menent_a_un_ecran_autorise() throws Exception {
		for (CustomUserDetails compte : List.of(compte("ADMIN", "ESN"), compte("CLIENT", "CLIENT"),
				compte("GESTIONNAIRE", "CLIENT"))) {
			String html = mvc.perform(get("/accueil").with(user(compte))).andReturn().getResponse()
				.getContentAsString();
			Matcher m = Pattern.compile("class=\"socle-tuile(?:-grande)?\" href=\"([^\"]+)\"").matcher(html);
			List<String> liens = new ArrayList<>(List.of("/accueil"));
			while (m.find()) {
				liens.add(m.group(1));
			}
			assertThat(liens).as(compte.getUsername()).hasSizeGreaterThan(2);
			for (String lien : liens) {
				MockHttpServletResponse r = mvc.perform(get(lien).with(user(compte))).andReturn().getResponse();
				assertThat(r.getStatus()).as(compte.getAuthorities() + " " + lien).isLessThan(400);
				// Une session coupee par la revalidation redirigerait vers la connexion : jamais pour un compte valide.
				assertThat(r.getRedirectedUrl()).as(compte.getAuthorities() + " " + lien)
					.satisfiesAnyOf(u -> assertThat(u).isNull(), u -> assertThat(u).doesNotContain("/login"));
			}
		}
	}

	private CustomUserDetails compte(String role, String type) {
		Tenant tenant = new Tenant();
		tenant.setName("Test Tenant");
		tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
		tenant = tenantRepository.save(tenant);

		User u = new User();
		u.setEmail("accueil-sans-plateforme-" + UUID.randomUUID() + "@logicielpourtous.com");
		u.setPassword("test");
		u.setFullName("Test " + role);
		u.setActive(true);
		u.setTenant(tenant);
		Role r = roleRepository.findByName(role).orElseGet(() -> roleRepository.save(new Role(role, role, type)));
		u.setRoles(new HashSet<>(Set.of(r)));
		u = userRepository.saveAndFlush(u);
		if (!"GESTIONNAIRE".equals(role)) {
			return ComptesDeTest.persister(new CustomUserDetails(u));
		}
		// Un gestionnaire l'est aussi en base (ecran des membres : droits relus a chaque requete).
		Long societe = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
				+ "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class,
				"T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15), tenant.getId());
		Appartenance a = new Appartenance();
		a.setUserId(u.getId());
		a.setTenant(tenant);
		a.setSocieteId(societe);
		a.setRoles(new HashSet<>(Set.of(roleRepository.findByName("ROLE_GESTIONNAIRE")
			.orElseGet(() -> roleRepository.save(new Role("ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE", "CLIENT"))))));
		a = appartenanceRepository.saveAndFlush(a);
		return ComptesDeTest.persister(new CustomUserDetails(u, List.of(a), null));
	}

	@Test
	void sansPlateforme_lEnregistrementDeLaPageEstDisponible_et_l_accueil_rend_les_etoiles() throws Exception {
		CustomUserDetails admin = compte("ADMIN", "ESN");
		MockHttpServletResponse inconnue = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
			.post("/mon-compte/page-accueil").param("url", "/inconnue-xyz").with(user(admin))
			.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
			.andReturn().getResponse();
		assertThat(inconnue.getStatus()).isEqualTo(400);
		MockHttpServletResponse choisie = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
			.post("/mon-compte/page-accueil").param("url", "/intra/users").with(user(admin))
			.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
			.andReturn().getResponse();
		assertThat(choisie.getStatus()).isEqualTo(200);
		assertThat(choisie.getContentAsString()).contains("id=\"grille-apps\"").contains("bi-star-fill");
		MockHttpServletResponse accueil = mvc.perform(get("/accueil").with(user(admin))).andReturn().getResponse();
		assertThat(accueil.getStatus()).isEqualTo(200);
		assertThat(accueil.getContentAsString()).contains("socle-tuile-etoile").contains("id=\"etoile-0\"");
	}
}
