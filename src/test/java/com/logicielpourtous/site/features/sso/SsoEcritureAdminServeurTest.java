package com.logicielpourtous.site.features.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.logicielpourtous.site.features.auth.ConfigurationCompteUniqueImpl;
import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Ecriture des reglages du compte unique : sur le Maitre elle est reservee au role ADMIN Serveur ; sur les autres
 * serveurs ce role est inerte et ROLE_ADMIN suffit. La lecture reste ouverte a ROLE_ADMIN.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SsoEcritureAdminServeurTest {

    private static final String[] ECRITURES = {"reglages", "effacer-secret", "generer-secret", "tester"};

    @Autowired private MockMvc mockMvc;
    @Autowired private ConfigurationCompteUniqueImpl config;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TenantRepository tenantRepository;

    private Tenant tenant;

    @BeforeEach
    void preparer() {
        tenant = tenantRepository.save(tenant());
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("DELETE FROM public.reglages_compte_unique WHERE id = 1");
        config.invalider();
        tenantRepository.deleteById(tenant.getId());
    }

    @Test
    void surLeMaitreUnSimpleAdminLitMaisNEcritPas() throws Exception {
        CustomUserDetails simple = compte(tenant, "ADMIN");

        mockMvc.perform(get("/admin/sso-config").with(user(simple))).andExpect(status().isOk());
        for (String action : ECRITURES) {
            mockMvc.perform(post("/admin/sso-config/" + action).with(user(simple)).with(csrf())
                    .param("issuerUri", "https://auth.example.org").param("clientId", "site-test")
                    .param("urlPublique", "https://site.example.org"))
                    .andExpect(status().isForbidden());
        }
        assertThat(lignes()).isZero();
    }

    @Test
    void surLeMaitreLAdminServeurEcrit() throws Exception {
        mockMvc.perform(post("/admin/sso-config/reglages").with(user(compte(tenant, "ADMIN", "ADMIN_SERVEUR")))
                .with(csrf())
                .param("issuerUri", "https://auth.example.org").param("clientId", "site-test")
                .param("urlPublique", "https://site.example.org"))
                .andExpect(status().is3xxRedirection());
        assertThat(lignes()).isEqualTo(1);
    }

    @Nested
    @TestPropertySource(properties = "app.role=partner")
    class ServeurNonMaitre {

        @Autowired private MockMvc mockMvc;
        @Autowired private JdbcTemplate jdbc;

        @Test
        void unSimpleAdminEcrit() throws Exception {
            mockMvc.perform(post("/admin/sso-config/reglages").with(user(compte(tenant, "ADMIN"))).with(csrf())
                    .param("issuerUri", "https://auth.example.org").param("clientId", "site-test")
                    .param("urlPublique", "https://site.example.org"))
                    .andExpect(status().is3xxRedirection());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM public.reglages_compte_unique", Integer.class))
                    .isEqualTo(1);
        }
    }

    private int lignes() {
        return jdbc.queryForObject("SELECT count(*) FROM public.reglages_compte_unique", Integer.class);
    }

    private static Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        return t;
    }

    private static CustomUserDetails compte(Tenant tenant, String... roles) {
        User u = new User();
        u.setEmail("sso-ecriture-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Test");
        u.setActive(true);
        u.setTenant(tenant);
        Set<Role> ensemble = new HashSet<>();
        for (String r : roles) {
            ensemble.add(new Role(r, r, "ESN"));
        }
        u.setRoles(ensemble);
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }
}
