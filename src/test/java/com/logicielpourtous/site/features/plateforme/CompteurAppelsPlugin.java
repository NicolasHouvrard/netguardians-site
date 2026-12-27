package com.logicielpourtous.site.features.plateforme;

import java.util.concurrent.atomic.AtomicInteger;

/** Compteur d'appels du plugin d'essai (public : le plugin compilé à la volée vit dans un autre paquet). */
public final class CompteurAppelsPlugin {

	public static final AtomicInteger ENVOIS = new AtomicInteger();

	private CompteurAppelsPlugin() {
	}

}
