package com.logicielpourtous.site.sdk;

import java.util.List;
import java.util.Set;

/**
 * Contrat « gestion des partenaires » offert aux plugins par le noyau. Reserve a l'administrateur du serveur maitre :
 * chaque methode verifie cette qualite cote noyau et leve {@link SecurityException} dans le cas contraire.
 */
public interface GestionPartenairesContrat {

	/**
	 * Cree un partenaire (societe, capacite PARTENAIRE, premier utilisateur) a partir de la demande. Issues :
	 * {@code CREE}, {@code SIREN_DEJA_CONNU}, {@code EMAIL_DEJA_UTILISE} (dans les deux derniers cas rien n'est ecrit).
	 *
	 * @throws SecurityException si l'appelant n'est pas l'admin du serveur maitre (verifie par le noyau)
	 * @throws IllegalArgumentException si la demande est invalide (numeros, e-mail, nom, raison sociale)
	 */
	ResultatPartenaire creerPartenaire(CreationPartenaire demande);

	/**
	 * Cree un client pour le partenaire cible, qui est {@code demande.partenaireSocieteId()}. Memes issues et meme
	 * resultat que {@link AnnuaireClientsContrat#creerClient}.
	 *
	 * @throws SecurityException si l'appelant n'est pas l'admin du serveur maitre (verifie par le noyau)
	 * @throws IllegalArgumentException si la demande est invalide (numeros, e-mail, nom, partenaire)
	 */
	AnnuaireClientsContrat.ResultatCreation creerClientPourPartenaire(AnnuaireClientsContrat.CreationClient demande);

	/**
	 * Liste les partenaires du serveur.
	 *
	 * @throws SecurityException si l'appelant n'est pas l'admin du serveur maitre (verifie par le noyau)
	 */
	List<PartenaireResume> listerPartenaires();

	/**
	 * Clients d'un partenaire, du plus recent au plus ancien (date du lien).
	 *
	 * @throws SecurityException si l'appelant n'est pas l'admin du serveur maitre (verifie par le noyau)
	 * @throws IllegalArgumentException si la societe est inconnue ou n'a pas la capacite partenaire
	 */
	List<ClientResume> listerClientsDuPartenaire(long partenaireSocieteId);

	/**
	 * Droits du modele applique par defaut aux nouveaux partenaires.
	 *
	 * @throws SecurityException si l'appelant n'est pas l'admin du serveur maitre (verifie par le noyau)
	 */
	Set<String> modeleDroits();

	/**
	 * Remplace le modele de droits applique par defaut aux nouveaux partenaires.
	 *
	 * @throws SecurityException si l'appelant n'est pas l'admin du serveur maitre (verifie par le noyau)
	 * @throws IllegalArgumentException si un droit est invalide
	 */
	void remplacerModeleDroits(Set<String> droits);

	/**
	 * Accorde ({@code true}) ou retire ({@code false}) a un partenaire le droit {@code partenaires.creer} (creer des
	 * partenaires depuis la fiche de ses clients). Accorder exige que le parent du partenaire (son partenaire referent,
	 * sinon la racine) ait lui-meme ce droit : un fils n'a jamais plus que son parent. Retirer ne touche que ce droit et
	 * ne supprime aucun partenaire deja cree. Idempotent. La racine ne peut jamais etre privee de ce droit.
	 *
	 * @throws SecurityException si l'appelant n'est pas l'admin du serveur maitre (verifie par le noyau)
	 * @throws IllegalArgumentException si la societe est inconnue ou n'a pas la capacite partenaire
	 * @throws IllegalStateException si l'operation est refusee (parent sans le droit, parent introuvable, racine)
	 */
	void autoriserCreationPartenaires(Long partenaireSocieteId, boolean autoriser);

	/** Demande de creation d'un partenaire ; la validation des valeurs (y compris nulles) est faite par le noyau. */
	record CreationPartenaire(String siren, String tva, String raisonSociale, String email, String nom,
			boolean rattacherCompteExistant) {

		/**
		 * Constructeur historique (sans rattachement d'un compte existant) : conserve pour les plugins deja installes,
		 * {@code rattacherCompteExistant} vaut false.
		 */
		public CreationPartenaire(String siren, String tva, String raisonSociale, String email, String nom) {
			this(siren, tva, raisonSociale, email, nom, false);
		}
	}

	/**
	 * {@code issue} : CREE, SIREN_DEJA_CONNU, EMAIL_DEJA_UTILISE ou COMPTE_SANS_SOCIETE (rattachement demande d'un
	 * compte existant qui n'a aucune appartenance : refuse, rien n'est ecrit) ; {@code societeId} seulement pour CREE.
	 */
	record ResultatPartenaire(String issue, Long societeId) {
	}

	/** Client d'un partenaire ; {@code origine} est la valeur de liens_clients.origine, {@code depuis} la date du lien. */
	record ClientResume(long societeId, String siren, String raisonSociale, java.time.Instant depuis, String origine) {
	}

	/**
	 * Resume d'un partenaire ; {@code etat} est l'etat courant du partenaire, {@code peutCreerPartenaires} vaut vrai
	 * quand {@code partenaires.creer} est au plafond ET accorde au role manager du partenaire.
	 */
	record PartenaireResume(Long societeId, String siren, String raisonSociale, String etat,
			boolean peutCreerPartenaires, boolean racine) {

		/** Constructeur sans l'indication de racine : {@code racine} vaut false. */
		public PartenaireResume(Long societeId, String siren, String raisonSociale, String etat,
				boolean peutCreerPartenaires) {
			this(societeId, siren, raisonSociale, etat, peutCreerPartenaires, false);
		}

		/** Constructeur historique (sans le droit de creer des partenaires) : {@code peutCreerPartenaires} vaut false. */
		public PartenaireResume(Long societeId, String siren, String raisonSociale, String etat) {
			this(societeId, siren, raisonSociale, etat, false);
		}
	}

}
