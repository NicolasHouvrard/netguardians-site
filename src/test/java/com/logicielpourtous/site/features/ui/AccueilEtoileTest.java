package com.logicielpourtous.site.features.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.thymeleaf.context.WebContext;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.expression.ThymeleafEvaluationContext;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import org.thymeleaf.web.IWebExchange;
import org.thymeleaf.web.servlet.JakartaServletWebApplication;

import nz.net.ultraq.thymeleaf.layoutdialect.LayoutDialect;

/** Rendu autonome du fragment de grille : etoile « ma page d'accueil » sur chaque tuile. */
class AccueilEtoileTest {

	private SpringTemplateEngine moteur;

	@BeforeEach
	void init() {
		ClassLoaderTemplateResolver r = new ClassLoaderTemplateResolver();
		r.setPrefix("templates/");
		r.setSuffix(".html");
		r.setTemplateMode(TemplateMode.HTML);
		r.setCharacterEncoding("UTF-8");
		moteur = new SpringTemplateEngine();
		moteur.setTemplateResolver(r);
		moteur.addDialect(new LayoutDialect());
	}

	public record Tuile(String libelle, String icone, String couleur, String url) {
	}

	private String grille(List<Tuile> tuiles, String pageAccueil, boolean espaceClient) {
		MockServletContext sc = new MockServletContext();
		JakartaServletWebApplication app = JakartaServletWebApplication.buildApplication(sc);
		IWebExchange echange = app.buildExchange(new MockHttpServletRequest(sc), new MockHttpServletResponse());
		WebContext ctx = new WebContext(echange, Locale.FRENCH);
		Map<String, Object> vars = new HashMap<>();
		vars.put("tuilesGrille", tuiles);
		vars.put("pageAccueil", pageAccueil);
		vars.put("espaceClient", espaceClient);
		ctx.setVariables(vars);
		ctx.setVariable(ThymeleafEvaluationContext.THYMELEAF_EVALUATION_CONTEXT_CONTEXT_VARIABLE_NAME,
				new ThymeleafEvaluationContext(SocleLayoutTest.contexteAvecThemeMode(), null));
		return moteur.process("socle/accueil", java.util.Set.of("grille"), ctx);
	}

	private static Tuile t(String libelle, String url) {
		return new Tuile(libelle, "bi-box", "primaire", url);
	}

	@Test
	void uneEtoileParTuile_enSoeurDuLien_jamaisDansLeA() {
		String html = grille(List.of(t("Ventes", "/p/ventes"), t("Stock", "/p/stock")), null, false);
		assertThat(html.split("socle-tuile-etoile", -1).length - 1).isEqualTo(2);
		assertThat(html.split("socle-tuile-cadre", -1).length - 1).isEqualTo(2);
		assertThat(html).doesNotContainPattern("(?s)<a[^>]*socle-tuile-grande[^>]*>(?:(?!</a>).)*<button");
		assertThat(html).contains("type=\"button\"").contains("hx-post=\"/mon-compte/page-accueil\"")
				.contains("hx-target=\"#grille-apps\"").contains("hx-swap=\"outerHTML\"");
		assertThat(html).doesNotContain("bi-star-fill").contains("bi-star").contains("aria-pressed=\"false\"");
		assertThat(html).contains("Ma page d&#39;accueil : Ventes");
		assertThat(html).contains("&quot;url&quot;:&quot;/p/ventes&quot;").contains("&quot;espace&quot;:&quot;&quot;");
	}

	@Test
	void tuileChoisie_etoilePleine_urlVidePourRetirer() {
		String html = grille(List.of(t("Ventes", "/p/ventes"), t("Stock", "/p/stock")), "/p/stock", false);
		assertThat(html.split("bi-star-fill", -1).length - 1).isEqualTo(1);
		assertThat(html).contains("aria-pressed=\"true\"").contains("Ma page d&#39;accueil : Stock");
		assertThat(html).contains("&quot;url&quot;:&quot;&quot;").contains("&quot;url&quot;:&quot;/p/ventes&quot;");
	}

	@Test
	void espaceClient_transmisDansHxVals() {
		String html = grille(List.of(t("Devis", "/client/devis")), null, true);
		assertThat(html).contains("&quot;espace&quot;:&quot;client&quot;");
	}

	@Test
	void libelleEtUrlHostiles_echappesPartout_etJsonValide() {
		String html = grille(List.of(t("<script>x</script>", "/p/\"a\\b<c")), null, false);
		assertThat(html).doesNotContain("<script>x</script>");
		Matcher m = Pattern.compile("hx-vals=\"([^\"]*)\"").matcher(html);
		assertThat(m.find()).isTrue();
		String json = m.group(1).replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
		assertThat(json).isEqualTo("{\"url\":\"/p/\\\"a\\\\b<c\",\"espace\":\"\"}");
		Matcher a = Pattern.compile("aria-label=\"([^\"]*)\"").matcher(html);
		assertThat(a.find()).isTrue();
		assertThat(a.group(1)).isEqualTo("Ma page d&#39;accueil : &lt;script&gt;x&lt;/script&gt;");
		assertThat(m.group(1)).doesNotContain("<");
	}


	@Test
	void caracteresDeControle_echappesDansLeJson() {
		String html = grille(List.of(t("Ventes", "/p/a\nb\rc\td")), null, false);
		Matcher m = Pattern.compile("hx-vals=\"([^\"]*)\"").matcher(html);
		assertThat(m.find()).isTrue();
		assertThat(m.group(1).replace("&quot;", "\"")).isEqualTo("{\"url\":\"/p/a\\nb\\rc\\td\",\"espace\":\"\"}");
	}

	@Test
	void etoile_inclutLaRecherche_etLibelleIdentiqueChoisiOuNon() {
		String html = grille(List.of(t("Ventes", "/p/ventes")), "/p/ventes", false);
		assertThat(html).contains("hx-include=\"[name='q']\"").doesNotContain("Retirer").doesNotContain("Définir");
	}
	@Test
	void grilleVide_messageToujoursAffiche_sansEtoile() {
		String html = grille(List.of(), null, false);
		assertThat(html).contains("Aucune application disponible").doesNotContain("socle-tuile-etoile");
	}

	@Test
	void chaqueEtoile_aUnIdStableUniqueEtValide() {
		String html = grille(List.of(t("A", "/p/a"), t("B", "/p/b"), t("C", "/p/c")), null, false);
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("<button[^>]*class=\"socle-tuile-etoile\"[^>]*").matcher(html);
		java.util.List<String> ids = new java.util.ArrayList<>();
		java.util.regex.Pattern idp = java.util.regex.Pattern.compile("\\sid=\"([^\"]+)\"");
		while (m.find()) {
			java.util.regex.Matcher i = idp.matcher(m.group());
			assertThat(i.find()).as(m.group()).isTrue();
			ids.add(i.group(1));
		}
		assertThat(ids).containsExactly("etoile-0", "etoile-1", "etoile-2");
		assertThat(ids).doesNotHaveDuplicates().allMatch(id -> id.matches("[A-Za-z][A-Za-z0-9_-]*"));
	}
}
