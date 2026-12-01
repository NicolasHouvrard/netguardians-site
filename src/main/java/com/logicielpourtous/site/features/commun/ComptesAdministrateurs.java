package com.logicielpourtous.site.features.commun;

import java.util.Optional;

/**
 * Operations sur les comptes locaux dont la synchronisation des administrateurs federes a besoin (module {@code licence}).
 * Interface de {@code commun} implementee par le module {@code user} : {@code licence} ne touche jamais aux entites
 * des comptes.
 * <p>
 * Toutes les adresses recues sont normalisees (espaces retires, minuscules) par l'implementation. Un administrateur
 * est un compte portant le role {@code ROLE_ADMIN} sur sa fiche ou dans l'une de ses appartenances. Les comptes crees
 * ou promus ici sont ouverts seulement par la connexion unique ({@code sso_seulement}).
 * <p>
 * Chaque methode a sa propre transaction ou rejoint celle de l'appelant : l'appelant peut ainsi ecrire, dans une
 * seule transaction, l'operation sur le compte et sa propre trace.
 */
public interface ComptesAdministrateurs {

	/**
	 * Etat d'un compte local : identifiant, adresse actuelle, actif ou non, administrateur ou non, e-mail verifie ou
	 * non (un compte dont l'e-mail n'est pas verifie n'est jamais promu), ouvert seulement par la connexion unique
	 * ou non.
	 */
	record StatutCompte(Long userId, String email, boolean actif, boolean administrateur, boolean emailVerifie,
			boolean ssoSeulement) {}

	/**
	 * Etat du compte de cette adresse, vide s'il n'existe pas.
	 *
	 * @throws IllegalStateException si plusieurs comptes ne different que par la casse (aucun choix arbitraire)
	 */
	Optional<StatutCompte> trouver(String email);

	/** Etat du compte de cet identifiant, vide s'il n'existe pas. */
	Optional<StatutCompte> trouverParId(Long userId);

	/**
	 * Cree un compte actif, e-mail verifie, administrateur, ouvert seulement par la connexion unique : son mot de
	 * passe est l'empreinte d'un secret aleatoire jetable, jamais conserve ni journalise.
	 *
	 * @return l'identifiant du compte cree
	 * @throws IllegalStateException si un compte existe deja pour cette adresse
	 */
	long creerAdministrateurSansMotDePasse(String email);

	/**
	 * Ajoute le role administrateur au compte existant (sans changer son etat actif ni ses autres roles) et le rend
	 * ouvert seulement par la connexion unique : mot de passe local remplace par l'empreinte d'un secret jetable,
	 * reinitialisation en cours annulee. Sans effet sur un compte deja administrateur.
	 *
	 * @return l'identifiant du compte
	 * @throws IllegalStateException si le compte n'existe pas ou si son e-mail n'est pas verifie (rien n'est modifie)
	 */
	long accorderAdministrateur(String email);

	/** Retire le role administrateur au compte de cet identifiant (sans changer ses autres roles). */
	void retirerAdministrateur(Long userId);

	/** Desactive le compte de cet identifiant (jamais de suppression). */
	void desactiver(Long userId);

	/**
	 * Reactive un compte administrateur que la synchronisation avait cree puis desactive : compte actif, role
	 * administrateur rendu (fiche et appartenances au tenant du compte), toujours ouvert seulement par la connexion
	 * unique.
	 *
	 * @throws IllegalStateException si le compte n'existe pas ou n'est pas un compte de la connexion unique seulement
	 */
	void reactiverAdministrateur(Long userId);

	/** Nombre de comptes actifs administrateurs (meme definition que {@link StatutCompte#administrateur()}). */
	long compterAdministrateursActifs();
}
