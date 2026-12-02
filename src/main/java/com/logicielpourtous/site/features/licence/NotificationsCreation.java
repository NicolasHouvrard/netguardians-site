package com.logicielpourtous.site.features.licence;

/** Envoi, par le Maitre, de la demande d'acceptation d'un rattachement a la personne concernee. */
public interface NotificationsCreation {

    /**
     * Envoie a l'adresse de l'identite du rattachement le lien d'acceptation portant {@code jetonClair} (jamais
     * journalise ni conserve). {@code nomSociete} peut etre vide.
     */
    void demanderAcceptation(RattachementCompte r, String jetonClair, String nomSociete);
}
