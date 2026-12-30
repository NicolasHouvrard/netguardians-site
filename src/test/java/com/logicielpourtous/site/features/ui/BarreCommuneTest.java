package com.logicielpourtous.site.features.ui;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.plateforme.NavigationService;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

/** Barre commune (fragment socle/fragments/topbar) vue à travers l'accueil, sur l'application complète. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BarreCommuneTest {

	@DynamicPropertySource
	static void proprietes(DynamicPropertyRegistry registre) {
		registre.add("app.plateforme.actif", () -> "true");
		registre.add("app.plateforme.signature-obligatoire", () -> "false");
	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private TenantRepository tenantRepository;

	@MockitoBean
	private NavigationService navigation;

	private String accueil(org.springframework.test.web.servlet.request.RequestPostProcessor identite) throws Exception {
		return mvc.perform(get("/accueil").with(identite)).andExpect(status().isOk()).andReturn().getResponse()
				.getContentAsString();
	}

	@Test
	void connecte_voitLeMenuEspacesEtLeMenuDeCompte() throws Exception {
		String html = accueil(user(compte("CLIENT")));
		assertThat(html).contains("Espaces").contains("Site public").contains("Mon espace client")
				.contains("Mon compte").contains("Déconnexion")
				.doesNotContain("class=\"d-flex justify-content-end align-items-center gap-3 mt-4\"");
	}

	@Test
	void administrateur_neVoitPasMonEspaceClient() throws Exception {
		String html = accueil(user(compte("ADMIN")));
		assertThat(html).contains("Site public").doesNotContain("Mon espace client");
	}

	@Test
	void deconnexion_estUnPostAvecJetonCsrf() throws Exception {
		String html = accueil(user(compte("USER")));
		String formulaire = formulaireDeconnexion(html);
		assertThat(formulaire).contains("method=\"post\"").containsPattern("<input[^>]*type=\"hidden\"[^>]*name=\"_csrf\"");
	}

	@Test
	void formulaireDeconnexion_sansChampCaches_estDetecte() {
		// Contrôle de l'extraction : sans le champ caché (la balise meta ne compte pas), le test précédent échouerait.
		String sans = "<meta name=\"_csrf\" content=\"x\"><form action=\"/logout\" method=\"post\"><button>Déconnexion</button></form>";
		assertThat(formulaireDeconnexion(sans)).doesNotContainPattern("<input[^>]*name=\"_csrf\"");
	}

	/** Le formulaire dont l'action est /logout, de son ouverture à sa fermeture. */
	private static String formulaireDeconnexion(String html) {
		var m = java.util.regex.Pattern.compile("<form[^>]*action=\"/logout\"[^>]*>.*?</form>",
				java.util.regex.Pattern.DOTALL).matcher(html);
		assertThat(m.find()).as("formulaire de déconnexion").isTrue();
		return m.group();
	}

	@Test
	void selectionDeSociete_pasDeGrilleNiEspaces() throws Exception {
		// /choisir-societe utilise encore l'ancien gabarit : on prouve la même chose sur l'accueil du socle,
		// ouvert à toute personne authentifiée, y compris en attente de choix de société.
		String html = accueil(user("jean").authorities(new SimpleGrantedAuthority("ROLE_SELECTION_SOCIETE")));
		assertThat(html).contains("socle-topbar").contains("Déconnexion").doesNotContain("Espaces")
				.doesNotContain("Site public").doesNotContain("bi-grid-3x3-gap-fill").doesNotContain("Mon compte")
				.doesNotContain("Changer de société");
	}

	@Test
	void principalSansFullName_pasDErreur() throws Exception {
		var auth = new UsernamePasswordAuthenticationToken("jean.dupont@exemple.test", "x",
				List.of(new SimpleGrantedAuthority("ROLE_USER")));
		String html = accueil(authentication(auth));
		assertThat(html).contains("jean.dupont@exemple.test").contains("Déconnexion");
	}

	@Test
	void espacesEnPanne_barreSansMenuEspaces() throws Exception {
		when(navigation.tuilesAutorisees(any())).thenThrow(new IllegalStateException("panne simulée"));
		String html = accueil(user(compte("USER")));
		assertThat(html).doesNotContain("Espaces").doesNotContain("panne simulée").contains("Mon compte")
				.contains("Déconnexion");
	}

	private CustomUserDetails compte(String role) {
		Tenant tenant = new Tenant();
		tenant.setName("Test Tenant");
		tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
		tenant = tenantRepository.save(tenant);

		User user = new User();
		user.setEmail("barre-test-" + UUID.randomUUID() + "@logicielpourtous.com");
		user.setPassword("test");
		user.setFullName("Test " + role);
		user.setActive(true);
		user.setTenant(tenant);
		user.setRoles(Set.of(new Role(role, role, "ESN")));
		return ComptesDeTest.persister(new CustomUserDetails(user));
	}

}
