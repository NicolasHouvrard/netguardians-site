package com.logicielpourtous.site.features.licence;

/**
 * Garde pluggable de l'approbation d'une demande de nouveau serveur. L'implementation par defaut
 * ({@link ApprobationServeurManuelle}) laisse la decision a l'ADMIN Serveur qui clique sur « Approuver » ; une regle
 * automatique (paiement recu, quota, etc.) pourra la remplacer plus tard sans toucher au reste. La reponse est
 * synchrone : « approuvable » ou non.
 */
public interface ApprobationServeur {

    /** {@code true} si la demande peut etre approuvee maintenant ; {@code false} la laisse en l'etat (RECUE). */
    boolean approuvable(DemandeServeur demande);
}
