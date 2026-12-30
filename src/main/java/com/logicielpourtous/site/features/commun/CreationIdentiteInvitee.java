package com.logicielpourtous.site.features.commun;

/**
 * Creation, sur le Maitre, de l'identite d'une personne invitee a rejoindre une societe (module {@code licence}).
 * Aucun rattachement n'est cree : l'appartenance n'existe qu'a l'acceptation de l'invitation.
 */
public interface CreationIdentiteInvitee {

    /**
     * Assure qu'une identite et un compte local sans droit existent pour cette adresse ; une nouvelle identite recoit
     * l'invitation de l'annuaire a definir son mot de passe.
     *
     * @return {@code true} si l'identite et le compte local existent (desormais ou deja) ; {@code false} sinon, sans
     *         raison (compte reserve, identite bloquee ou inactive, annuaire indisponible) : l'appelant ne doit rien en
     *         deduire pour son propre interlocuteur
     */
    boolean assurer(String email, String nom);

    /**
     * Cette adresse peut-elle recevoir une invitation ? Non pour un administrateur federe, une identite bloquee, un
     * compte inactif ou un compte d'administration ; oui pour une adresse sans compte et pour un compte ordinaire.
     */
    boolean eligible(String email);

    /**
     * Redemande a l'annuaire l'invitation a definir son mot de passe, pour une identite creee par invitation dont le
     * compte local est ouvert seulement par la connexion unique ; sans effet sinon.
     *
     * @return {@code true} si l'annuaire a accepte la demande
     */
    boolean relancerInvitationAnnuaire(String email);
}
