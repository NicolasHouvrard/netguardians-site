package com.logicielpourtous.site.features.commun;

import java.time.Instant;
import java.util.Optional;

/**
 * Annuaire des identites du compte unique (lldap), tenu par le Maitre. Toute operation peut lever
 * {@link AnnuaireIndisponibleException} : l'appelant decide quoi faire (jamais de repli silencieux).
 */
public interface AnnuaireIdentites {

    /**
     * L'annuaire est-il utilisable (configure) ? Faux : l'appelant le traite comme un annuaire absent, avant tout
     * travail. Vrai par defaut.
     */
    default boolean disponible() {
        return true;
    }

    /** Identite portant cet e-mail (casse indifferente), vide si inconnue. */
    Optional<IdentiteAnnuaire> chercher(String email) throws AnnuaireIndisponibleException;

    /**
     * Cree l'identite SANS mot de passe : la personne le choisit via l'invitation.
     *
     * @throws IdentiteDejaDansAnnuaireException l'annuaire indique qu'un utilisateur porte deja cet identifiant
     */
    IdentiteAnnuaire creer(String email, String nom) throws AnnuaireIndisponibleException;

    /**
     * Declenche l'e-mail de reinitialisation de mot de passe de l'annuaire pour cette adresse.
     *
     * @return {@code true} si la demande a ete acceptee par l'annuaire, {@code false} si aucune identite ne porte cette
     *         adresse (ce n'est pas une indisponibilite : rien n'a ete demande a l'annuaire)
     */
    boolean envoyerInvitation(String email) throws AnnuaireIndisponibleException;

    /** {@code creeeA} : date de creation donnee par l'annuaire, {@code null} si inconnue. */
    record IdentiteAnnuaire(String uid, String email, boolean actif, Instant creeeA) {

        public IdentiteAnnuaire(String uid, String email, boolean actif) {
            this(uid, email, actif, null);
        }
    }
}
