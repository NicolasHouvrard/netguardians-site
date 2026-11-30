package com.logicielpourtous.site.features.commun;

import java.util.Optional;

/**
 * Operations sur les comptes locaux dont la synchronisation des administrateurs federes a besoin (module {@code licence}).
 * Interface de {@code commun} implementee par le module {@code user} : {@code licence} ne touche jamais aux entites
 * des comptes.
 * <p>
 * Toutes les adresses recues sont normalisees (espaces retires, minuscules) par l'implementation. Un administrateur
 * est un compte portant le role {@code ROLE_ADMIN}, structure identique a celle du compte administrateur local.
 */
public interface ComptesAdministrateurs {

	/**
	 * Etat d'un compte local : actif ou non, administrateur ou non, e-mail verifie ou non (un compte dont l'e-mail
	 * n'est pas verifie n'est jamais promu).
	 */
	record StatutCompte(boolean actif, boolean administrateur, boolean emailVerifie) {}

	/**
	 * Etat du compte de cette adresse, vide s'il n'existe pas.
	 *
	 * @throws IllegalStateException si plusieurs comptes ne different que par la casse (aucun choix arbitraire)
	 */
	Optional<StatutCompte> trouver(String email);

	/**
	 * Cree un compte actif, e-mail verifie, administrateur, sans mot de passe utilisable (empreinte d'un secret
	 * aleatoire jetable, jamais conserve ni journalise) : seule la connexion unique l'ouvre.
	 *
	 * @throws IllegalStateException si un compte existe deja pour cette adresse
	 */
	void creerAdministrateurSansMotDePasse(String email);

	/**
	 * Ajoute le role administrateur au compte existant (sans changer son etat actif ni ses autres roles) et rend son
	 * mot de passe local inutilisable (empreinte d'un secret jetable ; reinitialisation en cours annulee). Sans effet
	 * sur un compte deja administrateur.
	 *
	 * @throws IllegalStateException si l'e-mail du compte n'est pas verifie (rien n'est modifie)
	 */
	void accorderAdministrateur(String email);

	/** Retire le role administrateur au compte existant (sans changer ses autres roles). */
	void retirerAdministrateur(String email);

	/** Desactive le compte existant (jamais de suppression). */
	void desactiver(String email);

	/** Nombre de comptes actifs portant le role administrateur. */
	long compterAdministrateursActifs();
}
