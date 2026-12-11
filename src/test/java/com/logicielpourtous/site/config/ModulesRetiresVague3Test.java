package com.logicielpourtous.site.config;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.licence.SecondaryServer;
import com.logicielpourtous.site.features.licence.SecondaryServerRepository;
import com.logicielpourtous.site.features.licence.SyncApiKeys;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

/**
 * Routes des modules retirés en vague 3 : absentes ou fermées, routes voisines du socle intactes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ModulesRetiresVague3Test {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private SecondaryServerRepository secondaryServerRepository;

    private CustomUserDetails compte(String role) {
        Tenant tenant = new Tenant();
        tenant.setName("Tenant modules retirés");
        tenant.setSchemaName("test_modules_retires_v3_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("modules-retires-v3-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test " + role);
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role("ROLE_" + role, role, "ESN")));
        return new CustomUserDetails(user);
    }

    @Test
    void synchronisation_des_tickets_retiree() throws Exception {
        String cle = SyncApiKeys.generate();
        SecondaryServer serveur = new SecondaryServer();
        serveur.setNom("Serveur actif test vague 3");
        serveur.setRole(ServerRole.CLIENT);
        serveur.setApiKeyHash(SyncApiKeys.hash(cle));
        serveur.setStatut(SecondaryServer.SecondaryServerStatut.ACTIF);
        secondaryServerRepository.saveAndFlush(serveur);

        mockMvc.perform(post("/api/sync/events")
                        .header("X-Sync-Api-Key", cle)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void enrolement_intact() throws Exception {
        mockMvc.perform(post("/api/sync/enroll")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enrollmentCode\":\"code-inconnu-vague-3\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void routes_voisines_du_socle_intactes() throws Exception {
        mockMvc.perform(get("/intra/customers").with(user(compte("ADMIN"))))
                .andExpect(status().isOk());
    }
}
