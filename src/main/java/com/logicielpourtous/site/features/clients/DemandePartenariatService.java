package com.logicielpourtous.site.features.clients;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.EmailsUtilises;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.GestionPartenairesContrat.CreationPartenaire;
import com.logicielpourtous.site.sdk.GestionPartenairesContrat.ResultatPartenaire;

import jakarta.persistence.EntityManager;

/**
 * Demandes de partenariat : dépôt par un client, saisie par le principal, refus. L'autorisation (client de la
 * session, admin principal) est à la charge de l'appelant. Aucune capacité ni aucun tenant n'est écrit au dépôt : la
 * création n'a lieu qu'à l'acceptation ({@link #accepter}).
 */
@Service
public class DemandePartenariatService {

    private static final int MAX = 255;
    private static final int MAX_MOTIF = 1000;
    /** Préfixe commun des deux index uniques partiels des demandes ouvertes (voir V29). */
    private static final String INDEX_DEMANDE_OUVERTE = "ux_demandes_partenariat_";

    private final DemandePartenariatRepository demandes;
    private final SocieteIdentiteRepository registre;
    private final CapaciteSocieteRepository capacites;
    private final LienClientRepository liens;
    private final PartenaireReferentService referent;
    private final EmailsUtilises emailsUtilises;
    private final EntityManager em;
    private final Clock horloge;
    private final ValidationDemandePartenariat garde;
    private final CreationPartenaireService creation;
    private final ConversionClientEnPartenaireService conversion;
    private final TenantRepository tenants;

    /** Issue d'une acceptation. */
    public enum IssueAcceptation {
        /** Source PRINCIPAL : société, tenant et premier manager créés. */
        CREE,
        /** Source CLIENT : la société cliente existante est devenue partenaire. */
        CONVERTI,
        /** La garde de validation a refusé : rien n'est écrit, la demande reste en attente. */
        REFUSEE_PAR_LA_GARDE
    }

    public DemandePartenariatService(DemandePartenariatRepository demandes, SocieteIdentiteRepository registre,
            CapaciteSocieteRepository capacites, LienClientRepository liens, PartenaireReferentService referent,
            EmailsUtilises emailsUtilises, EntityManager em, Clock horloge, ValidationDemandePartenariat garde,
            CreationPartenaireService creation, ConversionClientEnPartenaireService conversion,
            TenantRepository tenants) {
        this.demandes = demandes;
        this.registre = registre;
        this.capacites = capacites;
        this.liens = liens;
        this.referent = referent;
        this.emailsUtilises = emailsUtilises;
        this.em = em;
        this.horloge = horloge;
        this.garde = garde;
        this.creation = creation;
        this.conversion = conversion;
        this.tenants = tenants;
    }

    /**
     * Dépôt par une société cliente. La société demandeuse vient de l'appelant (société de la session) ; son SIREN et
     * sa raison sociale sont lus sur la société, jamais saisis.
     */
    @Transactional
    public DemandePartenariat deposerParClient(Long societeId, String email, String nomContact) {
        if (societeId == null) {
            throw new IllegalArgumentException("La société demandeuse doit être renseignée.");
        }
        String mail = email(email);
        String nom = obligatoire(nomContact, "Le nom du contact doit être renseigné.");
        SocieteIdentite societe = registre.findById(societeId)
                .orElseThrow(() -> new IllegalArgumentException("Société introuvable."));
        if (capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE)) {
            throw new IllegalStateException("Cette société est déjà partenaire.");
        }
        if (capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.GLOBALE)) {
            throw new IllegalStateException("La société globale ne peut pas demander à devenir partenaire.");
        }
        if (!estClientDuPrincipal(societeId)) {
            throw new IllegalStateException("Seul un client du partenaire principal peut déposer une demande.");
        }
        String siren = societe.getSiren();
        if (!NumerosSociete.sirenValide(siren)) {
            throw new IllegalArgumentException("SIREN invalide : la société n'a pas de SIREN valide.");
        }
        if (demandes.existsBySocieteDemandeuseIdAndStatut(societeId, DemandePartenariat.EN_ATTENTE)) {
            throw new IllegalStateException("Cette société a déjà une demande en attente.");
        }
        controlerSirenLibre(siren);
        DemandePartenariat d = nouvelle(DemandePartenariat.SOURCE_CLIENT, siren, raisonSocialeDe(societe), mail, nom);
        d.setSocieteDemandeuseId(societeId);
        return enregistrer(d);
    }

    /** Saisie par le principal d'une société encore inconnue : SIREN et e-mail ne doivent pas déjà exister. */
    @Transactional
    public DemandePartenariat saisirParPrincipal(String sirenBrut, String raisonSociale, String email, String nom) {
        String siren = NumerosSociete.chiffres(sirenBrut);
        if (!NumerosSociete.sirenValide(siren)) {
            throw new IllegalArgumentException("SIREN invalide.");
        }
        String raison = obligatoire(raisonSociale, "La raison sociale doit être renseignée.");
        String mail = email(email);
        String contact = obligatoire(nom, "Le nom du contact doit être renseigné.");
        if (registre.findBySiren(siren).isPresent()) {
            throw new IllegalStateException("Ce SIREN est déjà connu sur ce serveur.");
        }
        if (emailsUtilises.estUtilise(mail)) {
            throw new IllegalStateException("Cette adresse e-mail est déjà utilisée.");
        }
        controlerSirenLibre(siren);
        return enregistrer(nouvelle(DemandePartenariat.SOURCE_PRINCIPAL, siren, raison, mail, contact));
    }

    /** Refus d'une demande en attente : motif, auteur et date sont conservés. */
    @Transactional
    public void refuser(Long demandeId, String motif, String auteur) {
        if (demandeId == null) {
            throw new IllegalArgumentException("La demande doit être renseignée.");
        }
        String raison = obligatoire(motif, "Le motif du refus doit être renseigné.", MAX_MOTIF,
                "Le motif du refus est trop long (1000 caractères au plus).");
        String qui = obligatoire(auteur, "L'auteur du refus doit être renseigné.", MAX,
                "L'auteur du refus est trop long.");
        DemandePartenariat d = demandes.findWithLockById(demandeId)
                .orElseThrow(() -> new IllegalArgumentException("Demande inconnue : " + demandeId));
        if (!DemandePartenariat.EN_ATTENTE.equals(d.getStatut())) {
            throw new IllegalStateException("La demande " + demandeId + " est déjà traitée (" + d.getStatut() + ").");
        }
        d.setStatut(DemandePartenariat.REFUSEE);
        d.setMotifRefus(raison);
        d.setTranchePar(qui);
        d.setTrancheA(Instant.now(horloge));
        demandes.save(d);
    }

    /**
     * Acceptation d'une demande en attente : crée le partenaire (source PRINCIPAL) ou convertit la société cliente
     * (source CLIENT), puis le rattache au principal de CE serveur. Une seule transaction : toute erreur annule tout
     * (schéma compris) et la demande reste en attente. La demande est verrouillée : deux acceptations simultanées ne
     * créent qu'un partenaire, la seconde reçoit une {@link IllegalStateException}. La garde est consultée avant toute
     * écriture ; l'état du monde (SIREN, e-mail, société cliente) est revérifié ici, pas seulement au dépôt.
     * L'autorisation (admin principal) est à la charge de l'appelant.
     *
     * @throws IllegalStateException demande déjà traitée, ou devenue inacceptable (aucune écriture)
     */
    @Transactional
    public IssueAcceptation accepter(Long demandeId, String auteur) {
        if (demandeId == null) {
            throw new IllegalArgumentException("La demande doit être renseignée.");
        }
        String qui = obligatoire(auteur, "L'auteur de l'acceptation doit être renseigné.", MAX,
                "L'auteur de l'acceptation est trop long.");
        DemandePartenariat d = demandes.findWithLockById(demandeId)
                .orElseThrow(() -> new IllegalArgumentException("Demande inconnue : " + demandeId));
        if (!DemandePartenariat.EN_ATTENTE.equals(d.getStatut())) {
            throw new IllegalStateException("La demande " + demandeId + " est déjà traitée (" + d.getStatut() + ").");
        }
        // La garde reçoit une copie : elle ne peut pas modifier la demande persistée.
        if (!garde.verifier(copie(d)).acceptable()) {
            return IssueAcceptation.REFUSEE_PAR_LA_GARDE;
        }
        if (!referent.principalEstDesigne()) {
            // Sans désignation, le principal n'est retrouvé que parce qu'il est l'unique partenaire : en créer un second
            // le ferait disparaître.
            throw new IllegalStateException("Le partenaire principal de ce serveur n'est pas désigné : "
                    + "désignez d'abord le partenaire principal (réglage ou désignation du Maître).");
        }
        Long principal = principal();
        SocieteIdentite societePrincipale = registre.findById(principal)
                .orElseThrow(() -> new IllegalStateException("Le partenaire principal de ce serveur est introuvable."));
        boolean globale = capacites.existsBySocieteIdAndCapacite(principal, TypeCapacite.GLOBALE);
        Long tenantPrincipal = globale ? null : societePrincipale.getProprietaireTenantId();
        if (!globale && tenantPrincipal == null) {
            throw new IllegalStateException("Le partenaire principal de ce serveur n'a pas de tenant propre.");
        }
        if (tenantPrincipal != null && tenants.findById(tenantPrincipal)
                .map(t -> t.getTenantPartenaireId() != null).orElse(true)) {
            throw new IllegalStateException("Le partenaire principal dépend lui-même d'un autre partenaire : "
                    + "la hiérarchie n'a qu'un seul niveau.");
        }

        Long societeId;
        IssueAcceptation issue;
        if (DemandePartenariat.SOURCE_CLIENT.equals(d.getSource())) {
            societeId = reverifierClient(d);
            conversion.convertirSurDemandeDuClient(societeId, principal, d.getEmail(), d.getNomContact(), d.getRaisonSociale());
            issue = IssueAcceptation.CONVERTI;
        }
        else if (DemandePartenariat.SOURCE_PRINCIPAL.equals(d.getSource())) {
            reverifierPrincipal(d);
            ResultatPartenaire r = creation.creerDansLaTransactionDeLAppelant(
                    new CreationPartenaire(d.getSiren(), null, d.getRaisonSociale(), d.getEmail(), d.getNomContact(), false));
            if (!"CREE".equals(r.issue())) {
                // L'exception annule la transaction : demande inchangée, rien n'est conservé.
                throw new IllegalStateException("La création du partenaire a été refusée (" + r.issue() + ").");
            }
            societeId = r.societeId();
            issue = IssueAcceptation.CREE;
            if (!globale) {
                // Le nouveau partenaire est aussi rattaché au principal par un lien de client (arbre des partenaires).
                referent.rattacher(societeId, principal, PartenaireReferentService.ORIGINE_PARTENAIRE);
            }
        }
        else {
            throw new IllegalStateException("Cette source de demande ne peut pas être acceptée.");
        }
        if (tenantPrincipal != null) {
            rattacherLeTenantAuPrincipal(societeId, tenantPrincipal);
        }
        d.setStatut(DemandePartenariat.ACCEPTEE);
        d.setTranchePar(qui);
        d.setTrancheA(Instant.now(horloge));
        demandes.save(d);
        return issue;
    }

    private Long principal() {
        try {
            return referent.partenaireDefaut();
        }
        catch (PartenaireDefautAbsentException e) {
            throw new IllegalStateException("Le partenaire principal de ce serveur n'est pas configuré : "
                    + "l'acceptation est impossible pour le moment.");
        }
    }

    /** La société cliente doit toujours exister avec le SIREN de la demande (la conversion revérifie le reste). */
    private Long reverifierClient(DemandePartenariat d) {
        Long societeId = d.getSocieteDemandeuseId();
        if (societeId == null) {
            throw new IllegalStateException("La demande n'a pas de société demandeuse.");
        }
        SocieteIdentite societe = registre.findById(societeId)
                .orElseThrow(() -> new IllegalStateException("La société demandeuse n'existe plus."));
        if (!java.util.Objects.equals(d.getSiren(), societe.getSiren()) || !NumerosSociete.sirenValide(societe.getSiren())) {
            throw new IllegalStateException("Le SIREN de la société demandeuse a changé depuis le dépôt.");
        }
        return societeId;
    }

    /** Source PRINCIPAL : le SIREN doit toujours être inconnu et l'adresse e-mail libre. */
    private void reverifierPrincipal(DemandePartenariat d) {
        if (!NumerosSociete.sirenValide(d.getSiren())) {
            throw new IllegalStateException("Le SIREN de la demande n'est pas valide.");
        }
        if (registre.findBySiren(d.getSiren()).isPresent()) {
            throw new IllegalStateException("Ce SIREN est désormais connu sur ce serveur.");
        }
        if (emailsUtilises.estUtilise(d.getEmail())) {
            throw new IllegalStateException("Cette adresse e-mail est désormais utilisée.");
        }
    }

    /** Le tenant du nouveau partenaire dépend du tenant du principal (un seul niveau). */
    private void rattacherLeTenantAuPrincipal(Long societeId, Long tenantPrincipal) {
        Long tenantId = registre.findById(societeId).map(SocieteIdentite::getProprietaireTenantId).orElse(null);
        if (tenantId == null || tenantId.equals(tenantPrincipal)) {
            throw new IllegalStateException("Le nouveau partenaire n'a pas de tenant propre.");
        }
        Tenant t = tenants.findById(tenantId)
                .orElseThrow(() -> new IllegalStateException("Le tenant du nouveau partenaire est introuvable."));
        t.setTenantPartenaireId(tenantPrincipal);
        tenants.save(t);
    }

    private static DemandePartenariat copie(DemandePartenariat d) {
        DemandePartenariat c = new DemandePartenariat();
        c.setId(d.getId());
        c.setSource(d.getSource());
        c.setSocieteDemandeuseId(d.getSocieteDemandeuseId());
        c.setSiren(d.getSiren());
        c.setRaisonSociale(d.getRaisonSociale());
        c.setEmail(d.getEmail());
        c.setNomContact(d.getNomContact());
        c.setStatut(d.getStatut());
        c.setCreeA(d.getCreeA());
        return c;
    }

    @Transactional(readOnly = true)
    public List<DemandePartenariat> enAttente() {
        return demandes.findByStatutOrderByCreeAAsc(DemandePartenariat.EN_ATTENTE);
    }

    @Transactional(readOnly = true)
    public List<DemandePartenariat> deLaSociete(Long societeId) {
        return societeId == null ? List.of() : demandes.findBySocieteDemandeuseIdOrderByCreeADesc(societeId);
    }

    private boolean estClientDuPrincipal(Long societeId) {
        Long principal;
        try {
            principal = referent.partenaireDefaut();
        }
        catch (PartenaireDefautAbsentException e) {
            throw new IllegalStateException("Le partenaire principal de ce serveur n'est pas configuré : "
                    + "le dépôt d'une demande est impossible pour le moment.");
        }
        return liens.findByClientSocieteId(societeId).map(l -> principal.equals(l.getPartenaireSocieteId())).orElse(false);
    }

    private void controlerSirenLibre(String siren) {
        if (demandes.existsBySirenAndStatut(siren, DemandePartenariat.EN_ATTENTE)) {
            throw new IllegalStateException("Une demande est déjà en attente pour ce SIREN.");
        }
    }

    private DemandePartenariat nouvelle(String source, String siren, String raison, String email, String nom) {
        DemandePartenariat d = new DemandePartenariat();
        d.setSource(source);
        d.setSiren(siren);
        d.setRaisonSociale(raison);
        d.setEmail(email);
        d.setNomContact(nom);
        d.setStatut(DemandePartenariat.EN_ATTENTE);
        d.setCreeA(Instant.now(horloge));
        return d;
    }

    /** Les index uniques partiels tranchent les dépôts simultanés : l'échec devient un refus métier. */
    private DemandePartenariat enregistrer(DemandePartenariat d) {
        try {
            return demandes.saveAndFlush(d);
        }
        catch (DataIntegrityViolationException e) {
            if (!violeUnIndexDeDemandeOuverte(e)) {
                throw e;
            }
            throw new IllegalStateException("Une demande est déjà en attente pour ce SIREN ou cette société.");
        }
    }

    private static boolean violeUnIndexDeDemandeOuverte(DataIntegrityViolationException e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(INDEX_DEMANDE_OUVERTE)) {
                return true;
            }
        }
        return false;
    }

    /** Raison sociale lue sur la fiche client de la société ; à défaut, son SIREN. */
    private String raisonSocialeDe(SocieteIdentite societe) {
        if (FicheAcces.FICHE_TYPE.equals(societe.getFicheType()) && societe.getFicheId() != null) {
            List<?> lignes = em.createNativeQuery("SELECT companyname FROM customers WHERE id = :id")
                    .setParameter("id", societe.getFicheId()).getResultList();
            if (!lignes.isEmpty() && lignes.get(0) != null && !lignes.get(0).toString().isBlank()) {
                return tronquer(lignes.get(0).toString().strip());
            }
        }
        return societe.getSiren();
    }

    private static String tronquer(String s) {
        return s.length() > MAX ? s.substring(0, MAX) : s;
    }

    private static String obligatoire(String valeur, String messageVide) {
        return obligatoire(valeur, messageVide, MAX, "Une valeur saisie est trop longue (255 caractères au plus).");
    }

    /** Valeur nettoyée, obligatoire ; refusée (jamais tronquée) au-delà de {@code max} caractères. */
    private static String obligatoire(String valeur, String messageVide, int max, String messageTrop) {
        String s = valeur == null ? "" : valeur.strip();
        if (s.isEmpty()) {
            throw new IllegalArgumentException(messageVide);
        }
        if (s.length() > max) {
            throw new IllegalArgumentException(messageTrop);
        }
        return s;
    }

    private static String email(String brut) {
        String e = brut == null ? "" : brut.strip().toLowerCase(Locale.ROOT);
        if (e.length() < 3 || e.length() > MAX || e.indexOf('@') < 1 || e.indexOf('@') == e.length() - 1
                || e.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("L'adresse e-mail est invalide.");
        }
        return e;
    }
}
