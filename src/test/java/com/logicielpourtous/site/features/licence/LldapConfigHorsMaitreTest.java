package com.logicielpourtous.site.features.licence;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/** L'ecran n'existe pas hors Maitre : 404, meme pour un administrateur. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.role=partner")
class LldapConfigHorsMaitreTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;

    @Test
    void hors_maitre_la_page_et_les_post_sont_introuvables() throws Exception {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User u = new User();
        u.setEmail("lldap-hm-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Test");
        u.setActive(true);
        u.setTenant(tenant);
        u.setRoles(Set.of(new Role("ADMIN", "ADMIN", "ESN"), new Role("ADMIN_SERVEUR", "ADMIN_SERVEUR", "ESN")));
        CustomUserDetails admin = ComptesDeTest.persister(new CustomUserDetails(u));

        mockMvc.perform(get("/admin/lldap-config").with(user(admin))).andExpect(status().isNotFound());
        for (String chemin : new String[] { "/reglages", "/effacer-mot-de-passe", "/tester" }) {
            mockMvc.perform(post("/admin/lldap-config" + chemin).with(user(admin)).with(csrf()))
                    .andExpect(status().isNotFound());
        }
    }
}
