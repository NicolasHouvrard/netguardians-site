package com.logicielpourtous.site.features.licence;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.clients.SocieteGlobaleService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/** Course de deux designations simultanees : la violation d'unicite devient un message, pas une erreur 500. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SocieteGlobaleAdminControllerContrainteTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private SocieteGlobaleService service;

    @Test
    void uneViolationDUniciteDonneUnMessageEtPasUne500() throws Exception {
        jdbc.update("INSERT INTO societes_identites (siren, tva, type) VALUES ('845678912', 'FR845678912', 'CLIENT')");
        doThrow(new DataIntegrityViolationException("uq_societe_globale")).when(service).designer(anyLong());

        mockMvc.perform(post("/intra/licence/societe-globale").with(user(admin())).with(csrf())
                        .param("siren", "845678912"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));
    }

    private CustomUserDetails admin() {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("sg-c-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test");
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(new java.util.HashSet<>(Set.of(new Role("ADMIN", "ADMIN", "ESN"), new Role("ADMIN_SERVEUR", "ADMIN_SERVEUR", "ESN"))));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }
}
