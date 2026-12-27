package com.logicielpourtous.site.sdk;

import java.time.Instant;
import java.util.List;

/**
 * Contrat « demandes » fourni par le plugin des demandes et consommé par le noyau. L'identité de l'appelant vient de la
 * requête en cours : aucune méthode ne reçoit d'identifiant d'utilisateur. Le fournisseur revérifie lui-même le droit
 * de l'appelant et le rattachement du client.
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

	/** Nombre de demandes en cours du client. */
	int compterEnCours(long clientSocieteId);

	record CreationDemande(long clientSocieteId, String type, String titre, String description, String canal) {
	}

	record ResultatCreation(long id, String reference) {
	}

	record DemandeResume(long id, String reference, String titre, String type, String statut, Instant creeLe) {
	}

}
