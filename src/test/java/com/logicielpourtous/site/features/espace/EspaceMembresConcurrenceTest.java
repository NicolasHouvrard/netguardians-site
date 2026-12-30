package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Deux actions simultanees sur l'ecran (sans transaction de test) : la societe garde un gestionnaire et la
 * redirection correspond a l'action qui a reellement abouti.
 */
@SpringBootTest
@AutoConfigureMockMvc
class EspaceMembresConcurrenceTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private IdentiteContrat identite;

    private Long tenantId;
    private Long societeId;
    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void nettoyer() {
        if (societeId != null) {
            jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN "
                    + "(SELECT id FROM appartenances WHERE societe_id = ?)", societeId);
            jdbc.update("DELETE FROM appartenances WHERE societe_id = ?", societeId);
            jdbc.update("DELETE FROM societes_identites WHERE id = ?", societeId);
        }
        userIds.forEach(u -> jdbc.update("DELETE FROM users WHERE id = ?", u));
        if (tenantId != null) {
            jdbc.update("DELETE FROM tenants WHERE id = ?", tenantId);
        }
    }

    @Test
    void autoRetrogradationEtRetrogradationDeLAutreSimultanees() throws Exception {
        tenantId = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES ('Test Tenant', ?) RETURNING id",
                Long.class, "test_tenant_" + UUID.randomUUID());
        societeId = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class,
                "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15), tenantId);
        Long a = utilisateur("a");
        Long b = utilisateur("b");
        Long appA = appartenance(a);
        Long appB = appartenance(b);
        IdentiteCourante moi = new IdentiteCourante(a, Set.of(), societeId, tenantId, "MASTER");
        // Rendez-vous des deux requetes a la lecture de l'identite, donc AVANT le verrou de la societe : elles se
        // chevauchent reellement, et le verrou serialise ensuite les ecritures.
        CountDownLatch rencontre = new CountDownLatch(2);
        AtomicInteger arrivees = new AtomicInteger();
        when(identite.courante()).thenAnswer(inv -> {
            if (arrivees.incrementAndGet() <= 2) {
                rencontre.countDown();
                rencontre.await(5, TimeUnit.SECONDS);
            }
            return moi;
        });
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Long> cibles = List.of(appB, appA);
            List<Future<String>> redirections = new ArrayList<>();
            for (Long cible : cibles) {
                redirections.add(pool.submit(() -> {
                    depart.await();
                    return mockMvc.perform(post("/espace/membres/{id}/retrograder", cible)
                            .with(user("x").roles("GESTIONNAIRE")).with(csrf())).andReturn().getResponse()
                            .getRedirectedUrl();
                }));
            }
            depart.countDown();
            String versB = redirections.get(0).get(); // action visant l'autre membre : jamais hors de l'ecran
            String versSoi = redirections.get(1).get();
            assertThat(versB).isEqualTo("/espace/membres");
            long gestionnaires = jdbc.queryForObject("SELECT count(*) FROM appartenances ap JOIN appartenances_roles ar "
                    + "ON ar.appartenance_id = ap.id JOIN roles r ON r.id = ar.role_id "
                    + "WHERE ap.societe_id = ? AND r.name = 'ROLE_GESTIONNAIRE'", Long.class, societeId);
            assertThat(gestionnaires).isEqualTo(1);
            boolean aEstEncoreGestionnaire = jdbc.queryForObject("SELECT count(*) FROM appartenances_roles "
                    + "WHERE appartenance_id = ? AND role_id = (SELECT id FROM roles WHERE name = 'ROLE_GESTIONNAIRE')",
                    Long.class, appA) == 1;
            // L'auto-retrogradation n'envoie hors de l'ecran que si elle a abouti.
            assertThat(rencontre.getCount()).as("les deux requetes se sont chevauchees").isZero();
            assertThat(versSoi).isEqualTo(aEstEncoreGestionnaire ? "/espace/membres" : "/espace");
        }
        finally {
            pool.shutdownNow();
        }
    }

    private Long utilisateur(String prefixe) {
        Long id = jdbc.queryForObject("INSERT INTO users (email, password, full_name, active, tenant_id) "
                + "VALUES (?, 'x', ?, true, ?) RETURNING id", Long.class,
                prefixe + "-" + UUID.randomUUID() + "@logicielpourtous.com", "Nom " + prefixe, tenantId);
        userIds.add(id);
        return id;
    }

    private Long appartenance(Long userId) {
        Long id = jdbc.queryForObject("INSERT INTO appartenances (user_id, tenant_id, societe_id, cree_a) "
                + "VALUES (?, ?, ?, now()) RETURNING id", Long.class, userId, tenantId, societeId);
        jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) "
                + "SELECT ?, id FROM roles WHERE name = 'ROLE_GESTIONNAIRE'", id);
        return id;
    }
}
