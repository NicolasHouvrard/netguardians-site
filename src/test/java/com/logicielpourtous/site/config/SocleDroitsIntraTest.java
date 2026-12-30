package com.logicielpourtous.site.config;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

/**
 * Droits des écrans de l'intranet du socle, désormais fixés par la chaîne de sécurité web (et non plus par une table
 * modifiable en base) : fiches clients pour ADMIN et USER, pages/menu/médiathèque pour ADMIN et MARKETING, tout le
 * reste de {@code /intra} pour ADMIN seul ; {@code /intra} renvoie tout rôle ESN vers l'accueil.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SocleDroitsIntraTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;

    private CustomUserDetails compte(String role) {
        Tenant tenant = new Tenant();
        tenant.setName("Tenant droits intra");
        tenant.setSchemaName("test_droits_intra_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("droits-intra-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test " + role);
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role("ROLE_" + role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }

    @Test
    void technicien_refuse_sur_les_ecrans_d_administration() throws Exception {
        CustomUserDetails technicien = compte("TECHNICIEN");
        for (String url : new String[] { "/intra/users", "/intra/roles", "/intra/teams", "/intra/mail/accounts",
                "/intra/settings/site", "/intra/settings/company", "/intra/customers" }) {
            mockMvc.perform(get(url).with(user(technicien)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void utilisateur_accede_aux_fiches_clients() throws Exception {
        mockMvc.perform(get("/intra/customers").with(user(compte("USER"))))
                .andExpect(status().isOk());
    }

    @Test
    void utilisateur_refuse_sur_les_pages() throws Exception {
        mockMvc.perform(get("/intra/pages").with(user(compte("USER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void marketing_accede_aux_pages() throws Exception {
        mockMvc.perform(get("/intra/pages").with(user(compte("MARKETING"))))
                .andExpect(status().isOk());
        mockMvc.perform(get("/intra/pages").with(user(compte("COMPTABLE"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void marketing_accede_au_menu_et_a_la_mediatheque() throws Exception {
        CustomUserDetails marketing = compte("MARKETING");
        mockMvc.perform(get("/intra/menu").with(user(marketing)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/intra/images").with(user(marketing)))
                .andExpect(status().isOk());
    }

    @Test
    void marketing_refuse_sur_les_fiches_clients() throws Exception {
        mockMvc.perform(get("/intra/customers").with(user(compte("MARKETING"))))
                .andExpect(status().isForbidden());
    }

    /** Boîte mail personnelle : tout rôle ESN. Seule compte la décision d'accès (pas le raccordement à Google). */
    @Test
    void technicien_accede_a_sa_boite_mail_personnelle() throws Exception {
        MockHttpServletResponse reponse = mockMvc.perform(get("/intra/mail/personal/auth/google")
                        .with(user(compte("TECHNICIEN"))))
                .andReturn().getResponse();
        assertThat(reponse.getStatus()).as("statut").isNotEqualTo(403);
        assertThat(String.valueOf(reponse.getRedirectedUrl())).as("redirection").doesNotContain("/access-denied", "/login");
    }

    @Test
    void admin_accede_a_tout() throws Exception {
        CustomUserDetails admin = compte("ADMIN");
        mockMvc.perform(get("/intra/users").with(user(admin)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/intra/teams").with(user(admin)))
                .andExpect(status().isOk());
    }

    @Test
    void tout_role_esn_est_redirige_vers_l_accueil() throws Exception {
        CustomUserDetails technicien = compte("TECHNICIEN");
        mockMvc.perform(get("/intra").with(user(technicien)))
                .andExpect(redirectedUrl("/accueil"));
        mockMvc.perform(get("/intra/").with(user(technicien)))
                .andExpect(redirectedUrl("/accueil"));
    }
}
