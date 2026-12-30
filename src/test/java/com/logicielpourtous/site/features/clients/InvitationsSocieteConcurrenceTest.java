package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.logicielpourtous.site.features.clients.InvitationsSocieteService.RoleInvite;
import com.logicielpourtous.site.features.commun.CreationIdentiteInvitee;
import com.logicielpourtous.site.features.mail.EnvoiMailSysteme;
import com.logicielpourtous.site.features.mail.MailTemplateService;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Sans transaction de test : invitations simultanees, et aucun appel externe pendant que le verrou de societe est tenu. */
@SpringBootTest
class InvitationsSocieteConcurrenceTest {

    @Autowired private InvitationsSocieteService service;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private IdentiteContrat identite;
    @MockitoBean private EnvoiMailSysteme envoi;
    @MockitoBean private CreationIdentiteInvitee creationIdentite;

    private Long tenantId;
    private Long societeId;
    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void nettoyer() {
        if (societeId != null) {
            jdbc.update("DELETE FROM invitation_societe WHERE societe_id = ?", societeId);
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

    private Long preparer() {
        tenantId = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES ('Test Tenant', ?) RETURNING id",
                Long.class, "test_tenant_" + UUID.randomUUID());
        societeId = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class,
                "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15), tenantId);
        Long g = jdbc.queryForObject("INSERT INTO users (email, password, full_name, active, tenant_id) "
                + "VALUES (?, 'x', 'Gestionnaire', true, ?) RETURNING id", Long.class,
                "g-" + UUID.randomUUID() + "@logicielpourtous.com", tenantId);
        userIds.add(g);
        Long app = jdbc.queryForObject("INSERT INTO appartenances (user_id, tenant_id, societe_id, cree_a) "
                + "VALUES (?, ?, ?, now()) RETURNING id", Long.class, g, tenantId, societeId);
        jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) "
                + "SELECT ?, id FROM roles WHERE name = 'ROLE_GESTIONNAIRE'", app);
        when(identite.courante()).thenReturn(new IdentiteCourante(g, Set.of(), societeId, tenantId, "MASTER"));
        when(creationIdentite.assurer(anyString(), any())).thenReturn(true);
        when(creationIdentite.eligible(anyString())).thenReturn(true);
        when(envoi.envoyer(anyString(), any(MailTemplateService.RenderedMail.class))).thenReturn(true);
        return g;
    }

    @Test
    void deuxInvitationsSimultaneesVersLaMemeAdresseNeLaissentQuUneEnAttente() throws Exception {
        preparer();
        String mail = "double-" + UUID.randomUUID() + "@exemple.test";
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Object>> resultats = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                resultats.add(pool.submit(() -> {
                    depart.await();
                    return service.inviter(mail, "A", RoleInvite.COLLABORATEUR);
                }));
            }
            depart.countDown();
            for (Future<Object> f : resultats) {
                assertThat(f.get()).isEqualTo(InvitationsSocieteService.ResultatInvitation.NEUTRE);
            }
        }
        finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invitation_societe WHERE societe_id = ? AND etat = 'EN_ATTENTE'",
                Long.class, societeId)).isEqualTo(1);
    }

    @Test
    void ni_lIdentite_ni_lEnvoi_ne_sont_appeles_pendant_que_le_verrou_de_societe_est_tenu() {
        preparer();
        AtomicInteger appels = new AtomicInteger();
        AtomicInteger verrouLibre = new AtomicInteger();
        Runnable sonde = () -> {
            appels.incrementAndGet();
            // Autre connexion : le verrou de la ligne de la societe doit pouvoir etre pris sans attente.
            try {
                jdbc.query("SELECT id FROM societes_identites WHERE id = ? FOR UPDATE NOWAIT", (rs, i) -> rs.getLong(1),
                        societeId);
                verrouLibre.incrementAndGet();
            }
            catch (RuntimeException e) {
                // verrou tenu : pas de comptage
            }
        };
        when(creationIdentite.assurer(anyString(), any())).thenAnswer(inv -> {
            sonde.run();
            return true;
        });
        when(envoi.envoyer(anyString(), any(MailTemplateService.RenderedMail.class))).thenAnswer(inv -> {
            sonde.run();
            return true;
        });

        service.inviter("verrou-" + UUID.randomUUID() + "@exemple.test", "A", RoleInvite.COLLABORATEUR);

        assertThat(appels.get()).isEqualTo(2);
        assertThat(verrouLibre.get()).isEqualTo(2);
    }
}
