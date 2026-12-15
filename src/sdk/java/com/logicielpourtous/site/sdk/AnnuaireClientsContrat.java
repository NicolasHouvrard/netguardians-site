package com.logicielpourtous.site.sdk;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Contrat « annuaire clients » offert aux plugins par le noyau. {@code clientsDuPartenaire} et {@code fiche} sont de
 * simples accès aux données : l'appelant doit d'abord vérifier le droit de son utilisateur avec {@link #autorise}.
 */
public interface AnnuaireClientsContrat {

	/** Clients liés au partenaire donné (jamais ceux d'un autre partenaire). */
	List<ClientResume> clientsDuPartenaire(Long partenaireSocieteId);

	/** Fiche d'un client ; vide si la société n'est pas liée à un partenaire ou n'a pas la capacité CLIENT. */
	Optional<FicheClient> fiche(Long clientSocieteId);

	/** Droit de l'utilisateur sur la société (plafond, réglages du manager, rôles) ; faux par défaut. */
	boolean autorise(Long userId, Long societeId, String droit);

	/**
	 * Cree un client pour le partenaire {@code demande.partenaireSocieteId()} (societe, capacite CLIENT, lien d'origine
	 * {@code PARTENAIRE}, premier utilisateur manager) en une seule transaction. Comme {@code clientsDuPartenaire}, c'est
	 * un simple acces : l'appelant verifie d'abord le droit {@code clients.creer} de son utilisateur sur la societe du
	 * partenaire. Issues : {@code CREE}, {@code DEJA_CONNUE} (societe deja au registre : une demande d'acces est
	 * enregistree, rien d'autre n'est ecrit, aucune identite revelee), {@code EMAIL_DEJA_UTILISE} (rien d'ecrit).
	 *
	 * @throws IllegalArgumentException si la demande est invalide (numeros, e-mail, nom, partenaire)
	 */
	ResultatCreation creerClient(CreationClient demande);

	/**
	 * Entree du partenaire dans l'espace d'un client, en tant que manager, tracee dans un journal. {@code userId} doit
	 * etre celui de l'identite courante et la societe du partenaire est celle de cette identite (jamais une valeur de la
	 * requete). L'identite reste celle du partenaire.
	 *
	 * @throws SecurityException refus, quelle qu'en soit la cause (sans droit, client inconnu, client d'un autre
	 * partenaire, identite absente ou incoherente) : l'appelant ne doit pas distinguer les causes
	 */
	PorteeAcces entrerEspaceClient(Long userId, Long clientSocieteId);

	/**
	 * Fiche detaillee de la societe cliente (identite, fiscalite). Contrairement aux methodes ci-dessus, cette lecture
	 * applique elle-meme la regle d'appartenance des fiches, a partir de l'identite courante (jamais d'une valeur de la
	 * requete). Vide si la societe n'a pas de fiche lisible une fois l'acces accorde.
	 *
	 * <p>Par defaut (plugin qui implemente lui-meme ce contrat) : {@link UnsupportedOperationException}. Le noyau
	 * l'implemente.</p>
	 *
	 * <p>Disponible a partir de la version 1.39 du coeur.</p>
	 *
	 * @throws SecurityException refus, quelle qu'en soit la cause (hors requete, societe inconnue, fiche d'un autre
	 * partenaire, droit absent) : l'appelant ne doit pas distinguer les causes
	 */
	default Optional<FicheDetaillee> ficheDetaillee(Long clientSocieteId) {
		throw new UnsupportedOperationException("ficheDetaillee");
	}

	/**
	 * Contacts de la fiche du client, meme regle et meme refus que {@link #ficheDetaillee}. Aucun compte de connexion.
	 * Disponible a partir de la version 1.39 du coeur.
	 */
	default List<ContactFiche> contacts(Long clientSocieteId) {
		throw new UnsupportedOperationException("contacts");
	}

	/**
	 * Sites de la fiche du client, meme regle et meme refus que {@link #ficheDetaillee}. Disponible a partir de la
	 * version 1.39 du coeur.
	 */
	default List<SiteFiche> sites(Long clientSocieteId) {
		throw new UnsupportedOperationException("sites");
	}

	/** Fiche detaillee d'un client : aucune donnee de connexion (mot de passe, jeton, identifiant de compte). */
	record FicheDetaillee(Long clientSocieteId, IdentiteFiche identite, FiscaliteFiche fiscalite) {
	}

	record IdentiteFiche(String nom, String contactPrincipal, String email, String telephone, String siteWeb,
			String adresse) {
	}

	/** {@code zoneFiscale} : FRANCE, EU ou OUTSIDE_EU. */
	record FiscaliteFiche(String siren, String siret, String naf, String formeJuridique, String villeRcs,
			String zoneFiscale, String tva) {
	}

	/** Contact d'une fiche ; {@code id} est celui du contact (jamais un identifiant de compte de connexion). */
	record ContactFiche(Long id, String nom, String email, String telephone, String fonction) {
	}

	record SiteFiche(Long id, String nom, String adresse) {
	}

	/** Perimetre accorde : la societe cliente et les droits effectifs (droits du manager dans la limite du plafond). */
	record PorteeAcces(Long societeId, Set<String> droitsEffectifs) {

		public PorteeAcces {
			droitsEffectifs = droitsEffectifs == null ? Set.of() : Set.copyOf(droitsEffectifs);
		}

	}

	record CreationClient(Long partenaireSocieteId, boolean particulier, String siren, String tva, boolean etrangere,
			String email, String nom) {
	}

	/** {@code issue} : CREE, DEJA_CONNUE ou EMAIL_DEJA_UTILISE ; {@code societeId} seulement pour CREE. */
	record ResultatCreation(String issue, Long societeId) {
	}

	/**
	 * Résumé d'un client. {@code nom} : nom affiché (le registre des sociétés ne stocke aucun nom de société : c'est le
	 * nom complet du premier membre de la société, à défaut son e-mail ; pour un particulier c'est donc la personne).
	 * Peut être nul si la société n'a encore aucun membre. Le constructeur à 4 arguments (sans nom) reste disponible
	 * pour la compatibilité avec les plugins construits avant l'ajout du nom (la version du SDK ne change pas).
	 */
	record ClientResume(Long societeId, String siren, String tva, String origine, String nom) {

		public ClientResume(Long societeId, String siren, String tva, String origine) {
			this(societeId, siren, tva, origine, null);
		}

	}

	record FicheClient(ClientResume resume, Long partenaireSocieteId, List<String> capacites) {

		public FicheClient {
			capacites = capacites == null ? List.of() : List.copyOf(capacites);
		}

	}

}
