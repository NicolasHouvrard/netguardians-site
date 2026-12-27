package com.logicielpourtous.site.features.clients;

import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.identite.AttributionCapacites;

/** Adaptateur du port {@link AttributionCapacites} : ecrit la ligne de capacite CLIENT (sans doublon). */
@Component
class AttributionCapacitesClients implements AttributionCapacites {

    private final CapaciteSocieteRepository capacites;

    private final DroitsParDefautClient droitsParDefaut;

    AttributionCapacitesClients(CapaciteSocieteRepository capacites, DroitsParDefautClient droitsParDefaut) {
        this.capacites = capacites;
        this.droitsParDefaut = droitsParDefaut;
    }

    @Override
    public void accorderClient(Long societeId) {
        // La société globale n'est jamais cliente.
        if (capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.GLOBALE)) {
            return;
        }
        if (!capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.CLIENT)) {
            CapaciteSociete ligne = new CapaciteSociete();
            ligne.setSocieteId(societeId);
            ligne.setCapacite(TypeCapacite.CLIENT);
            capacites.save(ligne);
            // Societe qui devient cliente : droits de depart d'un client (ajout seul, rien n'est retire).
            droitsParDefaut.accorder(societeId);
        }
    }
}
