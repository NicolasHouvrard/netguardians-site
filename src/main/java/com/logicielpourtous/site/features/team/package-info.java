/**
 * Module {@code team} : equipes internes (membres) et leur gestion (/intra/teams).
 *
 * <p>Dependance externe declaree explicitement, verifiee par {@code ModularityTests} :
 * {@code user} (membres des equipes). Les types de demandes ne font plus partie d'une equipe.
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {"user"})
package com.logicielpourtous.site.features.team;
