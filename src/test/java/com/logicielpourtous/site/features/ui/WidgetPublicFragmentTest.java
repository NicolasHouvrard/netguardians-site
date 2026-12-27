package com.logicielpourtous.site.features.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.logicielpourtous.site.sdk.ConformiteContribution;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/** Fragment {@code socle/fragments/widget-public} (champs du formulaire public, refus neutre) et conformité SDK. */
class WidgetPublicFragmentTest {

	private static final String FRAGMENT = "socle/fragments/widget-public";

	private SpringTemplateEngine moteur;

	@BeforeEach
	void init() {
		moteur = SocleFragmentsTest.nouveauMoteur();
	}

	private String rendre(String selecteur, String cle, Object valeur) {
		Context ctx = new Context(Locale.FRENCH);
		ctx.setVariable(cle, valeur);
		return moteur.process(FRAGMENT, Set.of(selecteur), ctx);
	}

	@Test
	void champs_rend_le_jeton_cache_et_le_champ_piege() {
		String html = rendre("champs", "jetonPublic", "abcDEF-123_xyz");
		assertThat(html).contains("<input type=\"hidden\" name=\"_jeton\" value=\"abcDEF-123_xyz\">");
		assertThat(html).contains("name=\"site_web\"").contains("type=\"text\"").contains("tabindex=\"-1\"")
			.contains("autocomplete=\"off\"").contains("aria-hidden=\"true\"").contains("widget-public-piege");
		// Masquage autonome (une page publique n'a pas forcement socle.css) : style en ligne dans CE fragment du coeur.
		assertThat(html).contains("style=\"position:absolute;left:-10000px;width:1px;height:1px;overflow:hidden\"");
	}

	@Test
	void champs_echappe_un_jeton_hostile() {
		String html = rendre("champs", "jetonPublic", "\"><script>alert(1)</script>");
		assertThat(html).doesNotContain("<script>").doesNotContain("\"><script");
		assertThat(html).contains("&quot;&gt;&lt;script&gt;");
	}

	@Test
	void refus_rend_le_message_dans_une_alerte_du_theme_et_echappe() {
		String html = rendre("refus", "message", "Envoi refusé. Rechargez la page puis réessayez.");
		assertThat(html).contains("alert").contains("role=\"alert\"")
			.contains("Envoi refusé. Rechargez la page puis réessayez.");
		assertThat(rendre("refus", "message", "<b>x</b>")).doesNotContain("<b>");
	}

	@Test
	void la_classe_du_champ_piege_est_definie_dans_le_css_du_socle() throws Exception {
		String css = Files.readString(Path.of("src/main/resources/static/css/socle.css"));
		assertThat(css).contains(".widget-public-piege").contains("-10000px");
	}

	// ---- conformité SDK ----

	private static final String CHAMPS = "<th:block th:replace=\"~{socle/fragments/widget-public :: champs}\"></th:block>";

	@Test
	void formulaire_sans_le_fragment_ni_l_url_est_une_violation() {
		String gabarit = "<form method=\"post\" action=\"/pub/x/envoi\"><input name=\"a\"></form>";
		assertThat(ConformiteContribution.violationsWidgetPublic(gabarit)).hasSize(2)
			.anyMatch(v -> v.contains("widget-public :: champs")).anyMatch(v -> v.contains("hx-post"));
	}

	@Test
	void formulaire_avec_le_fragment_sans_hx_post_est_une_violation() {
		String gabarit = "<form method=\"post\">" + CHAMPS + "</form>";
		assertThat(ConformiteContribution.violationsWidgetPublic(gabarit)).hasSize(1)
			.allMatch(v -> v.contains("hx-post") && v.contains("urlEnvoiPublic"));
	}

	@Test
	void hx_post_vers_une_autre_adresse_que_url_envoi_public_est_une_violation() {
		String gabarit = "<form hx-post=\"/pub/x/envoi\">" + CHAMPS + "</form>";
		assertThat(ConformiteContribution.violationsWidgetPublic(gabarit)).hasSize(1)
			.allMatch(v -> v.contains("urlEnvoiPublic"));
	}

	@Test
	void th_action_est_une_violation_meme_avec_url_envoi_public() {
		// th:action ferait ajouter par Thymeleaf le jeton CSRF de session (session + cookie) et ferait quitter la page.
		String gabarit = "<form method=\"post\" th:action=\"${urlEnvoiPublic}\" th:attr=\"hx-post=${urlEnvoiPublic}\">"
				+ CHAMPS + "</form>";
		assertThat(ConformiteContribution.violationsWidgetPublic(gabarit)).hasSize(1)
			.allMatch(v -> v.contains("th:action"));
	}

	@Test
	void formulaire_en_hx_post_lie_a_l_url_d_envoi_avec_le_fragment_est_conforme() {
		for (String lien : new String[] { "th:attr=\"hx-post=${urlEnvoiPublic}\"", "th:hx-post=\"${urlEnvoiPublic}\"" }) {
			String gabarit = "<form method=\"post\" " + lien + " hx-target=\"this\" hx-swap=\"outerHTML\">" + CHAMPS
					+ "</form>";
			assertThat(ConformiteContribution.violationsWidgetPublic(gabarit)).as(lien).isEmpty();
		}
	}

	@Test
	void gabarit_sans_formulaire_est_conforme_sans_le_fragment() {
		assertThat(ConformiteContribution.violationsWidgetPublic("<p th:text=\"${titre}\">Bonjour</p>")).isEmpty();
	}

	@Test
	void les_memes_interdits_que_les_autres_contributions_s_appliquent() {
		String gabarit = "<form th:attr=\"hx-post=${urlEnvoiPublic}\"><th:block th:replace=\"~{socle/fragments/widget-public :: champs}\"/>"
				+ "<script>x()</script><p style=\"color:red\" th:utext=\"${a}\">c</p></form>";
		assertThat(ConformiteContribution.violationsWidgetPublic(gabarit)).hasSize(3)
			.anyMatch(v -> v.contains("script")).anyMatch(v -> v.contains("utext"))
			.anyMatch(v -> v.contains("Attribut style"));
	}

}
