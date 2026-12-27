package com.logicielpourtous.site.sdk;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EmplacementsSdkTest {

	private static final String PROPRE = "<div th:replace=\"~{socle/fragments/composants :: bandeau-element(a, b)}\"></div>";

	@Test
	void typeDeReconnaitLeDernierSegment() {
		assertThat(Emplacements.typeDe("client.fiche.bandeau")).contains(Emplacements.Type.BANDEAU);
		assertThat(Emplacements.typeDe("client.fiche.onglets")).contains(Emplacements.Type.ONGLETS);
		assertThat(Emplacements.typeDe("client.fiche.boutons")).contains(Emplacements.Type.BOUTONS);
		assertThat(Emplacements.typeDe("accueil.widgets")).contains(Emplacements.Type.WIDGETS);
		assertThat(Emplacements.typeDe("demande.fiche.bandeau")).contains(Emplacements.Type.BANDEAU);
		assertThat(Emplacements.typeDe("demande.fiche.onglets")).contains(Emplacements.Type.ONGLETS);
		assertThat(Emplacements.typeDe("demande.fiche.boutons")).contains(Emplacements.Type.BOUTONS);
		assertThat(Emplacements.typeDe("a.b")).isEmpty();
		assertThat(Emplacements.typeDe(null)).isEmpty();
	}

	@Test
	void connusContientExactementLesSeptConstantes() {
		assertThat(Emplacements.CONNUS).containsExactlyInAnyOrder(Emplacements.CLIENT_FICHE_BANDEAU,
				Emplacements.CLIENT_FICHE_ONGLETS, Emplacements.CLIENT_FICHE_BOUTONS, Emplacements.ACCUEIL_WIDGETS,
				Emplacements.DEMANDE_FICHE_BANDEAU, Emplacements.DEMANDE_FICHE_ONGLETS,
				Emplacements.DEMANDE_FICHE_BOUTONS);
		assertThat(Emplacements.CONNUS).hasSize(7);
	}

	@Test
	void gabaritPropreEstConforme() {
		assertThat(ConformiteContribution.violations(PROPRE, Emplacements.Type.BANDEAU)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "<html>", "<body>", "<style>", "<script>", "<p th:utext=\"x\">", "<p style=\"x\">",
			"color: #ff0000", "rgb(1,2,3)", "hsl(" })
	void construitsInterditsSontSignales(String intrus) {
		var gabarit = PROPRE + intrus;
		assertThat(ConformiteContribution.violations(gabarit, Emplacements.Type.BANDEAU)).hasSize(1);
	}

	@Test
	void balisesInsensiblesALaCasse() {
		assertThat(ConformiteContribution.violations(PROPRE + "<SCRIPT>", Emplacements.Type.BANDEAU)).hasSize(1);
	}

	@Test
	void bandeauSansComposantEstSignale() {
		assertThat(ConformiteContribution.violations("<div></div>", Emplacements.Type.BANDEAU)).isNotEmpty();
	}

	@Test
	void widgetsSansCarteEstSignale() {
		assertThat(ConformiteContribution.violations("<div></div>", Emplacements.Type.WIDGETS)).isNotEmpty();
		assertThat(ConformiteContribution.violations("~{socle/fragments/composants :: carte-widget(x)}",
				Emplacements.Type.WIDGETS)).isEmpty();
	}

	@Test
	void ongletsEtBoutonsSansComposantSontConformes() {
		assertThat(ConformiteContribution.violations("<div></div>", Emplacements.Type.ONGLETS)).isEmpty();
		assertThat(ConformiteContribution.violations("<div></div>", Emplacements.Type.BOUTONS)).isEmpty();
	}

	@Test
	void entitesEtAncresNeSontPasDesCouleurs() {
		var gabarit = PROPRE + "&#160;<a href=\"#\">x</a>";
		assertThat(ConformiteContribution.violations(gabarit, Emplacements.Type.BANDEAU)).isEmpty();
	}
}
