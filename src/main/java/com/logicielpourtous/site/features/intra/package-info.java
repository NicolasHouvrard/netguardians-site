/**
 * Module {@code intra} : barre de l'intranet (tenant courant, compteur des demandes de société connue) et anciennes
 * adresses des tableaux de bord renvoyées vers l'accueil. Les droits des écrans sont fixés par la chaîne de sécurité.
 *
 * <p>Dependances externes declarees explicitement, verifiees par {@code ModularityTests}.
 */
@ApplicationModule(allowedDependencies = { "auth", "commun", "customers" })
package com.logicielpourtous.site.features.intra;

import org.springframework.modulith.ApplicationModule;
