package com.logicielpourtous.site.features.licence;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import com.logicielpourtous.site.features.commun.AdressesEmail;
import com.logicielpourtous.site.features.commun.AnnuaireIdentites;
import com.logicielpourtous.site.features.commun.AnnuaireIdentites.IdentiteAnnuaire;
import com.logicielpourtous.site.features.commun.AnnuaireIndisponibleException;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs.StatutCompte;
import com.logicielpourtous.site.features.commun.ComptesIdentites;
import com.logicielpourtous.site.features.commun.DemandeCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation.Statut;

/**
 * Sur le Maitre : traite la demande de creation d'un compte envoyee par un serveur enrole.
 * <ul>
 *   <li>Refus (toujours la meme reponse, sans raison) : serveur inconnu ou revoque, adresse invalide, societe absente,
 *       role hors du {@link PlafondRoles}, adresse d'un administrateur federe, adresse d'un compte local du Maitre qui
 *       n'est pas celui d'une identite (comptes de secours compris), identite bloquee, rattachement suspendu.</li>
 *   <li>Adresse inconnue de l'annuaire : l'identite est creee dans l'annuaire, PUIS enregistree chez le Maitre avec un
 *       rattachement en attente d'activation, et l'invitation a definir le mot de passe est envoyee par l'annuaire.</li>
 *   <li>Adresse deja connue : aucune nouvelle identite ; rattachement en attente d'acceptation (7 jours) avec un jeton
 *       aleatoire de 256 bits dont seule l'empreinte SHA-256 est stockee ; la personne recoit le lien.</li>
 *   <li>Dans les deux cas, un compte local du Maitre sans droit est assure ({@link ComptesIdentites}) pour que la
 *       personne puisse se connecter par Authelia a la page d'acceptation.</li>
 *   <li>Demande rejouee : meme rattachement, et aucun nouvel envoi avant {@code app.comptes.delai-renvoi} (15 minutes
 *       par defaut) depuis le dernier envoi de ce Maitre ; une relance de demande d'acceptation remplace le jeton.</li>
 * </ul>
 * Une seule demande a la fois par adresse normalisee (verrous repartis par adresse), envois compris : deux demandes
 * simultanees pour la meme adresse donnent une seule identite et une seule invitation. Annuaire ou envoi indisponible :
 * {@link CreationCompteIndisponibleException}, rien n'est acquis et la demande peut etre rejouee.
 */
@Service
@Conditional(SurMaitre.class)
public class CreationCompteService {

    static final Duration VALIDITE_ACCEPTATION = Duration.ofDays(7);

    private static final Logger log = LoggerFactory.getLogger(CreationCompteService.class);
    private static final int NOM_MAX = 200;
    private static final int NOMBRE_VERROUS = 64;

    private final IdentiteCompteRepository identites;
    private final RattachementCompteRepository rattachements;
    private final LicenceServeurRepository serveurs;
    private final AdministrateurFedereRepository administrateursFederes;
    private final ComptesAdministrateurs comptesAdministrateurs;
    private final ComptesIdentites comptesIdentites;
    private final Supplier<AnnuaireIdentites> annuaire;
    private final Supplier<NotificationsCreation> notifications;
    private final PlafondRoles plafond;
    private final TransactionOperations transactions;
    private final Clock horloge;
    private final Duration delaiRenvoi;

    private final ReentrantLock[] verrous = new ReentrantLock[NOMBRE_VERROUS];
    /** Dernier envoi (invitation ou demande d'acceptation) par rattachement, pour le delai de renvoi. */
    private final Map<Long, Instant> derniersEnvois = new ConcurrentHashMap<>();

    @Autowired
    public CreationCompteService(IdentiteCompteRepository identites, RattachementCompteRepository rattachements,
                                 LicenceServeurRepository serveurs, AdministrateurFedereRepository administrateursFederes,
                                 ComptesAdministrateurs comptesAdministrateurs, ComptesIdentites comptesIdentites,
                                 ObjectProvider<AnnuaireIdentites> annuaire,
                                 ObjectProvider<NotificationsCreation> notifications, PlafondRoles plafond,
                                 TransactionOperations transactions,
                                 @Value("${app.comptes.delai-renvoi:PT15M}") Duration delaiRenvoi) {
        this(identites, rattachements, serveurs, administrateursFederes, comptesAdministrateurs, comptesIdentites,
                annuaire::getIfAvailable, notifications::getIfAvailable, plafond, transactions, Clock.systemUTC(),
                delaiRenvoi);
    }

    CreationCompteService(IdentiteCompteRepository identites, RattachementCompteRepository rattachements,
                          LicenceServeurRepository serveurs, AdministrateurFedereRepository administrateursFederes,
                          ComptesAdministrateurs comptesAdministrateurs, ComptesIdentites comptesIdentites,
                          Supplier<AnnuaireIdentites> annuaire, Supplier<NotificationsCreation> notifications,
                          PlafondRoles plafond, TransactionOperations transactions, Clock horloge, Duration delaiRenvoi) {
        this.identites = identites;
        this.rattachements = rattachements;
        this.serveurs = serveurs;
        this.administrateursFederes = administrateursFederes;
        this.comptesAdministrateurs = comptesAdministrateurs;
        this.comptesIdentites = comptesIdentites;
        this.annuaire = annuaire;
        this.notifications = notifications;
        this.plafond = plafond;
        this.transactions = transactions;
        this.horloge = horloge;
        this.delaiRenvoi = delaiRenvoi;
        for (int i = 0; i < NOMBRE_VERROUS; i++) {
            verrous[i] = new ReentrantLock();
        }
    }

    /**
     * Traite la demande du serveur {@code licenceServeurId} (tire de son authentification, jamais de la demande).
     *
     * @throws CreationCompteIndisponibleException annuaire ou envoi indisponible : demande a rejouer
     */
    public ResultatCreation demanderCreation(Long licenceServeurId, DemandeCreation demande) {
        Optional<Demande> valide = valider(licenceServeurId, demande);
        if (valide.isEmpty()) {
            return ResultatCreation.refusee();
        }
        AnnuaireIdentites annuaireDisponible = annuaire.get();
        NotificationsCreation notificationsDisponibles = notifications.get();
        if (annuaireDisponible == null || notificationsDisponibles == null) {
            log.warn("Création de compte impossible : annuaire ou envoi non configuré");
            throw new CreationCompteIndisponibleException();
        }
        Demande d = valide.get();
        ReentrantLock verrou = verrous[Math.floorMod(d.email().hashCode(), NOMBRE_VERROUS)];
        verrou.lock();
        try {
            return traiter(d, annuaireDisponible, notificationsDisponibles);
        } catch (AnnuaireIndisponibleException e) {
            log.warn("Création de compte impossible : annuaire indisponible ({})", e.getClass().getSimpleName());
            throw new CreationCompteIndisponibleException();
        } finally {
            verrou.unlock();
        }
    }

    private record Demande(LicenceServeur serveur, String email, String nom, Long societe, String role) {
    }

    private enum Envoi { AUCUN, INVITATION, ACCEPTATION }

    private record Decision(ResultatCreation resultat, Envoi envoi, RattachementCompte rattachement, String jetonClair) {

        static Decision sans(ResultatCreation resultat) {
            return new Decision(resultat, Envoi.AUCUN, null, null);
        }
    }

    private Optional<Demande> valider(Long licenceServeurId, DemandeCreation demande) {
        if (licenceServeurId == null || demande == null || demande.societeIdServeur() == null
                || demande.societeIdServeur() <= 0 || !plafond.autorise(demande.role())) {
            return Optional.empty();
        }
        Optional<String> email = AdressesEmail.normaliser(demande.email());
        Optional<LicenceServeur> serveur = serveurs.findById(licenceServeurId)
                .filter(s -> s.getStatut() == LicenceServeur.LicenceServeurStatut.ACTIF);
        if (email.isEmpty() || serveur.isEmpty()) {
            return Optional.empty();
        }
        String nom = demande.nom() == null || demande.nom().isBlank() ? null : demande.nom().strip();
        if (nom != null && nom.length() > NOM_MAX) {
            nom = nom.substring(0, NOM_MAX);
        }
        return Optional.of(new Demande(serveur.get(), email.get(), nom, demande.societeIdServeur(), demande.role()));
    }

    private ResultatCreation traiter(Demande d, AnnuaireIdentites annuaireDisponible,
                                     NotificationsCreation notificationsDisponibles) throws AnnuaireIndisponibleException {
        if (administrateursFederes.existsByEmailIgnoreCase(d.email())) {
            return ResultatCreation.refusee();
        }
        Optional<IdentiteCompte> connue = identites.findByEmail(d.email());
        if (compteLocalReserve(d.email(), connue.isPresent())) {
            return ResultatCreation.refusee();
        }
        if (connue.isPresent() && connue.get().getEtat() == IdentiteCompte.Etat.BLOQUEE) {
            return ResultatCreation.refusee();
        }
        IdentiteAnnuaire dansAnnuaire = null;
        boolean creee = false;
        if (connue.isEmpty()) {
            Optional<IdentiteAnnuaire> trouvee = annuaireDisponible.chercher(d.email());
            if (trouvee.isPresent() && !trouvee.get().actif()) {
                return ResultatCreation.refusee();
            }
            if (trouvee.isPresent()) {
                dansAnnuaire = trouvee.get();
            } else {
                // L'identite n'est enregistree chez le Maitre qu'une fois creee dans l'annuaire.
                dansAnnuaire = annuaireDisponible.creer(d.email(), d.nom());
                creee = true;
            }
        }
        IdentiteAnnuaire identiteAnnuaire = dansAnnuaire;
        boolean nouvelle = creee;
        Decision decision = transactions.execute(etat -> enregistrer(d, connue, identiteAnnuaire, nouvelle));

        switch (decision.envoi()) {
            case INVITATION -> {
                if (!annuaireDisponible.envoyerInvitation(d.email())) {
                    throw new AnnuaireIndisponibleException("Identite absente de l'annuaire");
                }
                noterEnvoi(decision.rattachement().getId());
            }
            case ACCEPTATION -> {
                notificationsDisponibles.demanderAcceptation(decision.rattachement(), decision.jetonClair(),
                        libelleSociete(d.serveur()));
                noterEnvoi(decision.rattachement().getId());
            }
            case AUCUN -> {
            }
        }
        return decision.resultat();
    }

    /** Identite enregistree s'il le faut, compte local assure, rattachement cree ou relance : une transaction. */
    private Decision enregistrer(Demande d, Optional<IdentiteCompte> connue, IdentiteAnnuaire dansAnnuaire,
                                 boolean creee) {
        IdentiteCompte identite = connue.orElseGet(() -> {
            IdentiteCompte i = new IdentiteCompte();
            i.setEmail(d.email());
            i.setLldapUid(dansAnnuaire.uid());
            i.setNom(d.nom());
            return identites.saveAndFlush(i);
        });
        comptesIdentites.assurerCompteLocal(d.email(), d.nom());

        Instant maintenant = horloge.instant();
        Optional<RattachementCompte> existant = rattachements.findByIdentiteIdAndLicenceServeurIdAndSocieteIdServeur(
                identite.getId(), d.serveur().getId(), d.societe());
        if (existant.isEmpty()) {
            RattachementCompte r = new RattachementCompte();
            r.setIdentiteId(identite.getId());
            r.setLicenceServeurId(d.serveur().getId());
            r.setSocieteIdServeur(d.societe());
            r.setRole(d.role());
            if (creee) {
                r.setEtat(RattachementCompte.Etat.EN_ATTENTE_ACTIVATION);
                rattachements.saveAndFlush(r);
                return new Decision(new ResultatCreation(Statut.INVITATION_ENVOYEE, r.getId()), Envoi.INVITATION, r, null);
            }
            return demanderAcceptation(r, d, maintenant);
        }

        RattachementCompte r = existant.get();
        boolean renvoiPossible = !envoiRecent(r.getId(), maintenant);
        return switch (r.getEtat()) {
            case ACTIF -> Decision.sans(new ResultatCreation(Statut.DEJA_ACTIF, r.getId()));
            case SUSPENDU -> Decision.sans(ResultatCreation.refusee());
            // Invitation renvoyee seulement pour un rattachement ne d'une invitation (pas d'une acceptation).
            case EN_ATTENTE_ACTIVATION -> new Decision(new ResultatCreation(Statut.INVITATION_ENVOYEE, r.getId()),
                    renvoiPossible && r.getDecideA() == null ? Envoi.INVITATION : Envoi.AUCUN, r, null);
            case EN_ATTENTE_ACCEPTATION, REFUSE, EXPIRE -> renvoiPossible
                    ? demanderAcceptation(r, d, maintenant)
                    : Decision.sans(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, r.getId()));
        };
    }

    /** (Re)met le rattachement en attente d'acceptation avec un nouveau jeton : l'ancien lien ne vaut plus. */
    private Decision demanderAcceptation(RattachementCompte r, Demande d, Instant maintenant) {
        String jetonClair = LicenceCles.generate();
        r.setEtat(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        r.setRole(d.role());
        r.setDecideA(null);
        r.setJetonHash(LicenceCles.hash(jetonClair));
        r.setExpireA(maintenant.plus(VALIDITE_ACCEPTATION));
        rattachements.saveAndFlush(r);
        return new Decision(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, r.getId()), Envoi.ACCEPTATION, r,
                jetonClair);
    }

    /**
     * Vrai si un compte local du Maitre porte cette adresse et n'est pas le compte sans droit d'une identite deja
     * enregistree (compte de secours, compte ordinaire, administrateur) ; vrai aussi si la recherche est ambigue.
     */
    private boolean compteLocalReserve(String email, boolean identiteConnue) {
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

    private boolean envoiRecent(Long rattachementId, Instant maintenant) {
        Instant dernier = derniersEnvois.get(rattachementId);
        return dernier != null && maintenant.isBefore(dernier.plus(delaiRenvoi));
    }

    private void noterEnvoi(Long rattachementId) {
        Instant maintenant = horloge.instant();
        derniersEnvois.values().removeIf(t -> !maintenant.isBefore(t.plus(delaiRenvoi)));
        derniersEnvois.put(rattachementId, maintenant);
    }

    /** Le Maitre ne connait pas le nom des societes des serveurs : l'hote public du serveur, sinon rien. */
    private static String libelleSociete(LicenceServeur serveur) {
        if (serveur.getUrlPublique() == null || serveur.getUrlPublique().isBlank()) {
            return null;
        }
        try {
            return URI.create(serveur.getUrlPublique().strip()).getHost();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
