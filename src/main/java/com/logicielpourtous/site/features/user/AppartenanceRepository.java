package com.logicielpourtous.site.features.user;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AppartenanceRepository extends JpaRepository<Appartenance, Long> {

    List<Appartenance> findByUserIdOrderById(Long userId);

    /** Appartenances d'une personne avec leurs roles et tenant, en une seule requete (revalidation de session). */
    @org.springframework.data.jpa.repository.Query("select distinct a from Appartenance a left join fetch a.roles "
            + "left join fetch a.tenant where a.userId = :userId order by a.id")
    List<Appartenance> findAvecRolesParUtilisateur(@org.springframework.data.repository.query.Param("userId") Long userId);

    /** Appartenances d'une personne a une societe du registre (par {@code societe_id}, jamais par tenant). */
    List<Appartenance> findByUserIdAndSocieteId(Long userId, Long societeId);

    /** Toutes les appartenances d'une societe du registre (par {@code societe_id}). */
    List<Appartenance> findBySocieteIdOrderById(Long societeId);

    /** Appartenances de plusieurs societes du registre, par id croissant (le premier membre vient en premier). */
    List<Appartenance> findBySocieteIdInOrderById(java.util.Collection<Long> societeIds);
}
