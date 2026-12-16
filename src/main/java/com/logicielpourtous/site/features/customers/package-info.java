/**
 * Module {@code customers} : fiches societes (clients), leurs contacts, sites et acces portail (/intra/customers).
 *
 * <p>Dependances externes declarees explicitement, verifiees par {@code ModularityTests} :
 * {@code clients} (regle d'appartenance des fiches), {@code commun}, {@code portal} (creation des acces portail),
 * {@code role} et {@code user}.
 * Plus aucun lien vers des modules metier ; les colonnes fournisseur, NinjaOne, ESN et prospect de la table
 * {@code customers} ne sont plus mappees (supprimees par la V24).
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {"clients", "commun", "portal", "role", "user"})
package com.logicielpourtous.site.features.customers;
