package com.logicielpourtous.site.features.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

/** Rendu autonome de la page d'accueil : section des widgets (emplacement accueil.widgets). */
class AccueilWidgetsTest {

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

	public record ElementFactice(String libelle, String url, String plugin, int ordre) {
	}

	public static class UiSlotsFactice {
		private final List<ElementFactice> elements;

		UiSlotsFactice(List<ElementFactice> elements) {
			this.elements = elements;
		}

		public List<ElementFactice> elements(String emplacement, String idEntite) {
			return elements;
		}
	}

	private String rendre(Map<String, Object> variables) {
		MockServletContext sc = new MockServletContext();
		JakartaServletWebApplication app = JakartaServletWebApplication.buildApplication(sc);
		IWebExchange echange = app.buildExchange(new MockHttpServletRequest(sc), new MockHttpServletResponse());
		WebContext ctx = new WebContext(echange, Locale.FRENCH);
		Map<String, Object> toutes = new HashMap<>(variables);
		toutes.put("titre", "Accueil");
		toutes.put("tuilesGrille", List.of());
		ctx.setVariables(toutes);
		ctx.setVariable(ThymeleafEvaluationContext.THYMELEAF_EVALUATION_CONTEXT_CONTEXT_VARIABLE_NAME,
				new ThymeleafEvaluationContext(SocleLayoutTest.contexteAvecThemeMode(), null));
		return moteur.process("socle/accueil", ctx);
	}

	@Test
	void avecWidgets_rendLaSectionSousLaGrille() {
		String html = rendre(Map.of("uiSlots",
				new UiSlotsFactice(List.of(new ElementFactice("Ventes du jour", "/p/ventes/widget", "ventes", 1)))));
		assertThat(html).contains("ext-widgets").contains("Ventes du jour").contains("/p/ventes/widget");
		assertThat(html.indexOf("ext-widgets")).isGreaterThan(html.indexOf("id=\"grille-apps\""));
		// Pas de titre fixe orphelin : il resterait visible si tous les widgets repondaient en erreur.
		assertThat(html).doesNotContain(">Widgets<");
	}

	@Test
	void sansWidget_aucuneTrace() {
		assertThat(rendre(Map.of("uiSlots", new UiSlotsFactice(List.of())))).doesNotContain("ext-widgets").doesNotContain(">Widgets<");
	}

	@Test
	void sansUiSlots_pageRendueSansErreur() {
		assertThat(rendre(Map.of())).contains("id=\"grille-apps\"").doesNotContain("ext-widgets");
	}

}
