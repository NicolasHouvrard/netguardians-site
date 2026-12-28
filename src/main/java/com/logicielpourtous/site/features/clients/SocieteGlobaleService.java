package com.logicielpourtous.site.features.clients;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;

/**
 * Societe globale du Maitre : une seule societe du registre porte la capacite {@link TypeCapacite#GLOBALE}. Elle
 * n'est jamais cliente ; elle peut en revanche cumuler la capacite PARTENAIRE (racine des partenaires) et etre
 * referente de clients. Une societe deja cliente ou partenaire ne devient jamais globale. La designation n'est possible que sur le Maitre ({@code app.role} = MASTER).
 */
@Service
public class SocieteGlobaleService {

    private final CapaciteSocieteRepository capacites;
    private final LienClientRepository liens;
    private final SocieteIdentiteRepository registre;
    private final ServerRoleProperties role;

    public SocieteGlobaleService(CapaciteSocieteRepository capacites, LienClientRepository liens,
            SocieteIdentiteRepository registre, ServerRoleProperties role) {
        this.capacites = capacites;
        this.liens = liens;
        this.registre = registre;
        this.role = role;
    }

    /** Identifiant de la societe globale, s'il en existe une. */
    @Transactional(readOnly = true)
    public Optional<Long> societeGlobaleId() {
        List<CapaciteSociete> lignes = capacites.findByCapacite(TypeCapacite.GLOBALE);
        return lignes.stream().map(CapaciteSociete::getSocieteId).findFirst();
    }

    /** Societe globale, seulement quand ce serveur est le Maitre. */
    @Transactional(readOnly = true)
    public Optional<Long> societeGlobaleSurMaitre() {
        return role.getRole() == ServerRole.MASTER ? societeGlobaleId() : Optional.empty();
    }

    /**
     * Designe la societe globale. {@link IllegalStateException} hors Maitre ou si une autre societe est deja globale ;
     * {@link IllegalArgumentException} si la societe n'existe pas dans le registre.
     */
    @Transactional
    public void designer(Long societeId) {
        if (role.getRole() != ServerRole.MASTER) {
            throw new IllegalStateException("La société globale ne se désigne que sur le Maître.");
        }
        if (societeId == null || !registre.existsById(societeId)) {
            throw new IllegalArgumentException("Société introuvable dans le registre.");
        }
        Optional<Long> actuelle = societeGlobaleId();
        if (actuelle.isPresent()) {
            if (actuelle.get().equals(societeId)) {
                return;
            }
            throw new IllegalStateException("Une autre société est déjà désignée comme société globale.");
        }
        if (!estEligible(societeId)) {
            throw new IllegalStateException("Cette société ne peut pas devenir la société globale : elle porte déjà "
                    + "une capacité, un lien client ou partenaire, ou un tenant.");
        }
        CapaciteSociete ligne = new CapaciteSociete();
        ligne.setSocieteId(societeId);
        ligne.setCapacite(TypeCapacite.GLOBALE);
        capacites.saveAndFlush(ligne);
    }

    /**
     * Une société peut devenir globale si elle est « vierge » : présente au registre, sans aucune capacité, sans
     * lien client ni partenaire, sans tenant propriétaire.
     */
    @Transactional(readOnly = true)
    public boolean estEligible(Long societeId) {
        if (societeId == null) {
            return false;
        }
        return registre.findById(societeId)
                .filter(s -> s.getProprietaireTenantId() == null)
                .filter(s -> capacites.findBySocieteId(societeId).isEmpty())
                .filter(s -> liens.findByClientSocieteId(societeId).isEmpty())
                .filter(s -> liens.findByPartenaireSocieteId(societeId).isEmpty())
                .isPresent();
    }

    /** Vrai si la societe cumule les capacites GLOBALE et PARTENAIRE (racine des partenaires du Maitre). */
    @Transactional(readOnly = true)
    public boolean estGlobaleEtPartenaire(Long societeId) {
        return societeId != null && capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.GLOBALE)
                && capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE);
    }
}
