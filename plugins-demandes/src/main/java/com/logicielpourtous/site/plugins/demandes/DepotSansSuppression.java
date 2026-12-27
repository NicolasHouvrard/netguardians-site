package com.logicielpourtous.site.plugins.demandes;

import java.util.Optional;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;

/**
 * Base des dépôts du plugin : n'expose que l'enregistrement et la lecture. Elle étend volontairement {@link Repository}
 * et non {@code CrudRepository}/{@code JpaRepository} : une demande ne se supprime jamais (on l'annule), donc aucune
 * méthode {@code delete*} n'existe, même héritée.
 */
@NoRepositoryBean
public interface DepotSansSuppression<T, ID> extends Repository<T, ID> {

	<S extends T> S save(S entite);

	Optional<T> findById(ID id);

	long count();

}
