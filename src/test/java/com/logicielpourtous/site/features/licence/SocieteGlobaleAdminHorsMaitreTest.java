package com.logicielpourtous.site.features.licence;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.clients.ActivationRacineService;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

/** Hors Maitre, declarer et activer la racine sont introuvables (404) et n'appellent jamais le service. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SocieteGlobaleAdminHorsMaitreTest {

    private static final String PAGE = "/intra/licence/societe-globale";

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @MockitoBean private ActivationRacineService activation;
    @MockitoBean private ServerRoleProperties role;

    @Test
    void horsMaitreDeclarerEtActiverDonnent404SansAppelerLeService() throws Exception {
        when(role.getRole()).thenReturn(ServerRole.PARTNER);
        mockMvc.perform(post(PAGE + "/declarer").with(user(admin())).with(csrf()).param("siren", "834567891"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(PAGE + "/activer").with(user(admin())).with(csrf()))
                .andExpect(status().isNotFound());
        verify(activation, never()).declarerEtActiver(any());
        verify(activation, never()).activerRacineExistante();
    }

    private CustomUserDetails admin() {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User u = new User();
        u.setEmail("hm-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Test");
        u.setActive(true);
        u.setTenant(tenant);
        u.setRoles(new java.util.HashSet<>(Set.of(new Role("ADMIN_SERVEUR", "ADMIN_SERVEUR", "ESN"))));
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }
}
