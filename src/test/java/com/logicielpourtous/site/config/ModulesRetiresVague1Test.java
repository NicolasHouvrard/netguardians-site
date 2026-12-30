package com.logicielpourtous.site.config;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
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
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Routes des modules retirés en vague 1 : absentes (404), routes voisines du socle intactes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ModulesRetiresVague1Test {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;

    private CustomUserDetails compte(String role) {
        Tenant tenant = new Tenant();
        tenant.setName("Tenant modules retirés");
        tenant.setSchemaName("test_modules_retires_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("modules-retires-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test " + role);
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role("ROLE_" + role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }

    @Test
    void blog_et_campagnes_retires() throws Exception {
        CustomUserDetails admin = compte("ADMIN");
        mockMvc.perform(get("/intra/blog").with(user(admin))).andExpect(status().isNotFound());
        mockMvc.perform(get("/intra/campaigns").with(user(admin))).andExpect(status().isNotFound());
    }

    @Test
    void reseaux_sociaux_retires() throws Exception {
        CustomUserDetails admin = compte("ADMIN");
        mockMvc.perform(get("/intra/social").with(user(admin))).andExpect(status().isNotFound());
        mockMvc.perform(get("/intra/social/posts").with(user(admin))).andExpect(status().isNotFound());
    }

    @Test
    void stock_et_tableau_commercial_retires() throws Exception {
        CustomUserDetails admin = compte("ADMIN");
        mockMvc.perform(get("/intra/stock").with(user(admin))).andExpect(status().isNotFound());
        mockMvc.perform(get("/intra/commercial").with(user(admin))).andExpect(status().isNotFound());
    }

    @Test
    void integrations_retirees() throws Exception {
        CustomUserDetails admin = compte("ADMIN");
        mockMvc.perform(get("/intra/integrations").with(user(admin))).andExpect(status().isNotFound());
        mockMvc.perform(get("/espace/config").with(user(admin))).andExpect(status().isNotFound());
    }

    @Test
    void reservation_retiree() throws Exception {
        CustomUserDetails admin = compte("ADMIN");
        mockMvc.perform(get("/intra/booking").with(user(admin))).andExpect(status().isNotFound());
        mockMvc.perform(get("/booking")).andExpect(status().isNotFound());
        // Sous-chemins : plus de permitAll, un anonyme est renvoye vers la connexion.
        mockMvc.perform(get("/booking/x/slots"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
        mockMvc.perform(get("/booking/cancel/abc"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
    }

    @Test
    void discussion_retiree() throws Exception {
        CustomUserDetails admin = compte("ADMIN");
        mockMvc.perform(get("/intra/chat").with(user(admin))).andExpect(status().isNotFound());
        mockMvc.perform(get("/espace/chat").with(user(admin))).andExpect(status().isNotFound());
        mockMvc.perform(get("/chat")).andExpect(status().isNotFound());
        // Sous-chemins et WebSocket : plus de permitAll, un anonyme est renvoye vers la connexion.
        mockMvc.perform(get("/chat/widget"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
        mockMvc.perform(get("/ws/info"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
    }

    @Test
    void pages_sans_bulle_de_discussion() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("chat-widget-container"))))
                .andExpect(content().string(not(containsString("sockjs"))));
        mockMvc.perform(get("/intra/users").with(user(compte("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("intra-chat-tray"))));
    }

    @Test
    void blog_public_intact() throws Exception {
        mockMvc.perform(get("/blog")).andExpect(status().isOk());
    }
}
