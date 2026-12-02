package com.logicielpourtous.site.features.licence;

/**
 * Le serveur appelant a atteint sa limite horaire d'adresses distinctes : la demande n'a pas ete traitee et peut etre
 * rejouee plus tard. Ne depend que du volume de l'appelant (aucun renseignement sur l'adresse) et ne voyage jamais dans
 * une reponse « refusee ». Message generique, sans cause chainee.
 */
public class CreationCompteLimiteAtteinteException extends RuntimeException {

    public CreationCompteLimiteAtteinteException() {
        super("Limite de demandes atteinte, reessayer plus tard");
    }
}
