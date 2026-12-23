package com.logicielpourtous.site.features.clients;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import jakarta.persistence.LockModeType;

public interface DemandePartenariatRepository extends JpaRepository<DemandePartenariat, Long> {

    /** Lecture avec verrou d'écriture : deux décisions concurrentes sur la même demande se sérialisent. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<DemandePartenariat> findWithLockById(Long id);

    boolean existsBySirenAndStatut(String siren, String statut);

    boolean existsBySocieteDemandeuseIdAndStatut(Long societeDemandeuseId, String statut);

    List<DemandePartenariat> findByStatutOrderByCreeAAsc(String statut);

    List<DemandePartenariat> findBySocieteDemandeuseIdOrderByCreeADesc(Long societeDemandeuseId);
}
