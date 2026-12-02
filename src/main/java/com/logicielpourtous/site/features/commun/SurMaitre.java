package com.logicielpourtous.site.features.commun;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Condition « ce serveur est le Maitre » : {@code app.role} lu comme {@link ServerRoleProperties} (absent/invalide =
 * MASTER). A poser ({@code @Conditional(SurMaitre.class)}) sur tout bean reserve au Maitre, quel que soit son module.
 */
public class SurMaitre implements Condition {

    @Override
    public boolean matches(ConditionContext contexte, AnnotatedTypeMetadata metadonnees) {
        ServerRoleProperties role = new ServerRoleProperties();
        role.setRole(contexte.getEnvironment().getProperty("app.role"));
        return role.getRole() == ServerRole.MASTER;
    }
}
