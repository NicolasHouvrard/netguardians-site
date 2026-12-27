package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.logicielpourtous.site.features.commun.WidgetPublicActif;
import com.logicielpourtous.site.features.commun.WidgetsPublicsPluginsAbsent;
import com.logicielpourtous.site.features.plateforme.EtatPlugin.Etat;
import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.sdk.ModeMiseAJour;
import com.logicielpourtous.site.sdk.WidgetPublicDeclare;

/** Widgets publics des plugins ACTIFS : tri, maintenance, échec fermé, forme de l'identifiant global. */
class WidgetsPublicsPluginsImplTest {

	private PluginManager manager;

	private WidgetsPublicsPluginsImpl service;

	private final Map<String, PluginGeneration> actifs = new HashMap<>();

	private final Map<String, Etat> etats = new HashMap<>();

	@BeforeEach
	void preparer() {
		manager = mock(PluginManager.class);
		when(manager.actifs()).thenAnswer(inv -> Map.copyOf(actifs));
		when(manager.etats()).thenAnswer(inv -> etats.entrySet().stream()
				.map(e -> new EtatPlugin(e.getKey(), "1.0.0", e.getValue())).toList());
		service = new WidgetsPublicsPluginsImpl(manager);
	}

	private void plugin(String nom, WidgetPublicDeclare... widgets) {
		PluginGeneration gen = new PluginGeneration(nom, "1.0.0", Path.of(nom + ".jar"));
		gen.manifeste = new ManifestePlugin(nom, "1.0.0", "1.0.0", null, ModeMiseAJour.CHAUD, "p", "c", List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(widgets));
		actifs.put(nom, gen);
		etats.put(nom, Etat.ACTIF);
	}

	private static WidgetPublicDeclare w(String id, String libelle, String affichage, String envoi) {
		return new WidgetPublicDeclare(id, libelle, affichage, envoi);
	}

	@Test
	void deux_widgets_sont_tries_par_plugin_puis_par_id() {
		plugin("beta", w("zeta", "Z", "/z", null));
		plugin("alpha", w("b", "B", "/b", null), w("a", "A", "/a", null));

		assertThat(service.actifs()).extracting(WidgetPublicActif::idGlobal)
			.containsExactly("alpha:a", "alpha:b", "beta:zeta");
		assertThat(service.actifs().get(0))
			.isEqualTo(new WidgetPublicActif("alpha:a", "alpha", "a", "A", "/pub/alpha/a", false));
	}

	@Test
	void plugin_en_maintenance_ou_absent_ne_contribue_pas() {
		plugin("alpha", w("a", "A", "/a", null));
		plugin("beta", w("b", "B", "/b", null));
		etats.put("beta", Etat.MAINTENANCE);
		assertThat(service.actifs()).extracting(WidgetPublicActif::plugin).containsExactly("alpha");
		assertThat(service.trouver("beta:b")).isEmpty();

		actifs.remove("alpha");
		etats.remove("alpha");
		assertThat(service.actifs()).isEmpty();
	}

	@Test
	void un_manifeste_illisible_ou_incoherent_est_ignore() {
		plugin("alpha", w("a", "A", "/a", null));
		PluginGeneration pourri = mock(PluginGeneration.class);
		when(pourri.manifeste()).thenThrow(new IllegalStateException("illisible"));
		actifs.put("beta", pourri);
		etats.put("beta", Etat.ACTIF);
		plugin("gamma", w("g", "G", "/g", null));
		actifs.get("gamma").manifeste = new ManifestePlugin("autrenom", "1.0.0", "1.0.0", null, ModeMiseAJour.CHAUD,
				"p", "c", List.of(), List.of(), List.of(), List.of(), List.of(), List.of(w("g", "G", "/g", null)));

		assertThat(service.actifs()).extracting(WidgetPublicActif::plugin).containsExactly("alpha");
	}

	@Test
	void trouver_accepte_la_forme_exacte_seulement() {
		plugin("p", w("w", "W", "/w", null));

		assertThat(service.trouver("p:w")).isPresent();
		assertThat(service.trouver("p:absent")).isEmpty();
		assertThat(service.trouver("pirate")).isEmpty();
		assertThat(service.trouver("a:b:c")).isEmpty();
		assertThat(service.trouver("../x:y")).isEmpty();
		assertThat(service.trouver("P:w")).isEmpty();
		assertThat(service.trouver(null)).isEmpty();
		assertThat(service.trouver("")).isEmpty();
	}

	@Test
	void envoi_vrai_seulement_avec_un_chemin_d_envoi_et_libelle_conserve_tel_quel() {
		plugin("p", w("lect", "<b>Lecture</b> & co", "/l", null), w("ecr", "Écriture", "/e", "/e/envoi"));

		Map<String, WidgetPublicActif> parId = new HashMap<>();
		service.actifs().forEach(x -> parId.put(x.id(), x));
		assertThat(parId.get("lect").envoi()).isFalse();
		assertThat(parId.get("lect").libelle()).isEqualTo("<b>Lecture</b> & co");
		assertThat(parId.get("ecr").envoi()).isTrue();
		assertThat(parId.get("ecr").urlAffichage()).isEqualTo("/pub/p/e");
	}

	@Test
	void mise_a_jour_a_chaud_sans_cache() {
		plugin("p", w("a", "A", "/a", null));
		assertThat(service.actifs()).hasSize(1);
		plugin("p", w("a", "A", "/a", null), w("b", "B", "/b", null));
		assertThat(service.actifs()).hasSize(2);
	}

	@Test
	void sans_plateforme_la_liste_est_vide() {
		WidgetsPublicsPluginsAbsent repli = new WidgetsPublicsPluginsAbsent();
		assertThat(repli.actifs()).isEmpty();
		assertThat(repli.trouver("p:w")).isEmpty();
	}

}
