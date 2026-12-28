package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat.Issue;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Atomicité de la conversion : sans transaction de test, une panne en fin de conversion (après création du tenant, de la
 * capacité et des droits) annule tout pour de vrai. Les écritures du montage sont réelles et nettoyées ensuite.
 */
@SpringBootTest
@TestPropertySource(properties = "app.role=MASTER")
class ConversionPartenaireContratAtomiciteTest {

    @Autowired ConversionPartenaireContrat contrat;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean IdentiteContrat identite;
    @MockitoSpyBean CreationPartenaireService creation;

    private Long tenant;
    private Long parent;
    private Long client;
    private Long userId;
    private final List<String> sirens = new ArrayList<>();
    private String emailParent;
    private String emailClient;
    private Long userClient;

    @BeforeEach
    void preparer() {
        String suffixe = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        tenant = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES (?, ?) RETURNING id", Long.class,
                "Parent de test " + suffixe, "test_" + suffixe);
        parent = societe();
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", parent);
        jdbc.update("INSERT INTO plafonds_client (client_societe_id, droit) VALUES (?, 'partenaires.creer')", parent);
        jdbc.update("INSERT INTO reglages_manager (client_societe_id, role_nom, droit) VALUES (?, ?, 'partenaires.creer')",
                parent, ManagersService.ROLE_MANAGER_PARTENAIRE);
        emailParent = "atomicite-" + UUID.randomUUID() + "@example.test";
        userId = jdbc.queryForObject("INSERT INTO users (email, full_name, password, tenant_id, active) "
                + "VALUES (?, 'Parent', '$2a$10$hashquelconquepourletest', ?, true) RETURNING id", Long.class, emailParent,
                tenant);
        jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?)", userId, tenant, parent);
        jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) SELECT a.id, r.id FROM appartenances a, "
                + "roles r WHERE a.user_id = ? AND a.societe_id = ? AND r.name = ?", userId, parent,
                ManagersService.ROLE_MANAGER_PARTENAIRE);
        client = societe();
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'CLIENT')", client);
        jdbc.update("INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine) VALUES (?, ?, 'PARTENAIRE')",
                client, parent);
        // Contact désigné : membre existant et actif de la société cliente (jamais de création de compte).
        emailClient = "atomicite-fils-" + UUID.randomUUID() + "@example.test";
        userClient = jdbc.queryForObject("INSERT INTO users (email, full_name, password, tenant_id, active) "
                + "VALUES (?, 'Client', '$2a$10$hashquelconquepourletest', ?, true) RETURNING id", Long.class, emailClient,
                tenant);
        jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?)", userClient, tenant, client);
        when(identite.courante()).thenReturn(new IdentiteCourante(userId, Set.of(), parent, tenant, "MASTER"));
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN (SELECT id FROM appartenances WHERE user_id = ?)",
                userId);
        jdbc.update("DELETE FROM appartenances WHERE user_id IN (?, ?)", userId, userClient);
        jdbc.update("DELETE FROM users WHERE id IN (?, ?)", userId, userClient);
        for (Long id : List.of(client, parent)) {
            jdbc.update("DELETE FROM liens_clients WHERE client_societe_id = ? OR partenaire_societe_id = ?", id, id);
            jdbc.update("DELETE FROM reglages_manager WHERE client_societe_id = ?", id);
            jdbc.update("DELETE FROM plafonds_client WHERE client_societe_id = ?", id);
            jdbc.update("DELETE FROM partenaires_etat WHERE societe_id = ?", id);
            jdbc.update("DELETE FROM societe_capacites WHERE societe_id = ?", id);
            jdbc.update("DELETE FROM appartenances WHERE societe_id = ?", id);
            jdbc.update("DELETE FROM societes_identites WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM tenants WHERE id = ?", tenant);
    }

    private Long societe() {
        for (int n = 760000000 + (int) (Math.random() * 90000000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0) {
                return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type, proprietaire_tenant_id) "
                        + "VALUES (?, ?, 'CLIENT', ?) RETURNING id", Long.class, s, "FRT" + s, tenant);
            }
        }
    }

    private long compter(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    @Test
    void uneErreurAuMilieuDeLaConversionNEcritRien() {
        String mail = emailClient;
        long tenants = compter("tenants");
        long users = compter("users");
        doThrow(new IllegalStateException("panne simulée")).when(creation).initialiserEtat(any());

        assertThat(contrat.convertir(client, mail, "Alice", "Fils SARL").issue()).isEqualTo(Issue.REFUSE);

        assertThat(compter("tenants")).isEqualTo(tenants);
        assertThat(compter("users")).isEqualTo(users);
        assertThat(compter("societe_capacites WHERE societe_id = " + client + " AND capacite = 'PARTENAIRE'")).isZero();
        assertThat(compter("plafonds_client WHERE client_societe_id = " + client)).isZero();
        assertThat(compter("reglages_manager WHERE client_societe_id = " + client)).isZero();
        assertThat(jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?", Long.class,
                client)).isEqualTo(tenant);
    }

    @Test
    void uneErreurInattendueNeJournalisePasSonMessage() {
        String mail = emailClient;
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory
                .getLogger(ConversionPartenaireContratImpl.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        doThrow(new RuntimeException("échec pour " + mail)).when(creation).initialiserEtat(any());
        try {
            assertThat(contrat.convertir(client, mail, "Alice", "Fils SARL").issue()).isEqualTo(Issue.REFUSE);
        }
        finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).isNotEmpty();
        assertThat(appender.list).allSatisfy(e -> assertThat(e.getFormattedMessage()).doesNotContain(mail));
        assertThat(appender.list).anySatisfy(e -> assertThat(e.getFormattedMessage()).contains("RuntimeException"));
    }

    @Test
    void sansLaPanneLaMemeConversionAboutit() {
        String mail = emailClient;
        long tenants = compter("tenants");

        assertThat(contrat.convertir(client, mail, "Alice", "Fils SARL").issue()).isEqualTo(Issue.CONVERTI);

        assertThat(compter("tenants")).isEqualTo(tenants + 1);
        // Nettoyage des écritures réelles de la conversion.
        Long fils = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?", Long.class,
                client);
        String schema = jdbc.queryForObject("SELECT schema_name FROM tenants WHERE id = ?", String.class, fils);
        jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN (SELECT id FROM appartenances WHERE user_id IN "
                + "(SELECT id FROM users WHERE email = ?))", mail);
        jdbc.update("DELETE FROM appartenances WHERE user_id IN (SELECT id FROM users WHERE email = ?)", mail);
        jdbc.update("DELETE FROM users_roles WHERE user_id IN (SELECT id FROM users WHERE email = ?)", mail);
        jdbc.update("DELETE FROM users WHERE email = ?", mail);
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenant, client);
        jdbc.update("DELETE FROM tenants WHERE id = ?", fils);
        jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }

}
