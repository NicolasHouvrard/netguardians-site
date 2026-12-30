package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Chaine web complete SANS transaction de test (donnees reellement validees, puis nettoyees) : quand le SIREN recu du
 * Maitre ne se resout pas, un ADMIN rattache a une societe obtient une reponse propre, pas une erreur serveur.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PartenairePrincipalNonResoluHttpTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;

    @MockitoBean private IdentiteContrat identite;

    private List<java.util.Map<String, Object>> reglagesInitiaux;

    @BeforeEach
    void preparer() {
        reglagesInitiaux = jdbc.queryForList("SELECT id, partenaire_principal_siren, recu_a FROM reglages_serveur");
        jdbc.update("DELETE FROM reglages_serveur");
        jdbc.update("INSERT INTO reglages_serveur (id, partenaire_principal_siren, recu_a) VALUES (1, ?, now())",
                "877665544");
        when(identite.courante()).thenReturn(
                new IdentiteCourante(1L, Set.of("ROLE_ADMIN"), -42L, null, "PARTNER"));
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("DELETE FROM reglages_serveur");
        for (var ligne : reglagesInitiaux) {
            jdbc.update("INSERT INTO reglages_serveur (id, partenaire_principal_siren, recu_a) VALUES (?, ?, ?)",
                    ligne.get("id"), ligne.get("partenaire_principal_siren"), ligne.get("recu_a"));
        }
    }

    @Test
    void adminAvecSocieteActiveEtSirenNonResoluNObtientPasD500SurLaListeDesFiches() throws Exception {
        MvcResult res = mockMvc.perform(get("/intra/customers").with(user(admin()))).andReturn();

        assertThat(res.getResponse().getStatus()).isLessThan(500);
    }

    @Test
    void adminAvecSocieteActiveVoitLAvertissementSurLEcranDesServeurs() throws Exception {
        MvcResult res = mockMvc.perform(get("/intra/licence/serveurs").with(user(admin()))).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        assertThat(res.getResponse().getContentAsString()).contains("Partenaire principal non résolu")
                .contains("877665544");
    }

    private static CustomUserDetails admin() {
        User u = new User();
        u.setEmail("admin-" + UUID.randomUUID() + "@exemple.org");
        u.setPassword("x");
        u.setFullName("Admin");
        u.setActive(true);
        u.setRoles(Set.of(new Role("ROLE_ADMIN", "ROLE_ADMIN", "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }
}
