package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RattachementCompteRepository extends JpaRepository<RattachementCompte, Long> {

    Optional<RattachementCompte> findByIdentiteIdAndLicenceServeurIdAndSocieteIdServeur(
            Long identiteId, Long licenceServeurId, Long societeIdServeur);

    Optional<RattachementCompte> findByJetonHash(String jetonHash);

    List<RattachementCompte> findByEtatAndExpireABefore(RattachementCompte.Etat etat, Instant limite);

    /** Rattachements d'une identite sur un serveur dans cet etat, encore valables apres {@code limite}. */
    long countByIdentiteIdAndLicenceServeurIdAndEtatAndExpireAAfter(
            Long identiteId, Long licenceServeurId, RattachementCompte.Etat etat, Instant limite);

    /** Vrai si une decision dans cet etat a ete prise apres {@code limite} pour cette identite sur ce serveur. */
    boolean existsByIdentiteIdAndLicenceServeurIdAndEtatAndDecideAAfter(
            Long identiteId, Long licenceServeurId, RattachementCompte.Etat etat, Instant limite);
}
