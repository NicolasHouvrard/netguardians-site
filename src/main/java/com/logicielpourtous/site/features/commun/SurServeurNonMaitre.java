package com.logicielpourtous.site.features.commun;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Condition « ce serveur est enrôlé auprès d'un Maître » : {@code app.licence.master-url} renseignée ET {@code app.role}
 * interprété exactement comme {@link ServerRoleProperties} (casse indifférente, espaces ignorés ; absent, vide ou
 * invalide = {@code MASTER}, repli historique du cœur) différent de {@code MASTER}. A poser
 * ({@code @Conditional(SurServeurNonMaitre.class)}) sur tout bean reserve aux serveurs enroles, quel que soit son module.
 */
public class SurServeurNonMaitre implements Condition {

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
