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
	 * Nom du drapeau de session « la personne vient de se connecter » : posé par la connexion, le choix de société et
	 * le changement de mot de passe imposé (module {@code auth}), lu et retiré par l'accueil (module {@code plateforme}).
	 * Vit ici, dans {@code commun}, pour qu'aucun des deux modules ne dépende de l'autre.
	 */
	String DRAPEAU_APRES_CONNEXION = "ACCUEIL_APRES_CONNEXION";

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
