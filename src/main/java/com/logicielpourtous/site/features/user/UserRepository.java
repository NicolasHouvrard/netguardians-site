package com.logicielpourtous.site.features.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.logicielpourtous.site.features.role.Role;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmailIgnoreCase(String email);

    Optional<User> findByEmailIgnoreCase(String email);

    /** Tous les comptes de cette adresse (casse ignorée) : sans exception si des adresses ne diffèrent que par la casse. */
    List<User> findAllByEmailIgnoreCase(String email);

    @Query("SELECT u FROM User u LEFT JOIN FETCH u.roles WHERE u.email = :email")
    Optional<User> findByEmailWithRoles(@Param("email") String email);

    Long countByRolesContaining(Role role);

    /** Nombre de comptes actifs portant ce role sur leur fiche OU dans l'une de leurs appartenances. */
    @Query("""
        SELECT COUNT(u) FROM User u WHERE u.active = true AND (
            EXISTS (SELECT r.id FROM User u2 JOIN u2.roles r WHERE u2.id = u.id AND r.name = :nom)
            OR EXISTS (SELECT ar.id FROM Appartenance a JOIN a.roles ar WHERE a.userId = u.id AND ar.name = :nom))
        """)
    long countActifsAdministrateurs(@Param("nom") String nom);

    /** Comptes actifs portant ce role sur leur fiche, du plus ancien au plus recent. */
    @Query("SELECT DISTINCT u FROM User u JOIN u.roles r WHERE u.active = true AND r.name = :nom ORDER BY u.id")
    List<User> findActifsAvecRole(@Param("nom") String nom);

    List<User> findByCustomerId(Long customerId);

    /** Utilisateurs ESN internes (pas liés à un customer) */
    List<User> findByCustomerIdIsNull();

    /** Utilisateurs portail (liés à un customer) */
    List<User> findByCustomerIdIsNotNull();

    /**
     * Utilisateurs internes : ceux qui n'ont aucun rôle, ou dont au moins un rôle est de type ESN.
     * Exclut les comptes purement portail (uniquement rôles CLIENT).
     */
    @Query("""
        SELECT DISTINCT u FROM User u LEFT JOIN u.roles r
        WHERE r IS NULL OR r.type = 'ESN'
        ORDER BY u.fullName
        """)
    List<User> findInternalUsers();

    /** Tous les utilisateurs d'un customer donné + les ESN internes */
    @Query("SELECT u FROM User u WHERE u.customerId IS NULL OR u.customerId = :customerId")
    List<User> findEsnAndCustomerUsers(@Param("customerId") Long customerId);

    Optional<User> findByResetToken(String resetToken);

    Optional<User> findByEmailVerificationToken(String emailVerificationToken);

    /** Preference de mode d'affichage du compte (nulle si aucun choix). */
    @Query("SELECT u.modeAffichage FROM User u WHERE u.id = :id")
    String findModeAffichageById(@Param("id") Long id);

    /** Met a jour la seule preference de mode d'affichage ; aucun autre champ du compte n'est touche. */
    @Modifying
    @Query("UPDATE User u SET u.modeAffichage = :mode WHERE u.id = :id")
    int mettreAJourModeAffichage(@Param("id") Long id, @Param("mode") String mode);

    /** Page d'accueil choisie par le compte (nulle si aucun choix). */
    @Query("SELECT u.pageAccueil FROM User u WHERE u.id = :id")
    String findPageAccueilById(@Param("id") Long id);

    /** Met a jour la seule page d'accueil choisie ; aucun autre champ du compte n'est touche. */
    @Modifying
    @Query("UPDATE User u SET u.pageAccueil = :url WHERE u.id = :id")
    int mettreAJourPageAccueil(@Param("id") Long id, @Param("url") String url);
}
