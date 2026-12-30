package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Deux retrogradations simultanees (sans transaction de test) : la societe garde toujours un gestionnaire. */
@SpringBootTest
class MembresSocieteConcurrenceTest {

    @Autowired private MembresSocieteService service;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private IdentiteContrat identite;
    @MockitoSpyBean private ManagersService managers;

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
        for (Long u : userIds) {
            jdbc.update("DELETE FROM users WHERE id = ?", u);
        }
        if (tenantId != null) {
            jdbc.update("DELETE FROM tenants WHERE id = ?", tenantId);
        }
    }

    @Test
    void deuxRetrogradationsConcurrentesNeLaissentJamaisZeroGestionnaire() throws Exception {
        tenantId = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES ('Test Tenant', ?) RETURNING id",
                Long.class, "test_tenant_" + UUID.randomUUID());
        societeId = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class,
                "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15), tenantId);
        Long a = utilisateur("a");
        Long b = utilisateur("b");
        Long appA = appartenance(a);
        Long appB = appartenance(b);
        // La session est celle de A ; un thread retrograde B, l'autre A lui-meme : une seule operation peut aboutir.
        when(identite.courante()).thenReturn(new IdentiteCourante(a, Set.of(), societeId, tenantId, "MASTER"));

        // Force le chevauchement : chaque operation attend (au plus 2 s), apres ses controles et avant d'ecrire, que l'autre en soit aussi la.
        // Avec le verrou de la societe la seconde ne peut pas arriver jusque-la : l'attente de la premiere expire.
        CountDownLatch rencontre = new CountDownLatch(2);
        doAnswer(inv -> {
            rencontre.countDown();
            rencontre.await(2, TimeUnit.SECONDS);
            if (!a.equals(inv.getArgument(0))) {
                // L'operation visant B laisse l'autre (qui vise A) ecrire d'abord : sans verrou de societe, elle
                // s'appuierait sur un etat perime ou A est encore gestionnaire.
                Thread.sleep(700);
            }
            return inv.callRealMethod();
        }).when(managers).retrograderManager(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong());
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> resultats = new ArrayList<>();
            for (Long cible : List.of(appB, appA)) {
                Callable<Boolean> tache = () -> {
                    depart.await();
                    try {
                        service.retrograder(cible);
                        return true;
                    }
                    catch (DernierManagerException | AccesMembresRefuseException e) {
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
            assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances ap JOIN appartenances_roles ar "
                    + "ON ar.appartenance_id = ap.id JOIN roles r ON r.id = ar.role_id "
                    + "WHERE ap.societe_id = ? AND r.name = 'ROLE_GESTIONNAIRE'", Long.class, societeId)).isEqualTo(1);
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
