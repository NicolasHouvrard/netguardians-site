package com.logicielpourtous.site.features.theme;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/** POST /mon-compte/mode sur la vraie chaine de securite (CSRF, authentification). */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ModeAffichageControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        return tenantRepository.save(t);
    }

    private User creer(Tenant tenant) {
        User u = new User();
        u.setEmail("mode-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Test");
        u.setActive(true);
        u.setTenant(tenant);
        return userRepository.saveAndFlush(u);
    }

    private CustomUserDetails session(User u) {
        User copie = new User();
        org.springframework.test.util.ReflectionTestUtils.setField(copie, "id", u.getId());
        copie.setEmail(u.getEmail());
        copie.setPassword("test");
        copie.setActive(true);
        copie.setTenant(u.getTenant());
        copie.setRoles(Set.of(new Role("USER", "USER", "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(copie));
    }

    private String mode(User u) {
        return jdbc.queryForObject("SELECT mode_affichage FROM users WHERE id = ?", String.class, u.getId());
    }

    @Test
    void connecte_enregistreSaPreference_204() throws Exception {
        User moi = creer(tenant());
        mockMvc.perform(post("/mon-compte/mode").param("valeur", "sombre").with(user(session(moi))).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(mode(moi)).isEqualTo("sombre");
        mockMvc.perform(post("/mon-compte/mode").param("valeur", "auto").with(user(session(moi))).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(mode(moi)).isEqualTo("auto");
    }

    @Test
    void sansJetonCsrf_estRefuse() throws Exception {
        User moi = creer(tenant());
        mockMvc.perform(post("/mon-compte/mode").param("valeur", "sombre").with(user(session(moi))))
                .andExpect(status().isForbidden());
        assertThat(mode(moi)).isNull();
    }

    @Test
    void valeurInconnue_400() throws Exception {
        User moi = creer(tenant());
        for (String v : new String[] { "bleu", "SOMBRE", "", "dark", "sombre\"><x>" }) {
            mockMvc.perform(post("/mon-compte/mode").param("valeur", v).with(user(session(moi))).with(csrf()))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/mon-compte/mode").with(user(session(moi))).with(csrf()))
                .andExpect(status().isBadRequest());
        assertThat(mode(moi)).isNull();
    }

    @Test
    void anonyme_estRefuse_ouRedirigeVersLaConnexion() throws Exception {
        // Meme comportement que les autres routes /mon-compte/** : sans jeton, refus ; avec jeton, connexion.
        mockMvc.perform(post("/mon-compte/mode").param("valeur", "sombre")).andExpect(status().isForbidden());
        mockMvc.perform(post("/mon-compte/mode").param("valeur", "sombre").with(csrf()))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", org.hamcrest.Matchers.endsWith("/login")));
    }

    @Test
    void neModifieQueLeCompteDeLaSession() throws Exception {
        Tenant t = tenant();
        User moi = creer(t);
        User autre = creer(t);
        String emailAvant = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, moi.getId());
        String nomAvant = jdbc.queryForObject("SELECT full_name FROM users WHERE id = ?", String.class, moi.getId());
        mockMvc.perform(post("/mon-compte/mode").param("valeur", "sombre").param("id", String.valueOf(autre.getId()))
                .param("userId", String.valueOf(autre.getId())).with(user(session(moi))).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(mode(moi)).isEqualTo("sombre");
        assertThat(mode(autre)).isNull();
        // Aucun autre champ de la fiche n'a bouge.
        assertThat(jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, moi.getId())).isEqualTo(emailAvant);
        assertThat(jdbc.queryForObject("SELECT full_name FROM users WHERE id = ?", String.class, moi.getId())).isEqualTo(nomAvant);
    }

    @Test
    void aucuneRedirection() throws Exception {
        User moi = creer(tenant());
        mockMvc.perform(post("/mon-compte/mode").param("valeur", "clair").with(user(session(moi))).with(csrf()))
                .andExpect(status().isNoContent())
                .andExpect(header().doesNotExist("Location"));
    }
}
