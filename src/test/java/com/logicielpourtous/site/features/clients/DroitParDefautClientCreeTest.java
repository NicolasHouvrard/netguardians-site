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

import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.CreationClient;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ResultatCreation;

/** Un client cree apres coup recoit demandes.client par defaut (plafond et reglage du role manager), sans rien retirer. */
@SpringBootTest
@Transactional
class DroitParDefautClientCreeTest {

    @Autowired private AnnuaireClientsContrat annuaire;
    @Autowired private DroitsService droits;
    @Autowired private PartenaireReferentService referent;
    @Autowired private CreationPartenaireService creationPartenaire;
    @Autowired private ModeleDroitsPartenaireService modelePartenaires;
    @Autowired private JdbcTemplate jdbc;

    private Long partenaire;

    @BeforeEach
    void preparer() {
        jdbc.update("INSERT INTO roles (name, label, type) VALUES ('ROLE_GESTIONNAIRE', 'Gestionnaire', 'CLIENT') ON CONFLICT DO NOTHING");
        long tenant = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES ('tdc', ?) RETURNING id", Long.class,
                "tdc_" + UUID.randomUUID().toString().replace("-", ""));
        partenaire = societe();
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenant, partenaire);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", partenaire);
    }

    private Long societe() {
        return jdbc.queryForObject("INSERT INTO societes_identites (tva, type) VALUES (?, 'CLIENT') RETURNING id", Long.class,
                "FR" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
    }

    private Set<String> plafond(Long id) {
        return Set.copyOf(jdbc.queryForList("SELECT droit FROM plafonds_client WHERE client_societe_id = ?", String.class, id));
    }

    private Set<String> reglage(Long id) {
        return Set.copyOf(jdbc.queryForList("SELECT droit FROM reglages_manager WHERE client_societe_id = ? AND role_nom = ?",
                String.class, id, ManagersService.ROLE_MANAGER));
    }

    @Test
    void unClientParticulierCreeParLeContratRecoitDemandesClient() {
        ResultatCreation r = annuaire.creerClient(new CreationClient(partenaire, true, null, null, false,
                "dc-" + UUID.randomUUID() + "@example.test", "Jean Defaut"));

        assertThat(r.issue()).isEqualTo("CREE");
        assertThat(plafond(r.societeId())).containsExactly("demandes.client");
        assertThat(reglage(r.societeId())).containsExactly("demandes.client");
    }

    @Test
    void unClientSocieteCreeParLeContratRecoitDemandesClientEtLeManagerEstAutorise() {
        String siren = sirenValide(48151777);
        ResultatCreation r = annuaire.creerClient(new CreationClient(partenaire, false, siren, null, false,
                "dc-" + UUID.randomUUID() + "@example.test", "Alice Defaut"));

        assertThat(r.issue()).isEqualTo("CREE");
        assertThat(plafond(r.societeId())).containsExactly("demandes.client");
        Long manager = jdbc.queryForObject("SELECT user_id FROM appartenances WHERE societe_id = ?", Long.class, r.societeId());
        assertThat(droits.autorise(manager, r.societeId(), "demandes.client")).isTrue();
        // Les droits clients existants (clients.*) ne sont pas touches : un client n'en recevait aucun, il n'en recoit toujours aucun.
        assertThat(plafond(r.societeId())).noneMatch(d -> d.startsWith("clients."));
    }

    @Test
    void unClientRattacheParInscriptionRecoitDemandesClient() {
        Long client = societe();
        referent.rattacher(client, partenaire, "INSCRIPTION");

        assertThat(plafond(client)).containsExactly("demandes.client");
        assertThat(reglage(client)).containsExactly("demandes.client");
    }

    @Test
    void lAjoutParDefautNeRetireNiNeModifieRienDeLExistant() {
        Long client = societe();
        droits.fixerPlafond(client, Set.of("clients.lire", "autre.droit"));
        droits.accorderAuRole(client, ManagersService.ROLE_MANAGER, Set.of("clients.lire"));

        referent.rattacher(client, partenaire, "PARTENAIRE");

        assertThat(plafond(client)).containsExactlyInAnyOrder("clients.lire", "autre.droit", "demandes.client");
        assertThat(reglage(client)).containsExactlyInAnyOrder("clients.lire", "demandes.client");
    }

    @Test
    void unPartenaireCreeParLeServiceRecoitLeModeleAvecLesTroisDroits() {
        // Le contenu du modele livre par V40 est verifie dans MigrationV40DroitsDemandesTest ; le modele est partage et
        // modifiable, on le fixe donc ici au contenu livre (annule avec la transaction du test) pour tester la COPIE.
        modelePartenaires.remplacer(Set.of("clients.lire", "clients.creer", "clients.entrer", "demandes.lire",
                "demandes.creer", "demandes.traiter"));
        Long p = societe();
        creationPartenaire.initialiserDroitsEtEtat(p);

        assertThat(plafond(p)).contains("demandes.lire", "demandes.creer", "demandes.traiter");
        assertThat(reglage(p)).contains("demandes.lire", "demandes.creer", "demandes.traiter");
    }

    private static String sirenValide(int graine) {
        String base = String.format("%08d", graine);
        for (int c = 0; c < 10; c++) {
            String candidat = base + c;
            if (com.logicielpourtous.site.features.identite.NumerosSociete.sirenValide(candidat)) {
                return candidat;
            }
        }
        throw new IllegalStateException();
    }

    @Test
    void unPartenaireCreeParDemandeDePartenariatRecoitAussiDemandesClient() {
        // DemandePartenariatService : creation du partenaire PUIS rattachement au principal (referent.rattacher).
        Long principal = partenaire;
        Long nouveau = societe();
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", nouveau);
        creationPartenaire.initialiserDroitsEtEtat(nouveau);
        referent.rattacher(nouveau, principal, PartenaireReferentService.ORIGINE_PARTENAIRE);

        assertThat(plafond(nouveau)).contains("demandes.client", "demandes.lire", "demandes.creer", "demandes.traiter");
        assertThat(reglage(nouveau)).contains("demandes.client", "demandes.lire", "demandes.creer", "demandes.traiter");
    }

    @Test
    void unModeleClientVideNAccordeRienSansErreur() {
        jdbc.update("DELETE FROM modele_droits_client");
        Long client = societe();

        referent.rattacher(client, partenaire, "PARTENAIRE");

        assertThat(plafond(client)).isEmpty();
    }
}
