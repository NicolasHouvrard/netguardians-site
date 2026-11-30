package com.logicielpourtous.site.features.licence;

import org.springframework.data.jpa.repository.JpaRepository;

/** Trace locale des administrateurs federes poses par la synchronisation (cle : l'e-mail en minuscules). */
public interface AdministrateurFedereLocalRepository extends JpaRepository<AdministrateurFedereLocal, String> {
}
