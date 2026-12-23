package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.logicielpourtous.site.features.clients.CreationPartenairePrincipalService;

/** Appel de la création du partenaire principal par la synchronisation (premier enrôlement). */
class SynchronisationPartenairePrincipalCreationTest {

    private LicenceClient client;
    private ReglageServeurRepository reglages;
    private CreationPartenairePrincipalService creation;
    private SynchronisationPartenairePrincipal service;
    private ReglageServeur ligne;

    @BeforeEach
    void preparer() {
        client = mock(LicenceClient.class);
        reglages = mock(ReglageServeurRepository.class);
        creation = mock(CreationPartenairePrincipalService.class);
        service = new SynchronisationPartenairePrincipal(client, reglages, creation,
                mock(com.logicielpourtous.site.features.clients.ManagersService.class));
        ligne = null;
        when(reglages.findById(ReglageServeur.ID_UNIQUE)).thenAnswer(i -> Optional.ofNullable(ligne));
        when(reglages.save(any(ReglageServeur.class))).thenAnswer(i -> {
            ligne = i.getArgument(0);
            return ligne;
        });
        when(creation.creerSiAbsent(anyString(), anyString(), anyString()))
                .thenReturn(CreationPartenairePrincipalService.Resultat.CREE);
    }

    private void maitreRepond(String siren, String raisonSociale, String email) {
        when(client.lirePartenairePrincipal())
                .thenReturn(Optional.of(new LicenceClient.PartenairePrincipalLu(siren, raisonSociale, email)));
    }

    @Test
    void lesTroisValeursRecuesDeclenchentLaCreation() {
        maitreRepond("123456789", "Société Exemple", "contact@exemple.fr");

        service.synchroniser();

        verify(creation).creerSiAbsent("123456789", "Société Exemple", "contact@exemple.fr");
    }

    @Test
    void laCreationEstReessayeAuTirageSuivantMemeSansChangement() {
        when(creation.creerSiAbsent(anyString(), anyString(), anyString()))
                .thenReturn(CreationPartenairePrincipalService.Resultat.CREATION_REFUSEE);
        maitreRepond("123456789", "Société Exemple", "contact@exemple.fr");

        service.synchroniser();
        service.synchroniser();

        verify(creation, times(2)).creerSiAbsent("123456789", "Société Exemple", "contact@exemple.fr");
    }

    @Test
    void sansRaisonSocialeOuSansEmailRienNEstCree() {
        maitreRepond("123456789", null, "contact@exemple.fr");
        service.synchroniser();
        maitreRepond("123456789", null, null);
        service.synchroniser();

        verify(creation, never()).creerSiAbsent(any(), any(), any());
    }

    @Test
    void sansSirenRienNEstCree() {
        maitreRepond(null, "Société Exemple", "contact@exemple.fr");

        service.synchroniser();

        verify(creation, never()).creerSiAbsent(any(), any(), any());
    }

    @Test
    void uneValeurDejaRangeeSuffitQuandLeMaitreRepondNull() {
        when(creation.creerSiAbsent(anyString(), anyString(), anyString()))
                .thenReturn(CreationPartenairePrincipalService.Resultat.CREATION_REFUSEE);
        maitreRepond("123456789", "Société Exemple", "contact@exemple.fr");
        service.synchroniser();
        maitreRepond("123456789", null, null);

        service.synchroniser();

        verify(creation, times(2)).creerSiAbsent("123456789", "Société Exemple", "contact@exemple.fr");
    }

    @Test
    void uneErreurDeCreationNeSortPasEtLaLigneResteRangee() {
        when(creation.creerSiAbsent(anyString(), anyString(), anyString())).thenThrow(new IllegalStateException("simulé"));
        maitreRepond("123456789", "Société Exemple", "contact@exemple.fr");

        service.synchroniser();

        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("123456789");
    }

    @Test
    void uneRaisonSocialeOuUnEmailVideOuTropLongEstIgnore() {
        String trop = "x".repeat(256);
        maitreRepond("123456789", "   ", trop + "@exemple.fr");

        service.synchroniser();

        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("123456789");
        assertThat(ligne.getPartenairePrincipalRaisonSociale()).isNull();
        assertThat(ligne.getPartenairePrincipalEmail()).isNull();
        verify(creation, never()).creerSiAbsent(any(), any(), any());

        maitreRepond("123456789", trop, "contact@exemple.fr");
        service.synchroniser();
        assertThat(ligne.getPartenairePrincipalRaisonSociale()).isNull();
        assertThat(ligne.getPartenairePrincipalEmail()).isEqualTo("contact@exemple.fr");
    }

    @Test
    void unNouveauSirenNeReutiliseJamaisLesValeursDeLAncien() {
        maitreRepond("123456789", "Société A", "a@exemple.fr");
        service.synchroniser();
        maitreRepond("812345678", null, null);

        service.synchroniser();

        verify(creation, never()).creerSiAbsent(eq("812345678"), any(), any());
        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("812345678");
        assertThat(ligne.getPartenairePrincipalRaisonSociale()).isNull();
        assertThat(ligne.getPartenairePrincipalEmail()).isNull();
    }

    @Test
    void unNouveauSirenSansEmailNeCreeRienMemeAvecUneRaisonSociale() {
        maitreRepond("123456789", "Société A", "a@exemple.fr");
        service.synchroniser();
        maitreRepond("812345678", "Société B", null);

        service.synchroniser();

        verify(creation, never()).creerSiAbsent(eq("812345678"), any(), any());
        assertThat(ligne.getPartenairePrincipalEmail()).isNull();
    }

    @Test
    void unServeurDejaDesignePourUnAutreSirenNeCreeRienPourUnNouveauSiren() {
        maitreRepond("123456789", "Société A", "a@exemple.fr");
        service.synchroniser();
        maitreRepond("812345678", "Société B", "b@exemple.fr");

        service.synchroniser();

        verify(creation, never()).creerSiAbsent(eq("812345678"), any(), any());
        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("812345678");
    }

    @Test
    void unSirenDejaRangeSansValeursPeutEtreCreeQuandLesValeursArrivent() {
        ligne = new ReglageServeur();
        ligne.setPartenairePrincipalSiren("123456789");
        ligne.setCreationAutorisee(true);
        maitreRepond("123456789", "Société A", "a@exemple.fr");

        service.synchroniser();

        verify(creation).creerSiAbsent("123456789", "Société A", "a@exemple.fr");
    }

    @Test
    void apresUnChangementDeSirenAucuneCreationNAJamaisLieuMemeAuxTiragesSuivants() {
        maitreRepond("123456789", "Société A", "a@exemple.fr");
        service.synchroniser();
        maitreRepond("812345678", "Société B", "b@exemple.fr");

        service.synchroniser();
        service.synchroniser();
        service.synchroniser();

        verify(creation, never()).creerSiAbsent(eq("812345678"), any(), any());
        assertThat(ligne.isCreationAutorisee()).isFalse();
    }

    @Test
    void lePremierEnrolementCreePuisLAutorisationTombe() {
        maitreRepond("123456789", "Société A", "a@exemple.fr");

        service.synchroniser();
        assertThat(ligne.isCreationAutorisee()).isFalse();
        service.synchroniser();

        verify(creation, times(1)).creerSiAbsent("123456789", "Société A", "a@exemple.fr");
    }

    @Test
    void laCreationRefuseeGardeLAutorisationEtLeTirageSuivantRecree() {
        when(creation.creerSiAbsent(anyString(), anyString(), anyString()))
                .thenReturn(CreationPartenairePrincipalService.Resultat.CREATION_REFUSEE);
        maitreRepond("123456789", "Société A", "a@exemple.fr");

        service.synchroniser();
        assertThat(ligne.isCreationAutorisee()).isTrue();

        when(creation.creerSiAbsent(anyString(), anyString(), anyString()))
                .thenReturn(CreationPartenairePrincipalService.Resultat.CREE);
        service.synchroniser();

        verify(creation, times(2)).creerSiAbsent("123456789", "Société A", "a@exemple.fr");
        assertThat(ligne.isCreationAutorisee()).isFalse();
    }

    @Test
    void uneErreurDeCreationGardeLAutorisation() {
        when(creation.creerSiAbsent(anyString(), anyString(), anyString())).thenThrow(new IllegalStateException("simulé"));
        maitreRepond("123456789", "Société A", "a@exemple.fr");

        service.synchroniser();

        assertThat(ligne.isCreationAutorisee()).isTrue();
    }

    @Test
    void unePresenceDejaAvereeFaitTomberLAutorisation() {
        when(creation.creerSiAbsent(anyString(), anyString(), anyString()))
                .thenReturn(CreationPartenairePrincipalService.Resultat.DEJA_PRESENT);
        maitreRepond("123456789", "Société A", "a@exemple.fr");

        service.synchroniser();

        assertThat(ligne.isCreationAutorisee()).isFalse();
    }

    @Test
    void uneLigneExistanteSansAutorisationNeCreeJamais() {
        ligne = new ReglageServeur();
        ligne.setPartenairePrincipalSiren("123456789");
        maitreRepond("123456789", "Société A", "a@exemple.fr");

        service.synchroniser();
        service.synchroniser();

        verify(creation, never()).creerSiAbsent(any(), any(), any());
    }
}
