package com.logicielpourtous.site.plugins.demandes;

/**
 * Saisie ou état refusé (longueur, valeur hors liste, demande annulée, limite atteinte...). Le message est un texte
 * NEUTRE écrit par le service : il ne reprend jamais une valeur saisie par l'utilisateur, donc il peut être affiché tel quel
 * (toujours via {@code th:text}).
 */
public class DonneeInvalide extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public DonneeInvalide(String messageNeutre) {
		super(messageNeutre);
	}

}
