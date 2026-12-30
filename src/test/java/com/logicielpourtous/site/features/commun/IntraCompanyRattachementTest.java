package com.logicielpourtous.site.features.commun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.clients.FicheAcces;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.TenantsDeTest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Page « Société » des reglages : le bloc de rattachement a une fiche client est masque sur le Maitre, la valeur
 * existante est conservee a l'enregistrement ; hors Maitre le bloc reste affiche.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class IntraCompanyRattachementTest {

    private static final String TITRE_BLOC = "Rattachement à un client";

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private JdbcTemplate jdbc;
    @PersistenceContext private EntityManager entityManager;

    @MockitoBean private FicheAcces ficheAcces;
    @MockitoSpyBean private ServerRoleProperties role;

    private Tenant tenant;
    private Long fiche;

    @BeforeEach
    void preparer() {
        when(ficheAcces.estAdminPrincipal()).thenReturn(true);
        tenant = TenantsDeTest.nouveau(tenantRepository);
        fiche = jdbc.queryForObject("INSERT INTO customers (active, companyname) VALUES (true, ?) RETURNING id",
                Long.class, "Fiche rattachement " + UUID.randomUUID());
        tenant.setCustomerId(fiche);
        tenantRepository.saveAndFlush(tenant);
    }

    @Test
    void surLeMaitreLeBlocEstAbsentEtLeChampCacheConserveLaFiche() throws Exception {
        doReturn(ServerRole.MASTER).when(role).getRole();

        String html = mockMvc.perform(get("/intra/settings/company").with(user(admin()))).andReturn().getResponse()
                .getContentAsString();

        assertThat(html).doesNotContain(TITRE_BLOC).doesNotContain("<select name=\"customerId\"");
        assertThat(html).containsPattern("<input type=\"hidden\" name=\"customerId\" value=\"" + fiche + "\"");
    }

    @Test
    void surLeMaitreEnregistrerAvecLeChampCacheNEffacePasLeRattachement() throws Exception {
        doReturn(ServerRole.MASTER).when(role).getRole();

        mockMvc.perform(post("/intra/settings/company").param("name", "Nouveau nom")
                .param("customerId", String.valueOf(fiche)).with(user(admin())).with(csrf())).andReturn();

        entityManager.flush();
        entityManager.clear();
        Tenant relu = tenantRepository.findById(tenant.getId()).orElseThrow();
        assertThat(relu.getName()).isEqualTo("Nouveau nom");
        assertThat(relu.getCustomerId()).isEqualTo(fiche);
    }

    @Test
    void surLeMaitreUnPostFabriqueNeChangePasLeRattachement() throws Exception {
        doReturn(ServerRole.MASTER).when(role).getRole();
        Long autre = jdbc.queryForObject("INSERT INTO customers (active, companyname) VALUES (true, ?) RETURNING id",
                Long.class, "Autre fiche " + UUID.randomUUID());

        mockMvc.perform(post("/intra/settings/company").param("name", "Nom 2")
                .param("customerId", String.valueOf(autre)).with(user(admin())).with(csrf())).andReturn();
        mockMvc.perform(post("/intra/settings/company").param("name", "Nom 3").with(user(admin())).with(csrf()))
                .andReturn();

        entityManager.flush();
        entityManager.clear();
        Tenant relu = tenantRepository.findById(tenant.getId()).orElseThrow();
        assertThat(relu.getName()).isEqualTo("Nom 3");
        assertThat(relu.getCustomerId()).isEqualTo(fiche);
    }

    @Test
    void horsMaitreUnPostChangeLeRattachement() throws Exception {
        doReturn(ServerRole.PARTNER).when(role).getRole();
        Long autre = jdbc.queryForObject("INSERT INTO customers (active, companyname) VALUES (true, ?) RETURNING id",
                Long.class, "Autre fiche " + UUID.randomUUID());

        mockMvc.perform(post("/intra/settings/company").param("name", "Nom 2")
                .param("customerId", String.valueOf(autre)).with(user(admin())).with(csrf())).andReturn();

        entityManager.flush();
        entityManager.clear();
        assertThat(tenantRepository.findById(tenant.getId()).orElseThrow().getCustomerId()).isEqualTo(autre);
    }

    @Test
    void horsMaitreLeBlocEstAffiche() throws Exception {
        doReturn(ServerRole.PARTNER).when(role).getRole();

        String html = mockMvc.perform(get("/intra/settings/company").with(user(admin()))).andReturn().getResponse()
                .getContentAsString();

        assertThat(html).contains(TITRE_BLOC).contains("<select name=\"customerId\"");
        assertThat(html).doesNotContain("type=\"hidden\" name=\"customerId\"");
    }

    private CustomUserDetails admin() {
        User u = new User();
        u.setEmail("admin-" + UUID.randomUUID() + "@exemple.org");
        u.setPassword("x");
        u.setFullName("Admin");
        u.setActive(true);
        u.setTenant(tenant);
        u.setRoles(Set.of(new Role("ROLE_ADMIN", "ROLE_ADMIN", "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }
}
