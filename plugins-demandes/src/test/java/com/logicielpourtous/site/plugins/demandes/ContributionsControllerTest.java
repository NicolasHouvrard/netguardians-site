package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.FiltreListe;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import nz.net.ultraq.thymeleaf.layoutdialect.LayoutDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Contributions du plugin aux écrans des autres (bandeau et onglet de la fiche client, carte d'accueil) : vrai
 * contrôleur, vrais gabarits, vrais composants du noyau (copiés par le pom) ; seul le service est simulé (ses règles
 * sont testées dans {@link DemandeServiceTest}). Ici : HTMX ordinaire seulement, 403, même 404, aucune donnée privée.
 */
class ContributionsControllerTest {

	private static final String XSS = "<script>x</script>";
	private static final String SECRET = "DESCRIPTION-SECRETE";
	private static final String COURRIEL = "prive@exemple.fr";

	static final DemandeService SERVICE = mock(DemandeService.class);

	@Configuration
	@EnableWebMvc
	static class Config {

		@Bean
		ContributionsController controleur() {
			return new ContributionsController(SERVICE);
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
		AnnotationConfigWebApplicationContext contexte = new AnnotationConfigWebApplicationContext();
		contexte.setServletContext(new MockServletContext());
		contexte.register(Config.class);
		contexte.refresh();
		mvc = MockMvcBuilders.webAppContextSetup(contexte).build();
	}

	private static MockHttpServletRequestBuilder htmx(String chemin) {
		return get(chemin).header("HX-Request", "true");
	}

	private static DemandeVue demande(long id, String titre, StatutDemande statut) {
		return new DemandeVue(id, "D-2026-0000" + id, 9L, "Zoe", COURRIEL, "0102030405", titre, SECRET, "ASSISTANCE",
				CanalDemande.TELEPHONE, PrioriteDemande.NORMALE, statut, 11L, 12L, Instant.parse("2026-12-01T10:00:00Z"),
				Instant.parse("2026-12-01T10:00:00Z"));
	}

	private static PageResultat<DemandeVue> page(long total, DemandeVue... lignes) {
		return new PageResultat<>(List.of(lignes), 0, 10, total);
	}

	private void sansDroit() {
		AccesRefuse refus = new AccesRefuse();
		when(SERVICE.compterEnCours(any())).thenThrow(refus);
		when(SERVICE.lister(any())).thenThrow(refus);
		when(SERVICE.aTraiter(anyInt())).thenThrow(refus);
	}

	private MvcResult executer(MockHttpServletRequestBuilder requete, int statut) throws Exception {
		MvcResult r = mvc.perform(requete).andReturn();
		assertThat(r.getResponse().getStatus()).as(requete.toString()).isEqualTo(statut);
		return r;
	}

	private static String corps(MvcResult r) throws Exception {
		return r.getResponse().getContentAsString();
	}

	// ---- 403

	@Test
	void sansDroitChaqueRouteDonne403ACorpsFixe() throws Exception {
		sansDroit();
		String attendu = null;
		for (String chemin : List.of("/bandeau/9", "/onglet/9", "/widget")) {
			String corps = corps(executer(htmx(chemin), 403));
			assertThat(corps).contains("Accès refusé").doesNotContain("<html");
			attendu = attendu == null ? corps : attendu;
			assertThat(corps).isEqualTo(attendu);
		}
	}

	// ---- seules les requêtes HTMX ordinaires

	@Test
	void horsHtmxOrdinaireChaqueRouteDonne404SansAucuneLectureNiMemeAvecDroit() throws Exception {
		when(SERVICE.compterEnCours(9L)).thenReturn(3L);
		when(SERVICE.lister(any())).thenReturn(page(0));
		when(SERVICE.aTraiter(anyInt())).thenReturn(page(0));
		for (String chemin : List.of("/bandeau/9", "/onglet/9", "/widget")) {
			executer(get(chemin), 404);
			executer(get(chemin).header("HX-Request", "false"), 404);
			executer(get(chemin).header("HX-Request", "true").header("HX-Boosted", "true"), 404);
			executer(get(chemin).header("HX-Request", "true").header("HX-History-Restore-Request", "true"), 404);
			executer(get(chemin).header("HX-Boosted", "true"), 404);
		}
		verifyNoInteractions(SERVICE);
	}

	@Test
	void horsHtmxUneRequeteSansDroitDonneAussi404() throws Exception {
		sansDroit();
		executer(get("/bandeau/9"), 404);
		executer(get("/widget"), 404);
	}

	// ---- 404 identique

	@Test
	void clientInconnuAutrePartenaireOuIdentifiantMalFormeDonnentLeMemeCorps404() throws Exception {
		when(SERVICE.compterEnCours(any())).thenThrow(new Introuvable());
		when(SERVICE.lister(any())).thenThrow(new Introuvable());
		for (String route : List.of("/bandeau/", "/onglet/")) {
			String reference = null;
			for (String id : List.of("999", "8", "abc", "0", "1234567890123456", "9;x", "9%3Bx", "-9", "9.5")) {
				String corps;
				try {
					corps = corps(executer(htmx(route + id), 404));
				}
				catch (AssertionError e) {
					throw new AssertionError(route + id, e);
				}
				reference = reference == null ? corps : reference;
				assertThat(corps).as(route + id).isEqualTo(reference);
			}
			assertThat(reference).contains("Introuvable").doesNotContain("<html");
		}
	}

	@Test
	void unIdentifiantMalFormeNAtteintJamaisLeService() throws Exception {
		for (String id : List.of("abc", "0", "9;x", "9%3bx", "1234567890123456")) {
			executer(htmx("/bandeau/" + id), 404);
			executer(htmx("/onglet/" + id), 404);
		}
		verifyNoInteractions(SERVICE);
	}

	@Test
	void uneErreurInattendueDonne500ACorpsFixeSansDetail() throws Exception {
		when(SERVICE.compterEnCours(any())).thenThrow(new IllegalStateException("secret-technique jdbc://hote"));
		MvcResult r = executer(htmx("/bandeau/9"), 500);
		assertThat(corps(r)).contains("erreur").doesNotContain("secret-technique").doesNotContain("jdbc");
	}

	// ---- bandeau

	@Test
	void bandeauRendLeCompteurLEtatEtUnLienVersLaListeFiltreeDuClient() throws Exception {
		when(SERVICE.compterEnCours(9L)).thenReturn(3L);
		String html = corps(executer(htmx("/bandeau/9"), 200));
		assertThat(html).contains("Demandes en cours").contains("<strong>3</strong>");
		assertThat(html).contains("ext-etat-attention");
		assertThat(html).contains("href=\"/p/demandes/liste?client=9\"");
		verify(SERVICE).compterEnCours(9L);
	}

	@Test
	void bandeauSansDemandeEnCoursResteNeutre() throws Exception {
		when(SERVICE.compterEnCours(9L)).thenReturn(0L);
		String html = corps(executer(htmx("/bandeau/9"), 200));
		assertThat(html).contains("<strong>0</strong>").contains("ext-etat-neutre").doesNotContain("ext-etat-attention");
	}

	@Test
	void bandeauNeContientAucunLienMortTousLesLiensMenentAUnePageDuPlugin() throws Exception {
		when(SERVICE.compterEnCours(9L)).thenReturn(2L);
		liensValides(corps(executer(htmx("/bandeau/9"), 200)));
	}

	/** Chaque lien est une adresse du site qui mène à une route réelle du plugin (liste, détail, nouvelle). */
	private static void liensValides(String html) {
		Matcher m = Pattern.compile("href=\"([^\"]*)\"").matcher(html);
		while (m.find()) {
			assertThat(m.group(1)).as("lien " + m.group(1))
				.matches("/p/demandes/(liste(\\?client=[0-9]{1,15})?|[0-9]{1,15}|nouvelle(\\?client=[0-9]{1,15})?)");
		}
	}

	// ---- onglet

	@Test
	void ongletListeLesDemandesDuClientAvecLienVersLeDetailEtBoutonNouvelleDemande() throws Exception {
		when(SERVICE.lister(any())).thenReturn(page(2, demande(41, "Imprimante", StatutDemande.NOUVELLE),
				demande(42, "Reseau", StatutDemande.EN_COURS)));
		String html = corps(executer(htmx("/onglet/9"), 200));
		assertThat(html).contains("D-2026-000041").contains("Imprimante").contains("Nouvelle").contains("En cours");
		assertThat(html).contains("01/12/2026");
		assertThat(html).contains("href=\"/p/demandes/41\"").contains("href=\"/p/demandes/42\"");
		assertThat(html).contains("href=\"/p/demandes/nouvelle?client=9\"").contains("Nouvelle demande").doesNotContain("Aucune demande");
		liensValides(html);
		ArgumentCaptor<FiltreListe> filtre = ArgumentCaptor.forClass(FiltreListe.class);
		verify(SERVICE).lister(filtre.capture());
		assertThat(filtre.getValue().clientSocieteId()).isEqualTo(9L);
		assertThat(filtre.getValue().taille()).isLessThanOrEqualTo(10);
		assertThat(filtre.getValue().page()).isZero();
	}

	@Test
	void ongletEchappeUnTitreHostile() throws Exception {
		when(SERVICE.lister(any())).thenReturn(page(1, demande(41, XSS, StatutDemande.NOUVELLE)));
		String html = corps(executer(htmx("/onglet/9"), 200));
		assertThat(html).doesNotContain(XSS).contains("&lt;script&gt;");
	}

	@Test
	void ongletSansDemandeRendUnEtatVideEtGardeLeBouton() throws Exception {
		when(SERVICE.lister(any())).thenReturn(page(0));
		String html = corps(executer(htmx("/onglet/9"), 200));
		assertThat(html).contains("Aucune demande").contains("href=\"/p/demandes/nouvelle?client=9\"");
	}

	@Test
	void ongletSansLeDroitDeCreerNAffichePasLeBouton() throws Exception {
		when(SERVICE.lister(any())).thenReturn(page(1, demande(41, "T", StatutDemande.NOUVELLE)));
		doThrow(new AccesRefuse()).when(SERVICE).exigerDroitCreation();
		String html = corps(executer(htmx("/onglet/9"), 200));
		assertThat(html).doesNotContain("Nouvelle demande").doesNotContain("/p/demandes/nouvelle");
	}

	@Test
	void ongletSignaleLesDemandesNonAffichees() throws Exception {
		when(SERVICE.lister(any())).thenReturn(page(37, demande(41, "T", StatutDemande.NOUVELLE)));
		String html = corps(executer(htmx("/onglet/9"), 200));
		assertThat(html).contains("37").contains("href=\"/p/demandes/liste?client=9\"");
		liensValides(html);
	}

	@Test
	void ongletNeVaPasChercherLeBoutonQuandLeClientEstRefuse() throws Exception {
		when(SERVICE.lister(any())).thenThrow(new Introuvable());
		executer(htmx("/onglet/9"), 404);
		verify(SERVICE, never()).exigerDroitCreation();
	}

	// ---- widget

	@Test
	void widgetRendLeComptageEtLesCinqPlusRecentesDuService() throws Exception {
		when(SERVICE.aTraiter(anyInt())).thenReturn(page(12, demande(41, "Imprimante", StatutDemande.NOUVELLE),
				demande(42, "Reseau", StatutDemande.EN_COURS)));
		String html = corps(executer(htmx("/widget"), 200));
		assertThat(html).contains("Demandes à traiter").contains("12").contains("Imprimante").contains("Reseau");
		assertThat(html).contains("href=\"/p/demandes/41\"").contains("href=\"/p/demandes/liste\"").doesNotContain("Aucune demande");
		// le lien ne promet pas l'égalité avec le compteur : la liste n'a pas de filtre « non assignées ou à moi »
		assertThat(html).contains("12 demande(s) à traiter").contains(">Voir toutes les demandes</a>")
			.doesNotContain("demande(s) à traiter</a>");
		liensValides(html);
		verify(SERVICE).aTraiter(5);
		verify(SERVICE, never()).lister(any());
	}

	@Test
	void widgetSansDemandeRendUnEtatVide() throws Exception {
		when(SERVICE.aTraiter(anyInt())).thenReturn(page(0));
		String html = corps(executer(htmx("/widget"), 200));
		assertThat(html).contains("Demandes à traiter").contains("Aucune demande à traiter");
	}

	@Test
	void widgetEchappeUnTitreHostile() throws Exception {
		when(SERVICE.aTraiter(anyInt())).thenReturn(page(1, demande(41, XSS, StatutDemande.NOUVELLE)));
		String html = corps(executer(htmx("/widget"), 200));
		assertThat(html).doesNotContain(XSS).contains("&lt;script&gt;");
	}

	// ---- jamais de message ni de donnée privée

	@Test
	void aucuneReponseNeContientDeMessageNiDeChampPrive() throws Exception {
		when(SERVICE.compterEnCours(anyLong())).thenReturn(1L);
		when(SERVICE.lister(any())).thenReturn(page(1, demande(41, "Titre", StatutDemande.NOUVELLE)));
		when(SERVICE.aTraiter(anyInt())).thenReturn(page(1, demande(41, "Titre", StatutDemande.NOUVELLE)));
		List<String> reponses = new ArrayList<>();
		for (String chemin : List.of("/bandeau/9", "/onglet/9", "/widget")) {
			reponses.add(corps(executer(htmx(chemin), 200)));
		}
		for (String html : reponses) {
			assertThat(html).doesNotContain(SECRET).doesNotContain(COURRIEL).doesNotContain("0102030405")
				.doesNotContain("Zoe").doesNotContain("Note interne").doesNotContain("PRIVE");
		}
		// le contrôleur n'appelle jamais une lecture de discussion
		verify(SERVICE, never()).detailPartenaire(any());
		verify(SERVICE, never()).detailClient(any());
	}

}
