package com.logicielpourtous.site.features.commun;

/**
 * Question « l'utilisateur de la requête est-il l'administrateur du partenaire principal ? », posée par un module qui ne
 * dépend pas du module {@code clients} (ex. les tuiles de {@code plateforme}). Implémentée par {@code clients}
 * ({@code FicheAcces}), qui seul connaît la règle.
 */
public interface AdminPrincipalCourant {

	/**
	 * @return vrai si l'utilisateur courant est administrateur du partenaire principal ; faux sinon.
	 * @throws RuntimeException si l'identité n'est pas disponible (l'appelant doit alors considérer : non)
	 */
	boolean estAdminPrincipal();

}
