package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.AttributionCapacites;

/**
 * Racine des partenaires : la société globale du Maître peut aussi porter la capacité PARTENAIRE et être référente de
 * clients, sans jamais devenir cliente, et sans que d'autres sociétés puissent devenir globales. Aucun tenant n'est
 * supposé en base : chaque test crée ce dont il a besoin.
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = "app.role=MASTER")
class GlobalePartenaireRegleTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired SocieteGlobaleService service;
    @Autowired CapaciteSocieteRepository capacites;
    @Autowired LienClientRepository liens;
    @Autowired PartenaireReferentService referent;
    @Autowired AttributionCapacites attribution;
    @Autowired ConversionClientEnPartenaireService conversion;

    @BeforeEach
    void vider() {
        jdbc.update("DELETE FROM reglages_serveur");
        jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'GLOBALE'");
    }

    private Long societe(String siren) {
        return jdbc.queryForObject(
                "INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id",
                Long.class, siren, "FR" + siren);
    }

    private void capacite(Long societeId, TypeCapacite type) {
        CapaciteSociete c = new CapaciteSociete();
        c.setSocieteId(societeId);
        c.setCapacite(type);
        capacites.saveAndFlush(c);
    }

    private Long globaleEtPartenaire(String siren) {
        Long g = societe(siren);
        service.designer(g);
        capacite(g, TypeCapacite.PARTENAIRE);
        return g;
    }

    @Test
    void uneGlobaleQuiEstAussiPartenairePeutEtreReferenteDUnClient() {
        Long g = globaleEtPartenaire("823456701");
        Long client = societe("823456702");

        LienClient lien = referent.rattacher(client, g, "PARTENAIRE");

        assertThat(lien.getPartenaireSocieteId()).isEqualTo(g);
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.CLIENT)).isTrue();
        assertThat(service.estGlobaleEtPartenaire(g)).isTrue();
    }

    @Test
    void uneGlobaleSansCapacitePartenaireNePeutPasEtreReferente() {
        Long g = societe("823456703");
        service.designer(g);
        Long client = societe("823456704");

        assertThatThrownBy(() -> referent.rattacher(client, g, "PARTENAIRE"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("capacite PARTENAIRE");
        assertThat(service.estGlobaleEtPartenaire(g)).isFalse();
    }

    @Test
    void estGlobaleEtPartenaireEstFauxPourUnePartenaireNonGlobaleEtLesCasLimites() {
        Long p = societe("823456705");
        capacite(p, TypeCapacite.PARTENAIRE);
        assertThat(service.estGlobaleEtPartenaire(p)).isFalse();
        assertThat(service.estGlobaleEtPartenaire(null)).isFalse();
    }

    @Test
    void surLeMaitrePartenaireDefautResteLaGlobaleMemeAvecUnAutrePartenaire() {
        Long autre = societe("823456706");
        capacite(autre, TypeCapacite.PARTENAIRE);
        Long g = globaleEtPartenaire("823456707");

        assertThat(referent.partenaireDefaut()).isEqualTo(g);
    }

    @Test
    void uneSocieteClienteNeDevientJamaisGlobale() {
        Long client = societe("823456708");
        capacite(client, TypeCapacite.CLIENT);

        assertThat(service.estEligible(client)).isFalse();
        assertThatThrownBy(() -> service.designer(client)).isInstanceOf(IllegalStateException.class);
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.GLOBALE)).isFalse();
    }

    @Test
    void uneSocieteRattacheeCommeClienteNeDevientJamaisGlobale() {
        Long p = societe("823456709");
        capacite(p, TypeCapacite.PARTENAIRE);
        Long client = societe("823456710");
        referent.rattacher(client, p, "PARTENAIRE");

        assertThat(service.estEligible(client)).isFalse();
        assertThat(service.estEligible(p)).isFalse();
        assertThatThrownBy(() -> service.designer(client)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void uneSocieteViergeResteEligible() {
        Long vierge = societe("823456711");
        assertThat(service.estEligible(vierge)).isTrue();
    }

    @Test
    void laGlobaleNeRecoitJamaisLaCapaciteClient() {
        Long g = globaleEtPartenaire("823456712");

        attribution.accorderClient(g);

        assertThat(capacites.existsBySocieteIdAndCapacite(g, TypeCapacite.CLIENT)).isFalse();
    }

    @Test
    void uneGlobaleNePeutPasEtreRattacheeCommeCliente() {
        Long g = globaleEtPartenaire("823456713");
        Long p = societe("823456714");
        capacite(p, TypeCapacite.PARTENAIRE);

        assertThatThrownBy(() -> referent.rattacher(g, p, "PARTENAIRE")).isInstanceOf(IllegalArgumentException.class);
        assertThat(liens.findByClientSocieteId(g)).isEmpty();
        assertThat(capacites.existsBySocieteIdAndCapacite(g, TypeCapacite.CLIENT)).isFalse();
    }

    @Test
    void deuxSocietesGlobalesRestentInterdites() {
        Long g = globaleEtPartenaire("823456715");
        Long autre = societe("823456716");

        assertThatThrownBy(() -> service.designer(autre)).isInstanceOf(IllegalStateException.class);
        assertThat(service.societeGlobaleId()).contains(g);
    }

    @Test
    void laConversionRefuseToujoursUneGlobaleCommeCible() {
        Long g = societe("823456717");
        service.designer(g);

        assertThatThrownBy(() -> conversion.convertirSurDemandeDuClient(g, g, "racine@example.org", "Racine", "Racine SAS"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ne peut pas le devenir");
        assertThat(capacites.existsBySocieteIdAndCapacite(g, TypeCapacite.PARTENAIRE)).isFalse();
    }
}
