package com.logicielpourtous.site.features.commun;

/**
 * Demande de creation d'un compte adressee au Maitre par un serveur enrole : adresse, nom affiche, societe du serveur
 * demandeur et role voulu. Le Maitre ne fait confiance a aucun de ces champs (adresse normalisee, role plafonne).
 */
public record DemandeCreation(String email, String nom, Long societeIdServeur, String role) {
}
