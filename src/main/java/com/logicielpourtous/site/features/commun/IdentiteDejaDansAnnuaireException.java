package com.logicielpourtous.site.features.commun;

/**
 * L'annuaire a refuse une creation parce qu'un utilisateur porte deja cet identifiant : la creation n'est pas de
 * l'appelant. Sous-classe de {@link AnnuaireIndisponibleException} : un appelant qui ne la distingue pas la traite
 * comme une indisponibilite (echec ferme).
 */
public class IdentiteDejaDansAnnuaireException extends AnnuaireIndisponibleException {

    public IdentiteDejaDansAnnuaireException() {
        super("Identite deja presente dans l'annuaire");
    }
}
