package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.jupiter.api.Test;

import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Echec ferme : une erreur de lecture ne donne jamais une erreur 500, mais « pas de fiche ». */
class FicheSocieteActiveTest {

    @Test
    void erreurDuRegistreOuDesCapacites_donneVide() {
        IdentiteContrat identite = mock(IdentiteContrat.class);
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of("ROLE_GESTIONNAIRE"), 5L, 2L, "MASTER"));
        CapaciteSocieteRepository capacites = mock(CapaciteSocieteRepository.class);
        when(capacites.findBySocieteId(any())).thenThrow(new IllegalStateException("panne"));
        FicheSocieteActive service = new FicheSocieteActive(identite, mock(SocieteIdentiteRepository.class), capacites);

        assertThat(service.courante()).isEmpty();
    }
}
