package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.logicielpourtous.site.features.plateforme.EspacesAdvice.EspaceAcces;
import com.logicielpourtous.site.features.plateforme.EspacesAdvice.Espaces;
import com.logicielpourtous.site.features.plateforme.NavigationService.Tuile;
import com.logicielpourtous.site.sdk.ZoneNavigation;

/** Espaces accessibles à l'utilisateur courant (menu « Espaces » de la barre commune). */
class EspacesAdviceTest {

	@AfterEach
	void nettoyer() {
		SecurityContextHolder.clearContext();
	}

	private static void connecte(String... roles) {
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("u", "x",
				java.util.Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()));
	}

	private static Espaces espaces(NavigationService navigation) {
		return new EspacesAdvice(navigation).espaces();
	}

	private static NavigationService navigationAvec(Tuile... tuiles) {
		NavigationService navigation = mock(NavigationService.class);
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(tuiles));
		return navigation;
	}

	private static List<String> cles(Espaces espaces) {
		return espaces.liste().stream().map(EspaceAcces::cle).toList();
	}

	private static Tuile tuileClients(ZoneNavigation zone) {
		return new Tuile("clients", "Clients", "people", "/liste", zone, "1.1.0");
	}

	@Test
	void visiteurAnonyme_listeVide() {
		assertThat(espaces(navigationAvec()).liste()).isEmpty();
	}

	@Test
	void selectionDeSociete_listeVide() {
		NavigationService navigation = navigationAvec();
		connecte("ROLE_SELECTION_SOCIETE");

		assertThat(espaces(navigation).liste()).isEmpty();
		verify(navigation, never()).tuilesAutorisees(null);
	}

	@Test
	void connecte_voitMesApplicationsEnPremier() {
		for (String role : new String[] { "ROLE_USER", "ROLE_CLIENT", "ROLE_ADMIN" }) {
			connecte(role);
			List<EspaceAcces> liste = espaces(navigationAvec()).liste();
			assertThat(liste.get(0).cle()).as(role).isEqualTo("applications");
			assertThat(liste.get(0).libelle()).isEqualTo("Mes applications");
			assertThat(liste.get(0).icone()).isEqualTo("bi-grid-3x3-gap");
			assertThat(liste.get(0).url()).isEqualTo("/accueil");
		}
	}

	@Test
	void client_voitPublicEtEspaceClient() {
		connecte("ROLE_CLIENT");

		assertThat(cles(espaces(navigationAvec()))).containsExactly("applications", "public", "client");
	}

	@Test
	void gestionnaire_voitEspaceClient() {
		connecte("ROLE_GESTIONNAIRE");

		assertThat(cles(espaces(navigationAvec()))).contains("client");
	}

	@Test
	void administrateur_neVoitPasEspaceClient() {
		connecte("ROLE_ADMIN");

		assertThat(cles(espaces(navigationAvec()))).contains("public").doesNotContain("client");
	}

	@Test
	void administrateurAvecRoleClient_neVoitPasEspaceClient() {
		connecte("ROLE_ADMIN", "ROLE_CLIENT");

		assertThat(cles(espaces(navigationAvec()))).doesNotContain("client");
	}

	@Test
	void partenaireAvecPluginClients_voitEspaceDeSesClients() {
		Tuile tuile = tuileClients(ZoneNavigation.PARTENAIRE);
		assertThat(tuile.url()).isEqualTo("/p/clients/liste");
		connecte("ROLE_USER");

		List<EspaceAcces> liste = espaces(navigationAvec(tuile)).liste();

		assertThat(liste).extracting(EspaceAcces::cle).contains("clients-du-partenaire");
		EspaceAcces entree = liste.stream().filter(e -> e.cle().equals("clients-du-partenaire")).findFirst().orElseThrow();
		assertThat(entree.url()).isEqualTo("/p/clients/liste");
		assertThat(entree.libelle()).isEqualTo("Espace de mes clients");
		assertThat(entree.icone()).isEqualTo("bi-people");
	}

	@Test
	void tuileClientsDUneAutreZone_pasEntree() {
		connecte("ROLE_USER");

		assertThat(cles(espaces(navigationAvec(tuileClients(ZoneNavigation.CLIENT))))).doesNotContain("clients-du-partenaire");
	}

	@Test
	void autrePlugin_pasEntree() {
		connecte("ROLE_USER");
		Tuile factures = new Tuile("factures", "Factures", "receipt", "/liste", ZoneNavigation.PARTENAIRE, "1.0.0");

		assertThat(cles(espaces(navigationAvec(factures)))).doesNotContain("clients-du-partenaire");
	}

	@Test
	void navigationEnPanne_listeVide() {
		NavigationService navigation = mock(NavigationService.class);
		when(navigation.tuilesAutorisees(null)).thenThrow(new IllegalStateException("panne"));
		connecte("ROLE_USER");

		assertThat(espaces(navigation).liste()).isEmpty();
	}

	@Test
	void sansPlateforme_pasEntreeClientsDuPartenaire() {
		connecte("ROLE_USER");

		assertThat(cles(espaces(null))).containsExactly("applications", "public");
	}

	@Test
	void listeCalculeeUneSeuleFois() {
		NavigationService navigation = navigationAvec();
		connecte("ROLE_USER");
		Espaces espaces = espaces(navigation);

		espaces.liste();
		espaces.liste();

		verify(navigation, times(1)).tuilesAutorisees(null);
	}

}
