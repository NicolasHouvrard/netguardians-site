package com.logicielpourtous.site.plugins.demandes;

import java.util.List;
import org.springframework.data.jpa.repository.Query;

/**
 * Dépôt des messages. Un message n'a pas de partenaire : l'appelant doit d'abord obtenir la demande par
 * {@link DemandeRepository#findByIdAndPartenaireSocieteId} (ou la variante par client). Aucune suppression ni lecture
 * nue (voir {@link DepotSansSuppression}). Les deux lectures portent dans leur nom leur portée de visibilité.
 */
public interface MessageRepository extends DepotSansSuppression<Message, Long> {

	/**
	 * Messages {@code PUBLIC} d'une demande, du plus ancien au plus récent : la visibilité est figée dans la requête
	 * (aucun paramètre), donc un message {@code PRIVE} n'est jamais renvoyé. C'est la seule lecture que peut utiliser
	 * une route côté client.
	 */
	@Query("select m from Message m where m.demandeId = :demandeId "
			+ "and m.visibilite = com.logicielpourtous.site.plugins.demandes.VisibiliteMessage.PUBLIC "
			+ "order by m.creeLe asc, m.id asc")
	List<Message> messagesPublicsDeLaDemande(@org.springframework.data.repository.query.Param("demandeId") Long demandeId);

	/**
	 * TOUS les messages d'une demande, notes internes ({@code PRIVE}) comprises. Réservée au partenaire traitant : ne
	 * JAMAIS la donner à une route client.
	 */
	@Query("select m from Message m where m.demandeId = :demandeId order by m.creeLe asc, m.id asc")
	List<Message> messagesDeLaDemandePourLePartenaire(
			@org.springframework.data.repository.query.Param("demandeId") Long demandeId);

	/**
	 * Nombre TOTAL de messages de la demande (journal système compris), par requête de comptage : aucun contenu n'est
	 * chargé (plafond dur).
	 */
	@Query("select count(m) from Message m where m.demandeId = :demandeId")
	long compterMessagesDeLaDemande(@org.springframework.data.repository.query.Param("demandeId") Long demandeId);

	/** Nombre de messages de la demande HORS journal système (plafond de discussion), par requête de comptage. */
	@Query("select count(m) from Message m where m.demandeId = :demandeId "
			+ "and (m.auteurNom is null or m.auteurNom <> '" + Message.AUTEUR_SYSTEME + "')")
	long compterMessagesHorsJournal(@org.springframework.data.repository.query.Param("demandeId") Long demandeId);

	/** Nombre d'entrées « journal saturé » de la demande (0 ou 1) : sert à n'écrire cette entrée qu'une fois. */
	@Query("select count(m) from Message m where m.demandeId = :demandeId and m.auteurNom = '" + Message.AUTEUR_SYSTEME
			+ "' and m.contenu = '" + Message.JOURNAL_SATURE + "'")
	long compterJournalSature(@org.springframework.data.repository.query.Param("demandeId") Long demandeId);

}
