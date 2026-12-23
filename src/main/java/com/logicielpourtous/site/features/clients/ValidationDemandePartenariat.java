package com.logicielpourtous.site.features.clients;

/**
 * Garde de validation d'une demande de partenariat, appelée avant toute écriture lors de l'acceptation. Réponse
 * synchrone. L'implémentation par défaut est {@link ValidationManuelle} ; un bean de ce type défini ailleurs la
 * remplace (futur contrôle de paiement).
 */
public interface ValidationDemandePartenariat {

    Validation verifier(DemandePartenariat demande);

    /** @param acceptable la demande peut être acceptée ; @param raison explication affichable */
    record Validation(boolean acceptable, String raison) {
    }
}
