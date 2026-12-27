package com.logicielpourtous.site.plugins.demandes;

import java.util.Collection;
import java.util.List;

/**
 * Dépôt des messages. Un message n'a pas de partenaire : l'appelant doit d'abord obtenir la demande par
 * {@link DemandeRepository#findByIdAndPartenaireSocieteId}. Aucune suppression (voir {@link DepotSansSuppression}).
 */
public interface MessageRepository extends DepotSansSuppression<Message, Long> {

	/** Tous les messages (vue du partenaire), du plus ancien au plus récent. */
	List<Message> findByDemandeIdOrderByCreeLeAscIdAsc(Long demandeId);

	/** Messages dont la visibilité est dans la liste : {@code [PUBLIC]} pour le client, les deux pour le partenaire. */
	List<Message> findByDemandeIdAndVisibiliteInOrderByCreeLeAscIdAsc(Long demandeId,
			Collection<VisibiliteMessage> visibilites);

}
