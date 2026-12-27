package com.logicielpourtous.site.features.plateforme;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.logicielpourtous.site.features.commun.WidgetPublicActif;
import com.logicielpourtous.site.features.commun.WidgetsPublicsPlugins;
import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.sdk.WidgetPublicDeclare;

/**
 * Widgets publics ({@code pub.N}) des plugins ACTIFS et non en maintenance.
 *
 * <p>Échec fermé : plugin absent ou en maintenance, manifeste illisible ou incohérent, widget incomplet ou au chemin
 * douteux sont ignorés, jamais l'appelant. Aucun cache : les plugins sont relus à chaque appel pour suivre les
 * mises à jour à chaud. Les journaux ne reprennent pas le texte du manifeste au-delà du nom du plugin.
 */
@Service
@ConditionalOnProperty(name = "app.plateforme.actif", havingValue = "true")
public class WidgetsPublicsPluginsImpl implements WidgetsPublicsPlugins {

	private static final Logger log = LoggerFactory.getLogger(WidgetsPublicsPluginsImpl.class);

	private static final Pattern ID_GLOBAL = Pattern.compile("^[a-z][a-z0-9_]{0,39}:[a-z][a-z0-9-]{0,39}$");

	private final PluginManager manager;

	public WidgetsPublicsPluginsImpl(PluginManager manager) {
		this.manager = manager;
	}

	@Override
	public List<WidgetPublicActif> actifs() {
		List<WidgetPublicActif> resultat = new ArrayList<>();
		for (Map.Entry<String, PluginGeneration> actif : pluginsActifs().entrySet()) {
			ManifestePlugin m = manifeste(actif.getKey(), actif.getValue());
			if (m == null) {
				continue;
			}
			for (WidgetPublicDeclare w : m.widgetsPublics()) {
				try {
					WidgetPublicActif element = element(m.nom(), w);
					if (element != null) {
						resultat.add(element);
					}
				}
				catch (RuntimeException e) {
					log.warn("Widgets publics : widget du plugin '{}' ignoré", m.nom());
				}
			}
		}
		resultat.sort(Comparator.comparing(WidgetPublicActif::plugin).thenComparing(WidgetPublicActif::id));
		return List.copyOf(resultat);
	}

	@Override
	public Optional<WidgetPublicActif> trouver(String idGlobal) {
		if (idGlobal == null || !ID_GLOBAL.matcher(idGlobal).matches()) {
			return Optional.empty();
		}
		return actifs().stream().filter(w -> w.idGlobal().equals(idGlobal)).findFirst();
	}

	private static WidgetPublicActif element(String plugin, WidgetPublicDeclare w) {
		if (w == null || w.id() == null || w.libelle() == null || w.libelle().isBlank()
				|| !cheminSur(w.cheminAffichage())) {
			return null;
		}
		String idGlobal = plugin + ":" + w.id();
		if (!ID_GLOBAL.matcher(idGlobal).matches()) {
			return null;
		}
		boolean envoi = w.cheminEnvoi() != null && cheminSur(w.cheminEnvoi());
		return new WidgetPublicActif(idGlobal, plugin, w.id(), w.libelle(), "/pub/" + plugin + w.cheminAffichage(),
				envoi);
	}

	/** Seconde barrière (le manifeste valide déjà) : commence par {@code /}, ni {@code ..}, {@code //}, ni caractère douteux. */
	private static boolean cheminSur(String chemin) {
		if (chemin == null || !chemin.startsWith("/") || chemin.contains("..") || chemin.contains("//")) {
			return false;
		}
		for (int i = 0; i < chemin.length(); i++) {
			char c = chemin.charAt(i);
			if (Character.isWhitespace(c) || Character.isISOControl(c) || c == '\\' || c == '%' || c == '#'
					|| c == '{' || c == '}' || c == '?') {
				return false;
			}
		}
		return true;
	}

	/** Plugins actifs ET pas en maintenance, triés par nom (relus à chaque appel). */
	private Map<String, PluginGeneration> pluginsActifs() {
		Set<String> enService = manager.etats().stream().filter(e -> e.etat() == EtatPlugin.Etat.ACTIF)
				.map(EtatPlugin::nom).collect(Collectors.toSet());
		Map<String, PluginGeneration> tries = new TreeMap<>();
		manager.actifs().forEach((nom, gen) -> {
			if (enService.contains(nom)) {
				tries.put(nom, gen);
			}
		});
		return tries;
	}

	/** Manifeste de la génération, ou {@code null} (plugin ignoré) s'il manque, est illisible ou ne correspond pas. */
	private static ManifestePlugin manifeste(String nom, PluginGeneration gen) {
		try {
			ManifestePlugin m = gen == null ? null : gen.manifeste();
			if (m == null || !nom.equals(m.nom()) || m.widgetsPublics() == null) {
				log.warn("Widgets publics : manifeste absent ou incohérent pour le plugin '{}', ignoré", nom);
				return null;
			}
			return m;
		}
		catch (RuntimeException e) {
			log.warn("Widgets publics : manifeste illisible pour le plugin '{}', ignoré", nom);
			return null;
		}
	}

}
