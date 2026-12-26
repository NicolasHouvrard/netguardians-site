package com.logicielpourtous.site.features.commun;

/**
 * Preference de mode d'affichage (clair, sombre, auto) du compte connecte, lue et ecrite par le module theme sans
 * qu'il depende du module {@code user}. Implementee par {@code user}, qui possede la table des comptes.
 */
public interface ModeAffichageCompte {

	/** Valeurs acceptees pour la preference. */
	java.util.Set<String> VALEURS = java.util.Set.of("clair", "sombre", "auto");

	/**
	 * @return la preference du compte de la requete courante ({@code clair}, {@code sombre} ou {@code auto}), ou
	 *         {@code null} si personne n'est connecte ou si le compte n'a rien choisi
	 */
	String preferenceDuCompteCourant();

	/**
	 * Enregistre la preference du compte donne, sans toucher aucun autre champ.
	 *
	 * @throws IllegalArgumentException si la valeur n'est pas dans {@link #VALEURS}
	 */
	void enregistrer(Long utilisateurId, String valeur);

}
