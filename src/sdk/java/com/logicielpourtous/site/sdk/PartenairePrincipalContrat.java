package com.logicielpourtous.site.sdk;

import java.util.Optional;

/**
 * Contrat « partenaire principal » offert aux plugins par le noyau. C'est une lecture seule, qui n'exige aucune
 * identité : elle peut être appelée hors requête.
 */
public interface PartenairePrincipalContrat {

	/**
	 * Identifiant de la société du partenaire principal du serveur ; vide s'il n'y en a pas (aucun partenaire,
	 * choix ambigu ou partenaire bloqué). Ne lève jamais d'exception.
	 */
	Optional<Long> societeId();

}
