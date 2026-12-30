package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.clients.ManagersService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Hors Maitre : l'ecran des membres reste servi, mais sans formulaire ni routes d'invitation (404). */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.role=partner")
class EspaceMembresHorsMaitreTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private IdentiteContrat identite;

    @BeforeEach
    void preparer() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        t = tenants.save(t);
        Long societe = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class,
                "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15), t.getId());
        User u = new User();
        u.setEmail("g-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Gaspard");
        u.setActive(true);
        u.setTenant(t);
        Role role = roles.findByName(ManagersService.ROLE_MANAGER)
                .orElseGet(() -> roles.save(new Role(ManagersService.ROLE_MANAGER, ManagersService.ROLE_MANAGER, "CLIENT")));
        u.getRoles().add(role);
        u = users.saveAndFlush(u);
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(t);
        a.setSocieteId(societe);
        a.setRoles(new HashSet<>(Set.of(role)));
        appartenances.saveAndFlush(a);
        when(identite.courante()).thenReturn(new IdentiteCourante(u.getId(), Set.of(), societe, t.getId(), "PARTNER"));
    }

    @Test
    void lEcranNAffichePasLeFormulaireNiLaCarte() throws Exception {
        var r = mockMvc.perform(get("/espace/membres").with(user("x").roles("GESTIONNAIRE"))).andReturn().getResponse();

        assertThat(r.getStatus()).isEqualTo(200);
        assertThat(r.getContentAsString()).doesNotContain("/espace/membres/inviter")
                .doesNotContain("Invitations en attente").contains("Gaspard");
    }

    @Test
    void lesRoutesDInvitationRepondent404() throws Exception {
        for (String chemin : new String[] {"/espace/membres/inviter", "/espace/membres/invitations/1/annuler",
                "/espace/membres/invitations/1/renvoyer"}) {
            assertThat(mockMvc.perform(post(chemin).param("email", "a@exemple.test").param("nom", "A")
                    .with(user("x").roles("GESTIONNAIRE")).with(csrf())).andReturn().getResponse().getStatus())
                    .as(chemin).isEqualTo(404);
        }
    }
}
