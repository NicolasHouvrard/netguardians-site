package com.logicielpourtous.site.features.clients;

import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Droits de depart d'un client (modele {@code modele_droits_client}) : ajoutes au plafond et au reglage du role
 * manager, SANS rien retirer ni modifier de l'existant. Appele quand une societe devient cliente ou est rattachee a
 * son partenaire referent.
 */
@Service
public class DroitsParDefautClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DroitsParDefautClient.class);

    private final ModeleDroitsClientRepository modele;
    private final DroitsService droits;

    DroitsParDefautClient(ModeleDroitsClientRepository modele, DroitsService droits) {
        this.modele = modele;
        this.droits = droits;
    }

    @Transactional
    public void accorder(Long clientSocieteId) {
        Set<String> depart = modele.findAll().stream().map(ModeleDroitsClient::getDroit).collect(Collectors.toSet());
        if (depart.isEmpty()) {
            log.warn("Le modele de droits des clients est vide : aucun droit de depart accorde a la societe {}.",
                    clientSocieteId);
            return;
        }
        droits.ajouterAuPlafondEtAuRole(clientSocieteId, ManagersService.ROLE_MANAGER, depart);
    }
}
