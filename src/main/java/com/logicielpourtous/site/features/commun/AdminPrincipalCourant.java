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

	/**
	 * Droit d'acces aux ecrans reserves au partenaire principal (demandes de partenariat, demande de nouveau serveur) :
	 * administrateur du partenaire principal, ou porteur du role dedie dans la societe principale. Par defaut, la regle
	 * de {@link #estAdminPrincipal()}.
	 *
	 * @throws RuntimeException si l'identite n'est pas disponible (l'appelant doit alors considerer : non)
	 */
	default boolean peutGererEcransPrincipal() {
		return estAdminPrincipal();
	}

}
