package com.logicielpourtous.agent;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;

/**
 * {@link VerificationPeriodique} ne fait que demander un cycle a {@link ReveilController} (meme
 * verrou que {@code POST /reveil}) ; jamais d'appel direct a l'orchestrateur.
 */
class VerificationPeriodiqueTest {

    private final ReveilController reveil = mock(ReveilController.class);

    @Test
    void verifier_active_demandeUnCycle() {
        new VerificationPeriodique(reveil, true, 600_000, 120_000).verifier();

        verify(reveil).demanderCycle();
    }

    @Test
    void verifier_desactivee_neDemandeRien() {
        VerificationPeriodique verification = new VerificationPeriodique(reveil, false, 600_000, 120_000);

        verification.verifier();
        verification.annoncerAuDemarrage();

        verifyNoInteractions(reveil);
    }
}
