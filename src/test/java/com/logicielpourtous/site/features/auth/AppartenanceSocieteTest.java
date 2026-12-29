package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.logicielpourtous.site.features.auth.InscriptionSocieteService.DemandeClient;
import com.logicielpourtous.site.features.auth.InscriptionSocieteService.ResultatInscription;
import com.logicielpourtous.site.features.clients.DroitsService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Toute appartenance creee a l'inscription porte sa societe du registre, avec les roles de societe (prefixes,
 * de type CLIENT). Sans {@code @Transactional} : le service ouvre ses propres transactions.
 */
@SpringBootTest
class AppartenanceSocieteTest {

    private static final String DROIT = "TEST_APPARTENANCE_SOCIETE";

    @Autowired private InscriptionSocieteService service;
    @Autowired private SocieteIdentiteRepository identites;
    @Autowired private UserRepository userRepository;
    @Autowired private AppartenanceRepository appartenanceRepository;
    @Autowired private DroitsService droits;
    @Autowired private com.logicielpourtous.site.features.portal.PortalUserService portalUserService;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private JdbcTemplate jdbc;

    private Long tenantDuTest;
    private final List<String> emails = new ArrayList<>();
    private final List<String> sirens = new ArrayList<>();
    private final List<Long> societes = new ArrayList<>();

    @BeforeEach
    void tenantDisponible() {
        if (tenantRepository.count() == 0) {
            Tenant tenant = new Tenant();
            tenant.setName("Tenant appartenance test");
            tenant.setSchemaName("test_appartenance_" + UUID.randomUUID());
            tenantDuTest = tenantRepository.save(tenant).getId();
        }
    }

    private String nouveauSiren() {
        while (true) {
            String base = String.format("%08d", ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999));
            for (int cle = 0; cle <= 9; cle++) {
                String siren = base + cle;
                if (NumerosSociete.sirenValide(siren) && !siren.startsWith("356000000")) {
                    sirens.add(siren);
                    return siren;
                }
            }
        }
    }

    private User inscrire() {
        String siren = nouveauSiren();
        String email = "appartenance-" + UUID.randomUUID() + "@example.com";
        emails.add(email);
        ResultatInscription r = service.inscrireClient(new DemandeClient("Societe Appartenance", "Alice Martin", email,
                "MotDePasse!1", siren, null, NumerosSociete.tvaFrancaise(siren)));
        assertThat(r).isInstanceOf(ResultatInscription.Creee.class);
        return userRepository.findByEmailWithRoles(email).orElseThrow();
    }

    @Test
    void inscriptionAutonome_appartenancePorteLaSocieteDuRegistreEtLeRoleGestionnaireDeSociete() {
        User user = inscrire();
        SocieteIdentite societe = identites.findByFicheTypeAndFicheId("customers", user.getCustomerId()).get(0);
        societes.add(societe.getId());

        List<Appartenance> appartenances = appartenanceRepository.findByUserIdOrderById(user.getId());
        assertThat(appartenances).hasSize(1);
        Appartenance a = appartenances.get(0);
        assertThat(a.getSocieteId()).isEqualTo(societe.getId());
        assertThat(a.getCustomerId()).isEqualTo(user.getCustomerId());
        assertThat(a.getRoles()).extracting(Role::getName).containsExactly("ROLE_GESTIONNAIRE");
        assertThat(a.getRoles()).extracting(Role::getType).containsOnly("CLIENT");
    }

    @Test
    void inscriptionAutonome_neCreeAucunRoleSansPrefixe() {
        User user = inscrire();
        societes.add(identites.findByFicheTypeAndFicheId("customers", user.getCustomerId()).get(0).getId());

        assertThat(user.getRoles()).extracting(Role::getName).containsExactly("ROLE_GESTIONNAIRE");
        assertThat(user.getRoles()).extracting(Role::getType).containsOnly("CLIENT");
    }

    @Test
    void inscriptionAutonome_ledroitDuModeleVaAuNouveauGestionnaire() {
        User user = inscrire();
        Long societeId = identites.findByFicheTypeAndFicheId("customers", user.getCustomerId()).get(0).getId();
        societes.add(societeId);
        assertThat(droits.autorise(user.getId(), societeId, DROIT)).isFalse();

        droits.fixerPlafond(societeId, Set.of(DROIT));
        droits.accorderAuRole(societeId, "ROLE_GESTIONNAIRE", Set.of(DROIT));

        assertThat(droits.autorise(user.getId(), societeId, DROIT)).isTrue();
    }

    @Test
    void lAppartenanceDeLaFicheAvecSaSocieteResteGerableDepuisLesEcransClients() {
        User user = inscrire();
        societes.add(identites.findByFicheTypeAndFicheId("customers", user.getCustomerId()).get(0).getId());

        assertThat(portalUserService.gerableDepuisLesEcransClients(user, user.getCustomerId())).isTrue();
    }

    @AfterEach
    void nettoyer() {
        for (Long societeId : societes) {
            jdbc.update("DELETE FROM reglages_manager WHERE client_societe_id = ?", societeId);
            jdbc.update("DELETE FROM plafonds_client WHERE client_societe_id = ?", societeId);
        }
        for (String email : emails) {
            for (Long userId : jdbc.queryForList("SELECT id FROM users WHERE email = ?", Long.class, email)) {
                jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN "
                        + "(SELECT id FROM appartenances WHERE user_id = ?)", userId);
                jdbc.update("DELETE FROM appartenances WHERE user_id = ?", userId);
                jdbc.update("DELETE FROM users_roles WHERE user_id = ?", userId);
                jdbc.update("UPDATE contacts SET userid = NULL WHERE userid = ?", userId);
                jdbc.update("DELETE FROM users WHERE id = ?", userId);
            }
        }
        for (String siren : sirens) {
            for (Long customerId : jdbc.queryForList("SELECT id FROM customers WHERE siren = ?", Long.class, siren)) {
                jdbc.update("DELETE FROM contacts WHERE customer_id = ?", customerId);
                jdbc.update("DELETE FROM sites WHERE customer_id = ?", customerId);
                jdbc.update("DELETE FROM customers WHERE id = ?", customerId);
            }
            jdbc.update("DELETE FROM societes_identites WHERE siren = ?", siren);
        }
        if (tenantDuTest != null) {
            jdbc.update("DELETE FROM tenants WHERE id = ?", tenantDuTest);
        }
    }
}
