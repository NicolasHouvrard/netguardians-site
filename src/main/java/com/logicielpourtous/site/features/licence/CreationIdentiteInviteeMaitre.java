package com.logicielpourtous.site.features.licence;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Conditional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import com.logicielpourtous.site.features.commun.AdressesEmail;
import com.logicielpourtous.site.features.commun.AnnuaireIdentites;
import com.logicielpourtous.site.features.commun.AnnuaireIdentites.IdentiteAnnuaire;
import com.logicielpourtous.site.features.commun.AnnuaireIndisponibleException;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.ComptesIdentites;
import com.logicielpourtous.site.features.commun.CreationIdentiteInvitee;
import com.logicielpourtous.site.features.commun.IdentiteDejaDansAnnuaireException;
import com.logicielpourtous.site.features.commun.SurMaitre;

/**
 * Sur le Maitre : identite sans mot de passe d'une personne invitee dans une societe. Meme chaine d'etapes que la
 * creation demandee par un serveur enrole ({@link IdentitesCreees}), sans rattachement. Tout refus est silencieux
 * ({@code false}). L'appelant ne doit pas l'envelopper dans sa propre transaction : l'annuaire est appele hors
 * transaction.
 */
@Service
@Conditional(SurMaitre.class)
public class CreationIdentiteInviteeMaitre implements CreationIdentiteInvitee {

    private static final Logger log = LoggerFactory.getLogger(CreationIdentiteInviteeMaitre.class);

    /** Demandeur de la note de creation pour une invitation faite depuis le Maitre lui-meme (aucun serveur enrole). */
    private static final long DEMANDEUR_MAITRE = 0L;

    private final IdentiteCompteRepository identites;
    private final AdministrateurFedereRepository administrateursFederes;
    private final ComptesAdministrateurs comptesAdministrateurs;
    private final ComptesIdentites comptesIdentites;
    private final ObjectProvider<AnnuaireIdentites> annuaire;
    private final TransactionOperations transactions;
    private final IdentitesCreees creations;
    private final Clock horloge = Clock.systemUTC();

    public CreationIdentiteInviteeMaitre(IdentiteCompteRepository identites,
                                         AdministrateurFedereRepository administrateursFederes,
                                         ComptesAdministrateurs comptesAdministrateurs,
                                         ComptesIdentites comptesIdentites, ObjectProvider<AnnuaireIdentites> annuaire,
                                         TransactionOperations transactions) {
        this.identites = identites;
        this.administrateursFederes = administrateursFederes;
        this.comptesAdministrateurs = comptesAdministrateurs;
        this.comptesIdentites = comptesIdentites;
        this.annuaire = annuaire;
        this.transactions = transactions;
        this.creations = new IdentitesCreees(identites, comptesAdministrateurs, horloge,
                CreationCompteService.DUREE_CREATION_EN_COURS);
    }

    @Override
    public boolean eligible(String email) {
        Optional<String> adresse = AdressesEmail.normaliser(email);
        if (adresse.isEmpty()) {
            return false;
        }
        try {
            String mail = adresse.get();
            if (administrateursFederes.existsByEmailIgnoreCase(mail)) {
                return false;
            }
            if (identites.findByEmail(mail).map(i -> i.getEtat() == IdentiteCompte.Etat.BLOQUEE).orElse(false)) {
                return false;
            }
            return comptesAdministrateurs.trouver(mail).map(c -> c.actif() && !c.administrateur()).orElse(true);
        }
        catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean relancerInvitationAnnuaire(String email) {
        Optional<String> adresse = AdressesEmail.normaliser(email);
        AnnuaireIdentites annuaireDisponible = annuaire.getIfAvailable();
        if (adresse.isEmpty() || annuaireDisponible == null) {
            return false;
        }
        try {
            String mail = adresse.get();
            boolean parInvitation = identites.findByEmail(mail).filter(i -> i.getEtat() == IdentiteCompte.Etat.ACTIVE).isPresent()
                    && comptesAdministrateurs.trouver(mail)
                            .map(c -> c.actif() && c.ssoSeulement() && !c.administrateur()).orElse(false);
            return parInvitation && annuaireDisponible.envoyerInvitation(mail);
        }
        catch (AnnuaireIndisponibleException | RuntimeException e) {
            log.warn("Invitation de l'annuaire non renvoyée ({})", e.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public boolean assurer(String email, String nom) {
        Optional<String> adresse = AdressesEmail.normaliser(email);
        AnnuaireIdentites annuaireDisponible = annuaire.getIfAvailable();
        if (adresse.isEmpty() || annuaireDisponible == null) {
            return false;
        }
        String mail = adresse.get();
        String affiche = nom == null || nom.isBlank() ? null : nom.strip();
        try {
            try {
                return traiter(mail, affiche, annuaireDisponible);
            } catch (DataIntegrityViolationException premiere) {
                // Course perdue contre une autre instance : on relit l'etat gagnant et on reprend une fois.
                return traiter(mail, affiche, annuaireDisponible);
            }
        } catch (AnnuaireIndisponibleException | RuntimeException e) {
            log.warn("Identité d'un invité non créée ({})", e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean traiter(String mail, String nom, AnnuaireIdentites annuaireDisponible)
            throws AnnuaireIndisponibleException {
        if (administrateursFederes.existsByEmailIgnoreCase(mail)) {
            return false;
        }
        Optional<IdentiteCompte> connue = identites.findByEmail(mail);
        if (creations.compteLocalReserve(mail, connue.isPresent())) {
            return false;
        }
        if (connue.isPresent()) {
            if (connue.get().getEtat() == IdentiteCompte.Etat.BLOQUEE) {
                return false;
            }
            transactions.executeWithoutResult(e -> comptesIdentites.assurerCompteLocal(mail, nom));
            return true;
        }
        IdentiteAnnuaire dansAnnuaire;
        boolean creee = false;
        Optional<IdentiteAnnuaire> trouvee = annuaireDisponible.chercher(mail);
        Instant depuis = horloge.instant().minus(CreationCompteService.DUREE_CREATION_EN_COURS);
        if (trouvee.isPresent()) {
            if (!trouvee.get().actif()) {
                return false;
            }
            dansAnnuaire = trouvee.get();
            if (identites.creationEnCoursPour(mail, DEMANDEUR_MAITRE, DEMANDEUR_MAITRE, depuis)) {
                // Creee par une tentative precedente dont la suite s'est perdue : creation terminee.
                creee = true;
            } else if (identites.creationEnCours(mail, depuis)) {
                return false;
            }
        } else {
            creations.reserverCreation(mail, DEMANDEUR_MAITRE, DEMANDEUR_MAITRE);
            try {
                dansAnnuaire = creations.creerDansAnnuaire(annuaireDisponible, mail, nom);
                creee = true;
            } catch (IdentiteDejaDansAnnuaireException e) {
                identites.retirerCreationEnCours(mail);
                Optional<IdentiteAnnuaire> existante = annuaireDisponible.chercher(mail);
                if (existante.isEmpty() || !existante.get().actif()) {
                    return false;
                }
                dansAnnuaire = existante.get();
            }
        }
        String uid = dansAnnuaire.uid();
        transactions.executeWithoutResult(e -> {
            creations.enregistrer(mail, nom, uid);
            comptesIdentites.assurerCompteLocal(mail, nom);
        });
        if (creee && !annuaireDisponible.envoyerInvitation(mail)) {
            return false;
        }
        return true;
    }
}
