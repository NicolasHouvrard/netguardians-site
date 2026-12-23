package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.logicielpourtous.site.features.identite.NumerosSociete;

/**
 * Acceptation sans transaction de test : deux acceptations simultanées (vrais threads) et annulation complète d'un
 * échec en cours de création. Les écritures sont réelles et nettoyées ensuite.
 */
@SpringBootTest
class DemandePartenariatAcceptationConcurrenceTest {

    @Autowired private DemandePartenariatService service;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private PartenaireReferentService referent;
    @MockitoSpyBean private PremierManagerService premierManager;

    private Long tenantPrincipal;
    private Long principal;
    private final List<String> sirens = new ArrayList<>();
    private final List<String> emails = new ArrayList<>();

    @BeforeEach
    void preparer() {
        String suffixe = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        tenantPrincipal = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES (?, ?) RETURNING id",
                Long.class, "Principal de test " + suffixe, "test_" + suffixe);
        String siren = siren();
        principal = jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type, proprietaire_tenant_id) "
                + "VALUES (?, ?, 'PARTENAIRE', ?) RETURNING id", Long.class, siren, "FRT" + siren, tenantPrincipal);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", principal);
        doReturn(principal).when(referent).partenaireDefaut();
        doReturn(true).when(referent).principalEstDesigne();
    }

    @AfterEach
    void nettoyer() {
        for (String email : emails) {
            jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN "
                    + "(SELECT a.id FROM appartenances a JOIN users u ON u.id = a.user_id WHERE u.email = ?)", email);
            jdbc.update("DELETE FROM appartenances WHERE user_id IN (SELECT id FROM users WHERE email = ?)", email);
            jdbc.update("DELETE FROM users_roles WHERE user_id IN (SELECT id FROM users WHERE email = ?)", email);
            jdbc.update("DELETE FROM users WHERE email = ?", email);
        }
        for (String siren : sirens) {
            jdbc.update("DELETE FROM demandes_partenariat WHERE siren = ?", siren);
            for (Long id : jdbc.queryForList("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren)) {
                Long tenant = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                        Long.class, id);
                jdbc.update("DELETE FROM liens_clients WHERE client_societe_id = ? OR partenaire_societe_id = ?", id, id);
                jdbc.update("DELETE FROM reglages_manager WHERE client_societe_id = ?", id);
                jdbc.update("DELETE FROM plafonds_client WHERE client_societe_id = ?", id);
                jdbc.update("DELETE FROM partenaires_etat WHERE societe_id = ?", id);
                jdbc.update("DELETE FROM societe_capacites WHERE societe_id = ?", id);
                jdbc.update("DELETE FROM appartenances WHERE societe_id = ?", id);
                jdbc.update("DELETE FROM societes_identites WHERE id = ?", id);
                if (tenant != null && !tenant.equals(tenantPrincipal)) {
                    String schema = jdbc.queryForObject("SELECT schema_name FROM tenants WHERE id = ?", String.class, tenant);
                    jdbc.update("DELETE FROM tenants WHERE id = ?", tenant);
                    jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
                }
            }
        }
        jdbc.update("DELETE FROM tenants WHERE id = ?", tenantPrincipal);
    }

    private String siren() {
        for (int n = 720000000 + (int) (Math.random() * 90000000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0
                    && jdbc.queryForObject("SELECT count(*) FROM demandes_partenariat WHERE siren = ?", Long.class, s) == 0) {
                sirens.add(s);
                return s;
            }
        }
    }

    private String email() {
        String e = "acceptation-" + UUID.randomUUID() + "@example.test";
        emails.add(e);
        return e;
    }

    private long compter(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private long schemas() {
        return compter("information_schema.schemata WHERE schema_name LIKE 'p\\_%'");
    }

    @Test
    void accepterDeuxFoisEnMemeTempsNeCreeQuUnPartenaire() throws Exception {
        String siren = siren();
        DemandePartenariat d = service.saisirParPrincipal(siren, "Maison Simultanee", email(), "Bob");
        long schemasAvant = schemas();
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> resultats = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<Boolean> tache = () -> {
                    depart.await();
                    try {
                        service.accepter(d.getId(), "admin");
                        return true;
                    }
                    catch (IllegalStateException e) {
                        return false;
                    }
                };
                resultats.add(pool.submit(tache));
            }
            depart.countDown();
            int reussites = 0;
            for (Future<Boolean> f : resultats) {
                if (f.get()) {
                    reussites++;
                }
            }
            assertThat(reussites).isEqualTo(1);
            assertThat(compter("societes_identites WHERE siren = '" + siren + "'")).isEqualTo(1L);
            assertThat(compter("tenants WHERE id IN (SELECT proprietaire_tenant_id FROM societes_identites "
                    + "WHERE siren = '" + siren + "')")).isEqualTo(1L);
            assertThat(schemas()).isEqualTo(schemasAvant + 1);
            assertThat(jdbc.queryForObject("SELECT statut FROM demandes_partenariat WHERE id = ?", String.class,
                    d.getId())).isEqualTo("ACCEPTEE");
        }
        finally {
            pool.shutdownNow();
        }
    }

    @Test
    void uneErreurDeCreationAnnuleToutEtLaDemandeResteEnAttente() {
        String siren = siren();
        DemandePartenariat d = service.saisirParPrincipal(siren, "Maison Echec", email(), "Bob");
        long tenants = compter("tenants");
        long societes = compter("societes_identites");
        long capacites = compter("societe_capacites");
        long liens = compter("liens_clients");
        long schemas = schemas();
        // Échec simulé APRÈS la création réelle du tenant, du schéma, de la société et de la capacité.
        doThrow(new DataIntegrityViolationException("simule")).when(premierManager).creer(any(), any(), any());

        assertThatThrownBy(() -> service.accepter(d.getId(), "admin")).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(compter("tenants")).isEqualTo(tenants);
        assertThat(compter("societes_identites")).isEqualTo(societes);
        assertThat(compter("societe_capacites")).isEqualTo(capacites);
        assertThat(compter("liens_clients")).isEqualTo(liens);
        assertThat(schemas()).isEqualTo(schemas);
        assertThat(jdbc.queryForObject("SELECT statut FROM demandes_partenariat WHERE id = ?", String.class, d.getId()))
                .isEqualTo("EN_ATTENTE");
    }

    @Test
    void uneErreurEnCoursDeConversionAnnuleToutEtLaDemandeResteEnAttente() {
        String sirenClient = siren();
        Long client = jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type, proprietaire_tenant_id) "
                + "VALUES (?, ?, 'CLIENT', ?) RETURNING id", Long.class, sirenClient, "FRT" + sirenClient, tenantPrincipal);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'CLIENT')", client);
        jdbc.update("INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine) VALUES (?, ?, 'PARTENAIRE')",
                client, principal);
        DemandePartenariat d = service.deposerParClient(client, email(), "Alice");
        long tenants = compter("tenants");
        long capacites = compter("societe_capacites");
        long schemas = schemas();
        doThrow(new DataIntegrityViolationException("simule")).when(premierManager).creer(any(), any(), any());

        assertThatThrownBy(() -> service.accepter(d.getId(), "admin")).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(compter("tenants")).isEqualTo(tenants);
        assertThat(compter("societe_capacites")).isEqualTo(capacites);
        assertThat(schemas()).isEqualTo(schemas);
        assertThat(jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?", Long.class,
                client)).isEqualTo(tenantPrincipal);
        assertThat(jdbc.queryForObject("SELECT statut FROM demandes_partenariat WHERE id = ?", String.class, d.getId()))
                .isEqualTo("EN_ATTENTE");
    }
}
