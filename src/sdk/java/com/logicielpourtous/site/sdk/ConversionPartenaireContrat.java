package com.logicielpourtous.site.sdk;

/**
 * Contrat « conversion d'un client en partenaire » offert aux plugins par le noyau. L'appelant est TOUJOURS l'identité
 * de la requête en cours (voir {@link IdentiteContrat#courante()}) : aucun identifiant de partenaire n'est accepté en
 * paramètre. Le noyau vérifie lui-même le droit de l'utilisateur, la qualité de partenaire de sa société de session et
 * le lien de client direct avec la société visée.
 */
public interface ConversionPartenaireContrat {

	/**
	 * Convertit en partenaire une société cliente DIRECTE de la société de session de l'appelant. Tout refus, quelle
	 * qu'en soit la cause (société inconnue, cliente d'un autre partenaire, déjà partenaire, adresse d'un compte
	 * étranger, droit manquant, absence d'identité, erreur), donne la même issue {@link Issue#REFUSE} et n'écrit
	 * rien ; l'adresse doit être celle d'un membre existant et actif de la société du client (jamais de création de
	 * compte) et {@code nom} est ignoré par le noyau (paramètre conservé pour la compatibilité) ; l'appel s'exécute hors de toute transaction du cœur (la conversion a la sienne, tout ou rien) ; le détail n'est visible que dans le journal du serveur.
	 */
	ResultatConversion convertir(long clientSocieteId, String email, String nom, String raisonSociale);

	/** Résultat de la conversion. */
	record ResultatConversion(Issue issue) {
	}

	/** Issues fermées : {@code CONVERTI} ou {@code REFUSE} (refus neutre, sans oracle). */
	enum Issue {
		CONVERTI, REFUSE
	}

}
