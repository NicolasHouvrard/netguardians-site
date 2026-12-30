package com.logicielpourtous.site.features.role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Les ecrans de gestion des roles ne permettent ni de creer un role equivalent a ADMIN Serveur, ni de supprimer ce
 * role, sauf a un detenteur du role sur le Maitre.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RolesAdminServeurProtegesTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private RoleRepository roleRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IntraRoleController roleController;

    @Test
    void ecranAdminNeCreePasUnRoleEquivalent() throws Exception {
        // Le compte de l'appelant est enregistre (avec ses roles) avant le decompte.
        CustomUserDetails admin = appelant("ROLE_ADMIN");
        long avant = roleRepository.count();

        mockMvc.perform(post("/admin/settings/roles/add").with(user(admin)).with(csrf())
                .param("roleName", "admin_serveur"))
                .andExpect(status().isOk());

        assertThat(roleRepository.count()).isEqualTo(avant);
        assertThat(roleRepository.findByName("ADMIN_SERVEUR")).isEmpty();
    }

    @Test
    void ecranAdminNeSupprimePasLeRolePourUnSimpleAdmin() throws Exception {
        Role role = roleSansDetenteur();

        mockMvc.perform(post("/admin/settings/roles/delete/{id}", role.getId())
                .with(user(appelant("ROLE_ADMIN"))).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));

        assertThat(roleRepository.findByName("ROLE_ADMIN_SERVEUR")).isPresent();
    }

    @Test
    void ecranIntraNeSupprimePasLeRolePourUnSimpleAdmin() throws Exception {
        Role role = roleSansDetenteur();

        mockMvc.perform(post("/intra/roles/{id}/delete", role.getId())
                .with(user(appelant("ROLE_ADMIN"))).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));

        assertThat(roleRepository.findByName("ROLE_ADMIN_SERVEUR")).isPresent();
    }

    @Test
    void ecranIntraNeCreePasUnRoleEquivalent() throws Exception {
        // Role absent de la base : seule la garde de nom empeche la creation (la verification d'existence ne suffit pas).
        Role role = roleSansDetenteur();
        roleRepository.delete(role);
        roleRepository.flush();
        long avant = roleRepository.count();

        mockMvc.perform(post("/intra/roles").with(user(appelant("ROLE_ADMIN"))).with(csrf())
                .param("name", "admin_serveur").param("label", "x").param("type", "ESN"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));

        assertThat(roleRepository.count()).isEqualTo(avant);
        assertThat(roleRepository.findByName("ROLE_ADMIN_SERVEUR")).isEmpty();
    }

    @Test
    void unDetenteurEnregistreNeSupprimePasLeRoleTantQuIlLeDetient() throws Exception {
        // Le detenteur est vraiment enregistre avec le role : il l'utilise lui-meme, la suppression est refusee.
        CustomUserDetails detenteur = appelant("ROLE_ADMIN", "ROLE_ADMIN_SERVEUR");
        Role role = roleRepository.findByName("ROLE_ADMIN_SERVEUR").orElseThrow();

        mockMvc.perform(post("/intra/roles/{id}/delete", role.getId()).with(user(detenteur)).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));

        assertThat(roleRepository.findByName("ROLE_ADMIN_SERVEUR")).isPresent();
    }

    @Test
    void unDetenteurPeutSupprimerLeRoleQuandPersonneNeLaPlusEnBase() throws Exception {
        // Appel direct du controleur (aucune session web : un compte sans le role en base serait coupe).
        Role role = roleSansDetenteur();
        var droits = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("x", null,
                java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN"),
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN_SERVEUR")));
        var ra = new org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap();

        roleController.delete(role.getId(), droits, ra);

        assertThat(ra.getFlashAttributes()).containsKey("successMessage");
        assertThat(roleRepository.findByName("ROLE_ADMIN_SERVEUR")).isEmpty();
    }

    @Nested
    @TestPropertySource(properties = "app.role=partner")
    @Transactional
    class ServeurNonMaitre {

        @Autowired private MockMvc mockMvc;
        @Autowired private RoleRepository roleRepository;
        @Autowired private TenantRepository tenantRepository;
        @Autowired private JdbcTemplate jdbc;
    @Autowired private IntraRoleController roleController;

        @Test
        void surUnServeurNonMaitreMemeUnDetenteurNeLeSupprimePas() throws Exception {
            Role role = roleRepository.findByName("ROLE_ADMIN_SERVEUR").orElseThrow();
            jdbc.update("DELETE FROM users_roles WHERE role_id = ?", role.getId());
            jdbc.update("DELETE FROM appartenances_roles WHERE role_id = ?", role.getId());

            mockMvc.perform(post("/intra/roles/{id}/delete", role.getId())
                    .with(user(appelantAvec(tenantRepository, "ROLE_ADMIN", "ROLE_ADMIN_SERVEUR"))).with(csrf()))
                    .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));

            assertThat(roleRepository.findByName("ROLE_ADMIN_SERVEUR")).isPresent();
        }
    }

    private Role roleSansDetenteur() {
        Role role = roleRepository.findByName("ROLE_ADMIN_SERVEUR").orElseThrow();
        jdbc.update("DELETE FROM users_roles WHERE role_id = ?", role.getId());
        jdbc.update("DELETE FROM appartenances_roles WHERE role_id = ?", role.getId());
        return role;
    }

    private CustomUserDetails appelant(String... roles) {
        return appelantAvec(tenantRepository, roles);
    }

    private static CustomUserDetails appelantAvec(TenantRepository tenantRepository, String... roles) {
        Tenant t = new Tenant();
        t.setName("Tenant roles proteges");
        t.setSchemaName("test_roles_proteges_" + UUID.randomUUID());
        User u = new User();
        u.setEmail("appelant-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Appelant");
        u.setActive(true);
        u.setTenant(tenantRepository.save(t));
        // Le compte est relu en base a chaque requete : sa fiche porte vraiment les roles de la session.
        Set<Role> ensemble = new HashSet<>();
        for (String r : roles) {
            ensemble.add(new Role(r, r, "ESN"));
        }
        u.setRoles(ensemble);
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }
}
