package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.logicielpourtous.site.features.plateforme.AppsAdvice.Apps;
import com.logicielpourtous.site.features.plateforme.AppsAdvice.TuileApp;
import com.logicielpourtous.site.features.plateforme.NavigationService.Tuile;
import com.logicielpourtous.site.sdk.ZoneNavigation;

/** Tuiles du noyau : administration (ROLE_ADMIN), puis tuiles du socle filtrées par rôle (intranet ou espace client). */
class AppsAdviceTest {

	@AfterEach
	void nettoyer() {
		SecurityContextHolder.clearContext();
	}

	private static void connecte(String... roles) {
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("u", "x",
				java.util.Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()));
	}

	private static Apps apps(NavigationService navigation) {
		return apps(navigation, new MockEnvironment());
	}

	private static Apps apps(NavigationService navigation, MockEnvironment environnement) {
		return new AppsAdvice(navigation, environnement).apps();
	}


	private static NavigationService navigationVide() {
		NavigationService navigation = mock(NavigationService.class);
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of());
		return navigation;
	}

	/** Les 11 tuiles de l'intranet du socle, dans l'ordre d'affichage. */
	private static final List<String> TUILES_INTRA = List.of("Fiches clients", "Utilisateurs", "Rôles", "Équipes",
			"Messagerie", "Paramètres du site", "Société", "Demandes de société connue", "Pages du site", "Menu du site",
			"Médiathèque");

	private static List<String> concat(List<String> debut, List<String> fin) {
		List<String> tout = new java.util.ArrayList<>(debut);
		tout.addAll(fin);
		return tout;
	}

	@Test
	void l_admin_du_maitre_recoit_plugins_puis_administration_puis_les_tuiles_intra() {
		NavigationService navigation = mock(NavigationService.class);
		when(navigation.tuilesAutorisees(null)).thenReturn(
				List.of(new Tuile("clients", "Clients", "people", "/liste", ZoneNavigation.PARTENAIRE, "1.0.0")));
		connecte("ROLE_ADMIN", "ROLE_ADMIN_SERVEUR");

		List<TuileApp> tuiles = apps(navigation).tuiles();

		assertThat(tuiles).extracting(TuileApp::libelle).containsExactlyElementsOf(concat(List.of("Clients",
				"Apparence", "Plugins", "Serveurs", "Comptes licence", "Fédération", "Annuaire (lldap)", "Doublons sociétés"), TUILES_INTRA));
		TuileApp apparence = tuiles.get(1);
		assertThat(apparence.url()).isEqualTo("/admin/apparence");
		assertThat(apparence.icone()).isEqualTo("bi-palette");
		assertThat(apparence.couleur()).isEqualTo("primaire");
	}

	@Test
	void les_tuiles_intra_ont_les_adresses_et_icones_du_socle() {
		connecte("ROLE_ADMIN");
		List<TuileApp> tuiles = apps(navigationVide()).tuiles();
		List<TuileApp> intra = tuiles.subList(tuiles.size() - TUILES_INTRA.size(), tuiles.size());

		assertThat(intra).extracting(TuileApp::url).containsExactly("/intra/customers", "/intra/users", "/intra/roles",
				"/intra/teams", "/intra/mail/accounts", "/intra/settings/site", "/intra/settings/company",
				"/intra/demandes-societe-connue", "/intra/pages", "/intra/menu", "/intra/images");
		assertThat(intra).extracting(TuileApp::icone).containsExactly("bi-people", "bi-person-gear", "bi-shield-lock",
				"bi-diagram-2", "bi-envelope", "bi-sliders", "bi-building-gear", "bi-inbox", "bi-file-earmark-richtext",
				"bi-list", "bi-images");
		assertThat(intra).allSatisfy(t -> assertThat(t.couleur()).isEqualTo("primaire"));
	}

	@Test
	void un_administrateur_ne_recoit_aucune_tuile_de_l_espace_client_meme_avec_un_role_client() {
		connecte("ROLE_ADMIN", "ROLE_GESTIONNAIRE", "ROLE_CLIENT");
		assertThat(apps(navigationVide()).tuiles()).extracting(TuileApp::url)
			.noneMatch(url -> url.startsWith("/espace"));
	}

	@Test
	void la_tuile_apparence_reste_pour_l_admin_si_la_lecture_des_plugins_echoue() {
		NavigationService navigation = mock(NavigationService.class);
		when(navigation.tuilesAutorisees(null)).thenThrow(new IllegalStateException("panne"));
		connecte("ROLE_ADMIN", "ROLE_ADMIN_SERVEUR");

		assertThat(apps(navigation).tuiles()).extracting(TuileApp::libelle).containsExactlyElementsOf(concat(
				List.of("Apparence", "Plugins", "Serveurs", "Comptes licence", "Fédération", "Annuaire (lldap)", "Doublons sociétés"),
				TUILES_INTRA));
	}

	@Test
	void sans_le_role_admin_serveur_pas_de_tuile_federation_mais_les_autres_tuiles_serveurs() {
		connecte("ROLE_ADMIN");

		assertThat(apps(navigationVide()).tuiles()).extracting(TuileApp::libelle)
			.contains("Serveurs", "Comptes licence", "Doublons sociétés").doesNotContain("Fédération", "Annuaire (lldap)");
	}

	@Test
	void la_tuile_plugins_est_pour_l_admin_du_maitre_seulement() {
		connecte("ROLE_ADMIN");

		TuileApp plugins = apps(navigationVide()).tuiles().get(1);
		assertThat(plugins.libelle()).isEqualTo("Plugins");
		assertThat(plugins.url()).isEqualTo("/admin/plugins");
		assertThat(plugins.icone()).isEqualTo("bi-puzzle");
		assertThat(plugins.couleur()).isEqualTo("primaire");

		// Rôle MASTER explicite, casse indifférente : toujours le Maître.
		assertThat(apps(navigationVide(), new MockEnvironment().withProperty("app.role", "master")).tuiles())
			.extracting(TuileApp::libelle).contains("Plugins");
		// Serveur annexe : Apparence et administrateurs fédérés, pas Plugins, puis les tuiles intra.
		assertThat(apps(navigationVide(), new MockEnvironment().withProperty("app.role", "PARTNER")).tuiles())
			.extracting(TuileApp::libelle)
			.containsExactlyElementsOf(concat(List.of("Apparence", "Administrateurs fédérés"), TUILES_INTRA));
	}

	@Test
	void les_tuiles_de_gestion_des_serveurs_pointent_vers_les_pages_existantes_et_restent_au_maitre() {
		connecte("ROLE_ADMIN", "ROLE_ADMIN_SERVEUR");

		List<TuileApp> tuiles = apps(navigationVide()).tuiles();
		assertThat(tuiles).extracting(TuileApp::url).contains("/intra/licence/serveurs", "/intra/licence/comptes",
				"/intra/licence/federation", "/admin/lldap-config", "/intra/societes/doublons");
		assertThat(tuiles).allSatisfy(t -> assertThat(t.icone()).startsWith("bi-"));

		// serveur annexe : ni ces tuiles ni Plugins
		assertThat(apps(navigationVide(), new MockEnvironment().withProperty("app.role", "PARTNER")).tuiles())
			.extracting(TuileApp::url).doesNotContain("/intra/licence/serveurs", "/intra/societes/doublons", "/admin/lldap-config");
	}

	@Test
	void sans_role_admin_pas_de_tuile_d_administration_meme_sur_le_maitre() {
		connecte("ROLE_GESTIONNAIRE", "ROLE_USER");
		assertThat(apps(navigationVide()).tuiles()).extracting(TuileApp::libelle)
			.doesNotContain("Plugins", "Apparence", "Serveurs", "Utilisateurs");
	}

	@Test
	void un_technicien_ne_recoit_aucune_tuile_du_socle() {
		connecte("ROLE_TECHNICIEN", "ROLE_ESN_USER");
		assertThat(apps(navigationVide()).tuiles()).isEmpty();
	}

	@Test
	void un_utilisateur_recoit_les_fiches_clients() {
		connecte("ROLE_USER", "ROLE_ESN_USER");
		List<TuileApp> tuiles = apps(navigationVide()).tuiles();
		assertThat(tuiles).extracting(TuileApp::libelle).containsExactly("Fiches clients");
		assertThat(tuiles.get(0).url()).isEqualTo("/intra/customers");
	}

	@Test
	void le_marketing_recoit_les_pages_le_menu_et_la_mediatheque() {
		connecte("ROLE_MARKETING", "ROLE_ESN_USER");
		assertThat(apps(navigationVide()).tuiles()).extracting(TuileApp::libelle)
			.containsExactly("Pages du site", "Menu du site", "Médiathèque");
	}

	@Test
	void un_gestionnaire_recoit_les_trois_tuiles_de_l_espace_client() {
		connecte("ROLE_GESTIONNAIRE");
		List<TuileApp> tuiles = apps(navigationVide()).tuiles();
		assertThat(tuiles).extracting(TuileApp::libelle).containsExactly("Mon profil", "Ma société",
				"Membres");
		assertThat(tuiles).extracting(TuileApp::url).containsExactly("/espace/profile", "/espace/company",
				"/espace/membres");
		assertThat(tuiles).extracting(TuileApp::icone).containsExactly("bi-person-circle", "bi-building",
				"bi-people-fill");
	}

	@Test
	void un_client_recoit_seulement_son_profil() {
		connecte("ROLE_CLIENT");
		assertThat(apps(navigationVide()).tuiles()).extracting(TuileApp::libelle).containsExactly("Mon profil");
	}

	@Test
	void sans_plateforme_l_admin_du_maitre_recoit_les_tuiles_du_noyau_sans_plugins() {
		connecte("ROLE_ADMIN", "ROLE_ADMIN_SERVEUR");

		List<TuileApp> tuiles = new AppsAdvice((NavigationService) null, new MockEnvironment()).apps().tuiles();

		assertThat(tuiles).extracting(TuileApp::libelle).containsExactlyElementsOf(concat(List.of("Apparence",
				"Serveurs", "Comptes licence", "Fédération", "Annuaire (lldap)", "Doublons sociétés"), TUILES_INTRA));
	}

	@Test
	void sans_plateforme_le_client_recoit_ses_tuiles_de_l_espace() {
		connecte("ROLE_CLIENT");

		assertThat(new AppsAdvice((NavigationService) null, new MockEnvironment()).apps().tuiles())
			.extracting(TuileApp::libelle).containsExactly("Mon profil");
	}

	@Test
	void sans_authentification_aucune_tuile() {
		assertThat(apps(navigationVide()).tuiles()).isEmpty();
	}

	@Test
	void anonyme_aucune_tuile() {
		SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication
				.AnonymousAuthenticationToken("k", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));
		assertThat(apps(navigationVide()).tuiles()).isEmpty();
	}


	@Test
	void latuileDemandesDePartenariatApparaitSeulementPourLAdminPrincipal() {
		connecte("ROLE_ADMIN");
		assertThat(new AppsAdvice(navigationVide(), new MockEnvironment(), () -> true).apps().tuiles())
			.extracting(TuileApp::url).endsWith("/intra/demandes-partenariat");
		assertThat(new AppsAdvice(navigationVide(), new MockEnvironment(), () -> false).apps().tuiles())
			.extracting(TuileApp::url).doesNotContain("/intra/demandes-partenariat");
		// Sans vérificateur (module non chargé) : jamais de tuile.
		assertThat(apps(navigationVide()).tuiles()).extracting(TuileApp::url)
			.doesNotContain("/intra/demandes-partenariat");
	}

	@Test
	void latuileDemandesDePartenariatApparaitPourLeGestionnairePrincipalSiLeVerificateurDitOui() {
		connecte("ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
		assertThat(new AppsAdvice(navigationVide(), new MockEnvironment(), () -> true).apps().tuiles())
			.extracting(TuileApp::url).contains("/intra/demandes-partenariat");
		assertThat(new AppsAdvice(navigationVide(), new MockEnvironment(), () -> false).apps().tuiles())
			.extracting(TuileApp::url).doesNotContain("/intra/demandes-partenariat");
	}

	@Test
	void latuileDemandesDePartenariatNEstJamaisPourUnNonAdminMemeSiLeVerificateurDitOui() {
		connecte("ROLE_USER");
		assertThat(new AppsAdvice(navigationVide(), new MockEnvironment(), () -> true).apps().tuiles())
			.extracting(TuileApp::url).doesNotContain("/intra/demandes-partenariat");
	}

	@Test
	void unVerificateurEnPanneNeDonneAucuneTuileEtNeCassePasLAccueil() {
		connecte("ROLE_ADMIN");
		assertThat(new AppsAdvice(navigationVide(), new MockEnvironment(), () -> {
			throw new IllegalStateException("panne");
		}).apps().tuiles()).extracting(TuileApp::url).doesNotContain("/intra/demandes-partenariat");
	}

	private static NavigationService navigationAvecPlugins() {
		NavigationService navigation = mock(NavigationService.class);
		when(navigation.tuilesAutorisees(null)).thenReturn(List.of(
				new Tuile("devis", "Mes devis", "file-text", "/liste", ZoneNavigation.CLIENT, "1.0.0"),
				new Tuile("clients", "Clients", "people", "/liste", ZoneNavigation.PARTENAIRE, "1.0.0")));
		return navigation;
	}

	@Test
	void tuilesClient_clientVoitSesApplicationsEtLesTuilesDePluginsDeZoneClient() {
		connecte("ROLE_CLIENT");

		List<TuileApp> tuiles = apps(navigationAvecPlugins()).tuilesClient();

		assertThat(tuiles).extracting(TuileApp::libelle).containsExactly("Mon profil", "Mes devis");
	}

	@Test
	void tuilesClient_gestionnaireVoitAussiMaSocieteEtMembres() {
		connecte("ROLE_GESTIONNAIRE");

		assertThat(apps(navigationVide()).tuilesClient()).extracting(TuileApp::libelle).contains("Ma société",
				"Membres").doesNotContain("Mes collaborateurs", "Mes comptes");
	}

	@Test
	void tuilesClient_administrateurNAPasDEspaceClientSaufLaGestionDesMembres() {
		connecte("ROLE_ADMIN", "ROLE_CLIENT");

		assertThat(apps(navigationAvecPlugins()).tuilesClient()).extracting(TuileApp::libelle)
			.containsExactly("Membres");
	}

	@Test
	void tuilesClient_sansPlateformeEtEnCasDeFailure() {
		connecte("ROLE_CLIENT");
		NavigationService enEchec = mock(NavigationService.class);
		when(enEchec.tuilesAutorisees(null)).thenThrow(new IllegalStateException("boum"));

		assertThat(apps(null).tuilesClient()).extracting(TuileApp::libelle).containsExactly("Mon profil");
		assertThat(apps(enEchec).tuilesClient()).extracting(TuileApp::libelle).containsExactly("Mon profil");
	}

	@Test
	void tuiles_inchangeeParTuilesClient() {
		connecte("ROLE_CLIENT");
		Apps apps = apps(navigationAvecPlugins());
		List<TuileApp> avant = apps.tuiles();

		apps.tuilesClient();

		assertThat(apps.tuiles()).isEqualTo(avant);
		assertThat(avant).extracting(TuileApp::libelle).containsExactly("Mes devis", "Clients", "Mon profil");
	}
}
