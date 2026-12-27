package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

/** Application complète SANS {@code app.plateforme.actif} : aucun bean ni aucune route de la plateforme. */
@SpringBootTest
@AutoConfigureMockMvc
class PlateformeDesactiveeTest {

	@Autowired
	private ApplicationContext context;

	@Autowired
	private MockMvc mvc;

	@Test
	void aucun_bean_de_plateforme_quand_desactivee() throws Exception {
		assertThat(context.getBeansOfType(PluginManager.class)).isEmpty();
		assertThat(context.getBeansOfType(PluginAdminController.class)).isEmpty();
		assertThat(context.getBeansOfType(RoutagePlugins.class)).isEmpty();
		assertThat(context.getBeansOfType(FiltreEnVol.class)).isEmpty();
		assertThat(context.getBeansOfType(PlateformeProperties.class)).isEmpty();
		assertThat(context.getBeansOfType(DepotPlugins.class)).isEmpty();
		assertThat(context.getBeansOfType(DepotController.class)).isEmpty();
		assertThat(context.getBeansOfType(DistributionController.class)).isEmpty();
		assertThat(context.getBeansOfType(EtatPluginServeurRepository.class)).isEmpty();
		assertThat(context.getBeansOfType(TireurPlugins.class)).isEmpty();
		assertThat(context.getBeansOfType(SourcePlugins.class)).isEmpty();

		for (String route : java.util.List.of("/api/plateforme/plugins", "/api/plateforme/depot",
				"/api/plateforme/serveurs-etat")) {
			int sansJeton = mvc.perform(get(route)).andReturn().getResponse().getStatus();
			int admin = mvc.perform(get(route).with(user("admin").roles("ADMIN")))
				.andReturn()
				.getResponse()
				.getStatus();
			assertThat(sansJeton).isIn(401, 404);
			assertThat(admin).isIn(401, 404);
		}
		// Routes serveur -> Maitre : sans cle 401, et rien derriere.
		assertThat(mvc.perform(get("/api/licence/plugins/catalogue")).andReturn().getResponse().getStatus())
			.isEqualTo(401);
	}

	@Test
	void la_passerelle_publique_pub_n_a_aucun_gestionnaire_sans_plateforme() throws Exception {
		// Anonyme : 404 (route ouverte par la securite mais sans gestionnaire), jamais un contenu.
		for (String route : java.util.List.of("/pub/x/formulaire", "/pub/clients/liste")) {
			assertThat(mvc.perform(get(route)).andReturn().getResponse().getStatus()).as(route).isEqualTo(404);
			assertThat(mvc.perform(post(route)).andReturn().getResponse().getStatus()).as(route).isEqualTo(404);
		}
	}

}
