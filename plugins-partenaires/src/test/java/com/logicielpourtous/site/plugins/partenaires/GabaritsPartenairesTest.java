package com.logicielpourtous.site.plugins.partenaires;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import com.logicielpourtous.site.sdk.ConformiteContribution;
import com.logicielpourtous.site.sdk.Emplacements;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Controles statiques des gabarits livres dans le jar du plugin. */
class GabaritsPartenairesTest {

	@ParameterizedTest
	@ValueSource(strings = { "liste", "client-form", "modele", "refuse", "erreur", "clients", "convertir", "convertir-refuse" })
	void gabaritConforme(String vue) throws Exception {
		String chemin = "/templates/plugins/partenaires/" + vue + ".html";
		String html;
		try (InputStream in = getClass().getResourceAsStream(chemin)) {
			assertNotNull(in, chemin + " absent");
			html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		assertTrue(html.contains("layout:decorate=\"~{socle/layout}\""), "doit decorer socle/layout");
		assertTrue(html.contains("layout:fragment=\"contenu\""), "doit remplir le fragment contenu");
		assertFalse(html.contains("th:utext"), "th:utext interdit");
		assertFalse(html.toLowerCase().contains("<script"), "pas de script");
		Matcher m = Pattern.compile("<form\\b[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
		while (m.find()) {
			String f = m.group();
			if (Pattern.compile("(?i)method\\s*=\\s*[\"']?post\\b").matcher(f).find()) {
				assertTrue(f.contains("th:action="), "formulaire POST sans th:action : " + f);
			}
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "client-form" })
	void champSirenAssezLongPourLesEspaces(String vue) throws Exception {
		try (InputStream in = getClass().getResourceAsStream("/templates/plugins/partenaires/" + vue + ".html")) {
			String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			Matcher m = Pattern.compile("<input[^>]*id=\"siren\"[^>]*>").matcher(html);
			assertTrue(m.find());
			assertFalse(m.group().contains("maxlength=\"9\""), "maxlength=9 tronque un SIREN saisi avec espaces");
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "client-form" })
	void formulairesAfficheLesErreursParChamp(String vue) throws Exception {
		try (InputStream in = getClass().getResourceAsStream("/templates/plugins/partenaires/" + vue + ".html")) {
			String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			assertTrue(html.contains("erreursChamps"));
			assertTrue(html.contains("invalid-feedback"));
			assertTrue(html.contains("is-invalid"));
			assertTrue(html.contains("th:text=\"${erreursChamps['siren']}\""));
			for (String champ : new String[] { "email", "nom" }) {
				assertTrue(html.contains("erreursChamps['" + champ + "']"), champ);
			}
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "clients" })
	void clientsAfficheLesChampsParThText(String vue) throws Exception {
		try (InputStream in = getClass().getResourceAsStream("/templates/plugins/partenaires/" + vue + ".html")) {
			String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			for (String champ : new String[] { "raisonSociale", "siren", "origine", "depuis" }) {
				assertTrue(html.contains(champ + "()"), champ);
			}
			assertTrue(html.contains("Aucun client pour ce partenaire"));
			assertTrue(html.contains("/clients/nouveau"));
		}
	}

	@Test
	void listeAUnLienClientsParLigne() throws Exception {
		try (InputStream in = getClass().getResourceAsStream("/templates/plugins/partenaires/liste.html")) {
			String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			assertTrue(html.contains("/clients(id="));
			assertTrue(html.contains(">Clients<"));
		}
	}

	private static String lire(String vue) throws Exception {
		try (InputStream in = GabaritsPartenairesTest.class.getResourceAsStream("/templates/plugins/partenaires/" + vue + ".html")) {
			assertNotNull(in, vue + " absent");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	@Test
	void leFormulaireDeCreationIsoleeEstSupprimeEtPlusAucunLienNyMene() throws Exception {
		assertNull(GabaritsPartenairesTest.class.getResource("/templates/plugins/partenaires/partenaire-form.html"));
		for (String vue : new String[] { "liste", "clients", "client-form", "modele", "refuse", "erreur", "convertir", "convertir-refuse" }) {
			assertFalse(lire(vue).contains("/p/partenaires/nouveau"), vue);
			assertFalse(lire(vue).contains("Créer un partenaire"), vue);
		}
	}

	@Test
	void laListeExpliqueLaConversionEtPorteUnInterrupteurParPartenaire() throws Exception {
		String html = lire("liste");
		assertTrue(html.contains("En faire un partenaire"), "texte d'aide : la fiche client propose la conversion");
		assertTrue(html.contains("peutCreerPartenaires()"));
		assertTrue(html.contains("/creation(id=${p.societeId()})"));
		assertTrue(html.contains("name=\"autoriser\""));
		assertTrue(html.contains("th:unless=\"${p.racine()}\""), "pas de bouton Retirer sur la ligne de la racine");
		assertFalse(html.contains("th:utext"));
	}

	@Test
	void leBoutonEstUnFragmentConformeAuContratDesContributions() throws Exception {
		String html = lire("ext-bouton");
		assertEquals(List.of(), ConformiteContribution.violations(html, Emplacements.Type.BOUTONS));
		for (String vue : new String[] { "ext-introuvable", "ext-refuse" }) {
			assertEquals(List.of(), ConformiteContribution.violations(lire(vue), null), vue);
		}
	}

	@Test
	void laPageDeConversionPostParThActionEtSansChampDePartenaire() throws Exception {
		String html = lire("convertir");
		assertTrue(html.contains("th:action=\"@{/p/partenaires/convertir/{id}(id=${clientId})}\""));
		for (String champ : new String[] { "email", "raisonSociale" }) {
			assertTrue(html.contains("name=\"" + champ + "\""), champ);
		}
		assertFalse(html.contains("name=\"nom\""));
		assertFalse(html.toLowerCase().contains("name=\"partenaire"));
		assertFalse(html.toLowerCase().contains("type=\"hidden\""));
		// seul th:text / th:value : jamais de HTML non echappe
		assertFalse(html.contains("th:utext"));
	}

}
