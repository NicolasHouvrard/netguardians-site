package com.logicielpourtous.site.plugins.demandes;

import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;

/**
 * Base des dépôts du plugin : n'expose que l'enregistrement ({@code save}). Aucune lecture nue ({@code findById},
 * {@code count}, {@code findAll}...) : chaque dépôt déclare ses propres requêtes, qui portent toutes la borne de
 * partenaire (ou une portée explicite dans leur nom) pour qu'aucun accès croisé entre partenaires ne soit possible. Elle étend volontairement {@link Repository}
 * et non {@code CrudRepository}/{@code JpaRepository} : une demande ne se supprime jamais (on l'annule), donc aucune
 * méthode {@code delete*} n'existe, même héritée.
 */
@NoRepositoryBean
public interface DepotSansSuppression<T, ID> extends Repository<T, ID> {

	<S extends T> S save(S entite);

}
