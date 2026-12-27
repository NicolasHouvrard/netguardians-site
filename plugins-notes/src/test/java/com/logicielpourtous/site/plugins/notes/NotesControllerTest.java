package com.logicielpourtous.site.plugins.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ClientResume;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheClient;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.View;

class NotesControllerTest {

	private static final String V = "plugins/notes/";
	private static final long USER = 11L;
	private static final long MOI = 5L;

	private IdentiteContrat identite;
	private AnnuaireClientsContrat annuaire;
	private NotesStockage stockage;
	private MockMvc mvc;

	@BeforeEach
	void preparer() {
		identite = mock(IdentiteContrat.class);
		annuaire = mock(AnnuaireClientsContrat.class);
		stockage = new NotesStockage();
		when(identite.courante()).thenReturn(new IdentiteCourante(USER, Set.of("PARTENAIRE"), MOI, 1L, null));
		when(annuaire.autorise(anyLong(), anyLong(), anyString())).thenReturn(true);
		when(annuaire.fiche(9L)).thenReturn(Optional.of(fiche(9L, MOI)));
		when(annuaire.fiche(8L)).thenReturn(Optional.of(fiche(8L, 999L)));
		when(annuaire.fiche(7L)).thenReturn(Optional.empty());
		View vide = (m, rq, rs) -> {
		};
		mvc = MockMvcBuilders.standaloneSetup(new NotesController(identite, annuaire, stockage))
			.setViewResolvers((nom, loc) -> vide)
			.build();
	}

	private static FicheClient fiche(long id, long partenaire) {
		return new FicheClient(new ClientResume(id, "732829320", "FR44732829320", "PARTENAIRE", "Acme"), partenaire,
				List.of());
	}

	private static MockHttpServletRequestBuilder htmx(MockHttpServletRequestBuilder r) {
		return r.header("HX-Request", "true");
	}

	@Test
	void sansDroitOuSansIdentite403SansLecture() throws Exception {
		when(annuaire.autorise(anyLong(), anyLong(), anyString())).thenReturn(false);
		for (String chemin : new String[] { "/bandeau/9", "/onglet/9", "/widget" }) {
			mvc.perform(htmx(get(chemin))).andExpect(status().isForbidden()).andExpect(view().name(V + "refuse"));
		}
		mvc.perform(htmx(post("/onglet/9").param("texte", "x"))).andExpect(status().isForbidden());
		verify(annuaire, never()).fiche(anyLong());
		assertEquals(0, stockage.total(MOI, USER));

		when(identite.courante()).thenReturn(new IdentiteCourante(USER, Set.of(), null, 1L, null));
		mvc.perform(htmx(get("/widget"))).andExpect(status().isForbidden());
		when(identite.courante()).thenReturn(new IdentiteCourante(null, Set.of(), MOI, 1L, null));
		mvc.perform(htmx(get("/widget"))).andExpect(status().isForbidden());
		when(identite.courante()).thenReturn(null);
		mvc.perform(htmx(get("/widget"))).andExpect(status().isForbidden());
		when(identite.courante()).thenThrow(new IllegalStateException("pas de session"));
		mvc.perform(htmx(get("/widget"))).andExpect(status().isForbidden());
	}

	@Test
	void ledroitEstVerifieSurLaSocieteDuPartenaire() throws Exception {
		mvc.perform(htmx(get("/bandeau/9"))).andExpect(status().isOk());
		verify(annuaire).autorise(USER, MOI, "notes.lire");
	}

	@Test
	void clientAutrePartenaireEtClientInconnuDonnentLaMemeReponse404() throws Exception {
		for (String chemin : new String[] { "/bandeau/", "/onglet/" }) {
			MvcResult autre = mvc.perform(htmx(get(chemin + "8"))).andExpect(status().isNotFound()).andReturn();
			MvcResult inconnu = mvc.perform(htmx(get(chemin + "7"))).andExpect(status().isNotFound()).andReturn();
			assertEquals(V + "introuvable", autre.getModelAndView().getViewName());
			assertEquals(autre.getModelAndView().getViewName(), inconnu.getModelAndView().getViewName());
			assertEquals(autre.getModelAndView().getModel(), inconnu.getModelAndView().getModel());
		}
		mvc.perform(htmx(post("/onglet/8").param("texte", "x"))).andExpect(status().isNotFound());
		assertEquals(0, stockage.total(MOI, USER));
	}

	@Test
	void identifiantMalFormeOuAvecParametreDeCheminDonne404() throws Exception {
		mvc.perform(htmx(get("/bandeau/abc"))).andExpect(status().isNotFound());
		mvc.perform(htmx(get("/bandeau/1234567890123456"))).andExpect(status().isNotFound());
		mvc.perform(htmx(get("/bandeau/9;x=1"))).andExpect(status().isNotFound());
		verify(annuaire, never()).fiche(9L);
	}

	@Test
	void requeteNonHtmxOrdinaireDonne404() throws Exception {
		mvc.perform(get("/bandeau/9")).andExpect(status().isNotFound());
		mvc.perform(get("/onglet/9")).andExpect(status().isNotFound());
		mvc.perform(get("/widget")).andExpect(status().isNotFound());
		mvc.perform(post("/onglet/9").param("texte", "x")).andExpect(status().isNotFound());
		mvc.perform(htmx(get("/bandeau/9")).header("HX-Boosted", "true")).andExpect(status().isNotFound());
		mvc.perform(htmx(get("/widget")).header("HX-History-Restore-Request", "true")).andExpect(status().isNotFound());
		assertEquals(0, stockage.total(MOI, USER));
	}

	@Test
	void postValideAjouteEtRenvoieLePanneau() throws Exception {
		mvc.perform(htmx(post("/onglet/9").param("texte", "Premiere note")))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "onglet :: contenu"))
			.andExpect(model().attribute("notes", List.of("Premiere note")))
			.andExpect(model().attribute("id", 9L));
		assertEquals(List.of("Premiere note"), stockage.lister(MOI, USER, 9L));
		// le bandeau montre le nombre de notes de ce client pour cet utilisateur
		mvc.perform(htmx(get("/bandeau/9")))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "bandeau :: contenu"))
			.andExpect(model().attribute("nombre", 1))
			.andExpect(model().attributeDoesNotExist("lien"));
	}

	@Test
	void texteDe501CaracteresOuVideRefuse() throws Exception {
		mvc.perform(htmx(post("/onglet/9").param("texte", "a".repeat(501))))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "onglet :: contenu"))
			.andExpect(model().attributeExists("erreur"));
		mvc.perform(htmx(post("/onglet/9").param("texte", "   ")))
			.andExpect(status().isOk())
			.andExpect(model().attributeExists("erreur"));
		mvc.perform(htmx(post("/onglet/9"))).andExpect(status().isOk()).andExpect(model().attributeExists("erreur"));
		assertEquals(0, stockage.total(MOI, USER));
		mvc.perform(htmx(post("/onglet/9").param("texte", "a".repeat(500)))).andExpect(status().isOk());
		assertEquals(1, stockage.total(MOI, USER));
	}

	@Test
	void la51eNoteEstRefusee() throws Exception {
		for (int i = 0; i < 50; i++) {
			mvc.perform(htmx(post("/onglet/9").param("texte", "n" + i))).andExpect(status().isOk());
		}
		mvc.perform(htmx(post("/onglet/9").param("texte", "de trop")))
			.andExpect(status().isOk())
			.andExpect(model().attributeExists("erreur"));
		assertEquals(50, stockage.lister(MOI, USER, 9L).size());
	}

	@Test
	void noteHostileEstGardeeBruteDansLeModeleEtRenduEchappeParLeGabarit() throws Exception {
		mvc.perform(htmx(post("/onglet/9").param("texte", "<script>x</script>"))).andExpect(status().isOk());
		MvcResult r = mvc.perform(htmx(get("/onglet/9"))).andExpect(status().isOk()).andReturn();
		assertEquals(List.of("<script>x</script>"), r.getModelAndView().getModel().get("notes"));
	}

	@Test
	void widgetListeLes5DernieresNotesDeLUtilisateurToutesSocietesConfondues() throws Exception {
		stockage.ajouter(MOI, USER, 9L, "a");
		stockage.ajouter(MOI, USER, 3L, "b");
		stockage.ajouter(MOI, USER, 9L, "c");
		stockage.ajouter(MOI, USER, 4L, "d");
		stockage.ajouter(MOI, USER, 3L, "e");
		stockage.ajouter(MOI, USER, 9L, "f");
		stockage.ajouter(MOI, USER + 1, 9L, "autre utilisateur");
		stockage.ajouter(999L, USER, 9L, "autre partenaire");
		MvcResult r = mvc.perform(htmx(get("/widget")))
			.andExpect(status().isOk())
			.andExpect(view().name(V + "widget :: contenu"))
			.andReturn();
		assertEquals(List.of("f", "e", "d", "c", "b"), r.getModelAndView().getModel().get("notes"));
		assertTrue(r.getModelAndView().getModel().containsKey("total"));
		verify(annuaire, never()).fiche(anyLong());
	}

	@Test
	void unUtilisateurNePeutCreerQue20ClesEtLesAutresRestentServis() throws Exception {
		for (long client = 1; client <= 20; client++) {
			stockage.ajouter(MOI, USER, client, "n");
		}
		when(annuaire.fiche(21L)).thenReturn(Optional.of(fiche(21L, MOI)));
		mvc.perform(htmx(post("/onglet/21").param("texte", "21e cle")))
			.andExpect(status().isOk())
			.andExpect(model().attributeExists("erreur"));
		assertEquals(List.of(), stockage.lister(MOI, USER, 21L));
		mvc.perform(htmx(post("/onglet/9").param("texte", "ok"))).andExpect(status().isOk());
		// un autre utilisateur peut encore ajouter
		assertTrue(stockage.ajouter(MOI, USER + 1, 21L, "autre"));
	}
}
