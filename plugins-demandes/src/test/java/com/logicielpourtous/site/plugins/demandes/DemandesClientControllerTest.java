package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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

import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationClient;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeClientVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DetailClient;
import com.logicielpourtous.site.plugins.demandes.DemandeService.MessageClientVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.View;
import org.springframework.web.servlet.view.RedirectView;

/**
 * Pages du CLIENT : le service est SIMULE (les règles de sécurité sont testées dans {@link DemandeServiceTest}). Ici on
 * vérifie que le contrôleur délègue au service (chemin « client » uniquement), traduit ses exceptions en pages fixes et
 * ne lit jamais ni société, ni partenaire, ni visibilité dans la requête.
 */
class DemandesClientControllerTest {

	private static final String V = "plugins/demandes/";
	private static final String BASE = "/p/demandes/mes-demandes";

	private DemandeService service;
	private MockMvc mvc;

	@BeforeEach
	void preparer() {
		service = mock(DemandeService.class);
		View vide = (m, rq, rs) -> {
		};
		mvc = MockMvcBuilders.standaloneSetup(new DemandesClientController(service))
			.setViewResolvers((nom, loc) -> nom.startsWith("redirect:") ? new RedirectView(nom.substring(9)) : vide)
			.build();
	}

	private static DemandeClientVue demande(StatutDemande statut) {
		return new DemandeClientVue(42L, "D-2026-000042", "Titre", "Description", "ASSISTANCE", statut,
				Instant.parse("2026-12-01T10:00:00Z"), Instant.parse("2026-12-01T10:00:00Z"));
	}

	private static DetailClient detail(StatutDemande statut) {
		return new DetailClient(demande(statut),
				List.of(new MessageClientVue(1L, "Client", "Bonjour", Instant.parse("2026-12-01T10:05:00Z"), true),
						new MessageClientVue(2L, "Partenaire", "Reçu", Instant.parse("2026-12-01T10:06:00Z"), false)));
	}

	private void sansDroit() {
		AccesRefuse refus = new AccesRefuse();
		when(service.listerPourClient(anyInt(), anyInt())).thenThrow(refus);
		when(service.detailClient(any())).thenThrow(refus);
		when(service.creerParClient(any())).thenThrow(refus);
		doThrow(refus).when(service).exigerDroitClient();
		doThrow(refus).when(service).ajouterMessageClient(any(), any());
	}

	// ---- 403

	@Test
	void sansDroitClientToutesLesRoutesDonnent403APageFixe() throws Exception {
		sansDroit();
		for (var requete : List.of(get("/mes-demandes"), get("/mes-demandes/42"), get("/mes-demandes/nouvelle"),
				post("/mes-demandes/nouvelle").param("titre", "x"), post("/mes-demandes/42/message").param("contenu", "x"))) {
			MvcResult r = mvc.perform(requete).andExpect(status().isForbidden()).andReturn();
			assertThat(r.getModelAndView().getViewName()).isEqualTo(V + "mon-refuse");
			assertThat(r.getModelAndView().getModel()).doesNotContainKey("exception");
		}
	}

	// ---- 404 identique

	@Test
	void introuvableSimuleEtIdentifiantsMalFormesDonnentLaMemeReponse404SansRegleProprePourLeClient() throws Exception {
		when(service.detailClient(7L)).thenThrow(new Introuvable());
		when(service.detailClient(8L)).thenThrow(new Introuvable());
		MvcResult inconnue = mvc.perform(get("/mes-demandes/7")).andExpect(status().isNotFound()).andReturn();
		MvcResult autre = mvc.perform(get("/mes-demandes/8")).andExpect(status().isNotFound()).andReturn();
		assertThat(inconnue.getModelAndView().getViewName()).isEqualTo(V + "mon-introuvable");
		assertThat(autre.getModelAndView().getViewName()).isEqualTo(V + "mon-introuvable");
		assertThat(autre.getModelAndView().getModel().keySet()).isEqualTo(inconnue.getModelAndView().getModel().keySet());
		assertThat(autre.getModelAndView().getModel().get("titre"))
			.isEqualTo(inconnue.getModelAndView().getModel().get("titre"));
		for (String id : new String[] { "abc", "1234567890123456", "-1", "1.5", "42;jsessionid=x" }) {
			MvcResult r = mvc.perform(get("/mes-demandes/" + id)).andExpect(status().isNotFound()).andReturn();
			assertThat(r.getModelAndView().getViewName()).isEqualTo(V + "mon-introuvable");
			assertThat(r.getModelAndView().getModel().get("titre"))
				.isEqualTo(inconnue.getModelAndView().getModel().get("titre"));
		}
		verify(service, never()).detailClient(42L);
		verify(service, never()).detailClient(1234567890123456L);
	}

	@Test
	void unMessageSurUneDemandeMalFormeeOuInconnueDonneLe404SansAppelAuService() throws Exception {
		for (String chemin : new String[] { "abc/message", "42;x=1/message", "-3/message" }) {
			mvc.perform(post("/mes-demandes/" + chemin).param("contenu", "x"))
				.andExpect(status().isNotFound())
				.andExpect(view().name(V + "mon-introuvable"));
		}
		verifyNoInteractions(service);
		doThrow(new Introuvable()).when(service).ajouterMessageClient(eq7(), any());
		mvc.perform(post("/mes-demandes/7/message").param("contenu", "x"))
			.andExpect(status().isNotFound())
			.andExpect(view().name(V + "mon-introuvable"));
	}

	private static Long eq7() {
		return org.mockito.ArgumentMatchers.eq(7L);
	}

	// ---- liste

	@Test
	void listeAppelleLeServiceAvecUnePaginationBorneeEtNeLitJamaisSocieteNiPartenaire() throws Exception {
		when(service.listerPourClient(anyInt(), anyInt()))
			.thenReturn(new PageResultat<>(List.of(demande(StatutDemande.NOUVELLE)), 0, 20, 1));
		mvc.perform(get("/mes-demandes").param("societeId", "999").param("partenaire", "999")
			.param("client", "999").param("clientSocieteId", "999"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "mes-demandes"))
			.andExpect(model().attributeExists("lignes", "colonnes", "titre"))
			.andExpect(model().attribute("moduleActif", "demandes"));
		verify(service).listerPourClient(0, 20);
		verifyNoMoreInteractions(service);
	}

	@Test
	void listeBornePageEtTailleEtIgnoreLesValeursAberrantes() throws Exception {
		when(service.listerPourClient(anyInt(), anyInt())).thenReturn(new PageResultat<>(List.of(), 0, 20, 0));
		mvc.perform(get("/mes-demandes").param("page", "3").param("taille", "500")).andExpect(status().isOk());
		mvc.perform(get("/mes-demandes").param("page", "-4").param("taille", "0")).andExpect(status().isOk());
		mvc.perform(get("/mes-demandes").param("page", "99999999999999999999").param("taille", "x"))
			.andExpect(status().isOk());
		ArgumentCaptor<Integer> p = ArgumentCaptor.forClass(Integer.class);
		ArgumentCaptor<Integer> t = ArgumentCaptor.forClass(Integer.class);
		verify(service, times(3)).listerPourClient(p.capture(), t.capture());
		assertThat(p.getAllValues()).containsExactly(3, 0, 0);
		assertThat(t.getAllValues()).containsExactly(50, 20, 20);
	}

	@Test
	void pageSuivanteEtPrecedenteSontBorneesEtLaPageAfficheeNeDepasseJamaisLeTotal() throws Exception {
		when(service.listerPourClient(anyInt(), anyInt()))
			.thenReturn(new PageResultat<>(List.of(demande(StatutDemande.NOUVELLE)), 1, 20, 45));
		Map<String, Object> m = mvc.perform(get("/mes-demandes").param("page", "1")).andReturn().getModelAndView()
			.getModel();
		assertThat(m.get("urlSuivante")).isEqualTo(BASE + "?page=2");
		assertThat(m.get("urlPrecedente")).isEqualTo(BASE);
		assertThat(m.get("pageAffichee")).isEqualTo(2);
		assertThat(m.get("nbPages")).isEqualTo(3L);
		// page hors bornes : le service renvoie une page vide mais le total reste 45
		when(service.listerPourClient(anyInt(), anyInt())).thenReturn(new PageResultat<>(List.of(), 99, 20, 45));
		m = mvc.perform(get("/mes-demandes").param("page", "99")).andReturn().getModelAndView().getModel();
		assertThat(m.get("pageAffichee")).isEqualTo(3);
		assertThat(m.get("urlSuivante")).isNull();
		assertThat(m.get("urlPrecedente")).isEqualTo(BASE + "?page=2");
	}

	// ---- detail

	@Test
	void detailDonneLesVuesClientEtUneListeBlanchePourLeSucces() throws Exception {
		when(service.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		mvc.perform(get("/mes-demandes/42").param("ok", "message"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "mon-detail"))
			.andExpect(model().attributeExists("demande", "messages", "succes"))
			.andExpect(model().attribute("moduleActif", "demandes"));
		mvc.perform(get("/mes-demandes/42").param("ok", "<script>")).andExpect(model().attributeDoesNotExist("succes"));
		mvc.perform(get("/mes-demandes/42").param("ok", "statut")).andExpect(model().attributeDoesNotExist("succes"));
	}

	@Test
	void detailNeContientQueDesVuesClientEtDesTextesPreparesJamaisDeVisibiliteNiDAssigne() throws Exception {
		when(service.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		Map<String, Object> m = mvc.perform(get("/mes-demandes/42")).andReturn().getModelAndView().getModel();
		assertThat(m.get("demande")).isInstanceOf(DemandeClientVue.class);
		assertThat(m.keySet()).noneMatch(k -> k.toLowerCase().contains("prive") || k.toLowerCase().contains("assign")
				|| k.toLowerCase().contains("priorite") || k.toLowerCase().contains("partenaire"));
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> messages = (List<Map<String, Object>>) m.get("messages");
		assertThat(messages).hasSize(2);
		for (Map<String, Object> e : messages) {
			assertThat(e.keySet()).containsExactlyInAnyOrder("auteur", "moi", "lignes", "date");
		}
		assertThat(messages.get(0).get("auteur")).isEqualTo("Vous");
		assertThat(messages.get(1).get("auteur")).isEqualTo("Partenaire");
	}

	// ---- creation

	@Test
	void formulaireDeCreationVerifieLeDroitClientParLeService() throws Exception {
		mvc.perform(get("/mes-demandes/nouvelle").param("partenaire", "999").param("canal", "TELEPHONE"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "nouvelle-client"))
			.andExpect(model().attributeExists("saisie", "types"));
		verify(service).exigerDroitClient();
		verifyNoMoreInteractions(service);
	}

	@Test
	void creationValideNeTransmetQueTypeTitreEtDescriptionPuisRedirige() throws Exception {
		when(service.creerParClient(any())).thenReturn(demande(StatutDemande.NOUVELLE));
		mvc.perform(post("/mes-demandes/nouvelle")
			.param("type", "DEVIS")
			.param("titre", "Imprimante")
			.param("description", "Elle ne répond plus")
			.param("partenaireSocieteId", "999")
			.param("societeId", "999")
			.param("clientSocieteId", "999")
			.param("canal", "TELEPHONE")
			.param("statut", "TERMINEE")
			.param("priorite", "URGENTE")
			.param("assigne", "77")
			.param("visibilite", "PRIVE"))
			.andExpect(status().is3xxRedirection())
			.andExpect(redirectedUrl(BASE + "/42?ok=creee"));
		ArgumentCaptor<CreationClient> c = ArgumentCaptor.forClass(CreationClient.class);
		verify(service).creerParClient(c.capture());
		assertThat(c.getValue()).isEqualTo(new CreationClient("DEVIS", "Imprimante", "Elle ne répond plus"));
		verifyNoMoreInteractions(service);
	}

	@Test
	void creationInvalideReafficheLaSaisieAvecUnMessageNeutreEnReponse200() throws Exception {
		when(service.creerParClient(any())).thenThrow(new DonneeInvalide("Titre obligatoire."));
		MvcResult r = mvc.perform(post("/mes-demandes/nouvelle").param("titre", "").param("description", "<script>x</script>")
			.param("type", "PIRATE"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "nouvelle-client"))
			.andExpect(model().attribute("erreur", "Titre obligatoire."))
			.andReturn();
		@SuppressWarnings("unchecked")
		Map<String, String> saisie = (Map<String, String>) r.getModelAndView().getModel().get("saisie");
		assertThat(saisie.get("description")).isEqualTo("<script>x</script>");
		assertThat(r.getModelAndView().getModel().get("erreur").toString()).doesNotContain("<script>");
		ArgumentCaptor<CreationClient> c = ArgumentCaptor.forClass(CreationClient.class);
		verify(service).creerParClient(c.capture());
		assertThat(c.getValue().type()).isEqualTo("PIRATE");
	}

	// ---- messages

	@Test
	void messageAppelleUniquementLeCheminClientEtUnChampVisibiliteForgeEstIgnore() throws Exception {
		mvc.perform(post("/mes-demandes/42/message").param("contenu", "Bonjour").param("visibilite", "PRIVE")
			.param("auteur", "Partenaire").param("partenaire", "999"))
			.andExpect(status().is3xxRedirection())
			.andExpect(redirectedUrl(BASE + "/42?ok=message"));
		verify(service).ajouterMessageClient(42L, "Bonjour");
		verifyNoMoreInteractions(service);
		verify(service, never()).ajouterMessagePartenaire(anyLong(), any(), any());
	}

	@Test
	void messageRefuseParLeServiceReafficheLePageAvecLeBrouillon() throws Exception {
		doThrow(new DonneeInvalide("Message obligatoire.")).when(service).ajouterMessageClient(42L, "");
		when(service.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		mvc.perform(post("/mes-demandes/42/message").param("contenu", ""))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "mon-detail"))
			.andExpect(model().attribute("erreurMessage", "Message obligatoire."))
			.andExpect(model().attribute("brouillon", ""));
	}

	@Test
	void messageSurDemandeAnnuleeDonneUnRefusNeutreEn200() throws Exception {
		doThrow(new DonneeInvalide("Cette demande est annulée : aucun message ne peut y être ajouté."))
			.when(service).ajouterMessageClient(42L, "x");
		when(service.detailClient(42L)).thenReturn(detail(StatutDemande.ANNULEE));
		mvc.perform(post("/mes-demandes/42/message").param("contenu", "x"))
			.andExpect(status().isOk())
			.andExpect(model().attributeExists("erreurMessage"));
	}

	@Test
	void messageParHtmxRenvoieLeFragmentDeDiscussion() throws Exception {
		when(service.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		mvc.perform(post("/mes-demandes/42/message").header("HX-Request", "true").param("contenu", "Bonjour"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "mon-discussion :: contenu"))
			.andExpect(model().attributeExists("demande", "messages"));
		verify(service).ajouterMessageClient(42L, "Bonjour");
	}

	@Test
	void messageParHtmxEnErreurDonne200AvecLeMessageDansLeFragment() throws Exception {
		doThrow(new DonneeInvalide("Message obligatoire.")).when(service).ajouterMessageClient(42L, " ");
		when(service.detailClient(42L)).thenReturn(detail(StatutDemande.EN_COURS));
		mvc.perform(post("/mes-demandes/42/message").header("HX-Request", "true").param("contenu", " "))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "mon-discussion :: contenu"))
			.andExpect(model().attribute("erreurMessage", "Message obligatoire."))
			.andExpect(model().attribute("brouillon", " "));
	}

	@Test
	void messageParHtmxAvecUneErreurDeServiceDonneUnFragmentNeutreEn200() throws Exception {
		for (RuntimeException e : new RuntimeException[] { new AccesRefuse(), new Introuvable(), new ServiceIndisponible(),
				new IllegalStateException("secret interne") }) {
			service = mock(DemandeService.class);
			View vide = (m, rq, rs) -> {
			};
			mvc = MockMvcBuilders.standaloneSetup(new DemandesClientController(service))
				.setViewResolvers((nom, loc) -> vide)
				.build();
			doThrow(e).when(service).ajouterMessageClient(any(), any());
			MvcResult r = mvc.perform(post("/mes-demandes/42/message").header("HX-Request", "true").param("contenu", "x"))
				.andExpect(status().isOk())
				.andExpect(view().name(V + "mon-discussion :: erreur"))
				.andReturn();
			assertThat(r.getModelAndView().getModel().values().toString()).doesNotContain("secret interne");
		}
	}

	@Test
	void messageParHtmxSurIdMalFormeDonneLeFragmentNeutreSansAppelAuService() throws Exception {
		mvc.perform(post("/mes-demandes/abc/message").header("HX-Request", "true").param("contenu", "x"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "mon-discussion :: erreur"));
		verifyNoInteractions(service);
	}

	@Test
	void requeteBoostedNEstPasUnFragmentEtLesErreursRestentDesPagesFixes() throws Exception {
		mvc.perform(post("/mes-demandes/42/message").header("HX-Request", "true").header("HX-Boosted", "true")
			.param("contenu", "Bonjour"))
			.andExpect(status().is3xxRedirection());
		doThrow(new AccesRefuse()).when(service).ajouterMessageClient(43L, "x");
		mvc.perform(post("/mes-demandes/43/message").header("HX-Request", "true").header("HX-Boosted", "true")
			.param("contenu", "x"))
			.andExpect(status().isForbidden())
			.andExpect(view().name(V + "mon-refuse"));
	}

	@Test
	void fragmentDErreurPorteUnTexteFixeEtUneAdresseDeRechargementBatieSurLIdentifiantValide() throws Exception {
		doThrow(new ServiceIndisponible()).when(service).ajouterMessageClient(any(), any());
		MvcResult r = mvc.perform(post("/mes-demandes/42/message").header("HX-Request", "true").param("contenu", "x"))
			.andReturn();
		assertThat(r.getModelAndView().getModel().get("texteErreur")).isEqualTo(RequetesDemandes.ENVOI_ECHOUE);
		assertThat(r.getModelAndView().getModel().get("urlRecharger")).isEqualTo(BASE + "/42");
		MvcResult mal = mvc.perform(post("/mes-demandes/abc/message").header("HX-Request", "true").param("contenu", "x"))
			.andReturn();
		assertThat(mal.getModelAndView().getModel().get("texteErreur")).isEqualTo(RequetesDemandes.ENVOI_ECHOUE);
		assertThat(mal.getModelAndView().getModel()).doesNotContainKey("urlRecharger");
		MvcResult pv = mvc.perform(post("/mes-demandes/42;x=1/message").header("HX-Request", "true").param("contenu", "x"))
			.andReturn();
		assertThat(pv.getModelAndView().getModel()).doesNotContainKey("urlRecharger");
	}

	@Test
	void messageEnregistreMaisDiscussionIllisibleDitQueLaDiscussionNEstPasActualiseeEtNonQueLEnvoiEchoue() throws Exception {
		when(service.detailClient(42L)).thenThrow(new ServiceIndisponible());
		MvcResult r = mvc.perform(post("/mes-demandes/42/message").header("HX-Request", "true").param("contenu", "x"))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "mon-discussion :: erreur"))
			.andReturn();
		verify(service).ajouterMessageClient(42L, "x");
		assertThat(r.getModelAndView().getModel().get("texteErreur")).isEqualTo(RequetesDemandes.ACTUALISATION_ECHOUEE);
		assertThat(RequetesDemandes.ACTUALISATION_ECHOUEE).isEqualTo("La discussion n'a pas pu être actualisée. Rechargez la page.");
	}

	@Test
	void messageRefuseParValidationPuisDiscussionIllisibleResteUnEchecDEnvoi() throws Exception {
		doThrow(new DonneeInvalide("Message obligatoire.")).when(service).ajouterMessageClient(42L, "");
		when(service.detailClient(42L)).thenThrow(new ServiceIndisponible());
		MvcResult r = mvc.perform(post("/mes-demandes/42/message").header("HX-Request", "true").param("contenu", ""))
			.andReturn();
		assertThat(r.getModelAndView().getModel().get("texteErreur")).isEqualTo(RequetesDemandes.ENVOI_ECHOUE);
	}

	// ---- erreurs

	@Test
	void serviceIndisponibleEtErreurInattendueDonnentDesPagesFixes() throws Exception {
		when(service.detailClient(42L)).thenThrow(new ServiceIndisponible());
		mvc.perform(get("/mes-demandes/42")).andExpect(status().isServiceUnavailable()).andExpect(view().name(V + "mon-erreur"));
		when(service.detailClient(43L)).thenThrow(new IllegalStateException("secret interne"));
		MvcResult r = mvc.perform(get("/mes-demandes/43")).andExpect(status().isInternalServerError()).andReturn();
		assertThat(r.getModelAndView().getViewName()).isEqualTo(V + "mon-erreur");
		assertThat(r.getModelAndView().getModel().values().toString()).doesNotContain("secret interne");
	}
}
