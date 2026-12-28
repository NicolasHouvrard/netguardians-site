package com.logicielpourtous.site.plugins.demandes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.logicielpourtous.site.sdk.ConformiteContribution;
import com.logicielpourtous.site.sdk.Emplacements;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Contrôles statiques des gabarits des pages du partenaire (le rendu complet est dans {@link RenduDemandesPartenaireTest}). */
class GabaritsDemandesTest {

	private static String lire(String vue) throws Exception {
		String chemin = "/templates/plugins/demandes/" + vue + ".html";
		try (InputStream in = GabaritsDemandesTest.class.getResourceAsStream(chemin)) {
			assertNotNull(in, chemin + " absent");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "liste", "detail", "nouvelle", "refuse", "introuvable", "erreur", "mes-demandes", "mon-detail",
			"nouvelle-client", "mon-refuse", "mon-introuvable", "mon-erreur" })
	void pageConforme(String vue) throws Exception {
		String html = lire(vue);
		assertTrue(html.contains("layout:decorate=\"~{socle/layout}\""), "doit decorer socle/layout");
		assertTrue(html.contains("layout:fragment=\"contenu\""), "doit remplir le fragment contenu");
		interdits(html);
	}

	@ParameterizedTest
	@ValueSource(strings = { "liste", "detail", "nouvelle", "refuse", "introuvable", "erreur", "discussion", "mes-demandes",
			"mon-detail", "nouvelle-client", "mon-refuse", "mon-introuvable", "mon-erreur", "mon-discussion" })
	void aucunInterditDuSocle(String vue) throws Exception {
		interdits(lire(vue));
	}

	private static void interdits(String html) {
		// memes interdits que les contributions (script, style, couleur en dur, th:utext) ; seul « document complet » est permis aux pages
		List<String> ecarts = ConformiteContribution.violations(html, null)
			.stream()
			.filter(v -> !v.startsWith("Document complet"))
			.toList();
		assertEquals(List.of(), ecarts);
		Matcher m = Pattern.compile("<form\\b[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
		while (m.find()) {
			String f = m.group();
			if (Pattern.compile("(?i)method\\s*=\\s*[\"']?post\\b").matcher(f).find()) {
				assertTrue(f.contains("th:action="), "formulaire POST sans th:action (jeton CSRF) : " + f);
			}
		}
	}

	@Test
	void discussionEstUnFragmentConformeAuContratDesContributions() throws Exception {
		String html = lire("discussion");
		assertEquals(List.of(), ConformiteContribution.violations(html, Emplacements.Type.ONGLETS));
		assertTrue(html.contains("th:fragment=\"contenu\""));
		assertTrue(html.contains("hx-post") && html.contains("th:action"), "hx-post pour le fragment, th:action en secours");
		assertTrue(html.contains("maxlength=\"5000\""));
	}

	// ---- contributions aux ecrans des autres (tache 7)

	@Test
	void bandeauOngletEtWidgetSontConformesAuContratDesContributions() throws Exception {
		assertEquals(List.of(), ConformiteContribution.violations(lire("bandeau"), Emplacements.Type.BANDEAU));
		assertEquals(List.of(), ConformiteContribution.violations(lire("onglet-client"), Emplacements.Type.ONGLETS));
		assertEquals(List.of(), ConformiteContribution.violations(lire("widget"), Emplacements.Type.WIDGETS));
		for (String vue : new String[] { "ext-introuvable", "ext-refuse", "ext-erreur" }) {
			assertEquals(List.of(), ConformiteContribution.violations(lire(vue), null), vue);
		}
	}

	@Test
	void lesContributionsUtilisentLesComposantsDuNoyauEtNeLisentAucunMessage() throws Exception {
		assertTrue(lire("bandeau").contains("composants :: bandeau-element("));
		assertTrue(lire("widget").contains("composants :: carte-widget("));
		assertTrue(lire("widget").contains("composants :: etat-vide("));
		assertTrue(lire("onglet-client").contains("composants :: etat-vide("));
		for (String vue : new String[] { "bandeau", "onglet-client", "widget" }) {
			String html = lire(vue);
			for (String interdit : new String[] { "message", "description", "demandeur", "visibilite", "PRIVE",
					"prive", "assigne", "th:action", "<form", "hx-post" }) {
				assertFalse(html.contains(interdit), vue + " contient " + interdit);
			}
		}
	}

	@Test
	void ledetailAppelleLesTroisEmplacementsAvecLIdentifiantDeLaDemande() throws Exception {
		String html = lire("detail");
		for (String e : new String[] { "bandeau('demande.fiche.bandeau', ${demande.id()})",
				"onglets('demande.fiche.onglets', ${demande.id()})", "boutons('demande.fiche.boutons', ${demande.id()})" }) {
			assertTrue(html.contains(e), e);
		}
	}

	@Test
	void formulaireDeCreationNeLitJamaisLePartenaireNiLesChampsInternes() throws Exception {
		String html = lire("nouvelle");
		for (String interdit : new String[] { "partenaireSocieteId", "assigne", "name=\"statut\"", "name=\"priorite\"",
				"SITE_WEB", "ESPACE_CLIENT" }) {
			assertFalse(html.contains(interdit), interdit);
		}
		assertTrue(html.contains("@{/p/clients/nouveau}"), "lien Creer un client");
		assertTrue(html.contains("th:action=\"@{/p/demandes/nouvelle}\""));
		assertTrue(html.contains("hx-disabled-elt"), "double soumission");
	}

	// ---- accessibilite et double soumission du partenaire (reprises tache 6)

	@Test
	void discussionDuPartenaireOngletsAccessiblesEtAntiDoubleSoumission() throws Exception {
		String html = lire("discussion");
		assertFalse(html.contains("aria-live"), "la zone annoncee ne doit pas etre remplacee par le swap : elle est dans la page");
		assertTrue(lire("detail").contains("<div aria-live=\"polite\">"), "zone de discussion annoncee par la page");
		assertTrue(html.contains("Recharger la page") && html.contains("th:text=\"${texteErreur}\""), "fragment d erreur : texte fixe et lien");
		assertTrue(html.contains("id=\"discussion-onglet-public\"") && html.contains("id=\"discussion-onglet-prive\""));
		assertTrue(html.contains("aria-labelledby"), "panneaux relies a leur onglet");
		assertEquals(2, Pattern.compile("hx-disabled-elt").matcher(html).results().count(), "un par formulaire");
		// role=tabpanel seulement quand il y a des onglets
		Matcher m = Pattern.compile("<div[^>]*role=\"tabpanel\"[^>]*>").matcher(html);
		while (m.find()) {
			assertTrue(m.group().contains("th:if=\"${peutTraiter}\""), "role conditionnel : " + m.group());
		}
		assertTrue(html.contains("th:fragment=\"erreur\""), "fragment d'erreur neutre");
	}

	// ---- pages du client

	private static final String[] CLIENT = { "mes-demandes", "mon-detail", "nouvelle-client", "mon-refuse", "mon-introuvable",
			"mon-erreur", "mon-discussion" };

	@Test
	void lesGabaritsDuClientNeContiennentAucunChampNiLienInterne() throws Exception {
		for (String vue : CLIENT) {
			String html = lire(vue);
			for (String interdit : new String[] { "visibilite", "PRIVE", "prive", "assign", "priorite", "peutTraiter",
					"demandeur", "Note interne", "systeme", "creeParUserId", "clientSocieteId", "partenaireSocieteId",
					"/p/demandes/liste", "/p/demandes/nouvelle", "/p/clients", "ESPACE_CLIENT", "canal" }) {
				assertFalse(html.contains(interdit), vue + " contient " + interdit);
			}
		}
	}

	@Test
	void discussionDuClientEstUnFragmentConformeSansChampDeVisibilite() throws Exception {
		String html = lire("mon-discussion");
		assertEquals(List.of(), ConformiteContribution.violations(html, Emplacements.Type.ONGLETS));
		assertTrue(html.contains("th:fragment=\"contenu\"") && html.contains("th:fragment=\"erreur\""));
		assertTrue(html.contains("hx-post") && html.contains("th:action"), "hx-post pour le fragment, th:action en secours");
		assertTrue(html.contains("maxlength=\"5000\""));
		assertTrue(html.contains("hx-disabled-elt"));
		assertFalse(html.contains("aria-live=\""), "la zone annoncee est dans la page, pas dans le fragment remplace");
		assertTrue(lire("mon-detail").contains("<div aria-live=\"polite\">"));
		assertTrue(html.contains("Recharger la page") && html.contains("th:text=\"${texteErreur}\""));
		assertTrue(html.contains("<label"), "etiquette du champ");
		assertFalse(html.contains("name=\"visibilite\""));
		assertFalse(html.contains("tablist") || html.contains("role=\"tab"), "pas d'onglets cote client");
	}

	@Test
	void formulaireDeCreationDuClientNeLitQueTypeTitreDescription() throws Exception {
		String html = lire("nouvelle-client");
		Matcher m = Pattern.compile("\\bname=\"([^\"]+)\"").matcher(html);
		java.util.Set<String> champs = new java.util.TreeSet<>();
		while (m.find()) {
			champs.add(m.group(1));
		}
		assertEquals(java.util.Set.of("description", "titre", "type"), champs);
		assertTrue(html.contains("th:action=\"@{/p/demandes/mes-demandes/nouvelle}\""));
		assertTrue(html.contains("hx-boost") && html.contains("hx-disabled-elt"));
		assertTrue(html.contains("for=\"titre\"") && html.contains("for=\"description\"") && html.contains("for=\"type\""));
	}

	@Test
	void lePagesDuClientNeNomment_QueDesRoutesDuClient() throws Exception {
		for (String vue : CLIENT) {
			Matcher m = Pattern.compile("@\\{(/p/[^}]*)\\}").matcher(lire(vue));
			while (m.find()) {
				assertTrue(m.group(1).startsWith("/p/demandes/mes-demandes"), vue + " : " + m.group(1));
			}
		}
	}
	// ---- formulaire web public (tache 8)

	@ParameterizedTest
	@ValueSource(strings = { "formulaire", "formulaire-merci", "formulaire-indisponible" })
	void lesGabaritsDuFormulairePublicSontConformesAuContratDesWidgetsPublics(String vue) throws Exception {
		assertEquals(List.of(), ConformiteContribution.violationsWidgetPublic(lire(vue)), vue);
		assertFalse(lire(vue).contains("th:action"), vue);
		assertFalse(lire(vue).contains("th:utext"), vue);
	}

	@Test
	void leFormulairePublicEnvoieParHtmxVersLAdresseDuNoyau() throws Exception {
		String html = lire("formulaire");
		assertTrue(html.contains("th:attr=\"hx-post=${urlEnvoiPublic}\""));
		assertTrue(html.contains("widget-public :: champs"));
		assertTrue(html.contains("hx-swap=\"outerHTML\""));
		assertTrue(html.contains("<form"));
		// la saisie n'est reaffichee que par th:value / th:text (echappes)
		assertFalse(html.contains("[(") || html.contains("th:inline"), "pas d'ecriture brute");
	}

}
