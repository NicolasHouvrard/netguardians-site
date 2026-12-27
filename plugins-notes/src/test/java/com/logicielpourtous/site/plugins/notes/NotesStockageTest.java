package com.logicielpourtous.site.plugins.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class NotesStockageTest {

	@Test
	void memesUtilisateurEtClientMaisPartenaireDifferentDonnentDesListesDistinctes() {
		NotesStockage s = new NotesStockage();
		assertTrue(s.ajouter(5L, 11L, 9L, "chez 5"));
		assertTrue(s.ajouter(6L, 11L, 9L, "chez 6"));
		assertEquals(List.of("chez 5"), s.lister(5L, 11L, 9L));
		assertEquals(List.of("chez 6"), s.lister(6L, 11L, 9L));
		assertEquals(List.of("chez 5"), s.dernieres(5L, 11L, 5));
		assertEquals(1, s.total(6L, 11L));
	}

	@Test
	void plafondDe20ClesParUtilisateurAvantLaLimiteGlobale() {
		NotesStockage s = new NotesStockage();
		for (long c = 1; c <= 20; c++) {
			assertTrue(s.ajouter(5L, 11L, c, "n"));
		}
		assertFalse(s.ajouter(5L, 11L, 21L, "n"));
		assertTrue(s.ajouter(5L, 11L, 20L, "encore"), "une cle existante reste utilisable");
		assertTrue(s.ajouter(5L, 12L, 21L, "autre utilisateur"));
	}

	@Test
	void limiteGlobaleDe1000Cles() {
		NotesStockage s = new NotesStockage();
		for (long u = 1; u <= 50; u++) {
			for (long c = 1; c <= 20; c++) {
				assertTrue(s.ajouter(5L, u, c, "n"));
			}
		}
		assertFalse(s.ajouter(5L, 51L, 1L, "n"));
	}
}
