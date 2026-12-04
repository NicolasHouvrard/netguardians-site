package com.logicielpourtous.site.features.licence;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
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
import org.springframework.dao.DataIntegrityViolationException;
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
import com.logicielpourtous.site.features.commun.IdentiteDejaDansAnnuaireException;
import com.logicielpourtous.site.features.commun.ResultatCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation.Statut;
import com.logicielpourtous.site.features.commun.SurMaitre;

/**
 * Sur le Maitre : traite la demande de creation d'un compte envoyee par un serveur enrole.
 * <ul>
 *   <li>Refus (toujours la meme reponse, sans raison) : serveur inconnu ou revoque, adresse invalide, societe absente,
 *       role hors du {@link PlafondRoles} du type de ce serveur, adresse d'un administrateur federe, adresse d'un compte local du Maitre qui n'est pas celui d'une
 *       identite (comptes de secours compris), identite bloquee, rattachement suspendu, demande en attente rejouee
 *       avec un autre role, limites de demandes d'acceptation atteintes (voir {@link Limites}), refus de la personne
 *       envers ce serveur depuis moins de {@link Limites#refusRespecte()}. Un refus n'ecrit rien.</li>
 *   <li>Adresse inconnue de l'annuaire : l'identite est creee dans l'annuaire, PUIS enregistree chez le Maitre avec un
 *       rattachement en attente d'activation, et l'invitation a definir le mot de passe est envoyee par l'annuaire.</li>
 *   <li>Adresse trouvee dans l'annuaire mais inconnue du Maitre, alors qu'une creation de moins de
 *       {@link #DUREE_CREATION_EN_COURS} a ete lancee par ce meme serveur pour cette meme societe (reponse de l'annuaire
 *       perdue, base indisponible) : la creation est terminee comme pour une adresse inconnue. Lancee par un autre
 *       demandeur : {@link CreationCompteIndisponibleException}, a rejouer.</li>
 *   <li>Adresse deja connue : aucune nouvelle identite ; rattachement en attente d'acceptation (7 jours) avec un jeton
 *       aleatoire de 256 bits dont seule l'empreinte SHA-256 est stockee ; la personne recoit le lien.</li>
 *   <li>Dans les deux cas, un compte local du Maitre sans droit est assure ({@link ComptesIdentites}) pour que la
 *       personne puisse se connecter par Authelia a la page d'acceptation.</li>
 *   <li>Demande rejouee : meme rattachement, et aucun nouvel envoi avant {@link Limites#delaiRenvoi()} depuis le
 *       dernier envoi ; une relance de demande d'acceptation remplace le jeton.</li>
 * </ul>
 * Trop d'adresses differentes demandees par un serveur dans l'heure n'est PAS un refus : {@link
 * CreationCompteLimiteAtteinteException}, a rejouer plus tard.
 * <p>
 * Une seule demande a la fois par adresse normalisee sur cette instance (verrous repartis par adresse), envois compris.
 * Entre instances, les contraintes uniques de la base tranchent : la demande perdante est reprise une fois (elle
 * retrouve alors l'identite et le rattachement gagnants). Annuaire, envoi ou base indisponibles :
 * {@link CreationCompteIndisponibleException}, la demande peut etre rejouee.
 * <p>
 * Tenus en memoire, par instance : le nombre d'adresses distinctes demandees par serveur dans l'heure, le nombre de
 * courriels d'acceptation par identite sur 24 heures et la date du dernier envoi d'invitation. Le delai de relance
 * d'une demande d'acceptation est lu en base ({@code expireA} moins la validite).
 */
@Service
@Conditional(SurMaitre.class)
public class CreationCompteService {

    static final Duration VALIDITE_ACCEPTATION = Duration.ofDays(7);

    /**
     * Limites : delai entre deux envois pour un meme rattachement ; demandes d'acceptation en attente par identite et
     * par serveur ; courriels d'acceptation par identite sur 24 heures (tous serveurs) ; duree pendant laquelle un
     * serveur ne peut plus solliciter une personne qui a refuse ; adresses distinctes par serveur et par heure.
     */
    public record Limites(Duration delaiRenvoi, int attentesParServeur, int acceptationsParJour,
                          Duration refusRespecte, int adressesParHeure) {

        public static final Limites PAR_DEFAUT = new Limites(Duration.ofMinutes(15), 3, 5, Duration.ofDays(30), 60);
    }

    private static final Logger log = LoggerFactory.getLogger(CreationCompteService.class);
    private static final int NOM_MAX = 200;
    private static final int NOMBRE_VERROUS = 64;
    private static final Duration JOUR = Duration.ofHours(24);
    private static final Duration HEURE = Duration.ofHours(1);
    /** Au-dela, une note de creation dans l'annuaire est ignoree. */
    static final Duration DUREE_CREATION_EN_COURS = Duration.ofHours(24);
    /** Ecart d'horloge admis entre le Maitre et l'annuaire pour dater une creation. */
    static final Duration MARGE_HORLOGE = Duration.ofMinutes(2);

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
    private final Limites limites;

    private final ReentrantLock[] verrous = new ReentrantLock[NOMBRE_VERROUS];
    /** Dernier envoi d'invitation par rattachement. */
    private final Map<Long, Instant> invitationsEnvoyees = new ConcurrentHashMap<>();
    /** Courriels d'acceptation envoyes par identite (24 dernieres heures). */
    private final Map<Long, Deque<Instant>> acceptationsEnvoyees = new ConcurrentHashMap<>();
    /** Adresses distinctes demandees par serveur (derniere heure), avec leur premiere demande. */
    private final Map<Long, Map<String, Instant>> adressesParServeur = new HashMap<>();

    @Autowired
    public CreationCompteService(IdentiteCompteRepository identites, RattachementCompteRepository rattachements,
                                 LicenceServeurRepository serveurs, AdministrateurFedereRepository administrateursFederes,
                                 ComptesAdministrateurs comptesAdministrateurs, ComptesIdentites comptesIdentites,
                                 ObjectProvider<AnnuaireIdentites> annuaire,
                                 ObjectProvider<NotificationsCreation> notifications, PlafondRoles plafond,
                                 TransactionOperations transactions,
                                 @Value("${app.comptes.delai-renvoi:PT15M}") Duration delaiRenvoi,
                                 @Value("${app.comptes.adresses-par-heure:60}") int adressesParHeure) {
        this(identites, rattachements, serveurs, administrateursFederes, comptesAdministrateurs, comptesIdentites,
                annuaire::getIfAvailable, notifications::getIfAvailable, plafond, transactions, Clock.systemUTC(),
                new Limites(delaiRenvoi, Limites.PAR_DEFAUT.attentesParServeur(),
                        Limites.PAR_DEFAUT.acceptationsParJour(), Limites.PAR_DEFAUT.refusRespecte(), adressesParHeure));
    }

    CreationCompteService(IdentiteCompteRepository identites, RattachementCompteRepository rattachements,
                          LicenceServeurRepository serveurs, AdministrateurFedereRepository administrateursFederes,
                          ComptesAdministrateurs comptesAdministrateurs, ComptesIdentites comptesIdentites,
                          Supplier<AnnuaireIdentites> annuaire, Supplier<NotificationsCreation> notifications,
                          PlafondRoles plafond, TransactionOperations transactions, Clock horloge, Limites limites) {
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
        this.limites = limites;
        for (int i = 0; i < NOMBRE_VERROUS; i++) {
            verrous[i] = new ReentrantLock();
        }
    }

    /**
     * Traite la demande du serveur {@code licenceServeurId} (tire de son authentification, jamais de la demande).
     * L'appelant ne doit pas l'envelopper dans sa propre transaction : chaque etape valide la sienne.
     *
     * @throws CreationCompteIndisponibleException annuaire, envoi ou base indisponible : demande a rejouer
     * @throws CreationCompteLimiteAtteinteException le serveur a depasse sa limite horaire d'adresses distinctes
     */
    public ResultatCreation demanderCreation(Long licenceServeurId, DemandeCreation demande) {
        Optional<Demande> valide = valider(licenceServeurId, demande);
        if (valide.isEmpty()) {
            return ResultatCreation.refusee();
        }
        Demande d = valide.get();
        if (!adresseAdmise(d.serveur().getId(), d.email())) {
            // Volume de l'appelant, pas une propriete de l'adresse : signal distinct, la demande peut etre rejouee.
            throw new CreationCompteLimiteAtteinteException();
        }
        AnnuaireIdentites annuaireDisponible = annuaire.get();
        NotificationsCreation notificationsDisponibles = notifications.get();
        if (annuaireDisponible == null || notificationsDisponibles == null) {
            log.warn("Création de compte impossible : annuaire ou envoi non configuré");
            throw new CreationCompteIndisponibleException();
        }
        ReentrantLock verrou = verrous[Math.floorMod(d.email().hashCode(), NOMBRE_VERROUS)];
        verrou.lock();
        try {
            try {
                return traiter(d, annuaireDisponible, notificationsDisponibles);
            } catch (DataIntegrityViolationException premiere) {
                // Course perdue contre une autre instance : on relit l'etat gagnant et on reprend une fois.
                log.info("Création de compte : conflit concurrent, reprise");
                return traiter(d, annuaireDisponible, notificationsDisponibles);
            }
        } catch (AnnuaireIndisponibleException | DataIntegrityViolationException e) {
            log.warn("Création de compte impossible ({})", e.getClass().getSimpleName());
            throw new CreationCompteIndisponibleException();
        } finally {
            verrou.unlock();
        }
    }

    private record Demande(LicenceServeur serveur, String email, String nom, Long societe, String role,
                           String nomSociete) {
    }

    private enum Envoi { AUCUN, INVITATION, ACCEPTATION }

    private record Decision(ResultatCreation resultat, Envoi envoi, RattachementCompte rattachement, String jetonClair) {

        static Decision sans(ResultatCreation resultat) {
            return new Decision(resultat, Envoi.AUCUN, null, null);
        }

        static Decision refus() {
            return sans(ResultatCreation.refusee());
        }

        boolean refusee() {
            return resultat.statut() == Statut.REFUSEE;
        }
    }

    private Optional<Demande> valider(Long licenceServeurId, DemandeCreation demande) {
        if (licenceServeurId == null || demande == null || demande.societeIdServeur() == null
                || demande.societeIdServeur() <= 0) {
            return Optional.empty();
        }
        Optional<String> email = AdressesEmail.normaliser(demande.email());
        Optional<LicenceServeur> serveur = serveurs.findById(licenceServeurId)
                .filter(s -> s.getStatut() == LicenceServeur.LicenceServeurStatut.ACTIF)
                .filter(s -> plafond.autorise(s.getRole(), demande.role()));
        if (email.isEmpty() || serveur.isEmpty()) {
            return Optional.empty();
        }
        String nom = demande.nom() == null || demande.nom().isBlank() ? null : demande.nom().strip();
        if (nom != null && nom.length() > NOM_MAX) {
            nom = nom.substring(0, NOM_MAX);
        }
        return Optional.of(new Demande(serveur.get(), email.get(), nom, demande.societeIdServeur(), demande.role(),
                libelleDeclare(demande.nomSociete())));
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
                Instant depuis = horloge.instant().minus(DUREE_CREATION_EN_COURS);
                if (identites.creationEnCoursPour(d.email(), d.serveur().getId(), d.societe(), depuis)) {
                    Instant creeeA = trouvee.get().creeeA();
                    if (creeeA != null && identites.creationEnCoursPourAvant(d.email(), d.serveur().getId(),
                            d.societe(), depuis, creeeA.plus(MARGE_HORLOGE))) {
                        // Creee dans l'annuaire apres la note de ce meme demandeur, dont la suite s'est perdue : la
                        // creation est terminee (identite enregistree, invitation).
                        creee = true;
                    } else {
                        // Rien ne prouve que cette tentative l'a creee : demande d'acceptation.
                        identites.retirerCreationEnCours(d.email());
                    }
                } else if (identites.creationEnCours(d.email(), depuis)) {
                    // Creation en cours pour un autre demandeur : a rejouer une fois celle-ci terminee.
                    throw new CreationCompteIndisponibleException();
                }
            } else {
                // Note ecrite avant l'appel : si la reponse de l'annuaire se perd, le nouvel essai du meme demandeur
                // saura que cette identite vient du Maitre. L'identite n'est enregistree chez le Maitre qu'une fois
                // creee.
                reserverCreation(d);
                try {
                    dansAnnuaire = creerDansAnnuaire(d, annuaireDisponible);
                    creee = true;
                } catch (IdentiteDejaDansAnnuaireException e) {
                    // Creee par un autre que cette tentative : demande d'acceptation.
                    identites.retirerCreationEnCours(d.email());
                    Optional<IdentiteAnnuaire> existante = annuaireDisponible.chercher(d.email());
                    if (existante.isEmpty()) {
                        throw new AnnuaireIndisponibleException("Identite introuvable apres un doublon");
                    }
                    if (!existante.get().actif()) {
                        return ResultatCreation.refusee();
                    }
                    dansAnnuaire = existante.get();
                }
            }
        }
        IdentiteAnnuaire identiteAnnuaire = dansAnnuaire;
        boolean nouvelle = creee;
        Instant maintenant = horloge.instant();
        Decision decision = transactions.execute(etat -> {
            Decision prise = enregistrer(d, connue, identiteAnnuaire, nouvelle, maintenant);
            if (prise.refusee()) {
                // Un refus n'ecrit rien, pas meme une identite lue dans l'annuaire.
                etat.setRollbackOnly();
            }
            return prise;
        });

        switch (decision.envoi()) {
            case INVITATION -> {
                if (!annuaireDisponible.envoyerInvitation(d.email())) {
                    throw new AnnuaireIndisponibleException("Identite absente de l'annuaire");
                }
                invitationsEnvoyees.put(decision.rattachement().getId(), horloge.instant());
                purgerInvitations();
            }
            case ACCEPTATION -> envoyerAcceptation(decision, d, notificationsDisponibles);
            case AUCUN -> {
            }
        }
        return decision.resultat();
    }

    /**
     * Pose la note de creation (ecriture atomique) : nouvelle, ou reprise si elle est de ce meme demandeur ou perimee.
     * Note encore valable d'un autre demandeur : {@link CreationCompteIndisponibleException}, a rejouer.
     */
    private void reserverCreation(Demande d) {
        Instant maintenant = horloge.instant();
        if (identites.reserverCreation(d.email(), d.serveur().getId(), d.societe(), maintenant) == 1) {
            return;
        }
        if (identites.reprendreCreation(d.email(), d.serveur().getId(), d.societe(), maintenant,
                maintenant.minus(DUREE_CREATION_EN_COURS)) == 1) {
            return;
        }
        throw new CreationCompteIndisponibleException();
    }

    /**
     * Cree l'identite dans l'annuaire. En cas d'echec, la note de creation n'est retiree que si l'annuaire confirme
     * n'avoir rien cree ; sinon (delai depasse, annuaire muet) elle est gardee pour le nouvel essai.
     */
    private IdentiteAnnuaire creerDansAnnuaire(Demande d, AnnuaireIdentites annuaireDisponible)
            throws AnnuaireIndisponibleException {
        try {
            return annuaireDisponible.creer(d.email(), d.nom());
        } catch (IdentiteDejaDansAnnuaireException e) {
            throw e;
        } catch (AnnuaireIndisponibleException e) {
            try {
                if (annuaireDisponible.chercher(d.email()).isEmpty()) {
                    identites.retirerCreationEnCours(d.email());
                }
            } catch (AnnuaireIndisponibleException | RuntimeException verification) {
                log.warn("Création dans l'annuaire non vérifiable ({})", verification.getClass().getSimpleName());
            }
            throw e;
        }
    }

    /**
     * Envoie la demande d'acceptation. En cas d'echec, le jeton est retire (le lien envoye, s'il est parti, ne vaut
     * rien) pour que la demande suivante renvoie aussitot.
     */
    private void envoyerAcceptation(Decision decision, Demande d, NotificationsCreation notificationsDisponibles) {
        RattachementCompte r = decision.rattachement();
        try {
            notificationsDisponibles.demanderAcceptation(r, decision.jetonClair(),
                    libelleDemande(r.getNomSociete(), libelleSociete(d.serveur())));
        } catch (RuntimeException e) {
            log.warn("Demande d'acceptation non envoyée ({})", e.getClass().getSimpleName());
            retirerJeton(r.getId(), r.getJetonHash());
            throw new CreationCompteIndisponibleException();
        }
        noterAcceptation(r.getIdentiteId());
    }

    private void retirerJeton(Long rattachementId, String jetonHash) {
        try {
            transactions.executeWithoutResult(etat -> rattachements.findById(rattachementId)
                    .filter(r -> jetonHash != null && jetonHash.equals(r.getJetonHash()))
                    .ifPresent(r -> {
                        r.setJetonHash(null);
                        rattachements.save(r);
                    }));
        } catch (RuntimeException e) {
            log.warn("Jeton d'une demande non envoyée non retiré ({})", e.getClass().getSimpleName());
        }
    }

    /**
     * Identite enregistree s'il le faut, rattachement cree ou relance, compte local assure (sauf refus) : une
     * transaction.
     */
    private Decision enregistrer(Demande d, Optional<IdentiteCompte> connue, IdentiteAnnuaire dansAnnuaire,
                                 boolean creee, Instant maintenant) {
        IdentiteCompte identite = connue.orElseGet(() -> {
            IdentiteCompte i = new IdentiteCompte();
            i.setEmail(d.email());
            i.setLldapUid(dansAnnuaire.uid());
            i.setNom(d.nom());
            IdentiteCompte enregistree = identites.saveAndFlush(i);
            // Meme transaction : la note de creation disparait avec l'enregistrement de l'identite.
            identites.retirerCreationEnCours(d.email());
            return enregistree;
        });
        Optional<RattachementCompte> existant = connue.isEmpty() ? Optional.empty()
                : rattachements.findByIdentiteIdAndLicenceServeurIdAndSocieteIdServeur(
                        identite.getId(), d.serveur().getId(), d.societe());
        Decision decision = existant.isPresent()
                ? rejouer(existant.get(), d, maintenant)
                : nouveau(identite, d, creee, maintenant);
        if (!decision.refusee()) {
            comptesIdentites.assurerCompteLocal(d.email(), d.nom());
        }
        return decision;
    }

    private Decision nouveau(IdentiteCompte identite, Demande d, boolean creee, Instant maintenant) {
        RattachementCompte r = new RattachementCompte();
        r.setIdentiteId(identite.getId());
        r.setLicenceServeurId(d.serveur().getId());
        r.setSocieteIdServeur(d.societe());
        r.setRole(d.role());
        r.setNomSociete(d.nomSociete());
        if (creee) {
            r.setEtat(RattachementCompte.Etat.EN_ATTENTE_ACTIVATION);
            rattachements.saveAndFlush(r);
            return new Decision(new ResultatCreation(Statut.INVITATION_ENVOYEE, r.getId()), Envoi.INVITATION, r, null);
        }
        if (refusRecent(identite.getId(), d.serveur().getId(), maintenant)
                || attentesSurServeur(identite.getId(), d.serveur().getId(), maintenant) >= limites.attentesParServeur()
                || acceptationsDuJour(identite.getId(), maintenant) >= limites.acceptationsParJour()) {
            return Decision.refus();
        }
        return demanderAcceptation(r, d.role(), maintenant);
    }

    private Decision rejouer(RattachementCompte r, Demande d, Instant maintenant) {
        boolean memeRole = d.role().equals(r.getRole());
        return switch (r.getEtat()) {
            case ACTIF -> Decision.sans(new ResultatCreation(Statut.DEJA_ACTIF, r.getId()));
            case SUSPENDU -> Decision.refus();
            // Invitation renvoyee seulement pour un rattachement ne d'une invitation (pas d'une acceptation).
            case EN_ATTENTE_ACTIVATION -> !memeRole ? Decision.refus()
                    : new Decision(new ResultatCreation(Statut.INVITATION_ENVOYEE, r.getId()),
                            r.getDecideA() == null && !invitationRecente(r.getId(), maintenant)
                                    ? Envoi.INVITATION : Envoi.AUCUN, r, null);
            case EN_ATTENTE_ACCEPTATION -> {
                if (!memeRole) {
                    yield Decision.refus();
                }
                if (acceptationRecente(r, maintenant)
                        || acceptationsDuJour(r.getIdentiteId(), maintenant) >= limites.acceptationsParJour()) {
                    yield Decision.sans(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, r.getId()));
                }
                yield demanderAcceptation(r, r.getRole(), maintenant);
            }
            case REFUSE, EXPIRE -> {
                if ((r.getEtat() == RattachementCompte.Etat.REFUSE && r.getDecideA() == null)
                        || refusRecent(r.getIdentiteId(), r.getLicenceServeurId(), maintenant)
                        || attentesSurServeur(r.getIdentiteId(), r.getLicenceServeurId(), maintenant)
                                >= limites.attentesParServeur()
                        || acceptationsDuJour(r.getIdentiteId(), maintenant) >= limites.acceptationsParJour()) {
                    yield Decision.refus();
                }
                r.setNomSociete(d.nomSociete());
                yield demanderAcceptation(r, d.role(), maintenant);
            }
        };
    }

    /** (Re)met le rattachement en attente d'acceptation avec un nouveau jeton : l'ancien lien ne vaut plus. */
    private Decision demanderAcceptation(RattachementCompte r, String role, Instant maintenant) {
        String jetonClair = LicenceCles.generate();
        r.setEtat(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        r.setRole(role);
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

    private boolean refusRecent(Long identiteId, Long serveurId, Instant maintenant) {
        return rattachements.existsByIdentiteIdAndLicenceServeurIdAndEtatAndDecideAAfter(identiteId, serveurId,
                RattachementCompte.Etat.REFUSE, maintenant.minus(limites.refusRespecte()));
    }

    private long attentesSurServeur(Long identiteId, Long serveurId, Instant maintenant) {
        return rattachements.countByIdentiteIdAndLicenceServeurIdAndEtatAndExpireAAfter(identiteId, serveurId,
                RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION, maintenant);
    }

    /** Dernier envoi d'une demande d'acceptation, lu en base : date d'expiration moins la validite. */
    private boolean acceptationRecente(RattachementCompte r, Instant maintenant) {
        return r.getJetonHash() != null && r.getExpireA() != null
                && maintenant.isBefore(r.getExpireA().minus(VALIDITE_ACCEPTATION).plus(limites.delaiRenvoi()));
    }

    private boolean invitationRecente(Long rattachementId, Instant maintenant) {
        Instant dernier = invitationsEnvoyees.get(rattachementId);
        return dernier != null && maintenant.isBefore(dernier.plus(limites.delaiRenvoi()));
    }

    private void purgerInvitations() {
        Instant maintenant = horloge.instant();
        invitationsEnvoyees.values().removeIf(t -> !maintenant.isBefore(t.plus(limites.delaiRenvoi())));
    }

    private int acceptationsDuJour(Long identiteId, Instant maintenant) {
        Deque<Instant> envois = acceptationsEnvoyees.get(identiteId);
        if (envois == null) {
            return 0;
        }
        synchronized (envois) {
            return (int) envois.stream().filter(t -> maintenant.isBefore(t.plus(JOUR))).count();
        }
    }

    private void noterAcceptation(Long identiteId) {
        Instant maintenant = horloge.instant();
        acceptationsEnvoyees.values().removeIf(envois -> {
            synchronized (envois) {
                envois.removeIf(t -> !maintenant.isBefore(t.plus(JOUR)));
                return envois.isEmpty();
            }
        });
        Deque<Instant> envois = acceptationsEnvoyees.computeIfAbsent(identiteId, k -> new ArrayDeque<>());
        synchronized (envois) {
            envois.addLast(maintenant);
        }
    }

    /**
     * Limite les adresses distinctes qu'un serveur peut demander par heure (sur cette instance). Une adresse deja
     * demandee dans l'heure reste admise.
     */
    private synchronized boolean adresseAdmise(Long serveurId, String email) {
        Instant maintenant = horloge.instant();
        Map<String, Instant> recentes = adressesParServeur.computeIfAbsent(serveurId, k -> new HashMap<>());
        recentes.values().removeIf(t -> !maintenant.isBefore(t.plus(HEURE)));
        if (recentes.containsKey(email)) {
            return true;
        }
        if (recentes.size() >= limites.adressesParHeure()) {
            log.warn("Création de compte : trop d'adresses demandées par le serveur {} dans l'heure", serveurId);
            return false;
        }
        recentes.put(email, maintenant);
        return true;
    }

    /** Libelle declare par le serveur : sans blancs autour, borne ; ignore s'il est vide ou porte un caractere de controle. */
    static String libelleDeclare(String brut) {
        if (brut == null || brut.isBlank() || ComptesApiController.contientControle(brut)) {
            return null;
        }
        String libelle = brut.strip();
        return libelle.length() > NOM_MAX ? libelle.substring(0, NOM_MAX) : libelle;
    }

    /**
     * Ce que la personne lit dans la demande : l'hote du serveur (connu du Maitre) d'abord, puis le libelle entre
     * guillemets, presente comme declare par ce serveur ; l'un des deux s'il manque l'autre, sinon rien.
     */
    static String libelleDemande(String nomSociete, String hote) {
        if (nomSociete == null || nomSociete.isBlank()) {
            return hote;
        }
        String declare = "société déclarée par ce serveur : « " + nomSociete + " »";
        return hote == null ? declare : hote + " (" + declare + ")";
    }

    /** Le Maitre ne connait pas le nom des societes des serveurs : l'hote public du serveur, sinon rien. */
    static String libelleSociete(LicenceServeur serveur) {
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
