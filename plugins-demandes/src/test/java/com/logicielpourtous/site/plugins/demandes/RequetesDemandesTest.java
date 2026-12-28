package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logicielpourtous.site.plugins.demandes.RequetesDemandes.Pagination;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.ModelAndView;

/** Lecture défensive des requêtes, partagée par les deux contrôleurs : cas hostiles. */
class RequetesDemandesTest {

	private static MockHttpServletRequest sur(String adresse) {
		MockHttpServletRequest r = new MockHttpServletRequest("POST", adresse);
		r.setRequestURI(adresse);
		return r;
	}

	// ---- identifiant

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " ", " 42", "42 ", "4 2", "0", "00", "-1", "+1", "1.5", "abc", "42abc", "1234567890123456",
			"४२", "42;x=1", "42%3Bx" })
	void identifiantHostileRefuse(String valeur) {
		assertThat(RequetesDemandes.identifiantValide(valeur, sur("/p/demandes/mes-demandes/42/message"))).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "1", "42", "007", "123456789012345" })
	void identifiantNormalAccepte(String valeur) {
		assertThat(RequetesDemandes.identifiantValide(valeur, sur("/p/demandes/mes-demandes/" + valeur))).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/p/demandes/42;jsessionid=x/message", "/p/demandes/42%3Bx=1/message",
			"/p/demandes/42%3bx=1/message", "/p/demandes/;/42" })
	void parametreDeCheminDansLAdresseBruteRefuseMemeSiLIdentifiantLieParaitPropre(String adresse) {
		assertThat(RequetesDemandes.identifiantValide("42", sur(adresse))).isFalse();
	}

	@Test
	void identifiantOuNullSeLimiteAUnIdentifiantNumerique() {
		assertThat(RequetesDemandes.identifiantOuNull("42")).isEqualTo(42L);
		assertThat(RequetesDemandes.identifiantOuNull("0")).isEqualTo(0L);
		for (String h : new String[] { null, "", " 1", "-1", "1;2", "1234567890123456", "abc" }) {
			assertThat(RequetesDemandes.identifiantOuNull(h)).as(String.valueOf(h)).isNull();
		}
	}

	// ---- entier borne

	@Test
	void entierBorneEtJamaisUneException() {
		assertThat(RequetesDemandes.entier("5", 20, 1, 50)).isEqualTo(5);
		assertThat(RequetesDemandes.entier("500", 20, 1, 50)).isEqualTo(50);
		assertThat(RequetesDemandes.entier("0", 20, 1, 50)).isEqualTo(20);
		assertThat(RequetesDemandes.entier("-4", 20, 1, 50)).isEqualTo(20);
		assertThat(RequetesDemandes.entier("x", 20, 1, 50)).isEqualTo(20);
		assertThat(RequetesDemandes.entier(null, 20, 1, 50)).isEqualTo(20);
		assertThat(RequetesDemandes.entier(" 5", 20, 1, 50)).isEqualTo(20);
		assertThat(RequetesDemandes.entier("99999999999999999999", 20, 1, 50)).isEqualTo(20);
		assertThat(RequetesDemandes.entier("9999999999", 20, 1, 50)).isEqualTo(20);
	}

	// ---- htmx ordinaire

	@Test
	void htmxOrdinaireExigeHxRequestEtExclutBoostedEtRestaurationHistorique() {
		MockHttpServletRequest r = sur("/x");
		assertThat(RequetesDemandes.htmxOrdinaire(r)).isFalse();
		r.addHeader("HX-Request", "true");
		assertThat(RequetesDemandes.htmxOrdinaire(r)).isTrue();
		r.addHeader("HX-Boosted", "true");
		assertThat(RequetesDemandes.htmxOrdinaire(r)).isFalse();
		MockHttpServletRequest h = sur("/x");
		h.addHeader("HX-Request", "true");
		h.addHeader("HX-History-Restore-Request", "true");
		assertThat(RequetesDemandes.htmxOrdinaire(h)).isFalse();
		MockHttpServletRequest f = sur("/x");
		f.addHeader("HX-Request", "false");
		assertThat(RequetesDemandes.htmxOrdinaire(f)).isFalse();
	}

	// ---- lignes

	@Test
	void lignesDeDecoupeSansInterpreterLeHtml() {
		assertThat(RequetesDemandes.lignesDe(null)).isEmpty();
		assertThat(RequetesDemandes.lignesDe("a\r\nb\nc")).containsExactly("a", "b", "c");
		assertThat(RequetesDemandes.lignesDe("<b>x</b>")).containsExactly("<b>x</b>");
		assertThat(RequetesDemandes.lignesDe("")).containsExactly("");
	}

	// ---- pagination

	@Test
	void paginationBorneToujoursLaPageAfficheeEtLesLiens() {
		assertThat(Pagination.de(0, 20, 0)).isEqualTo(new Pagination(0, 1, null, null));
		assertThat(Pagination.de(0, 20, 45)).isEqualTo(new Pagination(3, 1, 1, null));
		assertThat(Pagination.de(1, 20, 45)).isEqualTo(new Pagination(3, 2, 2, 0));
		assertThat(Pagination.de(2, 20, 45)).isEqualTo(new Pagination(3, 3, null, 1));
		assertThat(Pagination.de(99, 20, 45)).isEqualTo(new Pagination(3, 3, null, 2));
		assertThat(Pagination.de(-5, 20, 45)).isEqualTo(new Pagination(3, 1, 1, null));
		assertThat(Pagination.de(0, 0, 3)).isEqualTo(new Pagination(3, 1, 1, null));
		assertThat(Pagination.de(3, 20, -7)).isEqualTo(new Pagination(0, 1, null, 0));
	}

	// ---- réponse neutre

	@Test
	void horsHtmxOrdinaireLExceptionEstRelancee() {
		IllegalStateException e = new IllegalStateException("x");
		assertThatThrownBy(() -> RequetesDemandes.reponseNeutreHtmx(e, false, false, "v", null,
				Logger.getLogger("test"), "ctx")).isSameAs(e);
	}

	@Test
	void enHtmxOrdinaireLaReponseEstUnFragmentAvecUnTexteFixe() {
		ModelAndView envoi = RequetesDemandes.reponseNeutreHtmx(new IllegalStateException("secret"), true, false, "v :: erreur",
				"/p/demandes/42", Logger.getLogger("test"), "ctx");
		assertThat(envoi.getViewName()).isEqualTo("v :: erreur");
		assertThat(envoi.getModel()).containsEntry("texteErreur", RequetesDemandes.ENVOI_ECHOUE)
			.containsEntry("urlRecharger", "/p/demandes/42");
		assertThat(envoi.getModel().values().toString()).doesNotContain("secret");
		ModelAndView relecture = RequetesDemandes.reponseNeutreHtmx(new ServiceIndisponible(), true, true, "v", null,
				Logger.getLogger("test"), "ctx");
		assertThat(relecture.getModel()).containsEntry("texteErreur", RequetesDemandes.ACTUALISATION_ECHOUEE)
			.doesNotContainKey("urlRecharger");
	}
}
