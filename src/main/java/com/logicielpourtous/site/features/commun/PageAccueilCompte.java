package com.logicielpourtous.site.features.commun;

/**
 * Page d'accueil choisie par le compte connecte, lue et ecrite par d'autres modules sans qu'ils dependent du module
 * {@code user}. Implementee par {@code user}, qui possede la table des comptes. La validation « tuile visible » n'est
 * pas faite ici.
 */
public interface PageAccueilCompte {

	/** Longueur maximale d'une adresse enregistree. */
	int LONGUEUR_MAX = 255;

	/**
	 * @return l'adresse choisie par le compte de la requete courante, ou {@code null} si personne n'est connecte ou si
	 *         le compte n'a rien choisi
	 */
	String pageDuCompteCourant();

	/**
	 * Enregistre l'adresse du compte donne, sans toucher aucun autre champ ; {@code null} retire le choix.
	 *
	 * @throws IllegalArgumentException si l'identifiant est nul ou si l'adresse depasse {@link #LONGUEUR_MAX} caracteres
	 */
	void enregistrer(Long utilisateurId, String url);

}
