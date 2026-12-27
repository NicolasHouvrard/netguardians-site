package com.logicielpourtous.site.plugins.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.logicielpourtous.site.sdk.Emplacements;
import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.sdk.ModeMiseAJour;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/** Le plugin.properties livré est valide pour le lecteur de manifeste du SDK (celui du noyau). */
class ManifesteNotesTest {

	@Test
	void manifesteValideAvecTroisExtensions() throws Exception {
		Properties p = new Properties();
		try (InputStream in = getClass().getResourceAsStream("/plugin.properties")) {
			assertNotNull(in, "plugin.properties absent du classpath");
			p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
		}
		ManifestePlugin m = ManifestePlugin.depuis(p);
		assertEquals("notes", m.nom());
		assertEquals("1.0.0", m.version());
		assertEquals(ModeMiseAJour.CHAUD, m.miseAJour());
		assertEquals("com.logicielpourtous.site.plugins.notes.NotesConfiguration", m.configuration());
		assertEquals(0, m.entrees().size());
		assertEquals(3, m.extensions().size());
		m.extensions().forEach(e -> {
			assertTrue(Emplacements.typeDe(e.emplacement()).isPresent(), e.emplacement());
			assertEquals("notes.lire", e.droit());
		});
		assertEquals(Emplacements.CLIENT_FICHE_BANDEAU, m.extensions().get(0).emplacement());
		assertEquals("/bandeau/{id}", m.extensions().get(0).chemin());
		assertEquals(Emplacements.CLIENT_FICHE_ONGLETS, m.extensions().get(1).emplacement());
		assertEquals("/onglet/{id}", m.extensions().get(1).chemin());
		assertEquals(Emplacements.ACCUEIL_WIDGETS, m.extensions().get(2).emplacement());
		assertEquals("/widget", m.extensions().get(2).chemin());
	}
}
