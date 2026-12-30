/**
 * Module {@code espace} : espace client du portail (profil, comptes, société, collaborateurs).
 *
 * <p>Dependances externes declarees explicitement, verifiees par {@code ModularityTests}.
 */
@ApplicationModule(allowedDependencies = { "auth", "clients", "commun", "customers", "portal", "role", "user" })
package com.logicielpourtous.site.features.espace;

import org.springframework.modulith.ApplicationModule;
