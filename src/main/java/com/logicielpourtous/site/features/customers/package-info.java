/**
 * Module {@code customers} : fiches societes (clients), leurs contacts, sites et acces portail (/intra/customers).
 *
 * <p>Dependances externes declarees explicitement, verifiees par {@code ModularityTests} :
 * {@code commun}, {@code portal} (creation des acces portail), {@code role} et {@code user}.
 * Plus aucun lien vers les demandes, abonnements, NinjaOne, ESN ni prospects. Les colonnes ESN, NinjaOne et
 * fournisseur de {@link com.logicielpourtous.site.features.customers.Customer} restent tant que des modules
 * candidats les lisent ({@link com.logicielpourtous.site.features.customers.ApiType} part avec elles) ; du
 * prospect ne restent que {@code isProspect} et {@code prospectStatus}, ecrits par le formulaire public de demande.
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {"commun", "portal", "role", "user"})
package com.logicielpourtous.site.features.customers;
