package com.logicielpourtous.site.features.customers;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.clients.AccesRefuseException;
import com.logicielpourtous.site.features.clients.ComptesAutreSociete;
import com.logicielpourtous.site.features.clients.FicheAcces;
import com.logicielpourtous.site.features.portal.PortalUserService;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Point commun des regles sur les comptes de connexion portes par des contacts : toute modification d'un contact qui
 * a un compte, et toute suppression qui emporte des contacts avec compte (contact, site, fiche), est reservee a
 * l'ADMIN, et les comptes concernes suivent la suppression.
 */
@Component
public class ComptesDesContacts {

    public static final String ACTION_IMPOSSIBLE = "Action impossible pour ce compte.";
    public static final String ADRESSE_GEREE_PAR_SSO =
            "L'adresse de ce compte est gérée par la connexion unique et ne peut pas être changée ici.";

    private final FicheAcces ficheAcces;
    private final UserRepository userRepository;
    private final PortalUserService portalUserService;
    private final ComptesAutreSociete autreSociete;

    public ComptesDesContacts(FicheAcces ficheAcces, UserRepository userRepository, PortalUserService portalUserService,
            ComptesAutreSociete autreSociete) {
        this.autreSociete = autreSociete;
        this.ficheAcces = ficheAcces;
        this.userRepository = userRepository;
        this.portalUserService = portalUserService;
    }

    /**
     * Compte gerable depuis les ecrans de la fiche : regle du portail, et compte non rattache a une autre societe que
     * celle de la fiche (sauf ADMIN du partenaire principal).
     */
    public boolean gerable(User compte, Long customerId) {
        return portalUserService.gerableDepuisLesEcransClients(compte, customerId)
                && !autreSociete.rattacheAilleurs(compte.getId(), customerId);
    }

    /** Refus indiscernable de celui d'une fiche hors perimetre. */
    public void exigerAdmin() {
        if (!ficheAcces.estAdmin()) {
            throw new AccesRefuseException();
        }
    }

    /**
     * Garde-fous avant de modifier un contact existant : sans compte, rien a verifier ; avec compte, ADMIN, compte
     * gerable depuis les ecrans de fiche et adresse modifiable. Retourne le message d'erreur a afficher, ou vide.
     */
    public Optional<String> refusDeModification(Contact contact, Long customerId, String nouvelEmail,
            boolean adminRequis) {
        if (contact.getUserId() == null) {
            return Optional.empty();
        }
        if (adminRequis) {
            exigerAdmin();
        }
        Optional<User> compte = userRepository.findById(contact.getUserId());
        if (compte.filter(u -> !gerable(u, customerId)).isPresent()) {
            return Optional.of(ACTION_IMPOSSIBLE);
        }
        if (compte.filter(u -> u.changementEmailInterdit(nouvelEmail)).isPresent()) {
            return Optional.of(ADRESSE_GEREE_PAR_SSO);
        }
        return Optional.empty();
    }

    /** Reporte le nom et l'adresse du contact sur son compte. */
    public void propagerAuCompte(Contact contact, String email) {
        if (contact.getUserId() == null) {
            return;
        }
        userRepository.findById(contact.getUserId()).ifPresent(u -> {
            u.setFullName(contact.getFirstName() + " " + contact.getLastName());
            if (email != null) {
                u.changerEmail(email);
            }
            userRepository.save(u);
        });
    }

    /**
     * Supprime les comptes de ces contacts avant leur suppression. Sans compte : rien a faire, aucun role exige.
     * Avec compte : ADMIN exige si {@code adminRequis} (ecrans de l'intranet ; l'espace client, lui, agit sur sa propre
     * societe). Retourne faux, sans rien supprimer, si un compte ne peut pas etre gere depuis les ecrans de fiche
     * (voir {@link #gerable}).
     *
     * <p>A appeler dans la transaction qui supprime aussi les contacts (voir {@link SuppressionsClient}) : les comptes
     * ne doivent pas disparaitre si la suppression suivante echoue.</p>
     */
    boolean supprimerLesComptes(Collection<Contact> contacts, Long customerId, boolean adminRequis) {
        List<Long> userIds = contacts.stream().map(Contact::getUserId).filter(java.util.Objects::nonNull).toList();
        if (userIds.isEmpty()) {
            return true;
        }
        if (adminRequis) {
            exigerAdmin();
        }
        List<User> comptes = userIds.stream().map(userRepository::findById).flatMap(Optional::stream).toList();
        if (comptes.stream().anyMatch(u -> !gerable(u, customerId))) {
            return false;
        }
        comptes.forEach(userRepository::delete);
        return true;
    }
}
