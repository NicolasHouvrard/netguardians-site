/**
 * Module {@code pages} : seul CMS public du site (pages, blog, menus, images, plan du site).
 *
 * <p>Dependances externes declarees explicitement, verifiees par {@code ModularityTests}.
 */
@ApplicationModule(allowedDependencies = { "auth", "commun", "customers", "user" })
package com.logicielpourtous.site.features.pages;

import org.springframework.modulith.ApplicationModule;
