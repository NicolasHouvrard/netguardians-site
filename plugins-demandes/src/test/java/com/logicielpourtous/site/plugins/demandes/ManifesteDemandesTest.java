package com.logicielpourtous.site.plugins.demandes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.logicielpourtous.site.sdk.Emplacements;
import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.sdk.ModeMiseAJour;
import com.logicielpourtous.site.sdk.WidgetPublicDeclare;
import com.logicielpourtous.site.sdk.ZoneNavigation;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/** Le plugin.properties livré est valide pour le lecteur de manifeste du SDK (celui du noyau). */
class ManifesteDemandesTest {

	private static ManifestePlugin lire() throws Exception {
		Properties p = new Properties();
		try (InputStream in = ManifesteDemandesTest.class.getResourceAsStream("/plugin.properties")) {
			assertNotNull(in, "plugin.properties absent du classpath");
			p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
		}
		return ManifestePlugin.depuis(p);
	}

	@Test
	void identiteEtConfiguration() throws Exception {
		ManifestePlugin m = lire();
		assertEquals("demandes", m.nom());
		assertEquals("1.0.0", m.version());
		assertEquals(ModeMiseAJour.CHAUD, m.miseAJour());
		assertEquals("com.logicielpourtous.site.plugins.demandes", m.paquet());
		assertEquals("com.logicielpourtous.site.plugins.demandes.DemandesConfiguration", m.configuration());
	}

	@Test
	void deuxEntreesPartenaireEtClient() throws Exception {
		ManifestePlugin m = lire();
		assertEquals(2, m.entrees().size());
		assertEquals(ZoneNavigation.PARTENAIRE, m.entrees().get(0).zone());
		assertEquals("Demandes", m.entrees().get(0).libelle());
		assertEquals("/liste", m.entrees().get(0).chemin());
		assertEquals("demandes.lire", m.entrees().get(0).droit());
		assertEquals(ZoneNavigation.CLIENT, m.entrees().get(1).zone());
		assertEquals("Mes demandes", m.entrees().get(1).libelle());
		assertEquals("/mes-demandes", m.entrees().get(1).chemin());
		assertEquals("demandes.client", m.entrees().get(1).droit());
	}

	@Test
	void troisExtensionsTypees() throws Exception {
		ManifestePlugin m = lire();
		assertEquals(3, m.extensions().size());
		m.extensions().forEach(e -> {
			assertTrue(Emplacements.typeDe(e.emplacement()).isPresent(), e.emplacement());
			assertEquals("demandes.lire", e.droit());
		});
		assertEquals(Emplacements.CLIENT_FICHE_BANDEAU, m.extensions().get(0).emplacement());
		assertEquals("/bandeau/{id}", m.extensions().get(0).chemin());
		assertEquals(Emplacements.CLIENT_FICHE_ONGLETS, m.extensions().get(1).emplacement());
		assertEquals("/onglet/{id}", m.extensions().get(1).chemin());
		assertEquals(Emplacements.ACCUEIL_WIDGETS, m.extensions().get(2).emplacement());
		assertEquals("/widget", m.extensions().get(2).chemin());
	}

	@Test
	void unWidgetPublicAvecEnvoi() throws Exception {
		ManifestePlugin m = lire();
		assertEquals(1, m.widgetsPublics().size());
		assertEquals(new WidgetPublicDeclare("formulaire", "Formulaire de demande", "/formulaire", "/envoyer"),
				m.widgetsPublics().get(0));
	}

	/** Le widget déclaré au manifeste correspond exactement aux routes du contrôleur public (GET affichage, POST envoi). */
	@Test
	void leWidgetPublicCorrespondAuxRoutesDuControleur() throws Exception {
		WidgetPublicDeclare w = lire().widgetsPublics().get(0);
		var affichage = FormulairePublicController.class.getDeclaredMethod("afficher");
		var get = affichage.getAnnotation(org.springframework.web.bind.annotation.GetMapping.class);
		assertNotNull(get, "afficher doit etre un GetMapping");
		assertEquals(java.util.List.of(w.cheminAffichage()), java.util.Arrays.asList(get.value()));
		var envoi = java.util.Arrays.stream(FormulairePublicController.class.getDeclaredMethods())
			.filter(m -> m.getName().equals("envoyer"))
			.findFirst()
			.orElseThrow();
		var post = envoi.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class);
		assertNotNull(post, "envoyer doit etre un PostMapping");
		assertEquals(java.util.List.of(w.cheminEnvoi()), java.util.Arrays.asList(post.value()));
	}

}
