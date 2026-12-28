package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationClient;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeClientVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DetailClient;
import com.logicielpourtous.site.plugins.demandes.DemandeService.MessageClientVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import nz.net.ultraq.thymeleaf.layoutdialect.LayoutDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.support.RequestDataValueProcessor;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Rendu COMPLET des pages du client : vrai contrôleur, vrais gabarits, vrais fragments du noyau, moteur Thymeleaf de
 * Spring avec un processeur qui joue le jeton CSRF du noyau. Seul le service est simulé : le contenu privé n'existe
 * pas dans ce que le service client renvoie, et on vérifie qu'aucun champ interne n'apparaît dans les pages.
 */
class RenduDemandesClientTest {

	private static final String XSS = "<script>x</script>";
	private static final String BASE = "/mes-demandes";

	static final DemandeService SERVICE = mock(DemandeService.class);

	@Configuration
	@EnableWebMvc
	static class Config {

		@Bean
		DemandesClientController controleur() {
			return new DemandesClientController(SERVICE);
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

		@Bean(name = "requestDataValueProcessor")
		RequestDataValueProcessor requestDataValueProcessor() {
			return new RequestDataValueProcessor() {
				@Override
				public String processAction(jakarta.servlet.http.HttpServletRequest request, String action,
						String httpMethod) {
					return action;
				}

				@Override
				public String processFormFieldValue(jakarta.servlet.http.HttpServletRequest request, String name,
						String value, String type) {
					return value;
				}

				@Override
				public Map<String, String> getExtraHiddenFields(jakarta.servlet.http.HttpServletRequest request) {
					return Map.of("_csrf", "JETON");
				}

				@Override
				public String processUrl(jakarta.servlet.http.HttpServletRequest request, String url) {
					return url;
				}
			};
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

	private static DemandeClientVue demande(StatutDemande statut) {
		return new DemandeClientVue(42L, "D-2026-000042", "Titre " + XSS, "Ligne un " + XSS + "\nLigne deux",
				"ASSISTANCE", statut, Instant.parse("2026-12-01T10:00:00Z"), Instant.parse("2026-12-02T11:00:00Z"));
	}

	private static DetailClient detail(StatutDemande statut) {
		return new DetailClient(demande(statut),
				List.of(new MessageClientVue(1L, "Client", "Mon message " + XSS, Instant.parse("2026-12-01T10:05:00Z"), true),
						new MessageClientVue(2L, "Partenaire", "Réponse publique", Instant.parse("2026-12-01T10:06:00Z"),
								false)));
	}

	private String page(MockHttpServletRequestBuilder requete) throws Exception {
		return mvc.perform(requete).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
	}

	private static void aucunHtmlBrutHostile(String html) {
		assertThat(html).doesNotContain(XSS).doesNotContain("<script");
	}

	private static long compter(String html, String motif) {
		return Pattern.compile(motif).matcher(html).results().count();
	}

	/** Rien de ce que le client ne doit jamais voir : champs internes, notes, journal, écrans du partenaire. */
	private static void rienDInterne(String html) {
		assertThat(html).doesNotContain("Note interne")
			.doesNotContain("Journal")
			.doesNotContain("Secret interne")
			.doesNotContain("PRIVE")
			.doesNotContain("name=\"visibilite\"")
			.doesNotContain("Pris en charge")
			.doesNotContain("Priorité")
			.doesNotContain("Courriel")
			.doesNotContain("Téléphone")
			.doesNotContain("/p/demandes/liste")
			.doesNotContain("/p/demandes/nouvelle")
			.doesNotContain("/p/clients");
	}

	// ---- liste

	@Test
	void listeRendLesLignesDeSaSocieteEchappeesEtSansChampInterne() throws Exception {
		when(SERVICE.listerPourClient(any(Integer.class), any(Integer.class)))
			.thenReturn(new PageResultat<>(List.of(demande(StatutDemande.NOUVELLE)), 0, 20, 45));
		String html = page(get(BASE));
		aucunHtmlBrutHostile(html);
		assertThat(html).contains("href=\"/p/demandes/mes-demandes/42\"")
			.contains("D-2026-000042")
			.contains("&lt;script&gt;x&lt;/script&gt;")
			.contains("Nouvelle")
			.contains("45 demande(s)")
			.contains("page 1 sur 3")
			.contains("Page suivante")
			.contains("href=\"/p/demandes/mes-demandes/nouvelle\"")
			.doesNotContain("Page précédente");
		rienDInterne(html);
	}

	@Test
	void listeVideEtPageHorsBornes() throws Exception {
		when(SERVICE.listerPourClient(any(Integer.class), any(Integer.class)))
			.thenReturn(new PageResultat<>(List.of(), 99, 20, 45));
		String html = page(get(BASE).param("page", "99"));
		assertThat(html).contains("page 3 sur 3").contains("Aucun résultat").doesNotContain("sur 3 sur");
		when(SERVICE.listerPourClient(any(Integer.class), any(Integer.class)))
			.thenReturn(new PageResultat<>(List.of(), 0, 20, 0));
		assertThat(page(get(BASE))).contains("Aucun résultat").doesNotContain("page 1 sur");
	}

	// ---- détail

	@Test
	void detailAfficheSeulementLesChampsClientEtLaDiscussionPublique() throws Exception {
		when(SERVICE.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		String html = page(get(BASE + "/42").param("ok", "message"));
		aucunHtmlBrutHostile(html);
		assertThat(html).contains("D-2026-000042")
			.contains("Message ajouté.")
			.contains("&lt;script&gt;x&lt;/script&gt;")
			.contains("Ligne deux")
			.contains("Réponse publique")
			.contains("Vous")
			.contains("Partenaire")
			.contains("socle-statut-courant")
			.contains("href=\"/p/demandes/mes-demandes\"")
			.contains("hx-post=\"/p/demandes/mes-demandes/42/message\"")
			.contains("hx-disabled-elt");
		rienDInterne(html);
		assertThat(compter(html, "<form[^>]*method=\"post\"")).isEqualTo(1);
		assertThat(compter(html, "name=\"_csrf\"")).isEqualTo(1);
		assertThat(html).doesNotContain("role=\"tab\"");
	}

	@Test
	void detailTermineePrevientQueRepondreLaRouvre() throws Exception {
		when(SERVICE.detailClient(42L)).thenReturn(detail(StatutDemande.TERMINEE));
		assertThat(page(get(BASE + "/42"))).contains("rouvrira");
		when(SERVICE.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		assertThat(page(get(BASE + "/42"))).doesNotContain("rouvrira");
	}

	@Test
	void detailAnnuleeNeProposePlusDeMessage() throws Exception {
		when(SERVICE.detailClient(42L)).thenReturn(detail(StatutDemande.ANNULEE));
		String html = page(get(BASE + "/42"));
		assertThat(html).contains("Cette demande est annulée").doesNotContain("<textarea").doesNotContain("hx-post");
	}

	@Test
	void messageForgeAvecVisibilitePriveNAUnAucunEffetSurLeRendu() throws Exception {
		when(SERVICE.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		String html = page(post(BASE + "/42/message").param("contenu", "x").param("visibilite", "PRIVE")
			.header("HX-Request", "true"));
		rienDInterne(html);
		assertThat(html).doesNotContain("PRIVE");
	}

	// ---- fragment htmx

	@Test
	void messageHtmxRenvoieSeulementLeFragmentAvecLeBrouillonEchappe() throws Exception {
		when(SERVICE.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		doThrow(new DonneeInvalide("Message obligatoire.")).when(SERVICE).ajouterMessageClient(any(), any());
		String html = page(post(BASE + "/42/message").header("HX-Request", "true").param("contenu", XSS));
		assertThat(html).startsWith("<section")
			.contains("id=\"discussion\"")
			.contains("Message obligatoire.")
			.doesNotContain("<html")
			.doesNotContain("<body")
			.doesNotContain("socle-zone");
		aucunHtmlBrutHostile(html);
		assertThat(html).contains("&lt;script&gt;x&lt;/script&gt;");
		rienDInterne(html);
	}

	@Test
	void fragmentDErreurNeutreSansDetailInterne() throws Exception {
		doThrow(new IllegalStateException("secret interne")).when(SERVICE).ajouterMessageClient(any(), any());
		var r = mvc.perform(post(BASE + "/42/message").header("HX-Request", "true").param("contenu", "x")).andReturn()
			.getResponse();
		String html = r.getContentAsString(StandardCharsets.UTF_8);
		assertThat(r.getStatus()).isEqualTo(200);
		assertThat(html).startsWith("<section").contains("id=\"discussion\"").contains("role=\"alert\"")
			.doesNotContain("secret interne").doesNotContain("<body");
	}

	@Test
	void fragmentDErreurAUnTexteFixeEtUnLienDeRechargementSurLIdentifiantValide() throws Exception {
		doThrow(new ServiceIndisponible()).when(SERVICE).ajouterMessageClient(any(), any());
		String html = page(post(BASE + "/42/message").header("HX-Request", "true").param("contenu", "x"));
		assertThat(html).contains("Votre message n&#39;a pas pu être envoyé.").contains("href=\"/p/demandes/mes-demandes/42\"")
			.contains("Recharger la page");
		String mal = page(post(BASE + "/abc/message").header("HX-Request", "true").param("contenu", "x"));
		assertThat(mal).contains("Votre message n&#39;a pas pu être envoyé.").doesNotContain("Recharger la page");
	}

	@Test
	void messageEnregistreMaisDiscussionIllisibleAfficheLeTexteDActualisation() throws Exception {
		doThrow(new ServiceIndisponible()).when(SERVICE).detailClient(any());
		String html = page(post(BASE + "/42/message").header("HX-Request", "true").param("contenu", "x"));
		assertThat(html).contains("La discussion n&#39;a pas pu être actualisée. Rechargez la page.")
			.doesNotContain("pas pu être envoyé");
	}

	@Test
	void laZoneAnnonceeParLeLecteurDEcranEstDansLaPageEtPasDansLeFragment() throws Exception {
		when(SERVICE.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		assertThat(page(get(BASE + "/42"))).contains("<div aria-live=\"polite\">");
		assertThat(page(post(BASE + "/42/message").header("HX-Request", "true").param("contenu", "x")))
			.doesNotContain("aria-live");
	}

	// ---- création

	@Test
	void formulaireDeCreationAJetonLabelsEtAucunChampInterne() throws Exception {
		String html = page(get(BASE + "/nouvelle"));
		assertThat(html).contains("name=\"_csrf\"")
			.contains("action=\"/p/demandes/mes-demandes/nouvelle\"")
			.contains("for=\"titre\"")
			.contains("for=\"description\"")
			.contains("for=\"type\"")
			.contains("Assistance")
			.contains("hx-disabled-elt")
			.doesNotContain("name=\"canal\"")
			.doesNotContain("name=\"statut\"")
			.doesNotContain("name=\"client\"")
			.doesNotContain("name=\"partenaire");
		aucunHtmlBrutHostile(html);
		rienDInterne(html);
	}

	@Test
	void creationInvalideReafficheLaSaisieEchappeeAvecUnMessageNeutre() throws Exception {
		when(SERVICE.creerParClient(any(CreationClient.class))).thenThrow(new DonneeInvalide("Titre obligatoire."));
		String html = page(post(BASE + "/nouvelle").param("titre", XSS).param("description", XSS).param("type", "DEVIS"));
		aucunHtmlBrutHostile(html);
		assertThat(html).contains("Titre obligatoire.").contains("&lt;script&gt;x&lt;/script&gt;");
	}

	// ---- pages fixes

	@Test
	void pagesFixes403404IdentiquesEtSansLienVersLePartenaire() throws Exception {
		when(SERVICE.detailClient(any())).thenThrow(new Introuvable());
		var r404 = mvc.perform(get(BASE + "/7")).andReturn().getResponse();
		var malForme = mvc.perform(get(BASE + "/abc")).andReturn().getResponse();
		assertThat(r404.getStatus()).isEqualTo(404);
		assertThat(malForme.getStatus()).isEqualTo(404);
		String h404 = r404.getContentAsString(StandardCharsets.UTF_8);
		assertThat(h404).isEqualTo(malForme.getContentAsString(StandardCharsets.UTF_8)).contains("Page introuvable.");
		rienDInterne(h404);
		when(SERVICE.listerPourClient(any(Integer.class), any(Integer.class))).thenThrow(new AccesRefuse());
		var r403 = mvc.perform(get(BASE)).andReturn().getResponse();
		assertThat(r403.getStatus()).isEqualTo(403);
		String h403 = r403.getContentAsString(StandardCharsets.UTF_8);
		assertThat(h403).contains("Cette page n'est pas disponible avec votre accès.").doesNotContain("Accès refusé").doesNotContain("<a ").doesNotContain("href=\"/p/demandes");
		rienDInterne(h403);
		doThrow(new ServiceIndisponible()).when(SERVICE).detailClient(any());
		var r503 = mvc.perform(get(BASE + "/9")).andReturn().getResponse();
		assertThat(r503.getStatus()).isEqualTo(503);
		rienDInterne(r503.getContentAsString(StandardCharsets.UTF_8));
	}
}
