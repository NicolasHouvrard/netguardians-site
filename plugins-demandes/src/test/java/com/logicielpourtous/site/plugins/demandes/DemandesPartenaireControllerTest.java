package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationPartenaire;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DetailPartenaire;
import com.logicielpourtous.site.plugins.demandes.DemandeService.FiltreListe;
import com.logicielpourtous.site.plugins.demandes.DemandeService.MessageVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ClientResume;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.View;
import org.springframework.web.servlet.view.RedirectView;

/**
 * Pages du partenaire : le service est SIMULE (les règles de sécurité sont testées dans {@link DemandeServiceTest}).
 * Ici on vérifie que le contrôleur délègue au service, traduit ses exceptions, ne lit jamais le partenaire dans la
 * requête et appelle explicitement le chemin « partenaire » pour les messages.
 */
class DemandesPartenaireControllerTest {

	private static final String V = "plugins/demandes/";
	private static final long USER = 11L;
	private static final long MOI = 5L;

	private DemandeService service;
	private IdentiteContrat identite;
	private AnnuaireClientsContrat annuaire;
	private MockMvc mvc;

	@BeforeEach
	void preparer() {
		service = mock(DemandeService.class);
		identite = mock(IdentiteContrat.class);
		annuaire = mock(AnnuaireClientsContrat.class);
		when(identite.courante()).thenReturn(new IdentiteCourante(USER, Set.of("PARTENAIRE"), MOI, 1L, null));
		when(annuaire.clientsDuPartenaire(MOI))
			.thenReturn(List.of(new ClientResume(9L, "732829320", null, "PARTENAIRE", "Acme")));
		View vide = (m, rq, rs) -> {
		};
		mvc = MockMvcBuilders.standaloneSetup(new DemandesPartenaireController(service, identite, annuaire))
			.setViewResolvers((nom, loc) -> nom.startsWith("redirect:") ? new RedirectView(nom.substring(9)) : vide)
			.build();
	}

	private static DemandeVue demande(long id, Long client, Long assigne) {
		return new DemandeVue(id, "D-2026-000042", client, "Zoe", "z@d.fr", "0102030405", "Titre", "Description",
				"ASSISTANCE", CanalDemande.TELEPHONE, PrioriteDemande.NORMALE, StatutDemande.NOUVELLE, USER, assigne,
				Instant.parse("2026-12-01T10:00:00Z"), Instant.parse("2026-12-01T10:00:00Z"));
	}

	private static DetailPartenaire detail(boolean traite) {
		MessageVue m = new MessageVue(1L, VisibiliteMessage.PUBLIC, USER, "Partenaire", "Bonjour",
				Instant.parse("2026-12-01T10:05:00Z"));
		return new DetailPartenaire(demande(42L, 9L, null), List.of(m), traite);
	}

	private void sansDroit() {
		AccesRefuse refus = new AccesRefuse();
		when(service.lister(any())).thenThrow(refus);
		when(service.detailPartenaire(any())).thenThrow(refus);
		doThrow(refus).when(service).exigerDroitCreation();
		when(service.creerParPartenaire(any())).thenThrow(refus);
		doThrow(refus).when(service).ajouterMessagePartenaire(any(), any(), any());
		when(service.changerStatut(any(), any())).thenThrow(refus);
		when(service.changerPriorite(any(), any())).thenThrow(refus);
		when(service.changerType(any(), any())).thenThrow(refus);
		when(service.sePrendreEnCharge(any())).thenThrow(refus);
		when(service.seLiberer(any())).thenThrow(refus);
		when(service.rattacherClient(any(), any())).thenThrow(refus);
	}

	// ---- 403

	@Test
	void sansDroitToutesLesRoutesDonnent403APageFixe() throws Exception {
		sansDroit();
		for (var requete : List.of(get("/liste"), get("/42"), get("/nouvelle"), post("/nouvelle").param("titre", "x"),
				post("/42/message").param("contenu", "x"), post("/42/statut").param("statut", "EN_COURS"),
				post("/42/priorite").param("priorite", "HAUTE"), post("/42/type").param("type", "DEVIS"),
				post("/42/prise-en-charge"), post("/42/liberation"), post("/42/client").param("client", "9"))) {
			MvcResult r = mvc.perform(requete).andExpect(status().isForbidden()).andReturn();
			assertThat(r.getModelAndView().getViewName()).isEqualTo(V + "refuse");
			assertThat(r.getModelAndView().getModel()).doesNotContainKey("exception");
		}
	}

	@Test
	void sansDroitNiIdentiteAucuneListeDeClientsNEstLue() throws Exception {
		sansDroit();
		mvc.perform(get("/nouvelle")).andExpect(status().isForbidden());
		mvc.perform(get("/liste")).andExpect(status().isForbidden());
		verifyNoInteractions(annuaire);
	}

	// ---- 404 identique

	@Test
	void introuvableSimuleEtIdentifiantsMalFormesDonnentLaMemeReponse404SansRegleProprePourLePartenaire() throws Exception {
		when(service.detailPartenaire(7L)).thenThrow(new Introuvable());
		when(service.detailPartenaire(8L)).thenThrow(new Introuvable());
		MvcResult inconnue = mvc.perform(get("/7")).andExpect(status().isNotFound()).andReturn();
		MvcResult autre = mvc.perform(get("/8")).andExpect(status().isNotFound()).andReturn();
		assertThat(inconnue.getModelAndView().getViewName()).isEqualTo(V + "introuvable");
		assertThat(autre.getModelAndView().getViewName()).isEqualTo(V + "introuvable");
		assertThat(autre.getModelAndView().getModel().keySet()).isEqualTo(inconnue.getModelAndView().getModel().keySet());
		assertThat(autre.getModelAndView().getModel().get("titre"))
			.isEqualTo(inconnue.getModelAndView().getModel().get("titre"));
		for (String id : new String[] { "abc", "1234567890123456", "-1", "1.5", "42;jsessionid=x" }) {
			MvcResult r = mvc.perform(get("/" + id)).andExpect(status().isNotFound()).andReturn();
			assertThat(r.getModelAndView().getViewName()).isEqualTo(V + "introuvable");
			assertThat(r.getModelAndView().getModel().get("titre"))
				.isEqualTo(inconnue.getModelAndView().getModel().get("titre"));
		}
		verify(service, never()).detailPartenaire(1234567890123456L);
		verify(service, never()).detailPartenaire(42L);
	}

	@Test
	void lesActionsSurUneDemandeMalFormeeOuInconnueDonnentLe404SansAppelAuService() throws Exception {
		for (String chemin : new String[] { "abc/statut", "42;x=1/statut", "abc/message", "abc/prise-en-charge",
				"abc/liberation", "abc/client", "abc/type", "abc/priorite" }) {
			mvc.perform(post("/" + chemin).param("statut", "EN_COURS").param("contenu", "x"))
				.andExpect(status().isNotFound())
				.andExpect(view().name(V + "introuvable"));
		}
		verifyNoInteractions(service);
		when(service.changerStatut(eq(7L), any())).thenThrow(new Introuvable());
		mvc.perform(post("/7/statut").param("statut", "EN_COURS"))
			.andExpect(status().isNotFound())
			.andExpect(view().name(V + "introuvable"));
	}

	// ---- liste

	@Test
	void listeTransmetLesFiltresTelsQuelsEtBornePagination() throws Exception {
		when(service.lister(any())).thenReturn(new PageResultat<>(List.of(demande(42L, 9L, USER)), 2, 50, 130));
		mvc.perform(get("/liste")
			.param("statut", "EN_COURS")
			.param("moi", "true")
			.param("client", "9")
			.param("q", "abc")
			.param("page", "2")
			.param("taille", "500"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "liste"))
			.andExpect(model().attributeExists("lignes", "colonnes", "filtre", "titre"))
			.andExpect(model().attribute("moduleActif", "demandes"));
		ArgumentCaptor<FiltreListe> c = ArgumentCaptor.forClass(FiltreListe.class);
		verify(service).lister(c.capture());
		assertThat(c.getValue()).isEqualTo(new FiltreListe(StatutDemande.EN_COURS, true, 9L, "abc", 2, 50));
	}

	@Test
	void listeSansFiltreEtValeursAberrantes() throws Exception {
		when(service.lister(any())).thenReturn(new PageResultat<>(List.of(), 0, 20, 0));
		mvc.perform(get("/liste")).andExpect(status().isOk());
		mvc.perform(get("/liste").param("statut", "PIRATE").param("page", "-4").param("taille", "0")
			.param("client", "abc").param("moi", "n'importe"))
			.andExpect(status().isOk());
		mvc.perform(get("/liste").param("page", "99999999999999999999").param("taille", "x")).andExpect(status().isOk());
		ArgumentCaptor<FiltreListe> c = ArgumentCaptor.forClass(FiltreListe.class);
		verify(service, org.mockito.Mockito.times(3)).lister(c.capture());
		assertThat(c.getAllValues().get(0)).isEqualTo(new FiltreListe(null, false, null, null, 0, 20));
		assertThat(c.getAllValues().get(1)).isEqualTo(new FiltreListe(null, false, null, null, 0, 20));
		assertThat(c.getAllValues().get(2).page()).isZero();
		assertThat(c.getAllValues().get(2).taille()).isEqualTo(20);
	}

	@Test
	void listeNeLitJamaisLePartenaireDeLaRequete() throws Exception {
		when(service.lister(any())).thenReturn(new PageResultat<>(List.of(), 0, 20, 0));
		mvc.perform(get("/liste").param("partenaire", "999").param("societeId", "999").param("partenaireSocieteId", "999"))
			.andExpect(status().isOk());
		ArgumentCaptor<FiltreListe> c = ArgumentCaptor.forClass(FiltreListe.class);
		verify(service).lister(c.capture());
		assertThat(c.getValue()).isEqualTo(new FiltreListe(null, false, null, null, 0, 20));
		verify(annuaire).clientsDuPartenaire(MOI);
		verify(annuaire, never()).clientsDuPartenaire(999L);
	}

	@Test
	void listeAvecFiltreRefuseParLeServiceAfficheUnMessageNeutreEnReponse200() throws Exception {
		when(service.lister(any())).thenThrow(new DonneeInvalide("Texte de recherche invalide."));
		mvc.perform(get("/liste").param("q", "<script>"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "liste"))
			.andExpect(model().attribute("erreur", "Texte de recherche invalide."));
	}

	@Test
	void listeEtAdresseDeLaPageSuivanteConserventLesFiltresEncodes() throws Exception {
		when(service.lister(any())).thenReturn(new PageResultat<>(List.of(demande(42L, 9L, null)), 0, 20, 45));
		MvcResult r = mvc.perform(get("/liste").param("q", "a&b=c+d").param("statut", "NOUVELLE")).andReturn();
		Object suivante = r.getModelAndView().getModel().get("urlSuivante");
		assertThat(suivante).isEqualTo("/p/demandes/liste?statut=NOUVELLE&q=a%26b%3Dc%2Bd&page=1");
		assertThat(r.getModelAndView().getModel().get("urlPrecedente")).isNull();
	}

	// ---- detail

	@Test
	void detailAvecLesDroitsDeTraitement() throws Exception {
		when(service.detailPartenaire(42L)).thenReturn(detail(true));
		mvc.perform(get("/42"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "detail"))
			.andExpect(model().attribute("peutTraiter", true))
			.andExpect(model().attributeExists("demande", "messages", "clients", "statuts", "priorites", "types"))
			.andExpect(model().attribute("ongletActif", "PUBLIC"))
			.andExpect(model().attribute("moduleActif", "demandes"));
	}

	@Test
	void detailAvecLireSeulNeProposePasLesActions() throws Exception {
		when(service.detailPartenaire(42L)).thenReturn(detail(false));
		mvc.perform(get("/42")).andExpect(model().attribute("peutTraiter", false));
	}

	@Test
	void detailLeSuccesVientDUneListeBlanche() throws Exception {
		when(service.detailPartenaire(42L)).thenReturn(detail(true));
		mvc.perform(get("/42").param("ok", "statut")).andExpect(model().attributeExists("succes"));
		mvc.perform(get("/42").param("ok", "<script>")).andExpect(model().attributeDoesNotExist("succes"));
	}

	// ---- creation

	@Test
	void formulaireDeCreationExigeLeDroitPuisListeLesClientsDuPartenaireCourant() throws Exception {
		mvc.perform(get("/nouvelle").param("partenaire", "999"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "nouvelle"))
			.andExpect(model().attributeExists("saisie", "clients", "types", "canaux"));
		verify(service).exigerDroitCreation();
		verify(annuaire).clientsDuPartenaire(MOI);
	}

	@SuppressWarnings("unchecked")
	private String clientPreRempli(String valeur) throws Exception {
		MvcResult r = mvc.perform(get("/nouvelle").param("client", valeur)).andExpect(status().isOk()).andReturn();
		return ((Map<String, String>) r.getModelAndView().getModel().get("saisie")).get("client");
	}

	@Test
	void formulaireDeCreationPreRemplitLeClientSeulementSiLIdentifiantEstBienFormeEtDansLaListeDuPartenaire() throws Exception {
		assertThat(clientPreRempli("9")).isEqualTo("9");
		// hors de la liste des clients du partenaire (annuaire) : jamais pre-rempli ; creation re-controlee par le service
		assertThat(clientPreRempli("5555")).isNull();
		assertThat(clientPreRempli("abc")).isNull();
		assertThat(clientPreRempli("9;x")).isNull();
		assertThat(clientPreRempli("<script>")).isNull();
		assertThat(clientPreRempli("-9")).isNull();
	}

	@Test
	void creationValideAppelleLeServiceEtRedirigeVersLeDetail() throws Exception {
		when(service.creerParPartenaire(any())).thenReturn(demande(42L, 9L, null));
		mvc.perform(post("/nouvelle")
			.param("demandeurNom", "Zoe")
			.param("demandeurEmail", "z@d.fr")
			.param("demandeurTelephone", "0102030405")
			.param("titre", "Imprimante")
			.param("description", "Elle ne répond plus")
			.param("type", "ASSISTANCE")
			.param("canal", "COURRIEL")
			.param("client", "9")
			.param("partenaireSocieteId", "999")
			.param("assigne", "77")
			.param("statut", "TERMINEE"))
			.andExpect(status().is3xxRedirection())
			.andExpect(redirectedUrl("/p/demandes/42?ok=creee"));
		ArgumentCaptor<CreationPartenaire> c = ArgumentCaptor.forClass(CreationPartenaire.class);
		verify(service).creerParPartenaire(c.capture());
		assertThat(c.getValue()).isEqualTo(new CreationPartenaire(9L, "Zoe", "z@d.fr", "0102030405", "ASSISTANCE",
				"Imprimante", "Elle ne répond plus", CanalDemande.COURRIEL, null));
	}

	@Test
	void creationSansClientEtCanalInconnuDonneNullAuService() throws Exception {
		when(service.creerParPartenaire(any())).thenThrow(new DonneeInvalide("Canal invalide : téléphone ou courriel."));
		mvc.perform(post("/nouvelle").param("titre", "T").param("description", "D").param("canal", "PIRATE")
			.param("client", ""))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "nouvelle"))
			.andExpect(model().attribute("erreur", "Canal invalide : téléphone ou courriel."));
		ArgumentCaptor<CreationPartenaire> c = ArgumentCaptor.forClass(CreationPartenaire.class);
		verify(service).creerParPartenaire(c.capture());
		assertThat(c.getValue().canal()).isNull();
		assertThat(c.getValue().clientSocieteId()).isNull();
	}

	@Test
	void creationInvalideReafficheLaSaisieSansLaRendreBruteEtGardeLeStatut200() throws Exception {
		when(service.creerParPartenaire(any())).thenThrow(new DonneeInvalide("Titre obligatoire."));
		MvcResult r = mvc.perform(post("/nouvelle").param("titre", "").param("demandeurNom", "<script>x</script>")
			.param("canal", "TELEPHONE"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "nouvelle"))
			.andExpect(model().attribute("erreur", "Titre obligatoire."))
			.andReturn();
		@SuppressWarnings("unchecked")
		Map<String, String> saisie = (Map<String, String>) r.getModelAndView().getModel().get("saisie");
		assertThat(saisie.get("demandeurNom")).isEqualTo("<script>x</script>");
		assertThat(r.getModelAndView().getModel().get("erreur").toString()).doesNotContain("<script>");
	}

	@Test
	void creationAvecClientInconnuOuMalFormeEstUn404() throws Exception {
		when(service.creerParPartenaire(any())).thenThrow(new Introuvable());
		mvc.perform(post("/nouvelle").param("titre", "T").param("canal", "TELEPHONE").param("client", "5555"))
			.andExpect(status().isNotFound());
		mvc.perform(post("/nouvelle").param("titre", "T").param("canal", "TELEPHONE").param("client", "abc"))
			.andExpect(status().isNotFound());
		ArgumentCaptor<CreationPartenaire> c = ArgumentCaptor.forClass(CreationPartenaire.class);
		verify(service, org.mockito.Mockito.times(2)).creerParPartenaire(c.capture());
		assertThat(c.getAllValues().get(1).clientSocieteId()).isNotNull().isNotEqualTo(9L);
	}

	@Test
	void serviceIndisponibleDonneUnMessageNeutre() throws Exception {
		when(service.detailPartenaire(42L)).thenThrow(new ServiceIndisponible());
		mvc.perform(get("/42")).andExpect(status().isServiceUnavailable()).andExpect(view().name(V + "erreur"));
	}

	@Test
	void erreurInattendueDonneUnePageFixe500() throws Exception {
		when(service.detailPartenaire(42L)).thenThrow(new IllegalStateException("secret interne"));
		MvcResult r = mvc.perform(get("/42")).andExpect(status().isInternalServerError()).andReturn();
		assertThat(r.getModelAndView().getViewName()).isEqualTo(V + "erreur");
		assertThat(r.getModelAndView().getModel().values().toString()).doesNotContain("secret interne");
	}

	// ---- messages

	@Test
	void messageAppelleExplicitementLeCheminPartenaireEtPublicParDefaut() throws Exception {
		mvc.perform(post("/42/message").param("contenu", "Bonjour"))
			.andExpect(status().is3xxRedirection())
			.andExpect(redirectedUrl("/p/demandes/42?ok=message"));
		verify(service).ajouterMessagePartenaire(42L, VisibiliteMessage.PUBLIC, "Bonjour");
		verify(service, never()).ajouterMessageClient(anyLong(), any());
	}

	@Test
	void messagePriveSeulementSiLeServiceLAccepte() throws Exception {
		mvc.perform(post("/42/message").param("visibilite", "PRIVE").param("contenu", "Note"))
			.andExpect(status().is3xxRedirection());
		verify(service).ajouterMessagePartenaire(42L, VisibiliteMessage.PRIVE, "Note");
		doThrow(new AccesRefuse()).when(service).ajouterMessagePartenaire(42L, VisibiliteMessage.PRIVE, "Autre");
		mvc.perform(post("/42/message").param("visibilite", "PRIVE").param("contenu", "Autre"))
			.andExpect(status().isForbidden())
			.andExpect(view().name(V + "refuse"));
		verify(service, never()).ajouterMessageClient(anyLong(), any());
	}

	@Test
	void messageAVisibiliteInconnueEstRefuseParLeServiceNeutre() throws Exception {
		doThrow(new DonneeInvalide("Visibilité invalide.")).when(service).ajouterMessagePartenaire(42L, null, "x");
		when(service.detailPartenaire(42L)).thenReturn(detail(true));
		mvc.perform(post("/42/message").param("visibilite", "SECRET").param("contenu", "x"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "detail"))
			.andExpect(model().attribute("erreurMessage", "Visibilité invalide."));
	}

	@Test
	void messageRefuseReafficheLeBrouillonEtLOngletActif() throws Exception {
		doThrow(new DonneeInvalide("Message obligatoire.")).when(service).ajouterMessagePartenaire(42L,
				VisibiliteMessage.PRIVE, "");
		when(service.detailPartenaire(42L)).thenReturn(detail(true));
		mvc.perform(post("/42/message").param("visibilite", "PRIVE").param("contenu", ""))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "detail"))
			.andExpect(model().attribute("erreurMessage", "Message obligatoire."))
			.andExpect(model().attribute("ongletActif", "PRIVE"));
	}

	@Test
	void messageParHtmxRenvoieLeFragmentDeDiscussionAvecLesMessagesFrais() throws Exception {
		when(service.detailPartenaire(42L)).thenReturn(detail(true));
		mvc.perform(post("/42/message").header("HX-Request", "true").param("contenu", "Bonjour"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "discussion :: contenu"))
			.andExpect(model().attributeExists("demande", "messages"))
			.andExpect(model().attribute("ongletActif", "PUBLIC"));
		verify(service).ajouterMessagePartenaire(42L, VisibiliteMessage.PUBLIC, "Bonjour");
	}

	@Test
	void messageParHtmxEnErreurDonne200AvecLeMessageDansLeFragment() throws Exception {
		doThrow(new DonneeInvalide("Message obligatoire.")).when(service).ajouterMessagePartenaire(42L,
				VisibiliteMessage.PUBLIC, " ");
		when(service.detailPartenaire(42L)).thenReturn(detail(false));
		mvc.perform(post("/42/message").header("HX-Request", "true").param("contenu", " "))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "discussion :: contenu"))
			.andExpect(model().attribute("erreurMessage", "Message obligatoire."))
			.andExpect(model().attribute("brouillon", " "));
	}

	@Test
	void requeteBoostedNEstPasUnFragment() throws Exception {
		mvc.perform(post("/42/message").header("HX-Request", "true").header("HX-Boosted", "true")
			.param("contenu", "Bonjour"))
			.andExpect(status().is3xxRedirection());
	}

	// ---- actions du traitant

	@Test
	void chaqueActionAppelleLeServiceEtRedirige() throws Exception {
		mvc.perform(post("/42/statut").param("statut", "EN_COURS"))
			.andExpect(redirectedUrl("/p/demandes/42?ok=statut"));
		verify(service).changerStatut(42L, StatutDemande.EN_COURS);
		mvc.perform(post("/42/priorite").param("priorite", "URGENTE"))
			.andExpect(redirectedUrl("/p/demandes/42?ok=priorite"));
		verify(service).changerPriorite(42L, PrioriteDemande.URGENTE);
		mvc.perform(post("/42/type").param("type", "DEVIS")).andExpect(redirectedUrl("/p/demandes/42?ok=type"));
		verify(service).changerType(42L, "DEVIS");
		mvc.perform(post("/42/prise-en-charge")).andExpect(redirectedUrl("/p/demandes/42?ok=prise"));
		verify(service).sePrendreEnCharge(42L);
		mvc.perform(post("/42/liberation")).andExpect(redirectedUrl("/p/demandes/42?ok=liberee"));
		verify(service).seLiberer(42L);
		mvc.perform(post("/42/client").param("client", "9")).andExpect(redirectedUrl("/p/demandes/42?ok=client"));
		verify(service).rattacherClient(42L, 9L);
		verifyNoMoreInteractions(service);
	}

	@Test
	void uneValeurInconnueDEnumEstTransmiseNulleAuServiceQuiRefuseNeutre() throws Exception {
		when(service.changerStatut(42L, null)).thenThrow(new DonneeInvalide("Statut invalide."));
		when(service.detailPartenaire(42L)).thenReturn(detail(true));
		mvc.perform(post("/42/statut").param("statut", "PIRATE"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "detail"))
			.andExpect(model().attribute("erreur", "Statut invalide."));
		verify(service).changerStatut(42L, null);
		verify(service, never()).changerStatut(42L, StatutDemande.TERMINEE);
	}

	@Test
	void lesActionsNeLisentJamaisLePartenaireNiLAssigneDeLaRequete() throws Exception {
		mvc.perform(post("/42/prise-en-charge").param("assigne", "77").param("partenaireSocieteId", "999"));
		verify(service).sePrendreEnCharge(42L);
		verifyNoMoreInteractions(service);
	}

	@Test
	void rattacherUnClientInconnuOuMalFormeEstUn404() throws Exception {
		when(service.rattacherClient(eq(42L), any())).thenThrow(new Introuvable());
		mvc.perform(post("/42/client").param("client", "5555")).andExpect(status().isNotFound());
		mvc.perform(post("/42/client").param("client", "abc")).andExpect(status().isNotFound());
		mvc.perform(post("/42/client")).andExpect(status().isNotFound());
	}

	// ---- reprises de la tache 6

	@Test
	void ongletPriveDemandeSansLeDroitDeTraitementRetombeSurPublic() throws Exception {
		doThrow(new DonneeInvalide("Message obligatoire.")).when(service).ajouterMessagePartenaire(42L,
				VisibiliteMessage.PRIVE, "");
		when(service.detailPartenaire(42L)).thenReturn(detail(false));
		mvc.perform(post("/42/message").param("visibilite", "PRIVE").param("contenu", ""))
			.andExpect(status().isOk())
			.andExpect(model().attribute("peutTraiter", false))
			.andExpect(model().attribute("ongletActif", "PUBLIC"));
	}

	@Test
	void messageParHtmxAvecUneErreurDeServiceDonneUnFragmentNeutreEn200() throws Exception {
		for (RuntimeException e : new RuntimeException[] { new AccesRefuse(), new Introuvable(), new ServiceIndisponible(),
				new IllegalStateException("secret interne") }) {
			doThrow(e).when(service).ajouterMessagePartenaire(any(), any(), any());
			MvcResult r = mvc.perform(post("/42/message").header("HX-Request", "true").param("contenu", "x"))
				.andExpect(status().isOk())
				.andExpect(view().name(V + "discussion :: erreur"))
				.andReturn();
			assertThat(r.getModelAndView().getModel().values().toString()).doesNotContain("secret interne");
		}
	}

	@Test
	void messageParHtmxSurIdMalFormeDonneLeFragmentNeutreSansAppelAuService() throws Exception {
		mvc.perform(post("/abc/message").header("HX-Request", "true").param("contenu", "x"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "discussion :: erreur"));
		verifyNoInteractions(service);
	}

	@Test
	void erreurDeServiceSansHtmxOuEnBoostedResteUnePageFixe() throws Exception {
		doThrow(new AccesRefuse()).when(service).ajouterMessagePartenaire(any(), any(), any());
		mvc.perform(post("/42/message").param("contenu", "x")).andExpect(status().isForbidden());
		mvc.perform(post("/42/message").header("HX-Request", "true").header("HX-Boosted", "true").param("contenu", "x"))
			.andExpect(status().isForbidden());
	}

	@Test
	void laPageAfficheeNeDepasseJamaisLeNombreDePages() throws Exception {
		when(service.lister(any())).thenReturn(new PageResultat<>(List.of(), 99, 20, 45));
		Map<String, Object> m = mvc.perform(get("/liste").param("page", "99")).andReturn().getModelAndView().getModel();
		assertThat(m.get("nbPages")).isEqualTo(3L);
		assertThat(m.get("pageAffichee")).isEqualTo(3);
		assertThat(m.get("urlSuivante")).isNull();
		assertThat(m.get("urlPrecedente")).isEqualTo("/p/demandes/liste?page=2");
	}

	@Test
	void fragmentDErreurPartenairePorteUnTexteFixeEtUneAdresseDeRechargement() throws Exception {
		doThrow(new ServiceIndisponible()).when(service).ajouterMessagePartenaire(any(), any(), any());
		MvcResult r = mvc.perform(post("/42/message").header("HX-Request", "true").param("contenu", "x")).andReturn();
		assertThat(r.getModelAndView().getModel().get("texteErreur")).isEqualTo(RequetesDemandes.ENVOI_ECHOUE);
		assertThat(r.getModelAndView().getModel().get("urlRecharger")).isEqualTo("/p/demandes/42");
		MvcResult mal = mvc.perform(post("/abc/message").header("HX-Request", "true").param("contenu", "x")).andReturn();
		assertThat(mal.getModelAndView().getModel()).doesNotContainKey("urlRecharger");
		MvcResult pv = mvc.perform(post("/42;x=1/message").header("HX-Request", "true").param("contenu", "x")).andReturn();
		assertThat(pv.getModelAndView().getModel()).doesNotContainKey("urlRecharger");
	}

	@Test
	void messageEnregistreMaisDiscussionIllisibleDitQueLaDiscussionNEstPasActualisee() throws Exception {
		when(service.detailPartenaire(42L)).thenThrow(new ServiceIndisponible());
		MvcResult r = mvc.perform(post("/42/message").header("HX-Request", "true").param("contenu", "x"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "discussion :: erreur"))
			.andReturn();
		verify(service).ajouterMessagePartenaire(42L, VisibiliteMessage.PUBLIC, "x");
		assertThat(r.getModelAndView().getModel().get("texteErreur")).isEqualTo(RequetesDemandes.ACTUALISATION_ECHOUEE);
	}
}
