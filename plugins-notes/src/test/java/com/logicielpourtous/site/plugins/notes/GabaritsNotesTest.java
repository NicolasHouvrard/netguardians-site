package com.logicielpourtous.site.plugins.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.logicielpourtous.site.sdk.ConformiteContribution;
import com.logicielpourtous.site.sdk.Emplacements;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** Conformité des fragments du plugin au contrat du socle, et rendu hors Spring avec les vrais composants du noyau. */
class GabaritsNotesTest {

	private static final String XSS = "<script>x</script>";

	private static String lire(String vue) throws Exception {
		String chemin = "/templates/plugins/notes/" + vue + ".html";
		try (InputStream in = GabaritsNotesTest.class.getResourceAsStream(chemin)) {
			assertNotNull(in, chemin + " absent");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	@Test
	void bandeauConforme() throws Exception {
		assertEquals(List.of(), ConformiteContribution.violations(lire("bandeau"), Emplacements.Type.BANDEAU));
	}

	@Test
	void widgetConforme() throws Exception {
		assertEquals(List.of(), ConformiteContribution.violations(lire("widget"), Emplacements.Type.WIDGETS));
	}

	@Test
	void ongletConforme() throws Exception {
		assertEquals(List.of(), ConformiteContribution.violations(lire("onglet"), Emplacements.Type.ONGLETS));
	}

	@Test
	void formulairePostAvecActionEtLimite() throws Exception {
		String html = lire("onglet");
		assertTrue(html.contains("th:action="), "formulaire POST sans th:action");
		assertTrue(html.contains("hx-post"));
		assertTrue(html.contains("maxlength=\"500\""));
		assertFalse(html.contains("th:utext"));
	}

	private static TemplateEngine moteur() {
		ClassLoaderTemplateResolver reel = new ClassLoaderTemplateResolver();
		reel.setPrefix("templates/");
		reel.setSuffix(".html");
		reel.setCharacterEncoding("UTF-8");
		reel.setCheckExistence(true);
		reel.setOrder(2);
		// Composants du noyau : copies des vrais fragments par le pom (gabarits-test/socle/fragments/)
		ClassLoaderTemplateResolver socle = new ClassLoaderTemplateResolver();
		socle.setPrefix("gabarits-test/");
		socle.setSuffix(".html");
		socle.setCharacterEncoding("UTF-8");
		socle.setResolvablePatterns(Set.of("socle/*", "socle/fragments/*"));
		socle.setOrder(1);
		TemplateEngine moteur = new org.thymeleaf.spring6.SpringTemplateEngine();
		moteur.setLinkBuilder(new org.thymeleaf.linkbuilder.StandardLinkBuilder() {
			@Override
			protected String computeContextPath(org.thymeleaf.context.IExpressionContext context, String base,
					Map<String, Object> parameters) {
				return "";
			}
		});
		moteur.addTemplateResolver(socle);
		moteur.addTemplateResolver(reel);
		return moteur;
	}

	private static String fragment(String vue, Map<String, Object> variables) {
		Context ctx = new Context(java.util.Locale.FRANCE);
		ctx.setVariables(variables);
		return moteur().process("plugins/notes/" + vue, Set.of("contenu"), ctx);
	}

	@Test
	void ongletRendEchappeLesNotesHostiles() {
		String html = fragment("onglet", Map.of("id", 9L, "notes", List.of(XSS), "erreur", XSS));
		assertFalse(html.contains(XSS), "balise non echappee");
		assertTrue(html.contains("&lt;script&gt;"));
		assertTrue(html.contains("/p/notes/onglet/9"));
	}

	@Test
	void ongletSansNoteRendUnEtatVide() {
		String html = fragment("onglet", Map.of("id", 9L, "notes", List.of()));
		assertTrue(html.contains("Aucune note"));
	}

	@Test
	void bandeauRendNotesEtNombreSansLien() {
		String html = fragment("bandeau", Map.of("id", 9L, "nombre", 3));
		assertTrue(html.contains("Notes"));
		assertTrue(html.contains("<strong>3</strong>"));
		assertFalse(html.contains("<a "), "pas de lien : la route ne repond qu'a HTMX");
		assertFalse(html.contains("href"));
	}

	@Test
	void widgetRendEchappeLesNotesEtGereLeVide() {
		String html = fragment("widget", Map.of("notes", List.of(XSS), "total", 1));
		assertFalse(html.contains(XSS));
		assertTrue(html.contains("&lt;script&gt;"));
		assertTrue(html.contains("Mes notes"));
		// Avec des notes, l'état vide ne doit PAS s'afficher (th:if et th:replace sur un même bloc : le remplacement primait)
		assertFalse(html.contains("Aucune note"), "état vide affiché alors qu'il y a des notes");
		assertTrue(html.contains("1 note(s) au total"));
		String vide = fragment("widget", Map.of("notes", List.of(), "total", 0));
		assertTrue(vide.contains("Aucune note"));
		assertFalse(vide.contains("au total"));
	}
}
