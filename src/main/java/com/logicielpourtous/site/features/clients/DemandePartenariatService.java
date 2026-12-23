package com.logicielpourtous.site.features.clients;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.EmailsUtilises;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;

import jakarta.persistence.EntityManager;

/**
 * Demandes de partenariat : dépôt par un client, saisie par le principal, refus. L'autorisation (client de la
 * session, admin principal) est à la charge de l'appelant. Aucune capacité ni aucun tenant n'est écrit ici : la
 * création n'a lieu qu'à l'acceptation.
 */
@Service
public class DemandePartenariatService {

    private static final int MAX = 255;
    private static final int MAX_MOTIF = 1000;

    private final DemandePartenariatRepository demandes;
    private final SocieteIdentiteRepository registre;
    private final CapaciteSocieteRepository capacites;
    private final LienClientRepository liens;
    private final PartenaireReferentService referent;
    private final EmailsUtilises emailsUtilises;
    private final EntityManager em;
    private final Clock horloge;

    public DemandePartenariatService(DemandePartenariatRepository demandes, SocieteIdentiteRepository registre,
            CapaciteSocieteRepository capacites, LienClientRepository liens, PartenaireReferentService referent,
            EmailsUtilises emailsUtilises, EntityManager em, Clock horloge) {
        this.demandes = demandes;
        this.registre = registre;
        this.capacites = capacites;
        this.liens = liens;
        this.referent = referent;
        this.emailsUtilises = emailsUtilises;
        this.em = em;
        this.horloge = horloge;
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
        String raison = obligatoire(motif, "Le motif du refus doit être renseigné.");
        if (raison.length() > MAX_MOTIF) {
            throw new IllegalArgumentException("Le motif du refus est trop long.");
        }
        DemandePartenariat d = demandes.findWithLockById(demandeId)
                .orElseThrow(() -> new IllegalArgumentException("Demande inconnue : " + demandeId));
        if (!DemandePartenariat.EN_ATTENTE.equals(d.getStatut())) {
            throw new IllegalStateException("La demande " + demandeId + " est déjà traitée (" + d.getStatut() + ").");
        }
        d.setStatut(DemandePartenariat.REFUSEE);
        d.setMotifRefus(raison);
        d.setTranchePar(auteur);
        d.setTrancheA(Instant.now(horloge));
        demandes.save(d);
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
            return false;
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
            throw new IllegalStateException("Une demande est déjà en attente pour ce SIREN ou cette société.");
        }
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

    private static String obligatoire(String valeur, String message) {
        String s = valeur == null ? "" : valeur.strip();
        if (s.isEmpty()) {
            throw new IllegalArgumentException(message);
        }
        return s.length() > MAX ? s.substring(0, MAX) : s;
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
