package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.clients.ManagersService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Ecran « Membres » SANS identite simulee : session -> CustomUserDetails -> IdentiteContratImpl reels, comptes charges
 * comme a la connexion (autorites et tenant venant de la fiche quand il n'y a qu'une appartenance).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EspaceMembresChaineReelleTest {

    private static final String GESTIONNAIRE = ManagersService.ROLE_MANAGER;
    private static final String CLIENT = ManagersService.ROLE_CLIENT;

    @Autowired private MockMvc mockMvc;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomUserDetailsService detailsService;
    @Autowired private ManagersService managers;

    private Tenant tenant;
    private Long societe;

    @BeforeEach
    void preparer() {
        tenant = tenant();
        societe = societe();
    }

    @Test
    void gestionnaireAUneSeuleAppartenanceVoitLaPage() throws Exception {
        User g = creerUser("g", "Gaspard", tenant, GESTIONNAIRE);
        appartenance(g, tenant, societe, GESTIONNAIRE);

        MockHttpServletResponse r = mockMvc.perform(get("/espace/membres").with(user(charge(g)))).andReturn().getResponse();

        assertThat(r.getStatus()).isEqualTo(200);
        assertThat(r.getContentAsString()).contains("Gaspard");
    }

    @Test
    void collaborateurEleveEtRechargeVoitLaPage() throws Exception {
        User g = creerUser("g", "Gaspard", tenant, GESTIONNAIRE);
        appartenance(g, tenant, societe, GESTIONNAIRE);
        User c = creerUser("c", "Colette", tenant, CLIENT);
        appartenance(c, tenant, societe, CLIENT);
        assertThat(mockMvc.perform(get("/espace/membres").with(user(charge(c)))).andReturn().getResponse().getStatus())
                .isEqualTo(403);

        managers.nommerManager(c.getId(), societe, tenant.getId());

        assertThat(mockMvc.perform(get("/espace/membres").with(user(charge(c)))).andReturn().getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void deuxAppartenancesDansDeuxTenantsNeMontrentQueLeTenantActif() throws Exception {
        Tenant autre = tenant();
        User g = creerUser("g", "Gaspard", tenant, GESTIONNAIRE);
        Appartenance ici = appartenance(g, tenant, societe, GESTIONNAIRE);
        Appartenance ailleurs = appartenance(g, autre, societe, GESTIONNAIRE);
        User voisinIci = creerUser("v", "VoisinIci", tenant, CLIENT);
        appartenance(voisinIci, tenant, societe, CLIENT);
        User voisinAilleurs = creerUser("w", "VoisinAilleurs", autre, CLIENT);
        appartenance(voisinAilleurs, autre, societe, CLIENT);

        String html = mockMvc.perform(get("/espace/membres").with(user(charge(g, ici)))).andReturn().getResponse()
                .getContentAsString();
        assertThat(html).contains("VoisinIci").doesNotContain("VoisinAilleurs");

        String htmlAutre = mockMvc.perform(get("/espace/membres").with(user(charge(g, ailleurs)))).andReturn()
                .getResponse().getContentAsString();
        assertThat(htmlAutre).contains("VoisinAilleurs").doesNotContain("VoisinIci");
    }

    @Test
    void selectionDeSocieteRequiseRedirigeVersLeSelecteur() throws Exception {
        User g = creerUser("g", "Gaspard", tenant, GESTIONNAIRE);
        appartenance(g, tenant, societe, GESTIONNAIRE);
        appartenance(g, tenant(), societe(), GESTIONNAIRE);

        MockHttpServletResponse r = mockMvc.perform(get("/espace/membres").with(user(charge(g)))).andReturn().getResponse();

        assertThat(r.getStatus()).isEqualTo(302);
        assertThat(r.getRedirectedUrl()).isEqualTo("/choisir-societe");
    }

    // ---- aides ----

    private UserDetails charge(User u) {
        return detailsService.charger(u.getEmail(), null);
    }

    private UserDetails charge(User u, Appartenance active) {
        return detailsService.charger(u.getEmail(), active.getId());
    }

    private Appartenance appartenance(User u, Tenant t, Long societeId, String... noms) {
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(t);
        a.setSocieteId(societeId);
        Set<Role> rs = new HashSet<>();
        for (String n : noms) {
            rs.add(role(n));
        }
        a.setRoles(rs);
        return appartenances.saveAndFlush(a);
    }

    private Role role(String nom) {
        return roles.findByName(nom).orElseGet(() -> roles.save(new Role(nom, nom, "CLIENT")));
    }

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        return tenants.save(t);
    }

    private Long societe() {
        String tva = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
        return jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class, tva, tenant.getId());
    }

    /** Compte dont la fiche porte les roles donnes, dans le tenant donne. */
    private User creerUser(String prefixe, String nom, Tenant t, String... rolesFiche) {
        User u = new User();
        u.setEmail(prefixe + "-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName(nom);
        u.setActive(true);
        u.setTenant(t);
        for (String r : rolesFiche) {
            u.getRoles().add(role(r));
        }
        return users.saveAndFlush(u);
    }
}
