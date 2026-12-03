package com.logicielpourtous.site.features.user;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CreationCompteEnAttenteRepository extends JpaRepository<CreationCompteEnAttente, Long> {

    /** Demandes en attente, de la plus ancienne a la plus recente. */
    List<CreationCompteEnAttente> findAllByOrderByCreeAAscRattachementIdAsc();
}
