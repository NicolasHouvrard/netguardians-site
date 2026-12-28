package com.logicielpourtous.site.features.clients;

/** Capacite d'une societe : un partenaire est aussi un client, une societe peut en cumuler plusieurs. */
public enum TypeCapacite {
    CLIENT,
    PARTENAIRE,
    FOURNISSEUR,
    /** Societe globale du Maitre : une seule, jamais cliente ; peut cumuler PARTENAIRE (racine). */
    GLOBALE
}
