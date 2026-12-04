package com.logicielpourtous.site.features.licence;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Condition « le client lldap est configure » : {@code app.lldap.url}, {@code app.lldap.service-user} et
 * {@code app.lldap.service-password} renseignees (non vides apres trim). Les valeurs sont lues telles quelles par
 * l'{@link Environment}, sans etre inserees dans une expression : n'importe quel caractere est admis, et aucune valeur
 * n'apparait dans un message.
 */
class LldapConfigure implements Condition {

    static final String[] PROPRIETES = { "app.lldap.url", "app.lldap.service-user", "app.lldap.service-password" };

    @Override
    public boolean matches(ConditionContext contexte, AnnotatedTypeMetadata metadonnees) {
        Environment env = contexte.getEnvironment();
        for (String cle : PROPRIETES) {
            if (!renseignee(env, cle)) {
                return false;
            }
        }
        return true;
    }

    private static boolean renseignee(Environment env, String cle) {
        String valeur;
        try {
            valeur = env.getProperty(cle);
        } catch (RuntimeException e) {
            // Valeur illisible (marque de substitution non resolue...) : client desactive, sans recopier le message,
            // qui pourrait contenir la valeur.
            return false;
        }
        return valeur != null && !valeur.trim().isEmpty();
    }
}
