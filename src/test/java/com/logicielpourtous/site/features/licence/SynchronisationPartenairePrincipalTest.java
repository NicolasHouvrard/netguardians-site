package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SynchronisationPartenairePrincipalTest {

    private LicenceClient client;
    private ReglageServeurRepository reglages;
    private SynchronisationPartenairePrincipal service;
    private ReglageServeur ligne;
    private com.logicielpourtous.site.features.clients.ManagersService managers;

    @Test
    void chaquePassageRattrapeLeRoleDuPrincipalMemeSiLaLectureEstIndisponible() {
        when(client.lirePartenairePrincipal()).thenReturn(Optional.empty());
        service.synchroniser();
        org.mockito.Mockito.verify(managers).rattraperRolePrincipal();
    }

    @Test
    void unRattrapageEnEchecNeFaitSortirAucuneException() {
        when(client.lirePartenairePrincipal()).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new IllegalStateException("panne")).when(managers).rattraperRolePrincipal();
        service.synchroniser();
    }

    @BeforeEach
    void preparer() {
        client = mock(LicenceClient.class);
        reglages = mock(ReglageServeurRepository.class);
        managers = org.mockito.Mockito.mock(com.logicielpourtous.site.features.clients.ManagersService.class);
        service = new SynchronisationPartenairePrincipal(client, reglages,
                org.mockito.Mockito.mock(com.logicielpourtous.site.features.clients.CreationPartenairePrincipalService.class),
                managers);
        ligne = null;
        when(reglages.findById(ReglageServeur.ID_UNIQUE)).thenAnswer(i -> Optional.ofNullable(ligne));
        when(reglages.save(any(ReglageServeur.class))).thenAnswer(i -> {
            ligne = i.getArgument(0);
            return ligne;
        });
    }

    private void maitreRepond(String siren) {
        when(client.lirePartenairePrincipal()).thenReturn(Optional.of(new LicenceClient.PartenairePrincipalLu(siren, null, null)));
    }

    private void maitreRepond(String siren, String raisonSociale, String email) {
        when(client.lirePartenairePrincipal())
                .thenReturn(Optional.of(new LicenceClient.PartenairePrincipalLu(siren, raisonSociale, email)));
    }

    private void ligneExistante(String siren) {
        ligne = new ReglageServeur();
        ligne.setPartenairePrincipalSiren(siren);
        ligne.setRecuA(Instant.parse("2020-01-01T00:00:00Z"));
    }

    @Test
    void premiereValeurEstEnregistree() {
        maitreRepond("123456789");
        Instant avant = Instant.now();

        service.synchroniser();

        assertThat(ligne).isNotNull();
        assertThat(ligne.getId()).isEqualTo(1L);
        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("123456789");
        assertThat(ligne.getRecuA()).isAfterOrEqualTo(avant);
    }

    @Test
    void lasynchroniseEnregistreLesTroisChampsEtNeLesEffacePasSiLeMaitreRepondNull() {
        maitreRepond("123456789", "Société Exemple", "contact@exemple.fr");

        service.synchroniser();

        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("123456789");
        assertThat(ligne.getPartenairePrincipalRaisonSociale()).isEqualTo("Société Exemple");
        assertThat(ligne.getPartenairePrincipalEmail()).isEqualTo("contact@exemple.fr");

        // Le Maître répond null pour la raison sociale et l'e-mail : les valeurs déjà reçues restent.
        maitreRepond("123456789", null, null);
        service.synchroniser();
        assertThat(ligne.getPartenairePrincipalRaisonSociale()).isEqualTo("Société Exemple");
        assertThat(ligne.getPartenairePrincipalEmail()).isEqualTo("contact@exemple.fr");

        // Un changement de raison sociale seule est enregistré, le SIREN restant identique.
        maitreRepond("123456789", "Nouveau nom", null);
        service.synchroniser();
        assertThat(ligne.getPartenairePrincipalRaisonSociale()).isEqualTo("Nouveau nom");
        assertThat(ligne.getPartenairePrincipalEmail()).isEqualTo("contact@exemple.fr");

        // SIREN null : rien ne change, même si les autres champs sont renseignés.
        maitreRepond(null, "Autre", "autre@exemple.fr");
        service.synchroniser();
        assertThat(ligne.getPartenairePrincipalRaisonSociale()).isEqualTo("Nouveau nom");
        assertThat(ligne.getPartenairePrincipalEmail()).isEqualTo("contact@exemple.fr");
    }

    @Test
    void uneValeurNulleNEffacePas() {
        ligneExistante("123456789");
        maitreRepond(null);

        service.synchroniser();

        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("123456789");
        verify(reglages, never()).save(any());
    }

    @Test
    void uneValeurNulleSansLigneNeCreeRien() {
        maitreRepond(null);

        service.synchroniser();

        verify(reglages, never()).save(any());
    }

    @Test
    void unEchecDeLectureConserve() {
        ligneExistante("123456789");
        when(client.lirePartenairePrincipal()).thenReturn(Optional.empty());

        service.synchroniser();

        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("123456789");
        verify(reglages, never()).save(any());
    }

    @Test
    void unSirenInvalideEstIgnore() {
        ligneExistante("123456789");
        for (String invalide : new String[] {"12345", "1234567890", "12345678a", "abcdefghi", "", "  "}) {
            maitreRepond(invalide);
            service.synchroniser();
        }

        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("123456789");
        verify(reglages, never()).save(any());
    }

    @Test
    void unSirenInvalideSansLigneNeCreeRien() {
        maitreRepond("12345");

        service.synchroniser();

        verify(reglages, never()).save(any());
    }

    @Test
    void unChangementMetAJourLaLigne() {
        ligneExistante("123456789");
        Instant avant = Instant.now();
        maitreRepond("987654321");

        service.synchroniser();

        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("987654321");
        assertThat(ligne.getRecuA()).isAfterOrEqualTo(avant);
    }

    @Test
    void unSirenAvecSeparateursEstNormalise() {
        maitreRepond("123 456 789");

        service.synchroniser();

        assertThat(ligne.getPartenairePrincipalSiren()).isEqualTo("123456789");
    }

    @Test
    void uneValeurIdentiqueNeChangeRien() {
        ligneExistante("123456789");
        Instant ancien = ligne.getRecuA();
        maitreRepond("123456789");

        service.synchroniser();

        assertThat(ligne.getRecuA()).isEqualTo(ancien);
        verify(reglages, never()).save(any());
    }

    @Test
    void uneExceptionNeRemontePas() {
        when(client.lirePartenairePrincipal()).thenThrow(new IllegalStateException("boom"));

        service.synchroniser();

        verify(reglages, never()).save(any());
    }
}
