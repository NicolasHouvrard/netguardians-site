package com.logicielpourtous.site.features.licence;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.logicielpourtous.site.features.commun.AnnuaireIdentites;
import com.logicielpourtous.site.features.commun.AnnuaireIdentites.IdentiteAnnuaire;
import com.logicielpourtous.site.features.commun.AnnuaireIndisponibleException;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs.StatutCompte;
import com.logicielpourtous.site.features.commun.IdentiteDejaDansAnnuaireException;

/**
 * Etapes communes de creation d'une identite sans mot de passe sur le Maitre : note de creation avant l'appel a
 * l'annuaire, creation dans l'annuaire, enregistrement de l'identite chez le Maitre, controle des comptes locaux
 * reserves. Partagees par {@link CreationCompteService} (demande d'un serveur enrole) et par l'invitation d'un membre de
 * societe, sans aucun rattachement ici.
 */
final class IdentitesCreees {

    private static final Logger log = LoggerFactory.getLogger(IdentitesCreees.class);

    private final IdentiteCompteRepository identites;
    private final ComptesAdministrateurs comptesAdministrateurs;
    private final Clock horloge;
    private final Duration dureeCreationEnCours;

    IdentitesCreees(IdentiteCompteRepository identites, ComptesAdministrateurs comptesAdministrateurs, Clock horloge,
                    Duration dureeCreationEnCours) {
        this.identites = identites;
        this.comptesAdministrateurs = comptesAdministrateurs;
        this.horloge = horloge;
        this.dureeCreationEnCours = dureeCreationEnCours;
    }

    /**
     * Pose la note de creation (ecriture atomique) : nouvelle, ou reprise si elle est de ce meme demandeur ou perimee.
     * Note encore valable d'un autre demandeur : {@link CreationCompteIndisponibleException}, a rejouer.
     */
    void reserverCreation(String email, Long serveurId, Long societeId) {
        Instant maintenant = horloge.instant();
        if (identites.reserverCreation(email, serveurId, societeId, maintenant) == 1) {
            return;
        }
        if (identites.reprendreCreation(email, serveurId, societeId, maintenant,
                maintenant.minus(dureeCreationEnCours)) == 1) {
            return;
        }
        throw new CreationCompteIndisponibleException();
    }

    /**
     * Cree l'identite dans l'annuaire. En cas d'echec, la note de creation n'est retiree que si l'annuaire confirme
     * n'avoir rien cree ; sinon (delai depasse, annuaire muet) elle est gardee pour le nouvel essai.
     */
    IdentiteAnnuaire creerDansAnnuaire(AnnuaireIdentites annuaire, String email, String nom)
            throws AnnuaireIndisponibleException {
        try {
            return annuaire.creer(email, nom);
        } catch (IdentiteDejaDansAnnuaireException e) {
            throw e;
        } catch (AnnuaireIndisponibleException e) {
            try {
                if (annuaire.chercher(email).isEmpty()) {
                    identites.retirerCreationEnCours(email);
                }
            } catch (AnnuaireIndisponibleException | RuntimeException verification) {
                log.warn("Création dans l'annuaire non vérifiable ({})", verification.getClass().getSimpleName());
            }
            throw e;
        }
    }

    /** Enregistre l'identite chez le Maitre ; la note de creation disparait dans la meme transaction. */
    IdentiteCompte enregistrer(String email, String nom, String uid) {
        IdentiteCompte i = new IdentiteCompte();
        i.setEmail(email);
        i.setLldapUid(uid);
        i.setNom(nom);
        IdentiteCompte enregistree = identites.saveAndFlush(i);
        identites.retirerCreationEnCours(email);
        return enregistree;
    }

    /**
     * Vrai si un compte local du Maitre porte cette adresse et n'est pas le compte sans droit d'une identite deja
     * enregistree (compte de secours, compte ordinaire, administrateur) ; vrai aussi si la recherche est ambigue.
     */
    boolean compteLocalReserve(String email, boolean identiteConnue) {
        Optional<StatutCompte> compte;
        try {
            compte = comptesAdministrateurs.trouver(email);
        } catch (RuntimeException e) {
            return true;
        }
        if (compte.isEmpty()) {
            return false;
        }
        StatutCompte s = compte.get();
        return !(identiteConnue && s.ssoSeulement() && !s.administrateur());
    }
}
