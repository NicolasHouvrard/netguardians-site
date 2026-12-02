package com.logicielpourtous.site.features.licence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentiteCompteRepository extends JpaRepository<IdentiteCompte, Long> {

    /** L'adresse est cherchee telle quelle : l'appelant la normalise en minuscules. */
    Optional<IdentiteCompte> findByEmail(String email);
}
