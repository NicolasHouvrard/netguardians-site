package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DetailPartenaire;
import com.logicielpourtous.site.plugins.demandes.DemandeService.MessageVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.support.RequestDataValueProcessor;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Rendu COMPLET des pages du partenaire : vrai contrôleur, vrais gabarits, vrais fragments du noyau (copiés par le pom),
 * moteur Thymeleaf de Spring avec un {@link RequestDataValueProcessor} qui joue le rôle du jeton CSRF du noyau. Seul le
 * service est simulé. Prouve que le modèle du contrôleur couvre ce que lisent les gabarits.
 */
class RenduDemandesPartenaireTest {

	private static final String XSS = "<script>x</script>";
	private static final long USER = 11L;
	private static final long MOI = 5L;

	static final DemandeService SERVICE = mock(DemandeService.class);
	static final IdentiteContrat IDENTITE = mock(IdentiteContrat.class);

	public record ElementFactice(String libelle, String url, String plugin, int ordre) {
	}

	public static class UiSlotsFactice {
		public List<ElementFactice> elements(String emplacement, String idEntite) {
			return List.of(new ElementFactice("Contrib " + emplacement + " " + idEntite, "/p/extra/" + emplacement,
					"extra", 1));
		}
	}

	@Configuration
	@EnableWebMvc
	static class Config {

		@Bean
		DemandesPartenaireController controleur() {
			return new DemandesPartenaireController(SERVICE, IDENTITE);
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

		/** Joue le jeton CSRF du noyau : ajoute un champ caché à tout formulaire POST produit par th:action. */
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
		reset(SERVICE, IDENTITE);
		when(IDENTITE.courante()).thenReturn(new IdentiteCourante(USER, Set.of("PARTENAIRE"), MOI, 1L, null));
		when(SERVICE.clientsProposes()).thenReturn(List.of(new DemandeService.ClientPropose(9L, "Acme " + XSS)));
		AnnotationConfigWebApplicationContext ctx = new AnnotationConfigWebApplicationContext();
		ctx.setServletContext(new MockServletContext());
		ctx.register(Config.class);
		ctx.refresh();
		mvc = MockMvcBuilders.webAppContextSetup(ctx).build();
	}

	private static DemandeVue demande(Long client, Long assigne) {
		return new DemandeVue(42L, "D-2026-000042", client, "Zoe " + XSS, "z@d.fr", "0102030405", "Titre " + XSS,
				"Ligne un " + XSS + "\nLigne deux", "ASSISTANCE", CanalDemande.TELEPHONE, PrioriteDemande.NORMALE,
				StatutDemande.NOUVELLE, USER, assigne, Instant.parse("2026-12-01T10:00:00Z"),
				Instant.parse("2026-12-01T10:00:00Z"));
	}

	private static DetailPartenaire detail(boolean traite, Long client) {
		List<MessageVue> m = List.of(
				new MessageVue(1L, VisibiliteMessage.PUBLIC, USER, "Partenaire", "Public " + XSS,
						Instant.parse("2026-12-01T10:05:00Z")),
				new MessageVue(2L, VisibiliteMessage.PRIVE, USER, "Partenaire", "Secret interne",
						Instant.parse("2026-12-01T10:06:00Z")));
		return new DetailPartenaire(demande(client, null), traite ? m : m.subList(0, 1), traite);
	}

	private String page(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder requete)
			throws Exception {
		return mvc.perform(requete).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
	}

	private static void aucunHtmlBrutHostile(String html) {
		assertThat(html).doesNotContain(XSS).doesNotContain("<script");
	}

	private static long compter(String html, String motif) {
		return Pattern.compile(motif).matcher(html).results().count();
	}

	// ---- détail

	@Test
	void detailDuTraitantAfficheTraitementEtOngletPriveEtEchappeTout() throws Exception {
		when(SERVICE.detailPartenaire(42L)).thenReturn(detail(true, 9L));
		String html = page(get("/42"));
		aucunHtmlBrutHostile(html);
		assertThat(html).contains("&lt;script&gt;x&lt;/script&gt;")
			.contains("D-2026-000042")
			.contains("Note interne")
			.contains("discussion-pane-prive")
			.contains("Secret interne")
			.contains("Traitement")
			.contains("Prendre en charge")
			.contains("Ligne deux")
			.contains("socle-statut-courant");
		// chaque formulaire POST de la page porte le jeton CSRF fourni par le processeur
		assertThat(compter(html, "<form[^>]*method=\"post\"")).isGreaterThan(5);
		assertThat(compter(html, "name=\"_csrf\"")).isEqualTo(compter(html, "<form[^>]*method=\"post\""));
		assertThat(html).contains("hx-post=\"/p/demandes/42/message\"");
	}

	@Test
	void detailAvecLireSeulSansOngletPriveNiActions() throws Exception {
		when(SERVICE.detailPartenaire(42L)).thenReturn(detail(false, 9L));
		String html = page(get("/42"));
		aucunHtmlBrutHostile(html);
		assertThat(html).doesNotContain("discussion-pane-prive")
			.doesNotContain("Note interne")
			.doesNotContain("Secret interne")
			.doesNotContain("Traitement")
			.doesNotContain("/p/demandes/42/statut")
			.contains("Envoyer au client");
	}

	@Test
	void ongletsAccessiblesSeulementPourLeTraitantEtZoneDiscussionAnnoncee() throws Exception {
		when(SERVICE.detailPartenaire(42L)).thenReturn(detail(true, 9L));
		String html = page(get("/42"));
		assertThat(html).contains("id=\"discussion-onglet-public\"")
			.contains("id=\"discussion-onglet-prive\"")
			.contains("aria-labelledby=\"discussion-onglet-public\"")
			.contains("aria-labelledby=\"discussion-onglet-prive\"")
			.contains("aria-live=\"polite\"")
			.contains("hx-disabled-elt");
		assertThat(compter(html, "role=\"tabpanel\"")).isEqualTo(2);
		when(SERVICE.detailPartenaire(42L)).thenReturn(detail(false, 9L));
		String lecture = page(get("/42"));
		assertThat(lecture).doesNotContain("role=\"tabpanel\"")
			.doesNotContain("role=\"tab\"")
			.doesNotContain("aria-labelledby=\"discussion-onglet")
			.contains("aria-live=\"polite\"")
			.contains("hx-disabled-elt");
	}

	@Test
	void fragmentDErreurNeutrePourLeMessageParHtmx() throws Exception {
		doThrow(new IllegalStateException("secret interne")).when(SERVICE).ajouterMessagePartenaire(any(), any(), any());
		var r = mvc.perform(post("/42/message").header("HX-Request", "true").param("contenu", "x")).andReturn()
			.getResponse();
		String html = r.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		assertThat(r.getStatus()).isEqualTo(200);
		assertThat(html).startsWith("<section").contains("id=\"discussion\"").contains("role=\"alert\"")
			.doesNotContain("secret interne").doesNotContain("<body");
	}

	@Test
	void paginationAfficheUnePageBornee() throws Exception {
		when(SERVICE.lister(any())).thenReturn(new PageResultat<>(List.of(), 99, 20, 45));
		String html = page(get("/liste").param("page", "99"));
		assertThat(html).contains("page 3 sur 3").contains("Page précédente").doesNotContain("Page suivante");
	}

	@Test
	void detailSansClientNeProposeQueLaNoteInterne() throws Exception {
		when(SERVICE.detailPartenaire(42L)).thenReturn(detail(true, null));
		String html = page(get("/42"));
		assertThat(html).contains("Cette demande n'a pas de client : seule une note interne est possible.")
			.contains("Aucun client rattaché");
	}

	@Test
	void detailAppelleLesEmplacementsAvecLIdentifiantDeLaDemande() throws Exception {
		when(SERVICE.detailPartenaire(42L)).thenReturn(detail(true, 9L));
		String html = page(get("/42").requestAttr("uiSlots", new UiSlotsFactice()));
		assertThat(html).contains("Contrib demande.fiche.bandeau 42")
			.contains("Contrib demande.fiche.onglets 42")
			.contains("Contrib demande.fiche.boutons 42");
		String sans = page(get("/42"));
		assertThat(sans).doesNotContain("ext-bandeau").doesNotContain("Contrib");
	}

	@Test
	void detailDUneDemandeAnnuleeNeProposePlusDeMessage() throws Exception {
		DemandeVue annulee = new DemandeVue(42L, "D-2026-000042", 9L, null, null, null, "T", "D", "AUTRE",
				CanalDemande.TELEPHONE, PrioriteDemande.BASSE, StatutDemande.ANNULEE, USER, null, Instant.now(),
				Instant.now());
		when(SERVICE.detailPartenaire(42L)).thenReturn(new DetailPartenaire(annulee, List.of(), true));
		String html = page(get("/42"));
		assertThat(html).contains("Cette demande est annulée").doesNotContain("discussion-contenu-public");
	}

	@Test
	void erreurDActionEstAfficheeEnReponse200() throws Exception {
		when(SERVICE.detailPartenaire(42L)).thenReturn(detail(true, 9L));
		when(SERVICE.changerStatut(any(), any())).thenThrow(new DonneeInvalide("Statut invalide."));
		var r = mvc.perform(post("/42/statut").param("statut", "PIRATE")).andReturn().getResponse();
		assertThat(r.getStatus()).isEqualTo(200);
		assertThat(r.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).contains("Statut invalide.");
	}

	// ---- discussion en fragment (htmx)

	@Test
	void messageHtmxRenvoieSeulementLeFragmentAvecLeBrouillonEchappeEtLOngletPrive() throws Exception {
		when(SERVICE.detailPartenaire(42L)).thenReturn(detail(true, 9L));
		doThrow(new DonneeInvalide("Message obligatoire.")).when(SERVICE).ajouterMessagePartenaire(any(), any(), any());
		String html = page(post("/42/message").header("HX-Request", "true").param("visibilite", "PRIVE")
			.param("contenu", XSS));
		assertThat(html).startsWith("<section").contains("id=\"discussion\"").contains("Message obligatoire.")
			.doesNotContain("<html").doesNotContain("<body").doesNotContain("socle-zone");
		aucunHtmlBrutHostile(html);
		assertThat(html).contains("&lt;script&gt;x&lt;/script&gt;");
		// l'onglet prive est celui qui est actif et garde le brouillon
		assertThat(html).containsPattern("show active\"[^>]*id=\"discussion-pane-prive\"");
	}

	// ---- liste

	@Test
	void listeRendLesLignesLesFiltresEtLaPaginationEchappes() throws Exception {
		when(SERVICE.lister(any())).thenReturn(new PageResultat<>(List.of(demande(9L, USER)), 0, 20, 45));
		String html = page(get("/liste").param("q", XSS).param("statut", "NOUVELLE"));
		aucunHtmlBrutHostile(html);
		assertThat(html).contains("href=\"/p/demandes/42\"")
			.contains("D-2026-000042")
			.contains("Nouvelle")
			.contains("Page suivante")
			.contains("45 demande(s)")
			.contains("href=\"/p/demandes/nouvelle\"")
			.doesNotContain("Page précédente");
		assertThat(html).contains("&lt;script&gt;x&lt;/script&gt;");
	}

	@Test
	void sansDroitSurLesClientsLaListeNAfficheQueLeNumeroDeSociete() throws Exception {
		// le service ne propose aucun client (pas de clients.lire) : ni nom ni liste de choix, seulement « Société n° X »
		when(SERVICE.clientsProposes()).thenReturn(List.of());
		when(SERVICE.lister(any())).thenReturn(new PageResultat<>(List.of(demande(9L, USER)), 0, 20, 1));
		String html = page(get("/liste"));
		assertThat(html).doesNotContain("Acme").contains("Société n° 9");
		String formulaire = page(get("/nouvelle"));
		assertThat(formulaire).doesNotContain("Acme");
	}

	@Test
	void listeVideEtErreurNeutre() throws Exception {
		when(SERVICE.lister(any())).thenThrow(new DonneeInvalide("Texte de recherche invalide."));
		String html = page(get("/liste").param("q", XSS));
		aucunHtmlBrutHostile(html);
		assertThat(html).contains("Texte de recherche invalide.").contains("Aucun résultat");
	}

	// ---- création

	@Test
	void formulaireDeCreationAJetonEtLienCreerUnClient() throws Exception {
		String html = page(get("/nouvelle"));
		assertThat(html).contains("name=\"_csrf\"")
			.contains("action=\"/p/demandes/nouvelle\"")
			.contains("href=\"/p/clients/nouveau\"")
			.contains("Aucun client")
			.contains("Téléphone")
			.contains("Courriel");
		aucunHtmlBrutHostile(html);
		assertThat(html).doesNotContain("Site web").doesNotContain("Espace client");
	}

	@Test
	void creationInvalideReafficheLaSaisieEchappeeAvecUnMessageNeutre() throws Exception {
		when(SERVICE.creerParPartenaire(any())).thenThrow(new DonneeInvalide("Titre obligatoire."));
		String html = page(post("/nouvelle").param("titre", "").param("demandeurNom", XSS)
			.param("description", XSS).param("canal", "COURRIEL"));
		aucunHtmlBrutHostile(html);
		assertThat(html).contains("Titre obligatoire.").contains("&lt;script&gt;x&lt;/script&gt;");
	}

	// ---- pages fixes

	@Test
	void pagesFixes403404() throws Exception {
		when(SERVICE.detailPartenaire(any())).thenThrow(new Introuvable());
		var r404 = mvc.perform(get("/7")).andReturn().getResponse();
		var malForme = mvc.perform(get("/abc")).andReturn().getResponse();
		assertThat(r404.getStatus()).isEqualTo(404);
		assertThat(malForme.getStatus()).isEqualTo(404);
		assertThat(r404.getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
			.isEqualTo(malForme.getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
			.contains("Page introuvable.");
		when(SERVICE.lister(any())).thenThrow(new AccesRefuse());
		var r403 = mvc.perform(get("/liste")).andReturn().getResponse();
		assertThat(r403.getStatus()).isEqualTo(403);
		assertThat(r403.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).contains("Accès refusé");
	}
}
