package com.logicielpourtous.site.features.licence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AdministrateurFedereRepository extends JpaRepository<AdministrateurFedere, Long> {

    @Query("select a.email from AdministrateurFedere a where a.compteLicenceId = :compteId order by a.email")
    List<String> findEmailsByCompteId(@Param("compteId") Long compteId);

    long countByCompteLicenceId(Long compteLicenceId);

    @Query("select a from AdministrateurFedere a where a.compteLicenceId = :compteId order by a.email")
    List<AdministrateurFedere> findByCompteId(@Param("compteId") Long compteId);

    @Query("select count(a) > 0 from AdministrateurFedere a where a.compteLicenceId = :compteId and a.email = :email")
    boolean existsByCompteIdAndEmail(@Param("compteId") Long compteId, @Param("email") String email);
}
