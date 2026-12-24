package com.logicielpourtous.site.features.clients;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Regle d'appartenance des fiches clients ({@code customers}) : un seul point d'entree, a appeler par tous les
 * ecrans et contrats qui lisent ou modifient une fiche. L'identite vient de {@link IdentiteContrat#courante()}, jamais
 * de la requete.
 *
 * <p>Une fiche est accessible a la societe active S si : l'utilisateur a un role d'acces aux ecrans de gestion
 * ({@code ADMIN}, {@code USER} ou {@code GESTIONNAIRE}, ce dernier etant le role des comptes des partenaires) ; la fiche est portee par exactement une ligne du registre, dont la societe a la
 * capacite CLIENT et pour partenaire referent S ; S a la capacite PARTENAIRE. L'{@code ADMIN} du partenaire principal voit en plus les
 * fiches sans ligne de registre. Echec ferme : meme refus, meme message, pour une fiche inconnue ou d'un autre
 * partenaire.</p>
 */
@Service
public class FicheAcces implements com.logicielpourtous.site.features.commun.AdminPrincipalCourant {

    static final String FICHE_TYPE = "customers";
    private static final String ROLE_ADMIN = "ROLE_ADMIN";
    private static final String ROLE_USER = "ROLE_USER";
    private static final String ROLE_GESTIONNAIRE = "ROLE_GESTIONNAIRE";
    private static final String ROLE_GESTIONNAIRE_PRINCIPAL = ManagersService.ROLE_MANAGER_PRINCIPAL;

    private final IdentiteContrat identite;
    private final SocieteIdentiteRepository registre;
    private final LienClientRepository liens;
    private final CapaciteSocieteRepository capacites;
    private final PartenaireReferentService referent;
    private final TraceAccesFiche trace;

    public FicheAcces(IdentiteContrat identite, SocieteIdentiteRepository registre, LienClientRepository liens,
            CapaciteSocieteRepository capacites,
            PartenaireReferentService referent, TraceAccesFiche trace) {
        this.identite = identite;
        this.registre = registre;
        this.liens = liens;
        this.capacites = capacites;
        this.referent = referent;
        this.trace = trace;
    }

    /** Lecture depuis un ecran. Trace : acces du partenaire accorde, ou refus. */
    public void exigerLecture(Long customerId) {
        controler(customerId, TraceAccesFiche.Operation.LECTURE, TraceAccesFiche.Provenance.ECRAN);
    }

    /** Aujourd'hui, modifier suit la meme regle que lire (les droits fins viendront avec ADMIN/MANAGER). */
    public void exigerModification(Long customerId) {
        controler(customerId, TraceAccesFiche.Operation.MODIFICATION, TraceAccesFiche.Provenance.ECRAN);
    }

    /** Lecture demandee par le contrat SDK (plugins) : meme regle, meme trace, provenance distincte. */
    void exigerLecture(Long customerId, TraceAccesFiche.Provenance provenance) {
        controler(customerId, TraceAccesFiche.Operation.LECTURE, provenance);
    }

    /**
     * Refus decide avant la regle (societe nulle, inconnue ou sans fiche) : meme trace que les autres refus, puis le
     * meme refus. Sans identite (hors requete), pas de trace possible.
     */
    void refuserLecture(Long clientSocieteId, TraceAccesFiche.Provenance provenance) {
        Long userId = null;
        try {
            userId = identite.courante().userId();
        }
        catch (IllegalStateException e) {
            // pas d'identite : rien a tracer
        }
        trace.tracerRefus(userId, clientSocieteId, TraceAccesFiche.Operation.LECTURE, provenance);
        throw new AccesRefuseException();
    }

    /**
     * Point unique de decision et de trace. Refus : toujours trace (si l'utilisateur est connu), sans la cause. Acces
     * accorde : trace seulement quand il est accorde au partenaire de la fiche ; l'ADMIN du partenaire principal sur
     * une fiche sans proprietaire n'est pas trace (pas de bruit).
     */
    private void controler(Long customerId, TraceAccesFiche.Operation operation,
            TraceAccesFiche.Provenance provenance) {
        IdentiteCourante moi = identiteOuRefus();
        Decision d = decider(moi, customerId);
        if (!d.accorde()) {
            trace.tracerRefus(moi.userId(), d.clientSocieteId(), operation, provenance);
            throw new AccesRefuseException();
        }
        if (d.parPartenaire()) {
            trace.tracerAcces(moi.userId(), d.clientSocieteId(), operation, provenance);
        }
    }

    /**
     * Sans trace : sert aux tests de visibilite. Refus (meme exception que les autres) si l'identite est
     * indisponible (hors requete, societe a choisir).
     */
    @Transactional(readOnly = true)
    public boolean peutLire(Long customerId) {
        return decider(identiteOuRefus(), customerId).accorde();
    }

    /** {@code parPartenaire} : accorde au titre de la societe partenaire (ou du perimetre ADMIN), pas d'une fiche orpheline. */
    private record Decision(boolean accorde, boolean parPartenaire, Long clientSocieteId) {
        static Decision refus(Long clientSocieteId) {
            return new Decision(false, false, clientSocieteId);
        }
    }

    private Decision decider(IdentiteCourante moi, Long customerId) {
        if (customerId == null || !roleAutorise(moi)) {
            return Decision.refus(null);
        }
        List<SocieteIdentite> lignes = registre.findByFicheTypeAndFicheId(FICHE_TYPE, customerId);
        if (lignes.isEmpty()) {
            return new Decision(sansProprietaireVisible(moi, customerId), false, null);
        }
        if (lignes.size() != 1) {
            return Decision.refus(null);
        }
        Long clientId = lignes.get(0).getId();
        Optional<LienClient> lien = liens.findByClientSocieteId(clientId);
        if (lien.isEmpty()) {
            // Ligne de registre sans lien : fiche sans proprietaire, visible de l'ADMIN du partenaire principal seul.
            return new Decision(sansProprietaireVisible(moi, customerId), false, clientId);
        }
        if (estAdmin(moi) && perimetreSupplementaire(moi).contains(clientId)) {
            return new Decision(true, true, clientId);
        }
        Long societeId = societeEffective(moi);
        boolean ok = societeId != null && societeId.equals(lien.get().getPartenaireSocieteId())
                && perimetrePartenaire(moi, societeId)
                && capacites.existsBySocieteIdAndCapacite(clientId, TypeCapacite.CLIENT);
        return new Decision(ok, ok, clientId);
    }

    /** Identifiants {@code customers} visibles de l'identite courante. */
    @Transactional(readOnly = true)
    public List<Long> fichesVisibles() {
        IdentiteCourante moi = identiteOuRefus();
        if (!roleAutorise(moi)) {
            return List.of();
        }
        List<Long> visibles = new ArrayList<>();
        Long societeId = societeEffective(moi);
        if (societeId != null && perimetrePartenaire(moi, societeId)) {
            visibles.addAll(registre.fichesDuPartenaire(societeId));
        }
        if (estAdmin(moi)) {
            Set<Long> supplementaires = perimetreSupplementaire(moi);
            if (!supplementaires.isEmpty()) {
                visibles.addAll(registre.fichesUniquesDesSocietes(supplementaires));
            }
        }
        if (estAdminPrincipal(moi)) {
            visibles.addAll(registre.fichesSansProprietaire());
        }
        return visibles.stream().distinct().toList();
    }

    public boolean estAdmin() {
        return estAdmin(identiteOuRefus());
    }

    /**
     * Role ADMIN du partenaire principal du serveur : societe active nulle (appartenance historique) ou societe
     * par defaut ({@code app.clients.partenaire-defaut-societe-id}, ou, reglage absent, l'unique societe
     * PARTENAIRE du serveur). Reglage invalide, ou absent avec zero ou plusieurs partenaires : seul le cas
     * societe nulle. Les fiches sans proprietaire ne sont accessibles qu'a lui.
     */
    @Override
    public boolean estAdminPrincipal() {
        return estAdminPrincipal(identiteOuRefus());
    }

    /**
     * Ecrans reserves au partenaire principal : (ADMIN ou ROLE_GESTIONNAIRE_PRINCIPAL) ET societe principale. Le role
     * dedie ne suffit jamais seul : sa societe active doit etre le partenaire principal du serveur (sans societe active,
     * il est refuse ; seul l'ADMIN a l'acces historique sans societe active).
     */
    @Override
    public boolean peutGererEcransPrincipal() {
        IdentiteCourante moi = identiteOuRefus();
        if (estAdmin(moi)) {
            return estAdminPrincipal(moi);
        }
        if (!moi.roles().contains(ROLE_GESTIONNAIRE_PRINCIPAL) || moi.societeId() == null) {
            return false;
        }
        try {
            // Societe active explicite : la session doit etre dans le tenant proprietaire (meme regle que le perimetre
            // partenaire, appelee et non dupliquee).
            // Echec ferme : sans tenant proprietaire, le role dedie ne suffit pas.
            Long proprietaire = registre.findById(moi.societeId()).map(SocieteIdentite::getProprietaireTenantId).orElse(null);
            return moi.societeId().equals(referent.partenaireDefaut()) && proprietaire != null
                    && perimetrePartenaire(moi, moi.societeId());
        }
        catch (PartenaireDefautAbsentException e) {
            return false;
        }
    }

    private boolean estAdminPrincipal(IdentiteCourante moi) {
        if (!estAdmin(moi)) {
            return false;
        }
        Long societeId = moi.societeId();
        if (societeId == null) {
            return true;
        }
        try {
            return societeId.equals(referent.partenaireDefaut());
        }
        catch (PartenaireDefautAbsentException e) {
            return false;
        }
    }

    /**
     * Societe agissante : la societe active ; pour un ADMIN sans societe active (appartenance historique), le
     * partenaire par defaut du serveur (meme regle que {@link #estAdminPrincipal()}), si le partenaire par defaut existe (reglage, ou unique partenaire).
     */
    private Long societeEffective(IdentiteCourante moi) {
        Long societeId = moi.societeId();
        if (societeId != null || !estAdmin(moi)) {
            return societeId;
        }
        try {
            return referent.partenaireDefaut();
        }
        catch (PartenaireDefautAbsentException e) {
            return null;
        }
    }

    /**
     * Perimetre « partenaire » de la societe : elle porte la capacite PARTENAIRE ET, quand la societe active est
     * explicite, la session est celle du tenant proprietaire de la societe. Une societe convertie de client en
     * partenaire reste cliente du principal : ses autres membres, dont la session est dans le tenant du principal, n'y
     * gagnent aucun perimetre partenaire.
     */
    private boolean perimetrePartenaire(IdentiteCourante moi, Long societeId) {
        if (!capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE)) {
            return false;
        }
        if (moi.societeId() == null) {
            return true; // societe par defaut d'un ADMIN historique : pas de tenant de session a comparer
        }
        return AccesEspaceClientService.tenantProprietaireCorrespond(
                registre.findById(societeId).map(SocieteIdentite::getProprietaireTenantId).orElse(null), moi.tenantId());
    }

    /** Fiche sans proprietaire : visible de l'ADMIN du partenaire principal seul, si elle existe. */
    private boolean sansProprietaireVisible(IdentiteCourante moi, Long customerId) {
        return estAdminPrincipal(moi) && registre.ficheClientExiste(customerId);
    }

    private IdentiteCourante identiteOuRefus() {
        try {
            return identite.courante();
        }
        catch (IllegalStateException e) {
            throw new AccesRefuseException();
        }
    }

    /**
     * Point d'extension, reserve a l'ADMIN : societes clientes supplementaires visibles (clients des partenaires
     * secondaires). Vide pour l'instant.
     */
    private Set<Long> perimetreSupplementaire(IdentiteCourante moi) {
        return Set.of();
    }

    private static boolean estAdmin(IdentiteCourante moi) {
        return moi.roles().contains(ROLE_ADMIN);
    }

    /** Role d'acces aux ecrans de gestion. La societe active n'est pas exigee ici : voir les cas par methode. */
    private static boolean roleAutorise(IdentiteCourante moi) {
        return moi.roles().contains(ROLE_ADMIN) || moi.roles().contains(ROLE_USER)
                || moi.roles().contains(ROLE_GESTIONNAIRE);
    }
}
