package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface IdentiteCompteRepository extends JpaRepository<IdentiteCompte, Long> {

    /** L'adresse est cherchee telle quelle : l'appelant la normalise en minuscules. */
    Optional<IdentiteCompte> findByEmail(String email);

    /**
     * Note, avant la creation dans l'annuaire, que le Maitre cree cette identite pour ce serveur et cette societe
     * (remplace une note precedente). Adresse normalisee par l'appelant.
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO identite_creation_en_cours (email, licence_serveur_id, societe_id_serveur, cree_a) "
            + "VALUES (:email, :serveur, :societe, :creeA) ON CONFLICT (email) DO UPDATE SET "
            + "licence_serveur_id = EXCLUDED.licence_serveur_id, societe_id_serveur = EXCLUDED.societe_id_serveur, "
            + "cree_a = EXCLUDED.cree_a", nativeQuery = true)
    int noterCreationEnCours(@Param("email") String email, @Param("serveur") Long serveur,
                             @Param("societe") Long societe, @Param("creeA") Instant creeA);

    /** Vrai si une note de creation pour cette adresse, ecrite apres {@code depuis}, existe. */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM identite_creation_en_cours WHERE email = :email AND cree_a > :depuis)",
            nativeQuery = true)
    boolean creationEnCours(@Param("email") String email, @Param("depuis") Instant depuis);

    /** Vrai si la note de creation, ecrite apres {@code depuis}, vient de ce serveur et de cette societe. */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM identite_creation_en_cours WHERE email = :email "
            + "AND licence_serveur_id = :serveur AND societe_id_serveur = :societe AND cree_a > :depuis)",
            nativeQuery = true)
    boolean creationEnCoursPour(@Param("email") String email, @Param("serveur") Long serveur,
                                @Param("societe") Long societe, @Param("depuis") Instant depuis);

    /** Retire la note de creation (dans la transaction de l'appelant s'il y en a une). */
    @Modifying
    @Transactional
    @Query(value = "DELETE FROM identite_creation_en_cours WHERE email = :email", nativeQuery = true)
    int retirerCreationEnCours(@Param("email") String email);
}
