package com.logicielpourtous.site.features.licence;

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
     * Note, avant la creation dans l'annuaire, que le Maitre cree cette identite et lui doit une invitation (ligne
     * retiree une fois l'invitation partie). Sans effet si la note existe deja. Adresse normalisee par l'appelant.
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO identite_invitation_due (email) VALUES (:email) ON CONFLICT (email) DO NOTHING",
            nativeQuery = true)
    int noterInvitationDue(@Param("email") String email);

    /** Vrai si le Maitre a cree cette identite dans l'annuaire et que l'invitation n'est pas encore partie. */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM identite_invitation_due WHERE email = :email)", nativeQuery = true)
    boolean invitationDue(@Param("email") String email);

    /** L'invitation est partie : retire la note. */
    @Modifying
    @Transactional
    @Query(value = "DELETE FROM identite_invitation_due WHERE email = :email", nativeQuery = true)
    int retirerInvitationDue(@Param("email") String email);
}
