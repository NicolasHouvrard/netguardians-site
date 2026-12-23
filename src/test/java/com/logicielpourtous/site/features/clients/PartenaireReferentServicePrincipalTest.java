package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.licence.ReglageServeur;
import com.logicielpourtous.site.features.licence.ReglageServeurRepository;

/** Partenaire par defaut deduit du SIREN fourni par le Maitre (ligne unique id=1 de reglages_serveur). */
@SpringBootTest
@Transactional
class PartenaireReferentServicePrincipalTest {

    private static final String SIREN_PRINCIPAL = "812345678";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private LienClientRepository liens;
    @Autowired private SocieteIdentiteRepository registre;
    @Autowired private ReglageServeurRepository reglages;

    private Long principal;
    private Long sansCapacite;

    @BeforeEach
    void preparer() {
        jdbc.update("DELETE FROM reglages_serveur");
        principal = societe(SIREN_PRINCIPAL);
        sansCapacite = societe("812345679");
    }

    private PartenaireReferentService service(String propriete) {
        return new PartenaireReferentService(liens, capacites, registre, reglages, propriete,
                new SocieteGlobaleService(capacites, liens, registre, new com.logicielpourtous.site.features.commun.ServerRoleProperties()));
    }

    private Long societe(String siren) {
        return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id",
                Long.class, siren, "FR" + siren);
    }

    private void partenaire(Long societeId) {
        CapaciteSociete ligne = new CapaciteSociete();
        ligne.setSocieteId(societeId);
        ligne.setCapacite(TypeCapacite.PARTENAIRE);
        capacites.save(ligne);
    }

    /** Insere la ligne unique par le depot (id = 1), comme le fait la synchronisation. */
    private void sirenRecu(String siren) {
        ReglageServeur r = new ReglageServeur();
        r.setPartenairePrincipalSiren(siren);
        reglages.saveAndFlush(r);
    }

    @Test
    void leSirenRecuDesigneLaSocieteAvecCapacitePartenaire() {
        partenaire(principal);
        sirenRecu(SIREN_PRINCIPAL);
        assertThat(jdbc.queryForObject("SELECT id FROM reglages_serveur", Long.class)).isEqualTo(1L);
        assertThat(service("").partenaireDefaut()).isEqualTo(principal);
        assertThat(service("").sirenAttenduNonResolu()).isEmpty();
    }

    @Test
    void unSirenSansSocieteLocaleLeveUneExceptionSansRepli() {
        // Un seul partenaire existe, mais le SIREN recu n'a pas de societe locale : pas de repli.
        partenaire(sansCapacite);
        sirenRecu("899999999");
        assertThatThrownBy(() -> service("").partenaireDefaut())
                .isInstanceOf(PartenaireDefautAbsentException.class)
                .hasMessageContaining("899999999");
    }

    @Test
    void unSirenSurUneSocieteSansCapacitePartenaireLeveUneException() {
        partenaire(sansCapacite);
        sirenRecu(SIREN_PRINCIPAL);
        assertThatThrownBy(() -> service("").partenaireDefaut())
                .isInstanceOf(PartenaireDefautAbsentException.class)
                .hasMessageContaining(SIREN_PRINCIPAL);
    }

    @Test
    void leReglageLocalEstPrioritaire() {
        partenaire(principal);
        partenaire(sansCapacite);
        sirenRecu(SIREN_PRINCIPAL);
        assertThat(service(String.valueOf(sansCapacite)).partenaireDefaut()).isEqualTo(sansCapacite);
        assertThat(service(String.valueOf(sansCapacite)).sirenAttenduNonResolu()).isEmpty();
    }

    @Test
    void sansSirenRecuLeRepliUniquePartenaireSubsiste() {
        partenaire(sansCapacite);
        assertThat(service("").partenaireDefaut()).isEqualTo(sansCapacite);
        sirenRecu(null);
        assertThat(service("").partenaireDefaut()).isEqualTo(sansCapacite);
        assertThat(service("").sirenAttenduNonResolu()).isEmpty();
    }

    @Test
    void sirenAttenduNonResolu() {
        sirenRecu(SIREN_PRINCIPAL);
        assertThat(service("").sirenAttenduNonResolu()).contains(SIREN_PRINCIPAL);
        partenaire(principal);
        assertThat(service("").sirenAttenduNonResolu()).isEmpty();
    }

    @Test
    void lePrincipalEstDesigneParLeReglageLocal() {
        partenaire(principal);
        assertThat(service(String.valueOf(principal)).principalEstDesigne()).isTrue();
    }

    @Test
    void lePrincipalEstDesigneParLeSirenRecuDuMaitre() {
        partenaire(principal);
        sirenRecu(SIREN_PRINCIPAL);
        assertThat(service("").principalEstDesigne()).isTrue();
    }

    @Test
    void leRepliSurLUniquePartenaireNeDesignePasLePrincipal() {
        // Un seul partenaire : partenaireDefaut() le retrouve par repli, mais rien ne le designe.
        partenaire(principal);
        assertThat(service("").partenaireDefaut()).isEqualTo(principal);
        assertThat(service("").principalEstDesigne()).isFalse();
        assertThat(service("  ").principalEstDesigne()).isFalse();
    }

    @Test
    void surLeMaitreLaSocieteGlobaleDesigneLePrincipal() {
        CapaciteSociete globale = new CapaciteSociete();
        globale.setSocieteId(sansCapacite);
        globale.setCapacite(TypeCapacite.GLOBALE);
        capacites.save(globale);
        assertThat(service("").principalEstDesigne()).isTrue();
    }
}
