package com.logicielpourtous.site.plugins.demandes;

/**
 * Le service ne peut pas répondre (formulaire web sans partenaire principal exploitable). Échec contrôlé : rien n'a été
 * écrit. Le message est constant.
 */
public class ServiceIndisponible extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ServiceIndisponible() {
		super("Service indisponible");
	}

}
