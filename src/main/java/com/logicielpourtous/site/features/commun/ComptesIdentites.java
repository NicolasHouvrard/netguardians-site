package com.logicielpourtous.site.features.commun;

/**
 * Comptes locaux du Maitre dont la creation d'identites (module {@code licence}) a besoin. Interface de {@code commun}
 * implementee par le module {@code user}.
 */
public interface ComptesIdentites {

    /**
     * Assure qu'un compte local existe pour cette adresse (normalisee par l'implementation) : s'il n'en existe aucun,
     * cree un compte actif, sans role, ouvert seulement par la connexion unique, e-mail verifie, sans mot de passe
     * utilisable, au tenant de ce serveur. Un compte existant n'est jamais modifie. Rejoint la transaction de
     * l'appelant.
     */
    void assurerCompteLocal(String email, String nom);
}
