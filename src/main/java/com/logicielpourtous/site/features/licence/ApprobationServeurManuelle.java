package com.logicielpourtous.site.features.licence;

import org.springframework.stereotype.Component;

/** Approbation manuelle : le clic de l'ADMIN Serveur (deja controle par le role) vaut decision. */
@Component
public class ApprobationServeurManuelle implements ApprobationServeur {

    @Override
    public boolean approuvable(DemandeServeur demande) {
        return true;
    }
}
