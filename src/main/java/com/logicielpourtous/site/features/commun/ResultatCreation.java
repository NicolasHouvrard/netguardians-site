package com.logicielpourtous.site.features.commun;

/**
 * Reponse du Maitre a une {@link DemandeCreation}. {@link Statut#REFUSEE} ne porte jamais de raison ni de
 * rattachement : toutes les causes de refus donnent la meme reponse.
 */
public record ResultatCreation(Statut statut, Long rattachementId) {

    public enum Statut {
        /** Identite nouvelle : l'invitation a definir un mot de passe est partie, le compte local peut etre cree inactif. */
        INVITATION_ENVOYEE,
        /** Identite deja connue : la personne doit accepter le rattachement, rien n'est a creer pour l'instant. */
        ACCEPTATION_DEMANDEE,
        /** Rattachement deja actif pour cette personne et cette societe. */
        DEJA_ACTIF,
        /** Creation impossible (sans raison). */
        REFUSEE
    }

    public static ResultatCreation refusee() {
        return new ResultatCreation(Statut.REFUSEE, null);
    }
}
