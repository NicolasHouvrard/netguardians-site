package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.sdk.WidgetPublicDeclare;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class ManifestePluginWidgetsPublicsTest {

	private static Properties base() {
		Properties p = new Properties();
		p.setProperty("nom", "formulaires");
		p.setProperty("version", "1.0.0");
		p.setProperty("coeur-min", "0.0.1");
		p.setProperty("mise-a-jour", "chaud");
		p.setProperty("paquet", "com.exemple.formulaires");
		p.setProperty("configuration", "com.exemple.formulaires.FormulairesConfiguration");
		return p;
	}

	private static Properties avec(String valeur) {
		Properties p = base();
		p.setProperty("pub.1", valeur);
		return p;
	}

	@Test
	void lit_un_widget_avec_envoi() {
		ManifestePlugin m = ManifestePlugin
				.depuis(avec("formulaire|Formulaire de contact|/formulaire|/envoyer"));

		assertThat(m.widgetsPublics())
				.containsExactly(new WidgetPublicDeclare("formulaire", "Formulaire de contact", "/formulaire", "/envoyer"));
	}

	@Test
	void sans_quatrieme_champ_le_chemin_d_envoi_est_nul() {
		ManifestePlugin m = ManifestePlugin.depuis(avec("carte|Carte|/carte"));

		assertThat(m.widgetsPublics()).hasSize(1);
		assertThat(m.widgetsPublics().get(0).cheminEnvoi()).isNull();
	}

	@Test
	void sans_pub_la_liste_est_vide() {
		assertThat(ManifestePlugin.depuis(base()).widgetsPublics()).isEmpty();
	}

	@Test
	void refuse_un_id_invalide() {
		for (String id : List.of("A", "1x", "a".repeat(41), "a_b", "", "a b")) {
			assertThatThrownBy(() -> ManifestePlugin.depuis(avec(id + "|Libellé|/c"))).as(id)
					.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pub.1");
		}
	}

	@Test
	void accepte_un_id_de_quarante_caracteres_avec_tirets() {
		String id = "a" + "b-".repeat(19) + "c";
		assertThat(id).hasSize(40);
		assertThat(ManifestePlugin.depuis(avec(id + "|Libellé|/c")).widgetsPublics()).hasSize(1);
	}

	@Test
	void refuse_un_id_en_double() {
		Properties p = avec("a|Un|/un");
		p.setProperty("pub.2", "a|Deux|/deux");

		assertThatThrownBy(() -> ManifestePlugin.depuis(p)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("pub.2");
	}

	@Test
	void refuse_un_libelle_vide_ou_avec_chevron() {
		for (String libelle : List.of("", "a<b", "a>b","x".repeat(61), "a\tb")) {
			assertThatThrownBy(() -> ManifestePlugin.depuis(avec("a|" + libelle + "|/c")))
					.as(libelle).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pub.1");
		}
	}

	@Test
	void refuse_les_chemins_non_surs() {
		for (String chemin : List.of("x", "//x", "/a/../b", "/a b", "/a\\b", "/a%2f", "/a#b", "/a?x=1", "/{id}",
				"/a{b", "/a}b", "/" + "a".repeat(200), "/.", "/a/.", "/a/./b", "/a/", "/", "//", "/.hidden", "/a/.b",
				"/..", "/a/b/")) {
			assertThatThrownBy(() -> ManifestePlugin.depuis(avec("a|Libellé|" + chemin))).as("affichage " + chemin)
					.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pub.1");
			assertThatThrownBy(() -> ManifestePlugin.depuis(avec("a|Libellé|/ok|" + chemin))).as("envoi " + chemin)
					.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pub.1");
		}
	}

	@Test
	void accepte_des_chemins_a_segments_valides() {
		for (String chemin : List.of("/form.v2", "/a/b-c_d", "/a", "/A1/b.c.d")) {
			assertThat(ManifestePlugin.depuis(avec("a|Libellé|" + chemin + "|/envoi")).widgetsPublics()).as(chemin)
					.hasSize(1);
		}
	}

	@Test
	void borne_de_longueur_des_chemins_a_deux_cents_caracteres() {
		assertThat(ManifestePlugin.depuis(avec("a|Libellé|/" + "a".repeat(199))).widgetsPublics()).hasSize(1);
		assertThat(ManifestePlugin.depuis(avec("a|Libellé|/ok|/" + "a".repeat(199))).widgetsPublics()).hasSize(1);
		assertThatThrownBy(() -> ManifestePlugin.depuis(avec("a|Libellé|/" + "a".repeat(200))))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void refuse_les_chevauchements_de_chemins_dans_un_plugin() {
		List<String[]> cas = List.of(
				new String[] { "a|Un|/x", "b|Deux|/x" },
				new String[] { "a|Un|/x|/e", "b|Deux|/e" },
				new String[] { "a|Un|/x|/e", "b|Deux|/y|/e" },
				new String[] { "a|Un|/x|/e", "b|Deux|/E" },
				new String[] { "a|Un|/Form", "b|Deux|/form" });
		for (String[] widgets : cas) {
			Properties p = base();
			p.setProperty("pub.1", widgets[0]);
			p.setProperty("pub.2", widgets[1]);
			assertThatThrownBy(() -> ManifestePlugin.depuis(p)).as(String.join(" ; ", widgets))
					.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pub.2");
		}
	}

	@Test
	void accepte_deux_widgets_aux_chemins_distincts() {
		Properties p = avec("a|Un|/x|/e");
		p.setProperty("pub.2", "b|Deux|/y|/f");

		assertThat(ManifestePlugin.depuis(p).widgetsPublics()).hasSize(2);
	}

	@Test
	void refuse_les_separateurs_de_ligne_unicode_dans_le_libelle() {
		for (String libelle : List.of("a b", "a b", "a\u0085b")) {
			assertThatThrownBy(() -> ManifestePlugin.depuis(avec("a|" + libelle + "|/c"))).as(libelle)
					.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pub.1");
		}
	}

	@Test
	void refuse_un_envoi_identique_a_l_affichage() {
		assertThatThrownBy(() -> ManifestePlugin.depuis(avec("a|Libellé|/c|/c")))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pub.1");
	}

	@Test
	void refuse_un_nombre_de_champs_incorrect() {
		for (String valeur : List.of("a|Libellé", "a|Libellé|/c|/e|autre", "a|Libellé|/c|")) {
			assertThatThrownBy(() -> ManifestePlugin.depuis(avec(valeur))).as(valeur)
					.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pub.1");
		}
	}

	@Test
	void refuse_un_trou_de_numerotation() {
		Properties p = avec("a|Un|/un");
		p.setProperty("pub.3", "b|Trois|/trois");

		assertThatThrownBy(() -> ManifestePlugin.depuis(p)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("pub.3");
	}

	@Test
	void refuse_un_segment_contenant_deux_points_consecutifs() {
		for (String valeur : List.of("a|Un|/a..b", "a|Un|/c|/e..f", "a|Un|/x/..y/z", "a|Un|/x/y..")) {
			assertThatThrownBy(() -> ManifestePlugin.depuis(avec(valeur))).as(valeur)
					.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pub.1");
		}
		// Un point isole dans un segment reste permis.
		assertThat(ManifestePlugin.depuis(avec("a|Un|/v1.2/a.b")).widgetsPublics()).hasSize(1);
	}
}
