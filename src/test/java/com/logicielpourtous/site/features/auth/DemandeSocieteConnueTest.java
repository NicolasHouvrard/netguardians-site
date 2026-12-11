package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.IdentiteSociete;
import com.logicielpourtous.site.features.identite.RegistreSocietes;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.TypeSociete;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/** Données de l'inscription autonome : demande « société connue ». */
@SpringBootTest
@Transactional
class DemandeSocieteConnueTest {

    @Autowired private DemandeSocieteConnueRepository demandes;
    @Autowired private RegistreSocietes registre;
    @PersistenceContext private EntityManager em;

    @Test
    void demandeSocieteConnue_estRelueAvecDateEtNonTraitee() {
        SocieteIdentite societe = registre.enregistrer(TypeSociete.CLIENT,
                IdentiteSociete.depuis("552032534", null, "FR27552032534"), null);
        DemandeSocieteConnue d = new DemandeSocieteConnue();
        d.setSocieteIdentiteId(societe.getId());
        d.setEmailDemandeur("alice@example.com");
        d.setNomDemandeur("Alice");
        Long id = demandes.save(d).getId();
        em.flush();
        em.clear();

        DemandeSocieteConnue relue = demandes.findById(id).orElseThrow();

        assertThat(relue.getSocieteIdentiteId()).isEqualTo(societe.getId());
        assertThat(relue.getEmailDemandeur()).isEqualTo("alice@example.com");
        assertThat(relue.getNomDemandeur()).isEqualTo("Alice");
        assertThat(relue.getCreeA()).isNotNull();
        assertThat(relue.isTraitee()).isFalse();
    }
}
