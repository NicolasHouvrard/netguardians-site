package com.logicielpourtous.site.sdk;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marque un contrôleur de plugin dont toutes les routes sont publiques : elles sont montées sous
 * {@code /pub/<nom du plugin>} et joignables sans connexion.
 *
 * <p>SÉCURITÉ : le cœur ne contrôle ni les droits ni l'identité de l'appelant pour ces routes. Le contrôleur doit
 * valider toutes ses entrées et ne jamais exposer de données qui ne soient pas destinées au public.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Documented
public @interface WidgetPublic {
}
