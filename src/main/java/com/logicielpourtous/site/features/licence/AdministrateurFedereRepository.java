package com.logicielpourtous.site.features.licence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AdministrateurFedereRepository extends JpaRepository<AdministrateurFedere, Long> {

    @Query("select a.email from AdministrateurFedere a where a.compteLicenceId = :compteId order by a.email")
    List<String> findEmailsByCompteId(@Param("compteId") Long compteId);

    /** E-mails visibles du serveur {@code serveurId} : portee vide (tous) ou contenant ce serveur. */
    @Query("select a.email from AdministrateurFedere a where a.compteLicenceId = :compteId"
            + " and (a.serveurIds is empty or :serveurId member of a.serveurIds) order by a.email")
    List<String> findEmailsByCompteIdEtServeurId(@Param("compteId") Long compteId, @Param("serveurId") Long serveurId);

    long countByCompteLicenceId(Long compteLicenceId);

    @Query("select a from AdministrateurFedere a where a.compteLicenceId = :compteId order by a.email")
    List<AdministrateurFedere> findByCompteId(@Param("compteId") Long compteId);

    /** Adresse reservee par un administrateur federe, quel que soit son compte de licence. */
    boolean existsByEmailIgnoreCase(String email);

    @Query("select count(a) > 0 from AdministrateurFedere a where a.compteLicenceId = :compteId and a.email = :email")
    boolean existsByCompteIdAndEmail(@Param("compteId") Long compteId, @Param("email") String email);
}
