package com.logicielpourtous.site.features.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.thymeleaf.context.WebContext;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.web.IWebExchange;
import org.thymeleaf.web.servlet.JakartaServletWebApplication;

/** Rendu autonome des composants communs (bandeau, carte de widget, etat vide) et verification du CSS associe. */
class ComposantsFragmentsTest {

	private SpringTemplateEngine moteur;

	@BeforeEach
	void init() {
		moteur = SocleFragmentsTest.nouveauMoteur();
	}

	private String rendre(String cas, Map<String, Object> variables) {
		MockServletContext sc = new MockServletContext();
		JakartaServletWebApplication app = JakartaServletWebApplication.buildApplication(sc);
		IWebExchange echange = app.buildExchange(new MockHttpServletRequest(sc), new MockHttpServletResponse());
		WebContext ctx = new WebContext(echange, Locale.FRENCH);
		Map<String, Object> toutes = new HashMap<>(variables);
		toutes.put("cas", cas);
		ctx.setVariables(toutes);
		return moteur.process("testsocle/compo", ctx);
	}

	private String bandeau(String libelle, String valeur, String etat, String lien) {
		Map<String, Object> v = new HashMap<>();
		v.put("libelle", libelle);
		v.put("valeur", valeur);
		v.put("etat", etat);
		v.put("lien", lien);
		return rendre("bandeau", v);
	}

	@Test
	void bandeau_avec_lien_du_site_et_etat_connu() {
		String html = bandeau("Factures", "3", "attention", "/p/x/y");
		assertThat(html).contains("ext-indicateur").contains("ext-etat-attention").contains("href=\"/p/x/y\"")
				.contains("Factures").contains("<strong>3</strong>");
	}

	@Test
	void bandeau_etat_inconnu_devient_neutre() {
		String html = bandeau("Factures", "3", "pirate", null);
		assertThat(html).contains("ext-etat-neutre").doesNotContain("pirate");
		assertThat(bandeau("Factures", "3", null, null)).contains("ext-etat-neutre");
	}

	@Test
	void bandeau_les_quatre_etats_de_la_liste_blanche() {
		for (String etat : new String[] { "neutre", "succes", "attention", "danger" }) {
			assertThat(bandeau("L", "1", etat, null)).contains("ext-etat-" + etat);
		}
	}

	@Test
	void bandeau_refuse_les_liens_hors_du_site() {
		for (String lien : new String[] { "javascript:alert(1)", "//autre.site/x", "https://autre.site/x", null, "", "/\\autre.site/x", "/\t/autre.site",
				"/\n/autre.site", "/\r/autre.site", "/a b", "/a\\b", "/a\u0000b", "/\u00a0/autre.site" }) {
			String html = bandeau("Factures", "3", "succes", lien);
			assertThat(html).as("lien " + lien).doesNotContain("<a ").doesNotContain("href=");
			assertThat(html).contains("Factures");
		}
	}

	@Test
	void bandeau_garde_un_lien_legitime_du_site() {
		String html = bandeau("Factures", "3", "succes", "/p/x/y?id=3");
		assertThat(html).contains("<a ").contains("href=\"/p/x/y?id=3\"");
	}

	@Test
	void carte_widget_avec_corps_null_ne_plante_pas() {
		Map<String, Object> v = new HashMap<>();
		v.put("titre", "T");
		String html = rendre("widgetnul", v);
		assertThat(html).contains("ext-widget").contains(">T<");
	}

	@Test
	void bandeau_echappe_libelle_et_valeur() {
		String html = bandeau("<script>x</script>", "<b>1</b>", "neutre", null);
		assertThat(html).contains("&lt;script&gt;").doesNotContain("<script>").doesNotContain("<b>1");
	}

	@Test
	void carte_widget_echappe_le_titre_et_insere_le_corps() {
		Map<String, Object> v = new HashMap<>();
		v.put("titre", "<i>Titre</i>");
		String html = rendre("widget", v);
		assertThat(html).contains("ext-widget").contains("class=\"h6\"").contains("&lt;i&gt;Titre&lt;/i&gt;")
				.doesNotContain("<i>Titre").contains("Corps du widget");
	}

	@Test
	void etat_vide_rend_le_texte() {
		Map<String, Object> v = new HashMap<>();
		v.put("texte", "Rien <b>ici</b>");
		String html = rendre("vide", v);
		assertThat(html).contains("ext-vide").contains("text-muted").contains("Rien &lt;b&gt;ici&lt;/b&gt;");
	}

	@Test
	void css_declare_les_classes_et_les_variables_qui_s_inversent_en_sombre() throws Exception {
		String css;
		try (InputStream in = getClass().getResourceAsStream("/static/css/socle.css")) {
			assertThat(in).isNotNull();
			css = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		for (String c : new String[] { ".ext-bandeau", ".ext-contribution", ".ext-indicateur", ".ext-etat-neutre",
				".ext-etat-succes", ".ext-etat-attention", ".ext-etat-danger", ".ext-widgets", ".ext-widget",
				".ext-vide" }) {
			assertThat(css).as(c).contains(c);
		}
		assertThat(css).contains(".ext-bandeau:not(:has(*))").contains(".ext-widgets:not(:has(*))");
		for (String t : new String[] { "success", "warning", "danger" }) {
			assertThat(css).contains("--bs-" + t + "-text-emphasis").contains("--bs-" + t + "-bg-subtle")
					.contains("--bs-" + t + "-border-subtle");
		}
	}
}
