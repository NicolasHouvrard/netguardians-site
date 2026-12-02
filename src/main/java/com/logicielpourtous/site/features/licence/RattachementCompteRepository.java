package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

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

    /**
     * Decision de la personne, en une seule ecriture conditionnelle : le rattachement passe de {@code attendu} a
     * {@code decision} seulement s'il porte encore ce jeton et n'a pas expire ; le jeton est retire (usage unique).
     *
     * @return 1 si la decision est enregistree, 0 sinon (deja decide, expire, jeton remplace)
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update RattachementCompte r set r.etat = :decision, r.decideA = :maintenant, r.jetonHash = null "
            + "where r.id = :id and r.jetonHash = :jetonHash and r.etat = :attendu and r.expireA > :maintenant")
    int decider(@Param("id") Long id, @Param("jetonHash") String jetonHash,
                @Param("attendu") RattachementCompte.Etat attendu, @Param("decision") RattachementCompte.Etat decision,
                @Param("maintenant") Instant maintenant);

    /**
     * Passe a {@code expire} toutes les demandes {@code attente} dont la date d'expiration est depassee, jeton retire.
     * Une seule ecriture : sans effet au second passage ou sur une seconde instance.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update RattachementCompte r set r.etat = :expire, r.jetonHash = null "
            + "where r.etat = :attente and r.expireA < :maintenant")
    int expirerAvant(@Param("attente") RattachementCompte.Etat attente, @Param("expire") RattachementCompte.Etat expire,
                     @Param("maintenant") Instant maintenant);
}
