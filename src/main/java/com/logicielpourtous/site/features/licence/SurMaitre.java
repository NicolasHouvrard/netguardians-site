package com.logicielpourtous.site.features.licence;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;

/** Condition « ce serveur est le Maitre » : {@code app.role} lu comme {@link ServerRoleProperties} (absent/invalide = MASTER). */
class SurMaitre implements Condition {

    @Override
    public boolean matches(ConditionContext contexte, AnnotatedTypeMetadata metadonnees) {
        ServerRoleProperties role = new ServerRoleProperties();
        role.setRole(contexte.getEnvironment().getProperty("app.role"));
        return role.getRole() == ServerRole.MASTER;
    }
}
