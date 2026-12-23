package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.licence.PartenairePrincipalMaitreService;

/** Societe globale du Maitre : capacite GLOBALE unique, reservee au Maitre, hors listes clients/partenaires. */
class SocieteGlobaleServiceTest {

    private abstract static class Base {
        @Autowired JdbcTemplate jdbc;
        @Autowired SocieteGlobaleService service;
        @Autowired CapaciteSocieteRepository capacites;
        @Autowired PartenaireReferentService referent;
        @Autowired PartenairePrincipalMaitreService principal;

        Long globaleExistante;

        @BeforeEach
        void vider() {
            jdbc.update("DELETE FROM reglages_serveur");
            jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'GLOBALE'");
        }

        Long societe(String siren) {
            return jdbc.queryForObject(
                    "INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id",
                    Long.class, siren, "FR" + siren);
        }

        void capacite(Long societeId, TypeCapacite type) {
            CapaciteSociete c = new CapaciteSociete();
            c.setSocieteId(societeId);
            c.setCapacite(type);
            capacites.save(c);
        }
    }

    @Nested
    @SpringBootTest
    @Transactional
    @TestPropertySource(properties = "app.role=MASTER")
    class SurLeMaitre extends Base {

        @Test
        void designerPoseLaCapaciteGlobale() {
            Long id = societe("823456781");
            service.designer(id);
            assertThat(capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.GLOBALE)).isTrue();
            assertThat(service.societeGlobaleId()).contains(id);
        }

        @Test
        void uneSecondeSocieteGlobaleEstRefusee() {
            Long premiere = societe("823456782");
            Long seconde = societe("823456783");
            service.designer(premiere);
            assertThatThrownBy(() -> service.designer(seconde)).isInstanceOf(IllegalStateException.class);
            assertThat(service.societeGlobaleId()).contains(premiere);
        }

        @Test
        void designerUneSocieteInexistanteEstRefuse() {
            assertThatThrownBy(() -> service.designer(999_999_999L)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void laSocieteGlobaleNApparaitNiCommeClientNiCommePartenaire() {
            Long id = societe("823456784");
            service.designer(id);
            assertThat(capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.CLIENT)).isFalse();
            assertThat(capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.PARTENAIRE)).isFalse();
            assertThat(principal.partenairesConnus()).noneMatch(p -> "823456784".equals(p.siren()));
        }

        @Test
        void surLeMaitrePartenaireDefautEstLaSocieteGlobale() {
            Long autre = societe("823456785");
            capacite(autre, TypeCapacite.PARTENAIRE);
            Long globale = societe("823456786");
            service.designer(globale);
            assertThat(referent.partenaireDefaut()).isEqualTo(globale);
        }

        @Test
        void sansSocieteGlobalePartenaireDefautGardeLaRegleActuelle() {
            jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'PARTENAIRE'");
            Long unique = societe("823456787");
            capacite(unique, TypeCapacite.PARTENAIRE);
            assertThat(referent.partenaireDefaut()).isEqualTo(unique);
        }
    }

    @Nested
    @SpringBootTest
    @Transactional
    @TestPropertySource(properties = "app.role=PARTNER")
    class HorsMaitre extends Base {

        @Test
        void designerHorsMaitreEstRefuse() {
            Long id = societe("823456788");
            assertThatThrownBy(() -> service.designer(id)).isInstanceOf(IllegalStateException.class);
            assertThat(capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.GLOBALE)).isFalse();
        }
    }
}
