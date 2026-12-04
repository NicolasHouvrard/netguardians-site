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
     * Reserve la creation de cette adresse pour ce serveur et cette societe, avant l'appel a l'annuaire : 1 si la note
     * est ecrite, 0 si une note existe deja (adresse normalisee par l'appelant).
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO identite_creation_en_cours (email, licence_serveur_id, societe_id_serveur, cree_a) "
            + "VALUES (:email, :serveur, :societe, :creeA) ON CONFLICT (email) DO NOTHING", nativeQuery = true)
    int reserverCreation(@Param("email") String email, @Param("serveur") Long serveur,
                         @Param("societe") Long societe, @Param("creeA") Instant creeA);

    /**
     * Reprend une note existante si elle est de ce meme demandeur ou ecrite avant {@code perimeeAvant} : 1 si reprise,
     * 0 si elle est d'un autre demandeur et encore valable.
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE identite_creation_en_cours SET licence_serveur_id = :serveur, societe_id_serveur = :societe, "
            + "cree_a = :creeA WHERE email = :email AND (cree_a <= :perimeeAvant "
            + "OR (licence_serveur_id = :serveur AND societe_id_serveur = :societe))", nativeQuery = true)
    int reprendreCreation(@Param("email") String email, @Param("serveur") Long serveur, @Param("societe") Long societe,
                          @Param("creeA") Instant creeA, @Param("perimeeAvant") Instant perimeeAvant);

    /**
     * Vrai si la note de ce demandeur, ecrite apres {@code depuis}, est anterieure ou egale a {@code auPlusTard} : la
     * creation constatee dans l'annuaire peut alors venir de cette tentative.
     */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM identite_creation_en_cours WHERE email = :email "
            + "AND licence_serveur_id = :serveur AND societe_id_serveur = :societe AND cree_a > :depuis "
            + "AND cree_a <= :auPlusTard)", nativeQuery = true)
    boolean creationEnCoursPourAvant(@Param("email") String email, @Param("serveur") Long serveur,
                                     @Param("societe") Long societe, @Param("depuis") Instant depuis,
                                     @Param("auPlusTard") Instant auPlusTard);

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
