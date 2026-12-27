package com.logicielpourtous.site.plugins.demandes;

/** Cycle de vie : une demande ne se supprime jamais, on l'annule (ANNULEE). */
public enum StatutDemande {

	NOUVELLE, EN_COURS, TERMINEE, ANNULEE;

}
