package com.logicielpourtous.site.features.licence;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;

/**
 * Condition « ce serveur est enrôlé auprès d'un Maître » : {@code app.licence.master-url} renseignée ET {@code app.role}
 * interprété exactement comme {@link ServerRoleProperties} (casse indifférente, espaces ignorés ; absent, vide ou
 * invalide = {@code MASTER}, repli historique du cœur) différent de {@code MASTER}.
 */
class SurServeurNonMaitre implements Condition {

    @Override
    public boolean matches(ConditionContext contexte, AnnotatedTypeMetadata metadonnees) {
        String urlMaitre = contexte.getEnvironment().getProperty("app.licence.master-url");
        if (urlMaitre == null || urlMaitre.isBlank()) {
            return false;
        }
        ServerRoleProperties role = new ServerRoleProperties();
        role.setRole(contexte.getEnvironment().getProperty("app.role"));
        return role.getRole() != ServerRole.MASTER;
    }
}
