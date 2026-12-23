package com.logicielpourtous.site.features.clients;

/** Validation manuelle : la décision appartient au principal, la garde ne s'oppose à rien. */
public class ValidationManuelle implements ValidationDemandePartenariat {

    @Override
    public Validation verifier(DemandePartenariat demande) {
        return new Validation(true, "validation manuelle");
    }
}
