package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationWeb;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.WidgetPublic;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import nz.net.ultraq.thymeleaf.layoutdialect.LayoutDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Formulaire public : vrai contrôleur, vrais gabarits, vrai fragment {@code widget-public :: champs} du noyau. Un
 * intercepteur d'essai joue le rôle du noyau (variables {@code jetonPublic} et {@code urlEnvoiPublic}). Seul le service
 * est simulé.
 */
class FormulairePublicControllerTest {

	private static final String XSS = "<script>alert(1)</script>";
	private static final String URL_ENVOI = "/pub/demandes/envoyer";

	static final DemandeService SERVICE = mock(DemandeService.class);

	@Configuration
	@EnableWebMvc
	static class Config implements WebMvcConfigurer {

		@Bean
		FormulairePublicController controleur() {
			return new FormulairePublicController(SERVICE);
		}

		@Override
		public void addInterceptors(InterceptorRegistry registre) {
			registre.addInterceptor(new HandlerInterceptor() {
				@Override
				public void postHandle(jakarta.servlet.http.HttpServletRequest req,
						jakarta.servlet.http.HttpServletResponse rep, Object handler, ModelAndView mav) {
					if (mav != null && mav.hasView()) {
						mav.addObject("jetonPublic", "JETON-NEUF");
						mav.addObject("urlEnvoiPublic", URL_ENVOI);
					}
				}
			});
		}

		@Bean
		SpringTemplateEngine moteur() {
			ClassLoaderTemplateResolver reel = new ClassLoaderTemplateResolver();
			reel.setPrefix("templates/");
			reel.setSuffix(".html");
			reel.setCharacterEncoding("UTF-8");
			reel.setCheckExistence(true);
			reel.setOrder(2);
			ClassLoaderTemplateResolver socle = new ClassLoaderTemplateResolver();
			socle.setPrefix("gabarits-test/");
			socle.setSuffix(".html");
			socle.setCharacterEncoding("UTF-8");
			socle.setResolvablePatterns(Set.of("socle/*", "socle/fragments/*"));
			socle.setOrder(1);
			SpringTemplateEngine moteur = new SpringTemplateEngine();
			moteur.addDialect(new LayoutDialect());
			moteur.addTemplateResolver(socle);
			moteur.addTemplateResolver(reel);
			return moteur;
		}

		@Bean
		ThymeleafViewResolver thymeleafViewResolver(SpringTemplateEngine moteur) {
			ThymeleafViewResolver r = new ThymeleafViewResolver();
			r.setTemplateEngine(moteur);
			r.setCharacterEncoding("UTF-8");
			r.setContentType("text/html;charset=UTF-8");
			return r;
		}

	}

	private MockMvc mvc;

	@BeforeEach
	void preparer() {
		reset(SERVICE);
		AnnotationConfigWebApplicationContext ctx = new AnnotationConfigWebApplicationContext();
		ctx.setServletContext(new MockServletContext());
		ctx.register(Config.class);
		ctx.refresh();
		mvc = MockMvcBuilders.webAppContextSetup(ctx).build();
	}

	private String corps(MockHttpServletRequestBuilder requete) throws Exception {
		var r = mvc.perform(requete).andReturn().getResponse();
		assertThat(r.getStatus()).isEqualTo(200);
		return r.getContentAsString(StandardCharsets.UTF_8);
	}

	private static MockHttpServletRequestBuilder envoi(String nom, String courriel, String type, String titre,
			String message) {
		return post("/envoyer").param("_jeton", "J").param("site_web", "").param("nom", nom).param("courriel", courriel)
			.param("telephone", "").param("type", type).param("titre", titre).param("message", message);
	}

	// ---- affichage

	@Test
	void leFormulaireEnvoieParHtmxVersLAdresseDuNoyauAvecJetonEtChampPiege() throws Exception {
		String html = corps(get("/formulaire"));
		assertThat(html).contains("hx-post=\"" + URL_ENVOI + "\"")
			.contains("hx-swap=\"outerHTML\"")
			.contains("hx-target=")
			.contains("name=\"_jeton\"")
			.contains("value=\"JETON-NEUF\"")
			.contains("name=\"site_web\"")
			.doesNotContain("th:action")
			.doesNotContain("action=")
			.doesNotContain("<script")
			.doesNotContain("<html");
	}

	@Test
	void leFormulaireProposeLesChampsLabellesEtLesCinqTypes() throws Exception {
		String html = corps(get("/formulaire"));
		for (String champ : new String[] { "nom", "courriel", "telephone", "type", "titre", "message" }) {
			assertThat(html).contains("name=\"" + champ + "\"").contains("for=\"" + champ + "\"").contains("id=\"" + champ + "\"");
		}
		for (String type : new String[] { "ASSISTANCE", "DEVIS", "INTERVENTION", "COMMANDE", "AUTRE" }) {
			assertThat(html).contains("value=\"" + type + "\"");
		}
		assertThat(html).contains("maxlength=\"200\"").contains("maxlength=\"5000\"").contains("required");
	}

	@Test
	void leFormulaireNAfficheAucuneErreurNiNAppelleLeService() throws Exception {
		String html = corps(get("/formulaire"));
		assertThat(html).doesNotContain("alert-danger");
		verifyZeroInteractions();
	}

	private void verifyZeroInteractions() {
		org.mockito.Mockito.verifyNoInteractions(SERVICE);
	}

	// ---- envoi valide

	@Test
	void unEnvoiValideCreeLaDemandeEtAfficheLaReference() throws Exception {
		when(SERVICE.creerDepuisWeb(any())).thenReturn("D-2026-000007");
		String html = corps(post("/envoyer").param("_jeton", "J").param("site_web", "").param("nom", "Alice")
			.param("courriel", "alice@example.org").param("telephone", "0102030405").param("type", "DEVIS")
			.param("titre", "Un devis").param("message", "Bonjour"));
		ArgumentCaptor<CreationWeb> c = ArgumentCaptor.forClass(CreationWeb.class);
		verify(SERVICE).creerDepuisWeb(c.capture());
		assertThat(c.getValue()).isEqualTo(
				new CreationWeb("Alice", "alice@example.org", "0102030405", "DEVIS", "Un devis", "Bonjour"));
		assertThat(html).contains("D-2026-000007").doesNotContain("name=\"nom\"").doesNotContain("hx-post");
	}

	@Test
	void laReponseEstLaMemeQueLeCourrielExisteOuNon() throws Exception {
		when(SERVICE.creerDepuisWeb(any())).thenReturn("D-2026-000001");
		String a = corps(envoi("A", "connu@example.org", "AUTRE", "t", "m"));
		String b = corps(envoi("A", "inconnu@example.org", "AUTRE", "t", "m"));
		assertThat(a).isEqualTo(b);
		assertThat(a).doesNotContain("example.org");
	}

	@Test
	void leControleurNeLitJamaisLeJetonNiLeChampPiege() throws Exception {
		when(SERVICE.creerDepuisWeb(any())).thenReturn("D-2026-000002");
		corps(envoi("A", "a@example.org", "AUTRE", "t", "m").param("partenaire", "99").param("clientId", "5"));
		ArgumentCaptor<CreationWeb> c = ArgumentCaptor.forClass(CreationWeb.class);
		verify(SERVICE).creerDepuisWeb(c.capture());
		assertThat(c.getValue().toString()).doesNotContain("99").doesNotContain("JETON").doesNotContain("site_web");
	}

	// ---- erreurs de saisie

	@Test
	void uneSaisieInvalideReaffichePleFormulaireAvecUnMessageNeutreEtUnJetonNeuf() throws Exception {
		when(SERVICE.creerDepuisWeb(any())).thenThrow(new DonneeInvalide("Courriel invalide."));
		String html = corps(envoi("Alice", "pas-un-courriel", "DEVIS", "Un devis", "Bonjour"));
		assertThat(html).contains("Courriel invalide.")
			.contains("hx-post=\"" + URL_ENVOI + "\"")
			.contains("value=\"JETON-NEUF\"")
			.contains("value=\"Alice\"")
			.contains("value=\"pas-un-courriel\"")
			.contains("Un devis");
	}

	@Test
	void laSaisieHostileNEstJamaisReflechieNonEchappee() throws Exception {
		when(SERVICE.creerDepuisWeb(any())).thenThrow(new DonneeInvalide("Saisie invalide."));
		String html = corps(envoi(XSS, "\"><script>x</script>", "AUTRE", XSS, "</textarea>" + XSS));
		assertThat(html).doesNotContain(XSS).doesNotContain("<script").doesNotContain("</textarea><script");
		assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
	}

	@Test
	void laBorneDuMessageEstCelleDuServiceEtSonErreurNeutreEstReaffichee() throws Exception {
		// le contrôleur ne borne plus lui-même : le service compte après normalisation et refuse au-delà de 5 000
		when(SERVICE.creerDepuisWeb(any())).thenThrow(new DonneeInvalide("Message trop long (5000 caractères au plus)."));
		String html = corps(envoi("A", "a@example.org", "AUTRE", "t", "x".repeat(5001)));
		verify(SERVICE).creerDepuisWeb(any());
		assertThat(html).contains("hx-post=\"" + URL_ENVOI + "\"").contains("alert-danger").contains("5000");
	}

	@Test
	void desChampsAbsentsSontTransmisAuServicePourValidation() throws Exception {
		when(SERVICE.creerDepuisWeb(any())).thenThrow(new DonneeInvalide("Nom obligatoire."));
		String html = corps(post("/envoyer").param("_jeton", "J"));
		verify(SERVICE).creerDepuisWeb(new CreationWeb(null, null, null, null, null, null));
		assertThat(html).contains("Nom obligatoire.");
	}

	// ---- service indisponible

	@Test
	void unPartenairePrincipalAbsentDonneUnMessageNeutreSansRienAfficherDeLaSaisie() throws Exception {
		when(SERVICE.creerDepuisWeb(any())).thenThrow(new ServiceIndisponible());
		String html = corps(envoi("Alice", "alice@example.org", "DEVIS", XSS, "Bonjour"));
		assertThat(html).contains("indisponible").doesNotContain(XSS).doesNotContain("alice@example.org").doesNotContain("D-20");
	}

	// ---- structure

	@Test
	void leControleurEstUnWidgetPublicEtAucunControleurDePagesNeLEst() throws Exception {
		assertThat(FormulairePublicController.class.isAnnotationPresent(WidgetPublic.class)).isTrue();
		assertThat(FormulairePublicController.class.isAnnotationPresent(org.springframework.stereotype.Controller.class))
			.isTrue();
		for (Class<?> c : new Class<?>[] { ContributionsController.class, DemandesClientController.class,
				DemandesPartenaireController.class }) {
			assertThat(c.isAnnotationPresent(WidgetPublic.class)).as(c.getSimpleName()).isFalse();
		}
	}

	@Test
	void leControleurNeConnaitAucuneIdentiteNiAutreCollaborateurQueLeService() throws Exception {
		Constructor<?>[] constructeurs = FormulairePublicController.class.getDeclaredConstructors();
		assertThat(constructeurs).hasSize(1);
		assertThat(constructeurs[0].getParameterTypes()).containsExactly(DemandeService.class);
		for (var champ : FormulairePublicController.class.getDeclaredFields()) {
			assertThat(champ.getType()).isNotEqualTo(IdentiteContrat.class);
			assertThat(champ.getType().getSimpleName()).doesNotContain("Garde").doesNotContain("Identite");
		}
		for (var m : FormulairePublicController.class.getDeclaredMethods()) {
			for (Class<?> p : m.getParameterTypes()) {
				assertThat(p).isNotEqualTo(java.security.Principal.class).isNotEqualTo(IdentiteContrat.class);
				assertThat(p.getName()).doesNotContain("Authentication");
			}
		}
	}

}
