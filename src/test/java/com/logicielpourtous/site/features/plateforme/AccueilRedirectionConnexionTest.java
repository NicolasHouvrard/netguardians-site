package com.logicielpourtous.site.features.plateforme;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomTenantSuccessHandler;
import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.PageAccueilCompte;
import com.logicielpourtous.site.features.plateforme.NavigationService.Tuile;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.sdk.ZoneNavigation;

/**
 * Arrivée directe sur la page d'accueil choisie, juste après la connexion : le drapeau de session posé par la
 * connexion est lu et retiré par {@code /accueil}, qui redirige seulement si la page choisie est encore une tuile
 * visible. Vraie chaîne de sécurité, plateforme active, navigation simulée.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccueilRedirectionConnexionTest {

	private static final String DRAPEAU = PageAccueilCompte.DRAPEAU_APRES_CONNEXION;

	@DynamicPropertySource
	static void proprietes(DynamicPropertyRegistry registre) {
		registre.add("app.plateforme.actif", () -> "true");
		registre.add("app.plateforme.signature-obligatoire", () -> "false");
	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcTemplate jdbc;

	@MockitoSpyBean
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
		Long id = jdbc.queryForObject(
				"INSERT INTO users (email, password, tenant_id, active) VALUES (?, 'x', ?, true) RETURNING id",
				Long.class, "redir-" + UUID.randomUUID() + "@x.org", tenantId());
		// Adresse déterministe : l'identité de session retrouve ainsi la ligne par son e-mail.
		jdbc.update("UPDATE users SET email = ? WHERE id = ?", "redir-" + id + "@x.org", id);
		return id;
	}

	private CustomUserDetails identite(long id) {
		User copie = new User();
		ReflectionTestUtils.setField(copie, "id", id);
		copie.setEmail("redir-" + id + "@x.org");
		copie.setPassword("x");
		copie.setActive(true);
		copie.setRoles(Set.of(new Role("USER", "USER", "ESN")));
		return ComptesDeTest.persister(new CustomUserDetails(copie));
	}

	private static Tuile tuile() {
		return new Tuile("clients", "Clients du partenaire", "people", "/clients", ZoneNavigation.PARTENAIRE, "1.0.0",
				"orange");
	}

	private static MockHttpSession sessionAvecDrapeau() {
		MockHttpSession session = new MockHttpSession();
		session.setAttribute(DRAPEAU, Boolean.TRUE);
		return session;
	}

	private MockHttpServletRequestBuilder visite(String url, long id, MockHttpSession session) {
		return get(url).with(user(identite(id))).session(session);
	}

	/** Compte dont la page choisie est {@code adresse} (écrite directement en base, sans validation). */
	private long compteAvecPage(String adresse) {
		long id = nouveauCompte();
		jdbc.update("UPDATE users SET page_accueil = ? WHERE id = ?", adresse, id);
		return id;
	}

	@Test
	void drapeauEtPageValide_redirigeVersLaTuile_puisLaDeuxiemeVisiteAfficheLaGrille() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuile()));
		long moi = compteAvecPage("/p/clients/clients");
		MockHttpSession session = sessionAvecDrapeau();

		mvc.perform(visite("/accueil", moi, session)).andExpect(status().isFound())
				.andExpect(header().string("Location", "/p/clients/clients"));
		assertThat(session.getAttribute(DRAPEAU)).isNull();

		mvc.perform(visite("/accueil", moi, session)).andExpect(status().isOk());
	}

	@Test
	void sansDrapeau_laGrilleEstAffichee() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuile()));
		long moi = compteAvecPage("/p/clients/clients");
		mvc.perform(visite("/accueil", moi, new MockHttpSession())).andExpect(status().isOk());
	}

	@Test
	void drapeauFaux_neRedirigePas() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuile()));
		long moi = compteAvecPage("/p/clients/clients");
		MockHttpSession session = new MockHttpSession();
		session.setAttribute(DRAPEAU, Boolean.FALSE);
		mvc.perform(visite("/accueil", moi, session)).andExpect(status().isOk());
	}

	@Test
	void recherche_espaceOuHtmx_neRedirigentPas_etConsommentLeDrapeau() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuile()));
		long moi = compteAvecPage("/p/clients/clients");
		String[] urls = { "/accueil?q=a", "/accueil?espace=client", "/accueil" };
		for (int i = 0; i < urls.length; i++) {
			MockHttpSession session = sessionAvecDrapeau();
			var requete = visite(urls[i], moi, session);
			if (i == 2) {
				requete = requete.header("HX-Request", "true");
			}
			mvc.perform(requete).andExpect(status().isOk());
			assertThat(session.getAttribute(DRAPEAU)).as(urls[i]).isNull();
			// Le drapeau est consommé : la visite suivante, normale, ne redirige plus.
			mvc.perform(visite("/accueil", moi, session)).andExpect(status().isOk());
		}
	}

	@Test
	void adresseFalsifieeEnBase_afficheLaGrille() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuile()));
		for (String adresse : new String[] { "//autre.site", "/\\autre.site", "/accueil", "/accueil?x=1",
				"/p/clients/introuvable", "https://autre.site" }) {
			long moi = compteAvecPage(adresse);
			MockHttpSession session = sessionAvecDrapeau();
			mvc.perform(visite("/accueil", moi, session)).andExpect(status().isOk());
			assertThat(session.getAttribute(DRAPEAU)).as(adresse).isNull();
		}
	}

	@Test
	void tuileDevenueInvisible_afficheLaGrille() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of());
		long moi = compteAvecPage("/p/clients/clients");
		mvc.perform(visite("/accueil", moi, sessionAvecDrapeau())).andExpect(status().isOk());
	}

	@Test
	void aucunePageChoisie_afficheLaGrille() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuile()));
		long moi = nouveauCompte();
		mvc.perform(visite("/accueil", moi, sessionAvecDrapeau())).andExpect(status().isOk());
	}

	@Test
	void erreurDuContrat_afficheLaGrille() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuile()));
		long moi = compteAvecPage("/p/clients/clients");
		doThrow(new IllegalStateException("simulee")).when(page).pageDuCompteCourant();
		try {
			MockHttpSession session = sessionAvecDrapeau();
			mvc.perform(visite("/accueil", moi, session)).andExpect(status().isOk());
			assertThat(session.getAttribute(DRAPEAU)).isNull();
		}
		finally {
			Mockito.reset(page);
		}
	}

	@Test
	void changementDeMotDePasseObligatoire_puisAccueil_arriveSurLaPageChoisie() throws Exception {
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuile()));
		long moi = compteAvecPage("/p/clients/clients");
		MockHttpSession session = new MockHttpSession();
		session.setAttribute("MUST_CHANGE_PASSWORD", Boolean.TRUE);

		mvc.perform(post("/change-password").param("password", "nouveau-mot-de-passe")
				.param("confirmPassword", "nouveau-mot-de-passe").with(user(identite(moi))).session(session)
				.with(csrf())).andExpect(status().isFound()).andExpect(header().string("Location", "/accueil"));
		assertThat(session.getAttribute(DRAPEAU)).isEqualTo(Boolean.TRUE);

		mvc.perform(visite("/accueil", moi, session)).andExpect(status().isFound())
				.andExpect(header().string("Location", "/p/clients/clients"));
	}

	@Test
	void changementDeMotDePasseVolontaire_neposePasLeDrapeau() throws Exception {
		long moi = nouveauCompte();
		MockHttpSession session = new MockHttpSession();

		mvc.perform(post("/change-password").param("password", "nouveau-mot-de-passe")
				.param("confirmPassword", "nouveau-mot-de-passe").with(user(identite(moi))).session(session)
				.with(csrf())).andExpect(status().isFound());
		assertThat(session.getAttribute(DRAPEAU)).isNull();
	}

	@Test
	void adresseAvecCaracteresSpeciauxAutorises_redirigeSansException() throws Exception {
		Tuile speciale = new Tuile("clients", "Clients du partenaire", "people", "/a;b&c=d$e'f,g~h(i)*j+k",
				ZoneNavigation.PARTENAIRE, "1.0.0", "orange");
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(speciale));
		String adresse = "/p/clients/a;b&c=d$e'f,g~h(i)*j+k";
		long moi = compteAvecPage(adresse);
		mvc.perform(visite("/accueil", moi, sessionAvecDrapeau())).andExpect(status().isFound())
				.andExpect(header().string("Location", adresse));
	}
}
