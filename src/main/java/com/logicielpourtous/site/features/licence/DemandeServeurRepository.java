package com.logicielpourtous.site.features.licence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import jakarta.persistence.LockModeType;

public interface DemandeServeurRepository extends JpaRepository<DemandeServeur, Long> {

    /** Lecture avec verrou d'ecriture : deux decisions concurrentes sur la meme demande se serialisent. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<DemandeServeur> findWithLockById(Long id);

    long countByLicenceServeurIdAndStatut(Long licenceServeurId, String statut);

    List<DemandeServeur> findByStatutOrderByCreeAAsc(String statut);

    /** Les plus recentes d'abord, bornees par la pagination de l'appelant. */
    List<DemandeServeur> findByStatutNotOrderByCreeADesc(String statut, org.springframework.data.domain.Pageable page);
}
