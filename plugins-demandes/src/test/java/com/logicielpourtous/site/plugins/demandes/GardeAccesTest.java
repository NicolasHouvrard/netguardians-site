package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ClientResume;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheClient;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GardeAccesTest {

	private IdentiteContrat identite;

	private AnnuaireClientsContrat annuaire;

	private GardeAcces garde;

	private static FicheClient fiche(long client, Long partenaire) {
		return new FicheClient(new ClientResume(client, null, null, "PARTENAIRE", "Client"), partenaire, java.util.List.of());
	}

	@BeforeEach
	void preparer() {
		identite = mock(IdentiteContrat.class);
		annuaire = mock(AnnuaireClientsContrat.class);
		garde = new GardeAcces(identite, annuaire);
	}

	private void identite(Long user, Long societe) {
		when(identite.courante()).thenReturn(new IdentiteCourante(user, Set.of(), societe, 1L, null));
	}

	@Test
	void sansIdentiteOuIdentiteIncompleteToutEstRefuseSansInterrogerLAnnuaire() {
		when(identite.courante()).thenThrow(new IllegalStateException("hors requête"));
		assertThatThrownBy(() -> garde.partenaire(GardeAcces.LIRE)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> garde.client()).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> garde.partenaireAvecUnDroit(GardeAcces.LIRE)).isInstanceOf(AccesRefuse.class);

		org.mockito.Mockito.doReturn(null).when(identite).courante();
		assertThatThrownBy(() -> garde.partenaire(GardeAcces.LIRE)).isInstanceOf(AccesRefuse.class);

		identite(null, 5L);
		assertThatThrownBy(() -> garde.partenaire(GardeAcces.LIRE)).isInstanceOf(AccesRefuse.class);
		identite(11L, null);
		assertThatThrownBy(() -> garde.partenaire(GardeAcces.LIRE)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> garde.client()).isInstanceOf(AccesRefuse.class);
		verifyNoInteractions(annuaire);
	}

	@Test
	void lePartenaireVientDeLIdentiteEtLeDroitEstVerifieSurSaSociete() {
		identite(11L, 5L);
		when(annuaire.autorise(11L, 5L, GardeAcces.TRAITER)).thenReturn(true);
		GardeAcces.Partenaire p = garde.partenaire(GardeAcces.TRAITER);
		assertThat(p.userId()).isEqualTo(11L);
		assertThat(p.societeId()).isEqualTo(5L);
		verify(annuaire).autorise(11L, 5L, GardeAcces.TRAITER);
	}

	@Test
	void droitManquantRefuse() {
		identite(11L, 5L);
		when(annuaire.autorise(anyLong(), anyLong(), anyString())).thenReturn(false);
		assertThatThrownBy(() -> garde.partenaire(GardeAcces.LIRE)).isInstanceOf(AccesRefuse.class);
		assertThat(garde.partenaireAvecUnDroit(GardeAcces.LIRE, GardeAcces.TRAITER)).isEmpty();
	}

	@Test
	void unDroitParmiPlusieursSuffitPourLesRoutesCommunes() {
		identite(11L, 5L);
		when(annuaire.autorise(11L, 5L, GardeAcces.TRAITER)).thenReturn(true);
		assertThat(garde.partenaireAvecUnDroit(GardeAcces.LIRE, GardeAcces.TRAITER)).isPresent();
	}

	@Test
	void leClientExigeLeDroitClientPuisLeLienVersSonPartenaire() {
		identite(21L, 9L);
		when(annuaire.autorise(21L, 9L, GardeAcces.CLIENT)).thenReturn(true);
		when(annuaire.fiche(9L)).thenReturn(Optional.of(fiche(9L, 5L)));
		GardeAcces.Client c = garde.client();
		assertThat(c.userId()).isEqualTo(21L);
		assertThat(c.societeId()).isEqualTo(9L);
		assertThat(c.partenaireSocieteId()).isEqualTo(5L);
	}

	@Test
	void leClientSansDroitEstRefuseAvantToutAccesALaFiche() {
		identite(21L, 9L);
		when(annuaire.autorise(anyLong(), anyLong(), anyString())).thenReturn(false);
		assertThatThrownBy(() -> garde.client()).isInstanceOf(AccesRefuse.class);
		assertThat(garde.clientSiDroit()).isEmpty();
		verify(annuaire, never()).fiche(anyLong());
	}

	@Test
	void leClientSansLienDePartenaireEstRefuse() {
		identite(21L, 9L);
		when(annuaire.autorise(21L, 9L, GardeAcces.CLIENT)).thenReturn(true);
		when(annuaire.fiche(9L)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> garde.client()).isInstanceOf(AccesRefuse.class);
		when(annuaire.fiche(9L)).thenReturn(Optional.of(fiche(9L, null)));
		assertThatThrownBy(() -> garde.client()).isInstanceOf(AccesRefuse.class);
	}

	@Test
	void unClientRattacheAuPartenaireEstAccepte() {
		identite(11L, 5L);
		when(annuaire.fiche(9L)).thenReturn(Optional.of(fiche(9L, 5L)));
		assertThat(garde.clientRattache(new GardeAcces.Partenaire(11L, 5L), 9L)).isEqualTo(9L);
	}

	@Test
	void clientInconnuAutrePartenaireOuNulDonnentLaMemeErreurIntrouvable() {
		GardeAcces.Partenaire moi = new GardeAcces.Partenaire(11L, 5L);
		when(annuaire.fiche(8L)).thenReturn(Optional.of(fiche(8L, 999L)));
		when(annuaire.fiche(7L)).thenReturn(Optional.empty());
		when(annuaire.fiche(6L)).thenReturn(Optional.of(fiche(6L, null)));
		when(annuaire.fiche(4L)).thenReturn(null);
		String message = null;
		for (Long id : new Long[] { 8L, 7L, 6L, 4L, null }) {
			assertThatThrownBy(() -> garde.clientRattache(moi, id)).isInstanceOf(Introuvable.class);
			try {
				garde.clientRattache(moi, id);
			}
			catch (Introuvable e) {
				if (message == null) {
					message = e.getMessage();
				}
				assertThat(e.getMessage()).isEqualTo(message);
			}
		}
	}

	@Test
	void uneFicheQuiDesigneUneAutreSocieteQueCelleDemandeeEstRefusee() {
		when(annuaire.fiche(9L)).thenReturn(Optional.of(fiche(77L, 5L)));
		assertThatThrownBy(() -> garde.clientRattache(new GardeAcces.Partenaire(11L, 5L), 9L))
			.isInstanceOf(Introuvable.class);
	}

}
