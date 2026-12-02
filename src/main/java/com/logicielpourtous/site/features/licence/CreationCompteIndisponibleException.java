package com.logicielpourtous.site.features.licence;

/**
 * La creation n'a pas pu aboutir faute d'annuaire ou d'envoi disponible : rien n'est acquis cote serveur demandeur,
 * la demande peut etre rejouee. Message generique, sans cause chainee.
 */
public class CreationCompteIndisponibleException extends RuntimeException {

    public CreationCompteIndisponibleException() {
        super("Creation de compte momentanement impossible");
    }
}
