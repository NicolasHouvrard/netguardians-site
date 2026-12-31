package com.logicielpourtous.site.features.licence;

/** Issue d'un test de connexion a l'annuaire lldap ; aucune valeur de configuration n'y figure. */
enum ResultatTest {
    /** Le jeton de service a ete obtenu. */
    OK,
    /** L'annuaire a repondu mais refuse les identifiants de service. */
    IDENTIFIANTS_REFUSES,
    /** Panne reseau, delai depasse ou reponse inattendue. */
    INJOIGNABLE,
    /** Aucune configuration utilisable (annuaire indisponible). */
    NON_CONFIGURE
}
