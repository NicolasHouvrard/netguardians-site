package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

class PartenairePrincipalContratImplTest {

    private final PartenaireReferentService referent = mock(PartenaireReferentService.class);
    private final EtatPartenaireRepository etats = mock(EtatPartenaireRepository.class);
    private final PartenairePrincipalContratImpl contrat = new PartenairePrincipalContratImpl(referent, etats);

    private static EtatPartenaire etat(String valeur) {
        EtatPartenaire e = new EtatPartenaire();
        e.setSocieteId(5L);
        e.setEtat(valeur);
        return e;
    }

    @Test
    void partenaireValideSansEtatEstPresent() {
        when(referent.partenaireDefaut()).thenReturn(5L);
        when(etats.findById(5L)).thenReturn(Optional.empty());
        assertThat(contrat.societeId()).contains(5L);
    }

    @Test
    void partenaireActifEstPresent() {
        when(referent.partenaireDefaut()).thenReturn(5L);
        when(etats.findById(5L)).thenReturn(Optional.of(etat("ACTIF")));
        assertThat(contrat.societeId()).contains(5L);
    }

    @Test
    void partenaireLimiteEstPresent() {
        when(referent.partenaireDefaut()).thenReturn(5L);
        when(etats.findById(5L)).thenReturn(Optional.of(etat("LIMITE")));
        assertThat(contrat.societeId()).contains(5L);
    }

    @Test
    void partenaireBloqueEstVide() {
        when(referent.partenaireDefaut()).thenReturn(5L);
        when(etats.findById(5L)).thenReturn(Optional.of(etat("BLOQUE")));
        assertThat(contrat.societeId()).isEmpty();
    }

    @Test
    void aucunPartenaireEstVide() {
        when(referent.partenaireDefaut()).thenThrow(new PartenaireDefautAbsentException("aucun"));
        assertThat(contrat.societeId()).isEmpty();
    }

    @Test
    void touteExceptionEstVide() {
        when(referent.partenaireDefaut()).thenThrow(new IllegalStateException("panne"));
        assertThat(contrat.societeId()).isEmpty();
    }

    @Test
    void erreurDeLectureDeLEtatEstVide() {
        when(referent.partenaireDefaut()).thenReturn(5L);
        when(etats.findById(5L)).thenThrow(new RuntimeException("base"));
        assertThat(contrat.societeId()).isEmpty();
    }
}
