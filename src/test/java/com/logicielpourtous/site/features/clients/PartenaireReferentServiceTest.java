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
import com.logicielpourtous.site.features.licence.ReglageServeurRepository;

/** Rattachement d'un client a son partenaire referent et partenaire par defaut du serveur. */
@SpringBootTest
@Transactional
class PartenaireReferentServiceTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private LienClientRepository liens;
    @Autowired private SocieteIdentiteRepository registre;
    @Autowired private ReglageServeurRepository reglages;

    private Long partenaire;
    private Long client;
    private Long sansCapacite;

    @BeforeEach
    void preparer() {
        partenaire = societe("PR1", "FRPR1");
        client = societe("PR2", "FRPR2");
        sansCapacite = societe("PR3", "FRPR3");
        capacite(partenaire, TypeCapacite.PARTENAIRE);
    }

    private PartenaireReferentService service(String propriete) {
        return new PartenaireReferentService(liens, capacites, registre, reglages, propriete);
    }

    private Long societe(String siren, String tva) {
        return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id",
                Long.class, siren, tva);
    }

    private void capacite(Long societeId, TypeCapacite c) {
        CapaciteSociete ligne = new CapaciteSociete();
        ligne.setSocieteId(societeId);
        ligne.setCapacite(c);
        capacites.save(ligne);
    }

    @Test
    void rattacherCreeLeLienEtAjouteLaCapaciteClient() {
        LienClient lien = service("").rattacher(client, partenaire, "PARTENAIRE");

        assertThat(lien.getId()).isNotNull();
        assertThat(lien.getPartenaireSocieteId()).isEqualTo(partenaire);
        assertThat(lien.getOrigine()).isEqualTo("PARTENAIRE");
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.CLIENT)).isTrue();
    }

    @Test
    void rattacherNeDupliquePasLaCapaciteClientExistante() {
        capacite(client, TypeCapacite.CLIENT);
        service("").rattacher(client, partenaire, "PARTENAIRE");
        assertThat(capacites.findBySocieteId(client)).hasSize(1);
    }

    @Test
    void unPartenaireNePeutPasEtreSonPropreReferent() {
        assertThatThrownBy(() -> service("").rattacher(partenaire, partenaire, "PARTENAIRE"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(liens.findByClientSocieteId(partenaire)).isEmpty();
    }

    @Test
    void rattacherUnClientDejaRattacheEstRefuse() {
        PartenaireReferentService s = service("");
        s.rattacher(client, partenaire, "PARTENAIRE");
        assertThatThrownBy(() -> s.rattacher(client, partenaire, "PARTENAIRE"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rattacherRefuseUnPartenaireSansCapacitePartenaireSansRienEcrire() {
        assertThatThrownBy(() -> service("").rattacher(client, sansCapacite, "PARTENAIRE"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(liens.findByClientSocieteId(client)).isEmpty();
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.CLIENT)).isFalse();
    }

    @Test
    void rattacherAuDefautUtiliseLePartenaireConfigure() {
        LienClient lien = service(String.valueOf(partenaire)).rattacherAuDefaut(client);
        assertThat(lien.getPartenaireSocieteId()).isEqualTo(partenaire);
        assertThat(lien.getOrigine()).isEqualTo("INSCRIPTION");
    }

    @Test
    void rattacherAuDefautSansProprieteLeveUneExceptionEtNeCreeAucunLien() {
        capacite(societe("PR4", "FRPR4"), TypeCapacite.PARTENAIRE); // deux partenaires : pas de repli possible
        assertThatThrownBy(() -> service("").rattacherAuDefaut(client))
                .isInstanceOf(PartenaireDefautAbsentException.class);
        assertThatThrownBy(() -> service("  ").partenaireDefaut())
                .isInstanceOf(PartenaireDefautAbsentException.class);
        assertThat(liens.findByClientSocieteId(client)).isEmpty();
    }

    @Test
    void proprieteDesignantUneSocieteSansCapacitePartenaireLeveLaMemeException() {
        assertThatThrownBy(() -> service(String.valueOf(sansCapacite)).rattacherAuDefaut(client))
                .isInstanceOf(PartenaireDefautAbsentException.class);
        assertThatThrownBy(() -> service("abc").partenaireDefaut())
                .isInstanceOf(PartenaireDefautAbsentException.class);
        assertThat(liens.findByClientSocieteId(client)).isEmpty();
    }

    /** Ne laisse que les societes donnees comme partenaires (la base de test peut en contenir d'autres). */
    private void seulsPartenaires(Long... gardes) {
        java.util.Set<Long> ok = java.util.Set.of(gardes);
        for (CapaciteSociete c : capacites.findByCapacite(TypeCapacite.PARTENAIRE)) {
            if (!ok.contains(c.getSocieteId())) {
                capacites.delete(c);
            }
        }
        capacites.flush();
    }

    @Test
    void reglageAbsentRetombeSurLUniquePartenaire() {
        seulsPartenaires(partenaire);
        assertThat(service("").partenaireDefaut()).isEqualTo(partenaire);
        assertThat(service("  ").partenaireDefaut()).isEqualTo(partenaire);
        assertThat(service("").rattacherAuDefaut(client).getPartenaireSocieteId()).isEqualTo(partenaire);
    }

    @Test
    void reglageAbsentAvecDeuxPartenairesLeveUneExceptionIndiquantPlusieurs() {
        Long second = societe("PR4", "FRPR4");
        capacite(second, TypeCapacite.PARTENAIRE);
        seulsPartenaires(partenaire, second);
        assertThatThrownBy(() -> service("").partenaireDefaut())
                .isInstanceOf(PartenaireDefautAbsentException.class)
                .hasMessageContaining("plusieurs");
    }

    @Test
    void reglageAbsentSansAucunPartenaireLeveUneExceptionIndiquantAucun() {
        seulsPartenaires();
        assertThatThrownBy(() -> service("").partenaireDefaut())
                .isInstanceOf(PartenaireDefautAbsentException.class)
                .hasMessageContaining("aucun partenaire");
    }

    @Test
    void reglagePresentEstPrioritaireSurLeRepli() {
        Long second = societe("PR4", "FRPR4");
        capacite(second, TypeCapacite.PARTENAIRE);
        seulsPartenaires(partenaire, second);
        assertThat(service(String.valueOf(second)).partenaireDefaut()).isEqualTo(second);
    }

    @Test
    void reglageInvalideNeBeneficiePasDuRepliMemeAvecUnSeulPartenaire() {
        seulsPartenaires(partenaire);
        assertThatThrownBy(() -> service("abc").partenaireDefaut())
                .isInstanceOf(PartenaireDefautAbsentException.class);
        assertThatThrownBy(() -> service(String.valueOf(sansCapacite)).partenaireDefaut())
                .isInstanceOf(PartenaireDefautAbsentException.class);
    }

    private void assertRienEcrit() {
        assertThat(liens.findByClientSocieteId(client)).isEmpty();
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.CLIENT)).isFalse();
    }

    @Test
    void origineInvalideEstRefuseeSansRienEcrire() {
        assertThatThrownBy(() -> service("").rattacher(client, partenaire, "X"))
                .isInstanceOf(IllegalArgumentException.class);
        assertRienEcrit();
    }

    @Test
    void origineNulleEstRefuseeSansRienEcrire() {
        assertThatThrownBy(() -> service("").rattacher(client, partenaire, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertRienEcrit();
    }

    @Test
    void clientNulEstRefuseSansRienEcrire() {
        assertThatThrownBy(() -> service("").rattacher(null, partenaire, "PARTENAIRE"))
                .isInstanceOf(IllegalArgumentException.class);
        assertRienEcrit();
    }

    @Test
    void partenaireNulEstRefuseSansRienEcrire() {
        assertThatThrownBy(() -> service("").rattacher(client, null, "PARTENAIRE"))
                .isInstanceOf(IllegalArgumentException.class);
        assertRienEcrit();
    }
}
