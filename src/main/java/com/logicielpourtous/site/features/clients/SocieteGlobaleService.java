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
 * n'est ni cliente ni partenaire. La designation n'est possible que sur le Maitre ({@code app.role} = MASTER).
 */
@Service
public class SocieteGlobaleService {

    private final CapaciteSocieteRepository capacites;
    private final SocieteIdentiteRepository registre;
    private final ServerRoleProperties role;

    public SocieteGlobaleService(CapaciteSocieteRepository capacites, SocieteIdentiteRepository registre,
            ServerRoleProperties role) {
        this.capacites = capacites;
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
            throw new IllegalStateException("La societe globale ne se designe que sur le Maitre.");
        }
        if (societeId == null || !registre.existsById(societeId)) {
            throw new IllegalArgumentException("Societe introuvable dans le registre.");
        }
        Optional<Long> actuelle = societeGlobaleId();
        if (actuelle.isPresent()) {
            if (actuelle.get().equals(societeId)) {
                return;
            }
            throw new IllegalStateException("Une autre societe est deja designee comme societe globale.");
        }
        CapaciteSociete ligne = new CapaciteSociete();
        ligne.setSocieteId(societeId);
        ligne.setCapacite(TypeCapacite.GLOBALE);
        capacites.saveAndFlush(ligne);
    }
}
