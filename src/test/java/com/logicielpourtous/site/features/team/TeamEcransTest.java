package com.logicielpourtous.site.features.team;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Les ecrans d'equipes (/intra/teams) fonctionnent sans notion de type de demande
 * (vague 0 de reduction du socle : team ne depend plus de request).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class TeamEcransTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private EntityManager entityManager;

    private CustomUserDetails admin() {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);

        User user = new User();
        user.setEmail("admin-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test Admin");
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role("ADMIN", "Admin", "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }

    @Test
    void liste_des_equipes_s_affiche() throws Exception {
        Team t = new Team();
        t.setName("Equipe liste " + UUID.randomUUID());
        teamRepository.save(t);

        String corps = mockMvc.perform(get("/intra/teams").with(user(admin())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(corps.contains("requestTypes"), "la liste ne doit plus mentionner requestTypes");
    }

    @Test
    void suppression_d_une_equipe() throws Exception {
        Team t = new Team();
        t.setName("Equipe a supprimer " + UUID.randomUUID());
        t = teamRepository.saveAndFlush(t);
        Long id = t.getId();

        mockMvc.perform(post("/intra/teams/" + id + "/delete").with(user(admin())).with(csrf()))
                .andExpect(status().is3xxRedirection());
        entityManager.flush();

        assertFalse(teamRepository.existsById(id));
    }

    @Test
    void formulaire_s_affiche() throws Exception {
        mockMvc.perform(get("/intra/teams/new").with(user(admin())))
                .andExpect(status().isOk());
    }

    @Test
    void creation_sans_type_de_demande() throws Exception {
        String nom = "Equipe creee " + UUID.randomUUID();
        mockMvc.perform(post("/intra/teams").with(user(admin())).with(csrf())
                        .param("name", nom))
                .andExpect(status().is3xxRedirection());
        assertTrue(teamRepository.findAll().stream().anyMatch(t -> nom.equals(t.getName())));
    }
}
