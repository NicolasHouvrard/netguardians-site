package com.logicielpourtous.site.sdk;

import java.time.Instant;
import java.util.List;

/**
 * Contrat « demandes » fourni par le plugin des demandes et consommé par les autres plugins (le plugin des demandes le fournit, il ne le
 * consomme pas). L'identité de l'appelant vient de la
 * requête en cours : aucune méthode ne reçoit d'identifiant d'utilisateur. Le fournisseur revérifie lui-même le droit
 * de l'appelant et le rattachement du client.
 *
 * <p>
 * Ce contrat ne partage pas la transaction du cœur : l'appeler hors de toute transaction du cœur (chaque côté a la sienne).
 * </p>
 *
 * <p>
 * Toutes les méthodes lèvent {@link IllegalArgumentException} si les données sont invalides et
 * {@link SecurityException} en cas de refus (sans distinguer les causes).
 * </p>
 */
public interface DemandesContrat {

	/** Crée une demande pour le client donné. */
	ResultatCreation creerDemande(CreationDemande d);

	/** Dernières demandes du client ; {@code limite} est bornée à 50 par le fournisseur. */
	List<DemandeResume> demandesDuClient(long clientSocieteId, int limite);

	/**
	 * Résumé d'UNE demande du partenaire de l'identité de la requête (droit {@code demandes.lire}) : permet à un plugin
	 * branché sur la fiche d'une demande de vérifier qu'elle appartient bien à ce partenaire. Demande inconnue, d'un autre
	 * partenaire ou accès refusé : la même {@link SecurityException}, sans détail. Aucune donnée privée (ni message, ni
	 * description, ni coordonnées du demandeur).
	 */
	DemandeResume demande(long demandeId);

	/** Nombre de demandes en cours du client. */
	int compterEnCours(long clientSocieteId);

	record CreationDemande(long clientSocieteId, String type, String titre, String description, String canal) {
	}

	record ResultatCreation(long id, String reference) {
	}

	record DemandeResume(long id, String reference, String titre, String type, String statut, Instant creeLe) {
	}

}
