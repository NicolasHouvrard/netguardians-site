package com.logicielpourtous.site.plugins.partenaires;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ClientResume;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheClient;
import com.logicielpourtous.site.sdk.ConformiteContribution;
import com.logicielpourtous.site.sdk.ContratIndisponibleException;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat.Issue;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat.ResultatConversion;
import com.logicielpourtous.site.sdk.Emplacements;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import nz.net.ultraq.thymeleaf.layoutdialect.LayoutDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.support.RequestDataValueProcessor;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Conversion d'un client en partenaire depuis sa fiche : vrai contrôleur et vrais gabarits (rendu Thymeleaf réel, mise en
 * page du socle simulée par une copie minimale) ; les contrats du cœur sont simulés (leurs règles sont testées côté
 * cœur). Ici : droits d'abord, mêmes 404, aucun identifiant de partenaire accepté, un seul message de refus, échappement.
 */
class ConversionPagesControllerTest {

	private static final String NEUTRE = "Cette conversion n'a pas pu être effectuée. Vérifiez l'adresse et vos droits.";
	private static final long SESSION = 5L;
	private static final long CLIENT = 42L;

	static final IdentiteContrat IDENTITE = mock(IdentiteContrat.class);
	static final AnnuaireClientsContrat ANNUAIRE = mock(AnnuaireClientsContrat.class);
	static final ConversionPartenaireContrat CONVERSION = mock(ConversionPartenaireContrat.class);

	@Configuration
	@EnableWebMvc
	static class Config {

		@Bean
		ConversionPagesController controleur() {
			return new ConversionPagesController(IDENTITE, ANNUAIRE, CONVERSION);
		}

		/** Comme le noyau : th:action ajoute le champ caché du jeton CSRF. */
		@Bean
		RequestDataValueProcessor requestDataValueProcessor() {
			return new RequestDataValueProcessor() {
				@Override
				public String processAction(jakarta.servlet.http.HttpServletRequest r, String action, String http) {
					return action;
				}

				@Override
				public String processFormFieldValue(jakarta.servlet.http.HttpServletRequest r, String n, String v,
						String t) {
					return v;
				}

				@Override
				public java.util.Map<String, String> getExtraHiddenFields(jakarta.servlet.http.HttpServletRequest r) {
					return java.util.Map.of("_csrf", "JETON-DE-TEST");
				}

				@Override
				public String processUrl(jakarta.servlet.http.HttpServletRequest r, String url) {
					return url;
				}
			};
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
			socle.setResolvablePatterns(Set.of("socle/*"));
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
		reset(IDENTITE, ANNUAIRE, CONVERSION);
		AnnotationConfigWebApplicationContext contexte = new AnnotationConfigWebApplicationContext();
		contexte.setServletContext(new MockServletContext());
		contexte.register(Config.class);
		contexte.refresh();
		mvc = MockMvcBuilders.webAppContextSetup(contexte).build();
		when(IDENTITE.courante()).thenReturn(new IdentiteCourante(10L, Set.of("ROLE_GESTIONNAIRE"), SESSION, 1L, "MASTER"));
		when(ANNUAIRE.autorise(10L, SESSION, "partenaires.creer")).thenReturn(true);
		clientDirect("Acme");
	}

	private static void clientDirect(String nom) {
		when(ANNUAIRE.fiche(CLIENT)).thenReturn(Optional.of(
				new FicheClient(new ClientResume(CLIENT, "732829320", "FR44732829320", "PARTENAIRE", nom), SESSION,
						List.of("CLIENT"))));
	}

	private static MockHttpServletRequestBuilder htmx(String chemin) {
		return get(chemin).header("HX-Request", "true");
	}

	private static MockHttpServletRequestBuilder envoi(String chemin) {
		return post(chemin).param("email", "contact@exemple.fr").param("nom", "Zoe Martin").param("raisonSociale",
				"Acme SAS");
	}

	private MvcResult faire(MockHttpServletRequestBuilder requete) throws Exception {
		return mvc.perform(requete).andReturn();
	}

	private static String corps(MvcResult r) throws Exception {
		return r.getResponse().getContentAsString();
	}

	// ---- page

	@Test
	void laPageAfficheLaSocieteEnLectureSeuleEtLeFormulaireAvecLeJeton() throws Exception {
		MvcResult r = faire(get("/convertir/" + CLIENT));
		assertThat(r.getResponse().getStatus()).isEqualTo(200);
		String html = corps(r);
		assertThat(html).contains("Acme").contains("732829320")
			.contains("Cette société reste votre cliente et devient aussi votre partenaire ; elle aura son propre espace.");
		assertThat(html).contains("action=\"/p/partenaires/convertir/42\"").contains("name=\"_csrf\"");
		assertThat(html).contains("name=\"email\"").contains("name=\"nom\"").contains("name=\"raisonSociale\"");
		assertThat(html).containsPattern("name=\"raisonSociale\"[^>]*value=\"Acme\"|value=\"Acme\"[^>]*name=\"raisonSociale\"");
		// jamais de champ désignant un partenaire ou une société
		assertThat(html).doesNotContainIgnoringCase("name=\"partenaire").doesNotContainIgnoringCase("name=\"societe");
	}

	@Test
	void laPageEchappeLeNomDeLaSociete() throws Exception {
		clientDirect("<script>alert(1)</script>");
		String html = corps(faire(get("/convertir/" + CLIENT)));
		assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;").doesNotContain("<script>alert(1)");
	}

	@Test
	void sansIdentiteOuSansDroitLaPageEstRefuseeSansLireAucuneFiche() throws Exception {
		org.mockito.Mockito.doThrow(new IllegalStateException("hors session")).when(IDENTITE).courante();
		MvcResult sansIdentite = faire(get("/convertir/" + CLIENT));
		assertThat(sansIdentite.getResponse().getStatus()).isEqualTo(403);
		org.mockito.Mockito.doReturn(new IdentiteCourante(10L, Set.of(), SESSION, 1L, "MASTER")).when(IDENTITE).courante();
		when(ANNUAIRE.autorise(10L, SESSION, "partenaires.creer")).thenReturn(false);
		MvcResult sansDroit = faire(get("/convertir/" + CLIENT));
		assertThat(sansDroit.getResponse().getStatus()).isEqualTo(403);
		assertThat(corps(sansDroit)).isEqualTo(corps(sansIdentite));
		verify(ANNUAIRE, never()).fiche(any());
		verifyNoInteractions(CONVERSION);
	}

	@Test
	void identiteSansSocieteEstRefusee() throws Exception {
		when(IDENTITE.courante()).thenReturn(new IdentiteCourante(10L, Set.of(), null, 1L, "MASTER"));
		assertThat(faire(get("/convertir/" + CLIENT)).getResponse().getStatus()).isEqualTo(403);
		assertThat(faire(envoi("/convertir/" + CLIENT)).getResponse().getStatus()).isEqualTo(403);
		verifyNoInteractions(CONVERSION);
	}

	@Test
	void tousLesCasIntrouvablesDonnentLaMemeReponse404() throws Exception {
		String reference = null;
		for (String cas : new String[] { "inconnu", "autrePartenaire", "dejaPartenaire", "sansPartenaire", "resumeIncoherent",
				"mal-forme", "zero", "pointVirgule", "trop-long" }) {
			reset(ANNUAIRE);
			when(ANNUAIRE.autorise(10L, SESSION, "partenaires.creer")).thenReturn(true);
			String chemin = "/convertir/" + CLIENT;
			switch (cas) {
				case "inconnu" -> when(ANNUAIRE.fiche(CLIENT)).thenReturn(Optional.empty());
				case "autrePartenaire" -> when(ANNUAIRE.fiche(CLIENT)).thenReturn(Optional.of(
						new FicheClient(new ClientResume(CLIENT, "1", "2", "PARTENAIRE", "X"), 6L, List.of("CLIENT"))));
				case "dejaPartenaire" -> when(ANNUAIRE.fiche(CLIENT)).thenReturn(Optional.of(new FicheClient(
						new ClientResume(CLIENT, "1", "2", "PARTENAIRE", "X"), SESSION, List.of("CLIENT", "PARTENAIRE"))));
				case "sansPartenaire" -> when(ANNUAIRE.fiche(CLIENT))
					.thenReturn(Optional.of(new FicheClient(new ClientResume(CLIENT, "1", "2", "X", "X"), null, List.of("CLIENT"))));
				case "resumeIncoherent" -> when(ANNUAIRE.fiche(CLIENT)).thenReturn(Optional.of(
						new FicheClient(new ClientResume(7L, "1", "2", "PARTENAIRE", "X"), SESSION, List.of("CLIENT"))));
				case "mal-forme" -> chemin = "/convertir/abc";
				case "zero" -> chemin = "/convertir/0";
				case "pointVirgule" -> chemin = "/convertir/42;jsessionid=1";
				case "trop-long" -> chemin = "/convertir/1234567890123456";
				default -> throw new IllegalStateException();
			}
			MvcResult r = faire(get(chemin));
			assertThat(r.getResponse().getStatus()).as(cas).isEqualTo(404);
			if (reference == null) {
				reference = corps(r);
			}
			assertThat(corps(r)).as(cas).isEqualTo(reference);
			MvcResult p = faire(envoi(chemin));
			assertThat(p.getResponse().getStatus()).as("POST " + cas).isEqualTo(404);
			assertThat(corps(p)).as("POST " + cas).isEqualTo(reference);
		}
		verifyNoInteractions(CONVERSION);
	}

	@ParameterizedTest
	@ValueSource(strings = { "/convertir/42;x=1", "/convertir/42%3Bx=1" })
	void unParametreDeCheminEstRefuse(String chemin) throws Exception {
		assertThat(faire(get(chemin)).getResponse().getStatus()).isEqualTo(404);
		assertThat(faire(envoi(chemin)).getResponse().getStatus()).isEqualTo(404);
		verifyNoInteractions(CONVERSION);
	}

	// ---- bouton de la fiche client (même adresse, requête HTMX ordinaire)

	@Test
	void leBoutonEstUnFragmentConformeEnRequeteHtmxOrdinaire() throws Exception {
		MvcResult r = faire(htmx("/convertir/" + CLIENT));
		assertThat(r.getResponse().getStatus()).isEqualTo(200);
		String html = corps(r);
		assertThat(html).contains("En faire un partenaire").contains("href=\"/p/partenaires/convertir/42\"");
		assertThat(html).doesNotContainIgnoringCase("<html").doesNotContainIgnoringCase("<body").doesNotContain("<form");
		assertThat(ConformiteContribution.violations(html, Emplacements.Type.BOUTONS)).isEmpty();
	}

	@Test
	void leBoutonNEstJamaisRenduHorsRequeteHtmxOrdinaire() throws Exception {
		for (MockHttpServletRequestBuilder requete : List.of(get("/convertir/42"),
				get("/convertir/42").header("HX-Request", "true").header("HX-Boosted", "true"),
				get("/convertir/42").header("HX-Request", "true").header("HX-History-Restore-Request", "true"))) {
			String html = corps(faire(requete));
			assertThat(html).contains("<form").doesNotContain("En faire un partenaire\"");
			assertThat(html).doesNotContain("class=\"btn btn-outline-primary\"");
		}
	}

	@Test
	void leBoutonEstAbsentSiLaSocieteDeSessionNEstPasLeParentDirect() throws Exception {
		when(ANNUAIRE.fiche(CLIENT)).thenReturn(Optional.of(
				new FicheClient(new ClientResume(CLIENT, "1", "2", "PARTENAIRE", "X"), 99L, List.of("CLIENT"))));
		MvcResult r = faire(htmx("/convertir/" + CLIENT));
		assertThat(r.getResponse().getStatus()).isEqualTo(404);
		assertThat(corps(r)).doesNotContain("En faire un partenaire");
	}

	@Test
	void unContratIndisponibleDonneUnFragmentVideEnHtmxEtUnMessageNeutreEnPage() throws Exception {
		when(ANNUAIRE.autorise(10L, SESSION, "partenaires.creer"))
				.thenThrow(new ContratIndisponibleException("cause interne secrete"));
		MvcResult bouton = faire(htmx("/convertir/" + CLIENT));
		assertThat(bouton.getResponse().getStatus()).isEqualTo(200);
		assertThat(corps(bouton)).isEmpty();
		for (MockHttpServletRequestBuilder requete : List.of(get("/convertir/" + CLIENT), envoi("/convertir/" + CLIENT))) {
			MvcResult r = faire(requete);
			assertThat(r.getResponse().getStatus()).isNotEqualTo(500).isGreaterThanOrEqualTo(400);
			assertThat(corps(r)).contains("Une erreur est survenue").doesNotContain("cause interne secrete");
		}
		verifyNoInteractions(CONVERSION);
	}

	@Test
	void uneFicheIndisponibleDonneLeMemeTraitement() throws Exception {
		when(ANNUAIRE.fiche(CLIENT)).thenThrow(new ContratIndisponibleException("cause interne secrete"));
		MvcResult bouton = faire(htmx("/convertir/" + CLIENT));
		assertThat(bouton.getResponse().getStatus()).isEqualTo(200);
		assertThat(corps(bouton)).isEmpty();
		MvcResult page = faire(get("/convertir/" + CLIENT));
		assertThat(page.getResponse().getStatus()).isNotEqualTo(500);
		assertThat(corps(page)).doesNotContain("cause interne secrete");
	}

	@Test
	void leBoutonSEffaceSansIndisponibleSiLaCibleEstDejaPartenaire() throws Exception {
		when(ANNUAIRE.fiche(CLIENT)).thenReturn(Optional.of(new FicheClient(
				new ClientResume(CLIENT, "1", "2", "PARTENAIRE", "X"), SESSION, List.of("CLIENT", "PARTENAIRE"))));
		MvcResult r = faire(htmx("/convertir/" + CLIENT));
		assertThat(r.getResponse().getStatus()).isEqualTo(200);
		assertThat(corps(r)).isEmpty();
		// la page de conversion et l'envoi restent en 404 identique
		assertThat(faire(get("/convertir/" + CLIENT)).getResponse().getStatus()).isEqualTo(404);
		assertThat(faire(envoi("/convertir/" + CLIENT)).getResponse().getStatus()).isEqualTo(404);
	}

	@Test
	void leBoutonResteEn404PourClientInconnuDUnAutreOuMalForme() throws Exception {
		when(ANNUAIRE.fiche(CLIENT)).thenReturn(Optional.empty());
		assertThat(faire(htmx("/convertir/" + CLIENT)).getResponse().getStatus()).isEqualTo(404);
		when(ANNUAIRE.fiche(CLIENT)).thenReturn(Optional.of(new FicheClient(
				new ClientResume(CLIENT, "1", "2", "PARTENAIRE", "X"), 6L, List.of("CLIENT", "PARTENAIRE"))));
		assertThat(faire(htmx("/convertir/" + CLIENT)).getResponse().getStatus()).isEqualTo(404);
		assertThat(faire(htmx("/convertir/abc")).getResponse().getStatus()).isEqualTo(404);
	}

	@Test
	void leBoutonExigeLeDroit() throws Exception {
		when(ANNUAIRE.autorise(10L, SESSION, "partenaires.creer")).thenReturn(false);
		assertThat(faire(htmx("/convertir/" + CLIENT)).getResponse().getStatus()).isEqualTo(403);
	}

	// ---- envoi

	@Test
	void lEnvoiAppelleLeContratAvecLesChampsEtRedirigeVersLaFiche() throws Exception {
		when(CONVERSION.convertir(anyLong(), anyString(), anyString(), anyString()))
			.thenReturn(new ResultatConversion(Issue.CONVERTI));
		MvcResult r = faire(envoi("/convertir/" + CLIENT));
		assertThat(r.getResponse().getStatus()).isEqualTo(302);
		assertThat(r.getResponse().getHeader("Location")).isEqualTo("/p/clients/42/fiche?ok=converti");
		verify(CONVERSION).convertir(CLIENT, "contact@exemple.fr", "Zoe Martin", "Acme SAS");
	}

	@Test
	void unIdentifiantDePartenaireOuDeSocieteDuFormulaireEstIgnore() throws Exception {
		when(CONVERSION.convertir(anyLong(), anyString(), anyString(), anyString()))
			.thenReturn(new ResultatConversion(Issue.CONVERTI));
		faire(envoi("/convertir/" + CLIENT).param("partenaireId", "9")
			.param("partenaireSocieteId", "9")
			.param("clientSocieteId", "7")
			.param("societeId", "7")
			.param("id", "7"));
		verify(CONVERSION).convertir(CLIENT, "contact@exemple.fr", "Zoe Martin", "Acme SAS");
		verify(CONVERSION, never()).convertir(org.mockito.ArgumentMatchers.eq(7L), anyString(), anyString(), anyString());
		verify(CONVERSION, never()).convertir(org.mockito.ArgumentMatchers.eq(9L), anyString(), anyString(), anyString());
	}

	@Test
	void unRefusDuContratDonneToujoursLeMemeMessageNeutre() throws Exception {
		when(CONVERSION.convertir(anyLong(), anyString(), anyString(), anyString()))
			.thenReturn(new ResultatConversion(Issue.REFUSE));
		MvcResult refus = faire(envoi("/convertir/" + CLIENT));
		assertThat(refus.getResponse().getStatus()).isEqualTo(400);
		assertThat(corps(refus)).contains("Cette conversion n&#39;a pas pu être effectuée. Vérifiez l&#39;adresse et vos droits.")
			.contains("name=\"_csrf\"");
		// contrat indisponible (503), erreur imprévue, réponse nulle : exactement la même page
		for (Object evenement : new Object[] { new ContratIndisponibleException("x"),
				new IllegalStateException("détail interne secret"), new RuntimeException("boom"), "nul" }) {
			reset(CONVERSION);
			if (evenement instanceof RuntimeException e) {
				when(CONVERSION.convertir(anyLong(), anyString(), anyString(), anyString())).thenThrow(e);
			}
			MvcResult autre = faire(envoi("/convertir/" + CLIENT));
			assertThat(autre.getResponse().getStatus()).as(String.valueOf(evenement)).isEqualTo(400);
			assertThat(corps(autre)).as(String.valueOf(evenement)).isEqualTo(corps(refus));
			assertThat(corps(autre)).doesNotContain("secret").doesNotContain("boom");
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "sans-arobase", "a@b@c.fr", "a b@c.fr", "@c.fr", "a@", "" })
	void uneAdresseInvalideDonneLeMessageNeutreSansAppelerLeContrat(String email) throws Exception {
		MvcResult r = faire(post("/convertir/" + CLIENT).param("email", email).param("nom", "Zoe").param("raisonSociale", "Acme"));
		assertThat(r.getResponse().getStatus()).isEqualTo(400);
		assertThat(corps(r)).contains("Vérifiez l&#39;adresse et vos droits.");
		verifyNoInteractions(CONVERSION);
	}

	@Test
	void unNomOuUneRaisonVidesOuTropLongsDonnentLeMessageNeutreSansAppelerLeContrat() throws Exception {
		String trop = "x".repeat(256);
		for (String[] c : new String[][] { { "", "Acme" }, { "Zoe", "" }, { trop, "Acme" }, { "Zoe", trop }, { " ", "Acme" } }) {
			MvcResult r = faire(post("/convertir/" + CLIENT).param("email", "a@b.fr").param("nom", c[0]).param("raisonSociale", c[1]));
			assertThat(r.getResponse().getStatus()).isEqualTo(400);
			assertThat(corps(r)).contains("Vérifiez l&#39;adresse et vos droits.");
		}
		MvcResult sansChamps = faire(post("/convertir/" + CLIENT));
		assertThat(sansChamps.getResponse().getStatus()).isEqualTo(400);
		verifyNoInteractions(CONVERSION);
	}

	@Test
	void laSaisieRenvoyeeEstEchappee() throws Exception {
		when(CONVERSION.convertir(anyLong(), anyString(), anyString(), anyString()))
			.thenReturn(new ResultatConversion(Issue.REFUSE));
		MvcResult r = faire(post("/convertir/" + CLIENT).param("email", "\"><img src=x onerror=1>@b.fr")
			.param("nom", "<script>alert(1)</script>")
			.param("raisonSociale", "<b onmouseover=1>Acme</b>"));
		String html = corps(r);
		assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;")
			.contains("&lt;b onmouseover=1&gt;Acme&lt;/b&gt;")
			.doesNotContain("<script>alert(1)")
			.doesNotContain("<img src=x")
			.doesNotContain("<b onmouseover");
	}

	@Test
	void sansIdentiteOuSansDroitLEnvoiNAppellePasLeContrat() throws Exception {
		when(ANNUAIRE.autorise(10L, SESSION, "partenaires.creer")).thenReturn(false);
		assertThat(faire(envoi("/convertir/" + CLIENT)).getResponse().getStatus()).isEqualTo(403);
		org.mockito.Mockito.doThrow(new IllegalStateException()).when(IDENTITE).courante();
		assertThat(faire(envoi("/convertir/" + CLIENT)).getResponse().getStatus()).isEqualTo(403);
		verifyNoInteractions(CONVERSION);
	}

}
