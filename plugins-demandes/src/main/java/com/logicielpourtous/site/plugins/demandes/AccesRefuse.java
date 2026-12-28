package com.logicielpourtous.site.plugins.demandes;

/**
 * Droit manquant, identité absente ou incomplète : les routes répondent 403 à page fixe. Le message est constant : il ne
 * dit ni quel droit manque ni pourquoi.
 */
public class AccesRefuse extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public AccesRefuse() {
		super("Accès refusé");
	}

}
