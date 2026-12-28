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
	@ValueSource(strings = { "liste", "detail", "nouvelle", "refuse", "introuvable", "erreur" })
	void pageConforme(String vue) throws Exception {
		String html = lire(vue);
		assertTrue(html.contains("layout:decorate=\"~{socle/layout}\""), "doit decorer socle/layout");
		assertTrue(html.contains("layout:fragment=\"contenu\""), "doit remplir le fragment contenu");
		interdits(html);
	}

	@ParameterizedTest
	@ValueSource(strings = { "liste", "detail", "nouvelle", "refuse", "introuvable", "erreur", "discussion" })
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
	}
}
