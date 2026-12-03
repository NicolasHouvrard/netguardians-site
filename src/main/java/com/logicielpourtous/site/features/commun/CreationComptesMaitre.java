package com.logicielpourtous.site.features.commun;

import java.util.Optional;

/**
 * Appels d'un serveur enrole au Maitre pour la creation des comptes (module {@code licence}, utilise par le module
 * {@code user}) : demande de creation et lecture de l'etat du rattachement obtenu. Echec ferme, sans exception pour un
 * echec d'appel ; la cle d'authentification et les contenus ne sont jamais journalises.
 */
public interface CreationComptesMaitre {

    /**
     * Etat d'un rattachement lu sur le Maitre : les six etats du Maitre, plus {@link #INCONNU} (rattachement inconnu
     * ou d'un autre serveur), {@link #NON_AUTORISE} (ce serveur n'est pas autorise par le Maitre) et
     * {@link #INDISPONIBLE} (Maitre injoignable, occupe, ou reponse inexploitable : a relire plus tard).
     */
    enum EtatRattachement {
        EN_ATTENTE_ACCEPTATION, EN_ATTENTE_ACTIVATION, ACTIF, REFUSE, EXPIRE, SUSPENDU, INCONNU, NON_AUTORISE,
        INDISPONIBLE
    }

    /**
     * Demande au Maitre la creation d'un compte. Jamais rejouee automatiquement.
     *
     * @return la reponse du Maitre, ou vide pour tout echec (pas de cle, Maitre injoignable, statut autre que 200,
     *         contenu inexploitable)
     */
    Optional<ResultatCreation> demanderCreationCompte(DemandeCreation demande);

    /**
     * Etat actuel du rattachement {@code rattachementId} de ce serveur.
     *
     * @throws IllegalArgumentException si l'identifiant est absent ou non positif (aucun appel)
     */
    EtatRattachement statutCreation(Long rattachementId);
}
