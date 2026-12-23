package com.logicielpourtous.site.features.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Nested;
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
import com.logicielpourtous.site.features.role.RoleRepository;

/**
 * Le role ADMIN Serveur ne s'accorde que par un detenteur du role, et seulement sur le Maitre ; un simple ROLE_ADMIN
 * ne suffit jamais, et le role d'un compte n'est jamais perdu par la faute d'un appelant qui ne l'a pas.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class IntraUserControllerAdminServeurTest {

    private static final String ADMIN_SERVEUR = "ROLE_ADMIN_SERVEUR";

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;

    @Test
    void unAdminSansLeRoleNePeutPasLAccorder() throws Exception {
        User cible = compteEnBase(Set.of());
        Role roleServeur = roleRepository.findByName(ADMIN_SERVEUR).orElseThrow();

        mockMvc.perform(post("/intra/users/{id}/roles", cible.getId())
                        .with(user(appelant("ROLE_ADMIN"))).with(csrf())
                        .param("roleIds", String.valueOf(roleServeur.getId())))
                .andExpect(status().is3xxRedirection());

        assertThat(rolesDe(cible)).doesNotContain(ADMIN_SERVEUR);
    }

    @Test
    void laMiseAJourDesRolesConserveLeRoleDuGestionnairePrincipal() throws Exception {
        Role dedie = roleRepository.findByName("ROLE_GESTIONNAIRE_PRINCIPAL").orElseThrow();
        User cible = compteEnBase(Set.of(dedie));
        Role roleUser = roleRepository.findByName("ROLE_USER").orElseThrow();

        mockMvc.perform(post("/intra/users/{id}/roles", cible.getId())
                        .with(user(appelant("ROLE_ADMIN"))).with(csrf())
                        .param("roleIds", String.valueOf(roleUser.getId())))
                .andExpect(status().is3xxRedirection());

        assertThat(rolesDe(cible)).contains("ROLE_GESTIONNAIRE_PRINCIPAL", "ROLE_USER");
    }

    @Test
    void lAdminServeurPeutLAccorderSurLeMaitre() throws Exception {
        User cible = compteEnBase(Set.of());
        Role roleServeur = roleRepository.findByName(ADMIN_SERVEUR).orElseThrow();

        mockMvc.perform(post("/intra/users/{id}/roles", cible.getId())
                        .with(user(appelant("ROLE_ADMIN", ADMIN_SERVEUR))).with(csrf())
                        .param("roleIds", String.valueOf(roleServeur.getId())))
                .andExpect(status().is3xxRedirection());

        assertThat(rolesDe(cible)).contains(ADMIN_SERVEUR);
    }

    @Test
    void lAdminServeurPeutLeRetirerSurLeMaitre() throws Exception {
        Role roleServeur = roleRepository.findByName(ADMIN_SERVEUR).orElseThrow();
        User cible = compteEnBase(Set.of(roleServeur));

        mockMvc.perform(post("/intra/users/{id}/roles", cible.getId())
                        .with(user(appelant("ROLE_ADMIN", ADMIN_SERVEUR))).with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(rolesDe(cible)).doesNotContain(ADMIN_SERVEUR);
    }

    @Test
    void laListeNOffreLeRoleQuAUnDetenteur() throws Exception {
        assertThat(rolesOfferts(appelant("ROLE_ADMIN"))).doesNotContain(ADMIN_SERVEUR);
        assertThat(rolesOfferts(appelant("ROLE_ADMIN", ADMIN_SERVEUR))).contains(ADMIN_SERVEUR);
    }

    @Nested
    @TestPropertySource(properties = "app.role=partner")
    @Transactional
    class ServeurNonMaitre {

        @Autowired private MockMvc mockMvc;
        @Autowired private TenantRepository tenantRepository;
        @Autowired private UserRepository userRepository;
        @Autowired private RoleRepository roleRepository;

        @Test
        void surUnServeurNonMaitreLeRoleNEstPasOffertNiAccorde() throws Exception {
            // Le Maitre seul designe ses administrateurs de serveur : le detenteur n'y peut rien accorder ailleurs.
            User cible = new User();
            cible.setEmail("cible-" + UUID.randomUUID() + "@logicielpourtous.com");
            cible.setPassword("test");
            cible.setFullName("Cible");
            cible.setActive(true);
            cible.setTenant(tenantRepository.save(tenant()));
            cible.setRoles(new HashSet<>());
            cible = userRepository.saveAndFlush(cible);
            Role roleServeur = roleRepository.findByName(ADMIN_SERVEUR).orElseThrow();
            CustomUserDetails detenteur = appelantAvec(tenantRepository, "ROLE_ADMIN", ADMIN_SERVEUR);

            @SuppressWarnings("unchecked")
            List<Role> offerts = (List<Role>) mockMvc.perform(get("/intra/users").with(user(detenteur)))
                    .andExpect(status().isOk()).andReturn().getModelAndView().getModel().get("esnRoles");
            assertThat(offerts).extracting(Role::getName).doesNotContain(ADMIN_SERVEUR);

            mockMvc.perform(post("/intra/users/{id}/roles", cible.getId())
                            .with(user(detenteur)).with(csrf())
                            .param("roleIds", String.valueOf(roleServeur.getId())))
                    .andExpect(status().is3xxRedirection());
            User relu = userRepository.findById(cible.getId()).orElseThrow();
            assertThat(relu.getRoles()).extracting(Role::getName).doesNotContain(ADMIN_SERVEUR);
        }

        @Test
        void surUnServeurNonMaitreUnAdminGereLesComptesDesDetenteurs() throws Exception {
            Role roleServeur = roleRepository.findByName(ADMIN_SERVEUR).orElseThrow();
            User cible = new User();
            cible.setEmail("cible-" + UUID.randomUUID() + "@logicielpourtous.com");
            cible.setPassword("empreinte-initiale");
            cible.setFullName("Cible");
            cible.setActive(true);
            cible.setTenant(tenantRepository.save(tenant()));
            cible.setRoles(new HashSet<>(Set.of(roleServeur)));
            cible = userRepository.saveAndFlush(cible);
            CustomUserDetails admin = appelantAvec(tenantRepository, "ROLE_ADMIN");

            mockMvc.perform(post("/intra/users/{id}/reset-password", cible.getId()).with(user(admin)).with(csrf()))
                    .andExpect(status().is3xxRedirection());
            mockMvc.perform(post("/intra/users/{id}/toggle-active", cible.getId()).with(user(admin)).with(csrf()))
                    .andExpect(status().is3xxRedirection());
            User relu = userRepository.findById(cible.getId()).orElseThrow();
            assertThat(relu.getPassword()).isNotEqualTo("empreinte-initiale");
            assertThat(relu.isActive()).isFalse();

            mockMvc.perform(post("/intra/users/{id}/delete", cible.getId()).with(user(admin)).with(csrf()))
                    .andExpect(status().is3xxRedirection());
            assertThat(userRepository.findById(cible.getId())).isEmpty();
        }

        @Test
        void surUnServeurNonMaitreLeRoleExistantEstConserve() throws Exception {
            Role roleServeur = roleRepository.findByName(ADMIN_SERVEUR).orElseThrow();
            User cible = new User();
            cible.setEmail("cible-" + UUID.randomUUID() + "@logicielpourtous.com");
            cible.setPassword("test");
            cible.setFullName("Cible");
            cible.setActive(true);
            cible.setTenant(tenantRepository.save(tenant()));
            cible.setRoles(new HashSet<>(Set.of(roleServeur)));
            cible = userRepository.saveAndFlush(cible);

            Role roleUser = roleRepository.findByName("ROLE_USER").orElseThrow();
            mockMvc.perform(post("/intra/users/{id}/roles", cible.getId())
                            .with(user(appelantAvec(tenantRepository, "ROLE_ADMIN", ADMIN_SERVEUR))).with(csrf())
                            .param("roleIds", String.valueOf(roleUser.getId())))
                    .andExpect(status().is3xxRedirection());

            User relu = userRepository.findById(cible.getId()).orElseThrow();
            assertThat(relu.getRoles()).extracting(Role::getName).contains(ADMIN_SERVEUR, "ROLE_USER");
        }
    }

    // ── Actions de compte sur un detenteur du role ───────────────────────────

    @Autowired private AppartenanceRepository appartenanceRepository;

    private User detenteur(boolean parAppartenance) {
        Role roleServeur = roleRepository.findByName(ADMIN_SERVEUR).orElseThrow();
        User u = compteEnBase(parAppartenance ? Set.of() : Set.of(roleServeur));
        u.setPassword("empreinte-initiale");
        u = userRepository.saveAndFlush(u);
        if (parAppartenance) {
            Appartenance a = new Appartenance();
            a.setUserId(u.getId());
            a.setTenant(u.getTenant());
            a.getRoles().add(roleServeur);
            appartenanceRepository.saveAndFlush(a);
        }
        return u;
    }

    private void actionsRefuseesAuSimpleAdmin(boolean parAppartenance) throws Exception {
        User cible = detenteur(parAppartenance);
        CustomUserDetails simpleAdmin = appelant("ROLE_ADMIN");

        for (String action : new String[] {"reset-password", "toggle-active", "delete"}) {
            mockMvc.perform(post("/intra/users/{id}/" + action, cible.getId()).with(user(simpleAdmin)).with(csrf()))
                    .andExpect(status().isNotFound());
        }

        User relu = userRepository.findById(cible.getId()).orElseThrow();
        assertThat(relu.getPassword()).isEqualTo("empreinte-initiale");
        assertThat(relu.isActive()).isTrue();
    }

    @Test
    void unSimpleAdminNeTouchePasAuCompteDUnDetenteur() throws Exception {
        actionsRefuseesAuSimpleAdmin(false);
    }

    @Test
    void unSimpleAdminNeTouchePasAuCompteDontLAppartenancePorteLeRole() throws Exception {
        actionsRefuseesAuSimpleAdmin(true);
    }

    @Test
    void unSimpleAdminNeModifiePasLesRolesDUnDetenteur() throws Exception {
        User cible = detenteur(false);
        Role roleUser = roleRepository.findByName("ROLE_USER").orElseThrow();

        mockMvc.perform(post("/intra/users/{id}/roles", cible.getId())
                        .with(user(appelant("ROLE_ADMIN"))).with(csrf())
                        .param("roleIds", String.valueOf(roleUser.getId())))
                .andExpect(status().isNotFound());

        assertThat(rolesDe(cible)).containsExactly(ADMIN_SERVEUR);
    }

    @Test
    void unDetenteurSurLeMaitrePeutAgirSurLeCompteDUnDetenteur() throws Exception {
        User cible = detenteur(false);
        CustomUserDetails admin = appelant("ROLE_ADMIN", ADMIN_SERVEUR);

        mockMvc.perform(post("/intra/users/{id}/reset-password", cible.getId()).with(user(admin)).with(csrf()))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(post("/intra/users/{id}/toggle-active", cible.getId()).with(user(admin)).with(csrf()))
                .andExpect(status().is3xxRedirection());
        User relu = userRepository.findById(cible.getId()).orElseThrow();
        assertThat(relu.getPassword()).isNotEqualTo("empreinte-initiale");
        assertThat(relu.isActive()).isFalse();

        mockMvc.perform(post("/intra/users/{id}/delete", cible.getId()).with(user(admin)).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(userRepository.findById(cible.getId())).isEmpty();
    }

    // ── Aides ────────────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private List<String> rolesOfferts(CustomUserDetails appelant) throws Exception {
        List<Role> offerts = (List<Role>) mockMvc.perform(get("/intra/users").with(user(appelant)))
                .andExpect(status().isOk()).andReturn().getModelAndView().getModel().get("esnRoles");
        return offerts.stream().map(Role::getName).toList();
    }

    private Set<String> rolesDe(User utilisateur) {
        userRepository.flush();
        return userRepository.findById(utilisateur.getId()).orElseThrow().getRoles().stream()
                .map(Role::getName).collect(java.util.stream.Collectors.toSet());
    }

    private User compteEnBase(Set<Role> roles) {
        User u = new User();
        u.setEmail("cible-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Cible");
        u.setActive(true);
        u.setTenant(tenantRepository.save(tenant()));
        u.setRoles(new HashSet<>(roles));
        return userRepository.saveAndFlush(u);
    }

    private CustomUserDetails appelant(String... roles) {
        return appelantAvec(tenantRepository, roles);
    }

    private static Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Tenant admin serveur");
        t.setSchemaName("test_admin_serveur_" + UUID.randomUUID());
        return t;
    }

    private static CustomUserDetails appelantAvec(TenantRepository tenantRepository, String... roles) {
        User u = new User();
        u.setEmail("appelant-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Appelant");
        u.setActive(true);
        u.setTenant(tenantRepository.save(tenant()));
        Set<Role> ensemble = new HashSet<>();
        for (String r : roles) {
            ensemble.add(new Role(r, r, "ESN"));
        }
        u.setRoles(ensemble);
        return new CustomUserDetails(u);
    }
}
