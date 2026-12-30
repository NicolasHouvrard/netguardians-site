package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.logicielpourtous.site.features.clients.InvitationsSocieteService.ResultatAcceptation;
import com.logicielpourtous.site.features.licence.LicenceCles;

/**
 * Acceptation d'une invitation SANS transaction de test : la transaction de l'acceptation est la vraie (retour arriere
 * complet si l'ajout echoue, un seul gagnant si deux acceptations arrivent ensemble).
 */
@SpringBootTest
class InvitationAcceptationTest {

    @Autowired private InvitationsSocieteService service;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private ManagersService managers;
    @MockitoSpyBean private com.logicielpourtous.site.features.commun.CreationIdentiteInvitee creationIdentite;

    private Long tenantId;
    private Long societeId;
    private Long gestionnaireId;
    private final List<Long> userIds = new ArrayList<>();

    @BeforeEach
    void preparer() {
        tenantId = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES ('Test Tenant', ?) RETURNING id",
                Long.class, "test_tenant_" + UUID.randomUUID());
        societeId = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class,
                "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15), tenantId);
        gestionnaireId = utilisateur("g");
        Long app = jdbc.queryForObject("INSERT INTO appartenances (user_id, tenant_id, societe_id, cree_a) "
                + "VALUES (?, ?, ?, now()) RETURNING id", Long.class, gestionnaireId, tenantId, societeId);
        jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) "
                + "SELECT ?, id FROM roles WHERE name = 'ROLE_GESTIONNAIRE'", app);
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("DELETE FROM invitation_societe WHERE societe_id = ?", societeId);
        jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN "
                + "(SELECT id FROM appartenances WHERE societe_id = ?)", societeId);
        jdbc.update("DELETE FROM appartenances WHERE societe_id = ?", societeId);
        jdbc.update("DELETE FROM societes_identites WHERE id = ?", societeId);
        for (Long u : userIds) {
            jdbc.update("DELETE FROM users WHERE id = ?", u);
        }
        jdbc.update("DELETE FROM tenants WHERE id = ?", tenantId);
    }

    @Test
    void unEchecDeLAjoutAnnuleToutEtLeJetonResteUtilisable() {
        Long invite = utilisateur("i");
        String email = emailDe(invite);
        String jeton = invitation(email, "ROLE_CLIENT");
        doThrow(new IllegalStateException("echec simule")).when(managers).ajouterUtilisateur(anyLong(), anyLong(), any(), anyLong());

        assertThat(service.accepter(jeton, email)).isEqualTo(ResultatAcceptation.INTROUVABLE);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances WHERE user_id = ?", Long.class, invite))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT etat FROM invitation_societe WHERE email = ? AND societe_id = ?",
                String.class, email, societeId)).isEqualTo("EN_ATTENTE");
        assertThat(jdbc.queryForObject("SELECT jeton_hash FROM invitation_societe WHERE email = ? AND societe_id = ?",
                String.class, email, societeId)).isEqualTo(LicenceCles.hash(jeton));
    }

    @Test
    void uneInvitationCollaborateurNeDevientJamaisGestionnaireMemeSiLaSocieteEstVide() {
        // Plus aucun membre : le service d'ajout ferait du premier arrivant un gestionnaire ; l'acceptation l'annule.
        jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN "
                + "(SELECT id FROM appartenances WHERE societe_id = ?)", societeId);
        jdbc.update("DELETE FROM appartenances WHERE societe_id = ?", societeId);
        Long invite = utilisateur("i");
        String email = emailDe(invite);
        String jeton = invitation(email, "ROLE_CLIENT");

        assertThat(service.accepter(jeton, email)).isEqualTo(ResultatAcceptation.INTROUVABLE);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances WHERE user_id = ?", Long.class, invite))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT etat FROM invitation_societe WHERE email = ? AND societe_id = ?",
                String.class, email, societeId)).isEqualTo("EN_ATTENTE");
    }

    @Test
    void deuxAcceptationsSimultaneesNeCreentQuUnMembre() throws Exception {
        Long invite = utilisateur("i");
        String email = emailDe(invite);
        String jeton = invitation(email, "ROLE_CLIENT");
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        int acceptees = 0;
        try {
            List<Future<ResultatAcceptation>> resultats = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                resultats.add(pool.submit(() -> {
                    depart.await();
                    return service.accepter(jeton, email);
                }));
            }
            depart.countDown();
            for (Future<ResultatAcceptation> f : resultats) {
                if (f.get() == ResultatAcceptation.ACCEPTEE) {
                    acceptees++;
                }
            }
        }
        finally {
            pool.shutdownNow();
        }
        assertThat(acceptees).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances WHERE user_id = ? AND societe_id = ?",
                Long.class, invite, societeId)).isEqualTo(1);
    }

    @Test
    void consulterNeRenvoieQueLInvitationDeLAdresseDeLaSession() {
        Long invite = utilisateur("i");
        String email = emailDe(invite);
        String jeton = invitation(email, "ROLE_GESTIONNAIRE");

        assertThat(service.consulter(jeton, email.toUpperCase())).isPresent();
        assertThat(service.consulter(jeton, "autre@exemple.test")).isEmpty();
        assertThat(service.consulter(jeton, null)).isEmpty();
        assertThat(service.consulter(null, email)).isEmpty();
        assertThat(service.consulter("x", email)).isEmpty();
    }

    @Test
    void deuxAcceptationsSimultaneesVersDeuxSocietesLaissentUneFicheCoherente() throws Exception {
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 111 WHERE id = ?", societeId);
        Long societe2 = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id, "
                + "fiche_type, fiche_id) VALUES (?, 'CLIENT', ?, 'customers', 222) RETURNING id", Long.class,
                "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15), tenantId);
        try {
            Long g2 = utilisateur("g2");
            Long app = jdbc.queryForObject("INSERT INTO appartenances (user_id, tenant_id, societe_id, cree_a) "
                    + "VALUES (?, ?, ?, now()) RETURNING id", Long.class, g2, tenantId, societe2);
            jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) "
                    + "SELECT ?, id FROM roles WHERE name = 'ROLE_GESTIONNAIRE'", app);
            Long invite = utilisateur("i");
            String email = emailDe(invite);
            String j1 = invitation(email, "ROLE_CLIENT");
            String j2 = jdbcInvitation(societe2, g2, email);
            CountDownLatch depart = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<ResultatAcceptation> f1 = pool.submit(() -> { depart.await(); return service.accepter(j1, email); });
                Future<ResultatAcceptation> f2 = pool.submit(() -> { depart.await(); return service.accepter(j2, email); });
                depart.countDown();
                assertThat(f1.get()).isEqualTo(ResultatAcceptation.ACCEPTEE);
                assertThat(f2.get()).isEqualTo(ResultatAcceptation.ACCEPTEE);
            }
            finally {
                pool.shutdownNow();
            }
            // La fiche reste celle de la PREMIERE appartenance creee ; chaque appartenance a la fiche de sa societe.
            Long premiere = jdbc.queryForObject("SELECT customer_id FROM appartenances WHERE user_id = ? ORDER BY id LIMIT 1",
                    Long.class, invite);
            assertThat(jdbc.queryForObject("SELECT customer_id FROM users WHERE id = ?", Long.class, invite))
                    .isEqualTo(premiere);
            assertThat(jdbc.queryForObject("SELECT customer_id FROM appartenances WHERE user_id = ? AND societe_id = ?",
                    Long.class, invite, societeId)).isEqualTo(111L);
            assertThat(jdbc.queryForObject("SELECT customer_id FROM appartenances WHERE user_id = ? AND societe_id = ?",
                    Long.class, invite, societe2)).isEqualTo(222L);
        }
        finally {
            jdbc.update("DELETE FROM invitation_societe WHERE societe_id = ?", societe2);
            jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN "
                    + "(SELECT id FROM appartenances WHERE societe_id = ?)", societe2);
            jdbc.update("DELETE FROM appartenances WHERE societe_id = ?", societe2);
            jdbc.update("DELETE FROM societes_identites WHERE id = ?", societe2);
        }
    }

    private String jdbcInvitation(Long societe, Long inviteur, String email) {
        String jeton = LicenceCles.generate();
        jdbc.update("INSERT INTO invitation_societe (societe_id, tenant_id, email, nom, role, invite_par_user_id, "
                + "jeton_hash, etat, expire_a, cree_a) VALUES (?, ?, ?, 'Invite', 'ROLE_CLIENT', ?, ?, 'EN_ATTENTE', ?, now())",
                societe, tenantId, email, inviteur, LicenceCles.hash(jeton),
                java.sql.Timestamp.from(Instant.now().plus(Duration.ofDays(7))));
        return jeton;
    }

    @Test
    void uneErreurTechniqueDonneLeMemeRefusNeutreQuePartout() {
        Long invite = utilisateur("i");
        String email = emailDe(invite);
        String jeton = invitation(email, "ROLE_CLIENT");
        doThrow(new IllegalStateException("panne simulee")).when(creationIdentite).eligible(org.mockito.ArgumentMatchers.anyString());

        assertThat(service.consulter(jeton, email)).isEmpty();
        assertThat(service.refuser(jeton, email)).isFalse();
        assertThat(service.accepter(jeton, email)).isEqualTo(ResultatAcceptation.INTROUVABLE);
        assertThat(jdbc.queryForObject("SELECT etat FROM invitation_societe WHERE email = ? AND societe_id = ?",
                String.class, email, societeId)).isEqualTo("EN_ATTENTE");
    }

    // ---- utilitaires ----

    private Long utilisateur(String prefixe) {
        Long id = jdbc.queryForObject("INSERT INTO users (email, password, full_name, active, tenant_id, email_verified_at) "
                + "VALUES (?, 'x', 'Nom', true, ?, now()) RETURNING id", Long.class,
                prefixe + "-" + UUID.randomUUID() + "@exemple.test", tenantId);
        userIds.add(id);
        return id;
    }

    private String emailDe(Long userId) {
        return jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    }

    private String invitation(String email, String role) {
        String jeton = LicenceCles.generate();
        jdbc.update("INSERT INTO invitation_societe (societe_id, tenant_id, email, nom, role, invite_par_user_id, "
                + "jeton_hash, etat, expire_a, cree_a) VALUES (?, ?, ?, 'Invite', ?, ?, ?, 'EN_ATTENTE', ?, now())",
                societeId, tenantId, email, role, gestionnaireId, LicenceCles.hash(jeton),
                java.sql.Timestamp.from(Instant.now().plus(Duration.ofDays(7))));
        return jeton;
    }
}
