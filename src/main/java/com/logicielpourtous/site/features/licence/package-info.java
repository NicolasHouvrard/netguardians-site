/**
 * Module {@code licence} : comptes de licence (MP) permettant l'auto-enrolement de serveurs
 * secondaires aupres de ce maitre, ET le registre local des serveurs enroles aupres de ce
 * serveur ({@code SecondaryServer}, cle d'API {@code SyncApiKeys}/{@code SyncApiKeyAuthFilter},
 * enrolement {@code POST /api/sync/enroll}) avec son ecran d'administration {@code /serveurs}.
 * Les « conflits de synchronisation » ont ete retires (reduction au socle, vague 0) ; le
 * contrat reseau (URL, en-tete {@code X-Sync-Api-Key}, role {@code SYNC_SECONDARY}, table
 * {@code secondary_servers}) est inchange.
 *
 * <p>Dependances externes declarees explicitement, verifiees par {@code ModularityTests}.
 * {@code commun} ({@code ServerRole}/{@code ServerRoleProperties}, pour la garde
 * "disponible seulement si {@code app.role=MASTER}"), {@code customers} (liste deroulante de
 * generation de jeton), {@code identite}, {@code mail} et {@code user}. Plus aucune dependance
 * vers {@code sync} ni {@code request}.
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {"clients", "commun", "customers", "identite", "mail", "role", "user"})
package com.logicielpourtous.site.features.licence;
