/**
 * Module {@code sync} : moteur de synchronisation multi-serveurs — entites locales
 * (outbox, conflits, versions connues), evenements de domaine, transport REST et
 * planification. Le registre local des serveurs enroles ({@code SecondaryServer}) et la cle
 * d'API ({@code SyncApiKeys}/{@code SyncApiKeyAuthFilter}, enrolement {@code POST
 * /api/sync/enroll}) vivent desormais dans {@code licence} (reduction au socle, vague 0).
 *
 * <p>Dependances externes declarees explicitement, verifiees par {@code ModularityTests}.
 * {@code commun} ({@code ServerRole}), {@code request} (evenements de domaine
 * {@code RequestChangedEvent}/{@code CommentAddedEvent}, {@code Request}/{@code Comment},
 * {@code RequestRepository}) et {@code licence} ({@code SecondaryServer},
 * {@code SecondaryServerRepository}, {@code SyncApiKeyAuthFilter#HEADER}).
 */
@ApplicationModule(allowedDependencies = { "commun", "request", "licence" })
package com.logicielpourtous.site.features.sync;

import org.springframework.modulith.ApplicationModule;
