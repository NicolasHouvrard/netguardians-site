package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.customers.SuppressionsClient;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.CreationClient;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ResultatCreation;

/**
 * Les droits de depart d'un client ne comptent pas comme une reference qui bloque sa suppression ; un droit pose
 * explicitement hors modele garde le comportement d'avant (la societe est conservee, seul le pointeur de fiche part).
 */
@SpringBootTest
@Transactional
class SuppressionClientAvecDroitsParDefautTest {

    @Autowired private AnnuaireClientsContrat annuaire;
    @Autowired private SuppressionsClient suppressions;
    @Autowired private DroitsService droits;
    @Autowired private JdbcTemplate jdbc;

    private Long partenaire;

    @BeforeEach
    void preparer() {
        jdbc.update("INSERT INTO roles (name, label, type) VALUES ('ROLE_GESTIONNAIRE', 'Gestionnaire', 'CLIENT') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO modele_droits_client (droit) VALUES ('demandes.client') ON CONFLICT DO NOTHING");
        long tenant = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES ('tsup', ?) RETURNING id", Long.class,
                "tsup_" + UUID.randomUUID().toString().replace("-", ""));
        partenaire = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) VALUES (?, 'CLIENT', ?) RETURNING id",
                Long.class, "FR" + UUID.randomUUID().toString().replace("-", "").substring(0, 12), tenant);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", partenaire);
    }

    private ResultatCreation creer() {
        return annuaire.creerClient(new CreationClient(partenaire, true, null, null, false,
                "sup-" + UUID.randomUUID() + "@example.test", "Client Supprime"));
    }

    private long lignesDeDroits(Long societeId) {
        return jdbc.queryForObject("SELECT (SELECT count(*) FROM plafonds_client WHERE client_societe_id = ?)"
                + " + (SELECT count(*) FROM reglages_manager WHERE client_societe_id = ?)", Long.class, societeId, societeId);
    }

    @Autowired private AppartenanceRepository appartenances;

    /**
     * creerClient cree un compte de manager mais aucun contact : supprimerFiche n'emporte donc pas ses appartenances. On
     * les retire a part (les appartenances restent une reference bloquante, comme avant) pour isoler les droits.
     */
    private void retirerLesMembres(Long societeId) {
        appartenances.deleteAll(appartenances.findBySocieteIdOrderById(societeId));
        appartenances.flush();
    }

    private boolean societeExiste(Long id) {
        return jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE id = ?", Long.class, id) > 0;
    }

    @Test
    void unClientCreeParLeContratEstSupprimeAvecSesDroitsParDefaut() {
        ResultatCreation r = creer();
        Long fiche = jdbc.queryForObject("SELECT fiche_id FROM societes_identites WHERE id = ?", Long.class, r.societeId());
        assertThat(lignesDeDroits(r.societeId())).isPositive();
        retirerLesMembres(r.societeId());

        assertThat(suppressions.supprimerFiche(fiche, false)).isTrue();

        assertThat(societeExiste(r.societeId())).isFalse();
        assertThat(lignesDeDroits(r.societeId())).isZero();
    }

    @Test
    void unDroitPoseExplicitementHorsModeleGardeLeComportementDAvant() {
        ResultatCreation r = creer();
        Long fiche = jdbc.queryForObject("SELECT fiche_id FROM societes_identites WHERE id = ?", Long.class, r.societeId());
        droits.ajouterAuPlafond(r.societeId(), Set.of("clients.lire"));
        retirerLesMembres(r.societeId());

        suppressions.supprimerFiche(fiche, false);

        // Societe conservee (reference bloquante), pointeur de fiche efface, droits intacts.
        assertThat(societeExiste(r.societeId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT fiche_id FROM societes_identites WHERE id = ?", Long.class, r.societeId())).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM plafonds_client WHERE client_societe_id = ? AND droit = 'clients.lire'",
                Long.class, r.societeId())).isEqualTo(1L);
    }
}
