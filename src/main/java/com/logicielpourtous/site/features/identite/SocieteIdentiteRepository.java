package com.logicielpourtous.site.features.identite;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SocieteIdentiteRepository extends JpaRepository<SocieteIdentite, Long> {

    Optional<SocieteIdentite> findBySiren(String siren);

    Optional<SocieteIdentite> findByTva(String tva);

    /** Lignes du registre qui designent cette fiche (une fiche saine n'en a qu'une). */
    List<SocieteIdentite> findByFicheTypeAndFicheId(String ficheType, Long ficheId);

    /** Fiches {@code customers} qui n'ont aucune ligne de registre (aucun proprietaire). */
    @Query(value = """
            SELECT c.id FROM customers c
            WHERE NOT EXISTS (SELECT 1 FROM societes_identites s
                              WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id)
            """, nativeQuery = true)
    List<Long> fichesClientsSansLigne();

    /** Vrai si la fiche {@code customers} existe. */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM customers WHERE id = :id)", nativeQuery = true)
    boolean ficheClientExiste(@Param("id") Long id);

    /**
     * Fiches {@code customers} portees par exactement une ligne de registre, et cette ligne est l'une des
     * societes donnees.
     */
    @Query(value = """
            SELECT s.fiche_id FROM societes_identites s
            WHERE s.fiche_type = 'customers' AND s.id IN (:societeIds)
              AND (SELECT COUNT(*) FROM societes_identites t
                   WHERE t.fiche_type = 'customers' AND t.fiche_id = s.fiche_id) = 1
            """, nativeQuery = true)
    List<Long> fichesUniquesDesSocietes(@Param("societeIds") Collection<Long> societeIds);
}
