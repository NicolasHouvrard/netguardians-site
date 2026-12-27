package com.logicielpourtous.site.features.commun;

import java.util.List;
import java.util.Optional;

/**
 * Widgets publics déclarés par les plugins ACTIFS (et non en maintenance). Relus à chaque appel, sans cache.
 *
 * <p>Sans plateforme active, la liste est vide : les pages publiques fonctionnent quand même.
 */
public interface WidgetsPublicsPlugins {

	/** @return les widgets disponibles, triés par plugin puis par identifiant */
	List<WidgetPublicActif> actifs();

	/**
	 * @param idGlobal {@code <plugin>:<id>} ; toute autre forme donne un résultat vide
	 * @return le widget s'il est actuellement disponible
	 */
	Optional<WidgetPublicActif> trouver(String idGlobal);

}
