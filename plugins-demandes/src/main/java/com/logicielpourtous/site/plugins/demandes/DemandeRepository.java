package com.logicielpourtous.site.plugins.demandes;

import java.util.Collection;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Dépôt des demandes. Toute lecture est bornée au partenaire propriétaire (isolement : le partenaire vient de
 * l'identité, jamais de la requête). Aucune suppression (voir {@link DepotSansSuppression}).
 */
public interface DemandeRepository extends DepotSansSuppression<Demande, Long> {

	/**
	 * Vide le contexte de persistance : les conflits de version (verrou optimiste) se détectent ICI, dans la méthode du
	 * service, et non au commit après son retour.
	 */
	void flush();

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

	/**
	 * Recherche de la liste partenaire : tous les filtres sont NON NULS (valeurs neutres : tous les statuts, {@code 0}
	 * pour « pas de filtre » sur l'assigné et le client, {@code %} pour le texte), ce qui évite tout paramètre nul typé de
	 * façon ambiguë par la base. {@code motif} est déjà en minuscules, ses joker échappés par {@code !} (voir le service).
	 */
	@Query("select d from Demande d where d.partenaireSocieteId = :partenaireSocieteId "
			+ "and d.statut in :statuts "
			+ "and (:assigneUserId = 0L or d.assigneUserId = :assigneUserId) "
			+ "and (:clientSocieteId = 0L or d.clientSocieteId = :clientSocieteId) "
			+ "and (lower(d.titre) like :motif escape '!' or lower(d.reference) like :motif escape '!') "
			+ "order by d.creeLe desc, d.id desc")
	Page<Demande> rechercherPourPartenaireSocieteId(
			@Param("partenaireSocieteId") Long partenaireSocieteId, @Param("statuts") Collection<StatutDemande> statuts,
			@Param("assigneUserId") long assigneUserId, @Param("clientSocieteId") long clientSocieteId,
			@Param("motif") String motif, Pageable page);

	/**
	 * Demandes à traiter (widget d'accueil) : dans les statuts donnés, NON assignées ou assignées à l'utilisateur donné,
	 * toujours bornées au partenaire propriétaire ; les plus récentes d'abord.
	 */
	@Query("select d from Demande d where d.partenaireSocieteId = :partenaireSocieteId "
			+ "and d.statut in :statuts and (d.assigneUserId is null or d.assigneUserId = :userId) "
			+ "order by d.creeLe desc, d.id desc")
	Page<Demande> aTraiterPourPartenaireSocieteId(@Param("partenaireSocieteId") Long partenaireSocieteId,
			@Param("statuts") Collection<StatutDemande> statuts, @Param("userId") long userId, Pageable page);

	/** Comptage par statuts (bandeau, widget : {@code NOUVELLE} + {@code EN_COURS}). */
	long countByPartenaireSocieteIdAndStatutIn(Long partenaireSocieteId, Collection<StatutDemande> statuts);

	long countByPartenaireSocieteIdAndClientSocieteIdAndStatutIn(Long partenaireSocieteId, Long clientSocieteId,
			Collection<StatutDemande> statuts);

	/** Prochain numéro de référence (séquence : unique sous concurrence ; le service formate {@code D-AAAA-NNNNNN}). */
	@Query(value = "SELECT nextval('plugin_demandes.demande_reference_seq')", nativeQuery = true)
	long prochainNumeroReference();

}
