package com.logicielpourtous.site.features.clients;

/**
 * Gestion des membres refusee : l'appelant n'est pas gestionnaire de la societe active, ou l'appartenance visee n'est pas
 * dans sa societe et son tenant. Le message est identique quelle qu'en soit la cause.
 */
public class AccesMembresRefuseException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AccesMembresRefuseException() {
        super("Acces refuse.");
    }
}
