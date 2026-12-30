package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.clients.SocieteGlobaleService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/** Ecran {@code /intra/licence/societe-globale} : reserve au role ADMIN Serveur, une seule societe globale. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SocieteGlobaleAdminControllerTest {

    private static final String PAGE = "/intra/licence/societe-globale";

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SocieteGlobaleService service;

    @BeforeEach
    void vider() {
        jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'GLOBALE'");
    }

    private void societe(String siren) {
        jdbc.update("INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT')", siren, "FR" + siren);
    }

    @Test
    void unAdminSimpleRecoit403() throws Exception {
        mockMvc.perform(get(PAGE).with(user(principal("ADMIN"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).with(user(principal("ADMIN"))).with(csrf()).param("siren", "834567891"))
                .andExpect(status().isForbidden());
    }

    @Test
    void unAdminServeurAfficheLaPage() throws Exception {
        mockMvc.perform(get(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isOk());
    }

    @Test
    void unAdminServeurDesigneAvecSucces() throws Exception {
        societe("834567891");
        mockMvc.perform(post(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                        .param("siren", "834567891"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));
        assertThat(service.societeGlobaleId()).isPresent();
    }

    @Test
    void unSecondEssaiEstRefuseAvecMessage() throws Exception {
        societe("834567891");
        societe("834567892");
        var admin = principal("ADMIN", "ADMIN_SERVEUR");
        mockMvc.perform(post(PAGE).with(user(admin)).with(csrf()).param("siren", "834567891"))
                .andExpect(flash().attributeExists("successMessage"));
        Long premiere = service.societeGlobaleId().orElseThrow();
        mockMvc.perform(post(PAGE).with(user(admin)).with(csrf()).param("siren", "834567892"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(service.societeGlobaleId()).contains(premiere);
    }

    @Test
    void unSirenInconnuEstRefuseAvecMessage() throws Exception {
        mockMvc.perform(post(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                        .param("siren", "899999999"))
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(service.societeGlobaleId()).isEmpty();
    }

    @Test
    void laListeNOffreQueLesSocietesEligibles() throws Exception {
        societe("834567893");
        societe("834567894");
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) SELECT id, 'PARTENAIRE' FROM societes_identites WHERE siren = '834567894'");
        String html = mockMvc.perform(get(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("value=\"834567893\"").doesNotContain("value=\"834567894\"");
    }

    @Test
    void uneSocieteDejaPartenaireEstRefuseeAvecMessage() throws Exception {
        societe("834567895");
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) SELECT id, 'CLIENT' FROM societes_identites WHERE siren = '834567895'");
        mockMvc.perform(post(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf()).param("siren", "834567895"))
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(service.societeGlobaleId()).isEmpty();
    }

    @Test
    void laPageAfficheLAvertissementSurLAdminPrincipal() throws Exception {
        mockMvc.perform(get(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("admin principal")));
    }

    private CustomUserDetails principal(String... roles) {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("sg-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test");
        user.setActive(true);
        user.setTenant(tenant);
        Set<Role> ensemble = new java.util.HashSet<>();
        for (String r : roles) {
            ensemble.add(new Role(r, r, "ESN"));
        }
        user.setRoles(ensemble);
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }
}
