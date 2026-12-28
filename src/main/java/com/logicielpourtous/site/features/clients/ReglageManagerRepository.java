package com.logicielpourtous.site.features.clients;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReglageManagerRepository extends JpaRepository<ReglageManager, ReglageManager.Cle> {

    List<ReglageManager> findByClientSocieteIdAndRoleNom(Long clientSocieteId, String roleNom);

    void deleteByClientSocieteIdAndRoleNomAndDroit(Long clientSocieteId, String roleNom, String droit);

    boolean existsByClientSocieteIdAndDroitAndRoleNomIn(Long clientSocieteId, String droit, Collection<String> rolesNoms);

    void deleteByClientSocieteIdAndRoleNom(Long clientSocieteId, String roleNom);

    boolean existsByClientSocieteIdAndDroit(Long clientSocieteId, String droit);

    List<ReglageManager> findByDroit(String droit);

    void deleteByClientSocieteIdAndDroit(Long clientSocieteId, String droit);
}
