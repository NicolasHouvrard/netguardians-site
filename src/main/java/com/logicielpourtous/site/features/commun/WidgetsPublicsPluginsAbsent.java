package com.logicielpourtous.site.features.commun;

import java.util.List;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Repli sans plateforme ({@code app.plateforme.actif} absent ou faux) : aucun widget, jamais d'erreur. */
@Service
@ConditionalOnProperty(name = "app.plateforme.actif", havingValue = "false", matchIfMissing = true)
public class WidgetsPublicsPluginsAbsent implements WidgetsPublicsPlugins {

	@Override
	public List<WidgetPublicActif> actifs() {
		return List.of();
	}

	@Override
	public Optional<WidgetPublicActif> trouver(String idGlobal) {
		return Optional.empty();
	}

}
