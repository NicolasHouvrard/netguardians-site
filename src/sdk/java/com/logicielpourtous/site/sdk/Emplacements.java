package com.logicielpourtous.site.sdk;

import java.util.List;
import java.util.Optional;

/**
 * Référence des emplacements où un plugin peut contribuer à une page du socle.
 *
 * <p>
 * Le type d'un emplacement est donné par le dernier segment de son nom
 * (« client.fiche.bandeau » est de type {@link Type#BANDEAU}). Dans tous les
 * cas, la route du plugin appelée par le socle renvoie un fragment HTML, sans
 * document complet (ni {@code <html>}, ni {@code <body>}), construit avec les
 * composants du socle. Une réponse non 2xx retire le bandeau ou le widget
 * concerné, et affiche « Indisponible » à la place d'un onglet ou de boutons. La route re-contrôle toujours elle-même le droit de l'utilisateur
 * et l'appartenance de la ressource demandée : le socle ne s'en charge pas.
 *
 * <ul>
 * <li>{@link Type#BANDEAU} : la route renvoie un élément de bandeau d'alerte
 * ou d'information (composant {@code bandeau-element}).</li>
 * <li>{@link Type#ONGLETS} : la route renvoie le contenu de l'onglet ; une
 * réponse non 2xx affiche « Indisponible » dans l'onglet.</li>
 * <li>{@link Type#BOUTONS} : la route renvoie le ou les boutons d'action
 * ajoutés à la page ; une réponse non 2xx affiche « Indisponible » à la place des boutons.</li>
 * <li>{@link Type#WIDGETS} : la route renvoie une carte de tableau de bord
 * (composant {@code carte-widget}) ; une réponse non 2xx retire la carte.</li>
 * </ul>
 */
public final class Emplacements {

	/** Type de contribution, déduit du dernier segment du nom d'emplacement. */
	public enum Type {
		BANDEAU("bandeau"), ONGLETS("onglets"), BOUTONS("boutons"), WIDGETS("widgets");

		private final String suffixe;

		Type(String suffixe) {
			this.suffixe = suffixe;
		}

		/** Dernier segment du nom d'emplacement correspondant à ce type. */
		public String suffixe() {
			return suffixe;
		}
	}

	/** Bandeau en tête de la fiche client. */
	public static final String CLIENT_FICHE_BANDEAU = "client.fiche.bandeau";
	/** Onglets supplémentaires de la fiche client. */
	public static final String CLIENT_FICHE_ONGLETS = "client.fiche.onglets";
	/** Boutons d'action supplémentaires de la fiche client. */
	public static final String CLIENT_FICHE_BOUTONS = "client.fiche.boutons";
	/** Bandeau en tête de la fiche d'une demande. */
	public static final String DEMANDE_FICHE_BANDEAU = "demande.fiche.bandeau";
	/** Onglets supplémentaires de la fiche d'une demande. */
	public static final String DEMANDE_FICHE_ONGLETS = "demande.fiche.onglets";
	/** Boutons d'action supplémentaires de la fiche d'une demande. */
	public static final String DEMANDE_FICHE_BOUTONS = "demande.fiche.boutons";
	/** Cartes du tableau de bord d'accueil. */
	public static final String ACCUEIL_WIDGETS = "accueil.widgets";

	/** Tous les emplacements connus du socle. */
	public static final List<String> CONNUS = List.of(CLIENT_FICHE_BANDEAU, CLIENT_FICHE_ONGLETS,
			CLIENT_FICHE_BOUTONS, ACCUEIL_WIDGETS, DEMANDE_FICHE_BANDEAU, DEMANDE_FICHE_ONGLETS,
			DEMANDE_FICHE_BOUTONS);

	private Emplacements() {
	}

	/**
	 * Type d'un emplacement d'après son dernier segment ; vide si le nom est
	 * {@code null} ou si le segment est inconnu.
	 */
	public static Optional<Type> typeDe(String emplacement) {
		if (emplacement == null) {
			return Optional.empty();
		}
		String segment = emplacement.substring(emplacement.lastIndexOf('.') + 1);
		for (Type type : Type.values()) {
			if (type.suffixe.equals(segment)) {
				return Optional.of(type);
			}
		}
		return Optional.empty();
	}
}
