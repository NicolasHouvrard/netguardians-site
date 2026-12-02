package com.logicielpourtous.site.features.commun;

/** L'annuaire n'a pas repondu correctement (reseau, delai, refus, corps invalide). */
public class AnnuaireIndisponibleException extends Exception {

    public AnnuaireIndisponibleException(String message) {
        super(message);
    }

    public AnnuaireIndisponibleException(String message, Throwable cause) {
        super(message, cause);
    }
}
