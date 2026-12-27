package com.logicielpourtous.site.plugins.demandes;

import java.util.Collection;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;

/**
 * Dépôt des demandes. Toute lecture est bornée au partenaire propriétaire (isolement : le partenaire vient de
 * l'identité, jamais de la requête). Aucune suppression (voir {@link DepotSansSuppression}).
 */
public interface DemandeRepository extends DepotSansSuppression<Demande, Long> {

	/** Une demande du partenaire ; vide si elle est inconnue ou appartient à un autre partenaire. */
	Optional<Demande> findByIdAndPartenaireSocieteId(Long id, Long partenaireSocieteId);

	/** Une demande d'un client précis chez ce partenaire (espace client : le client ne voit que les siennes). */
	Optional<Demande> findByIdAndPartenaireSocieteIdAndClientSocieteId(Long id, Long partenaireSocieteId,
			Long clientSocieteId);

	Optional<Demande> findByReferenceAndPartenaireSocieteId(String reference, Long partenaireSocieteId);

	Page<Demande> findByPartenaireSocieteIdOrderByCreeLeDescIdDesc(Long partenaireSocieteId, Pageable page);

	Page<Demande> findByPartenaireSocieteIdAndStatutOrderByCreeLeDescIdDesc(Long partenaireSocieteId,
			StatutDemande statut, Pageable page);

	/** Demandes d'un client chez ce partenaire (fiche client, espace client). */
	Page<Demande> findByPartenaireSocieteIdAndClientSocieteIdOrderByCreeLeDescIdDesc(Long partenaireSocieteId,
			Long clientSocieteId, Pageable page);

	Page<Demande> findByPartenaireSocieteIdAndAssigneUserIdOrderByCreeLeDescIdDesc(Long partenaireSocieteId,
			Long assigneUserId, Pageable page);

	/** Demandes saisies par un utilisateur donné. */
	Page<Demande> findByPartenaireSocieteIdAndCreeParUserIdOrderByCreeLeDescIdDesc(Long partenaireSocieteId,
			Long creeParUserId, Pageable page);

	/** Comptage par statuts (bandeau, widget : {@code NOUVELLE} + {@code EN_COURS}). */
	long countByPartenaireSocieteIdAndStatutIn(Long partenaireSocieteId, Collection<StatutDemande> statuts);

	long countByPartenaireSocieteIdAndClientSocieteIdAndStatutIn(Long partenaireSocieteId, Long clientSocieteId,
			Collection<StatutDemande> statuts);

	/** Prochain numéro de référence (séquence : unique sous concurrence ; le service formate {@code D-AAAA-NNNNNN}). */
	@Query(value = "SELECT nextval('plugin_demandes.demande_reference_seq')", nativeQuery = true)
	long prochainNumeroReference();

}
