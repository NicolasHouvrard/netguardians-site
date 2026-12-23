package com.logicielpourtous.site.features.licence;

import java.time.Instant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.ServerRole;

/**
 * Demandes de nouveau serveur (Maitre). Le depot est reserve a un serveur ACTIF de role PARTNER, a raison de
 * {@value #MAX_OUVERTES} demandes {@code RECUE} au plus par serveur ; le traitement et le refus sont manuels. Aucune
 * licence n'est ouverte ici.
 */
@Service
public class DemandeServeurService {

    /** Demandes ouvertes (RECUE) au plus par serveur. */
    public static final int MAX_OUVERTES = 5;

    public enum Resultat { ENREGISTREE, INTERDIT, LIMITE_ATTEINTE }

    private final DemandeServeurRepository demandes;
    private final LicenceServeurRepository serveurs;

    public DemandeServeurService(DemandeServeurRepository demandes, LicenceServeurRepository serveurs) {
        this.demandes = demandes;
        this.serveurs = serveurs;
    }

    @Transactional
    public Resultat enregistrer(Long serveurId, DemandeServeurValidation.Demande demande) {
        // Verrou sur la ligne du serveur : deux depots simultanes ne depassent pas ensemble le plafond.
        LicenceServeur serveur = serveurs.findWithLockById(serveurId).orElse(null);
        if (serveur == null || serveur.getStatut() != LicenceServeur.LicenceServeurStatut.ACTIF
                || serveur.getRole() != ServerRole.PARTNER) {
            return Resultat.INTERDIT;
        }
        if (demandes.countByLicenceServeurIdAndStatut(serveurId, DemandeServeur.RECUE) >= MAX_OUVERTES) {
            return Resultat.LIMITE_ATTEINTE;
        }
        DemandeServeur d = new DemandeServeur();
        d.setLicenceServeurId(serveurId);
        d.setSiren(demande.siren());
        d.setRaisonSociale(demande.raisonSociale());
        d.setEmail(demande.email());
        d.setMotif(demande.motif());
        demandes.save(d);
        return Resultat.ENREGISTREE;
    }

    /** Marque la demande traitee (l'ADMIN Serveur a cree le serveur a la main) ; aucune licence n'est ouverte ici. */
    @Transactional
    public void traiter(Long id, String auteur) {
        trancher(id, auteur, DemandeServeur.TRAITEE);
    }

    @Transactional
    public void refuser(Long id, String auteur) {
        trancher(id, auteur, DemandeServeur.REFUSEE);
    }

    private void trancher(Long id, String auteur, String statut) {
        DemandeServeur d = demandes.findWithLockById(id)
                .orElseThrow(() -> new IllegalArgumentException("Demande introuvable."));
        if (!DemandeServeur.RECUE.equals(d.getStatut())) {
            throw new IllegalStateException("Cette demande a déjà été tranchée.");
        }
        d.setStatut(statut);
        d.setTraiteePar(auteur);
        d.setTraiteeA(Instant.now());
        demandes.save(d);
    }
}
