package com.logicielpourtous.site.plugins.demandes;

/**
 * Demande ou client introuvable : réponse 404 IDENTIQUE pour « n'existe pas », « appartient à un autre partenaire » et
 * « appartient à un autre client » (aucune fuite d'existence). Le message est constant.
 */
public class Introuvable extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public Introuvable() {
		super("Introuvable");
	}

}
