package com.logicielpourtous.site.config;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

/**
 * Routes des modules retirés en vague 2 : absentes, routes voisines du socle intactes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ModulesRetiresVague2Test {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;

    private CustomUserDetails compte(String role) {
        Tenant tenant = new Tenant();
        tenant.setName("Tenant modules retirés");
        tenant.setSchemaName("test_modules_retires_v2_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("modules-retires-v2-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test " + role);
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role("ROLE_" + role, role, "ESN")));
        return new CustomUserDetails(user);
    }

    @Test
    void routage_des_tickets_retire() throws Exception {
        mockMvc.perform(get("/intra/tickets/routing").with(user(compte("ADMIN"))))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void liste_des_tickets_sans_regles_de_routage() throws Exception {
        mockMvc.perform(get("/intra/tickets").with(user(compte("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/intra/tickets/routing"))));
    }

    @Test
    void crm_retire() throws Exception {
        for (String chemin : new String[] {"/intra/prospects", "/intra/pipeline", "/intra/quotes"}) {
            mockMvc.perform(get(chemin).with(user(compte("ADMIN"))))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void fiches_clients_et_equipes_intactes() throws Exception {
        mockMvc.perform(get("/intra/customers").with(user(compte("ADMIN"))))
                .andExpect(status().isOk());
        mockMvc.perform(get("/intra/teams").with(user(compte("ADMIN"))))
                .andExpect(status().isOk());
    }
}
