package com.logicielpourtous.site.features.commun;

/**
 * Demande de creation d'un compte adressee au Maitre par un serveur enrole : adresse, nom affiche, societe du serveur
 * demandeur, role voulu et libelle de la societe (facultatif, montre a la personne dans la demande d'acceptation). Le
 * Maitre ne fait confiance a aucun de ces champs (adresse normalisee, role plafonne, libelle borne et presente comme
 * declare par le serveur).
 */
public record DemandeCreation(String email, String nom, Long societeIdServeur, String role, String nomSociete) {

    /** Demande sans libelle de societe. */
    public DemandeCreation(String email, String nom, Long societeIdServeur, String role) {
        this(email, nom, societeIdServeur, role, null);
    }
}
