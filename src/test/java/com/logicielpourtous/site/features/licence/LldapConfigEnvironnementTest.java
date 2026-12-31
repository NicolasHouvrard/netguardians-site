package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/** Maitre configure par l'environnement, base vide : l'ecran dit « configure » sans jamais afficher le mot de passe. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = { "app.lldap.url=https://env.example.org:17170", "app.lldap.service-user=svc-env",
        "app.lldap.service-password=mdp-environnement-non-reel-4242" })
class LldapConfigEnvironnementTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ConfigurationLldap config;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private AnnuaireLldap annuaire;

    @BeforeEach
    void vider() {
        jdbc.update("DELETE FROM public.reglages_lldap");
        config.invalider();
    }

    private CustomUserDetails adminServeur() {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User u = new User();
        u.setEmail("lldap-env-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Test");
        u.setActive(true);
        u.setTenant(tenant);
        u.setRoles(Set.of(new Role("ADMIN", "ADMIN", "ESN"), new Role("ADMIN_SERVEUR", "ADMIN_SERVEUR", "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }

    @Test
    void base_vide_et_environnement_renseigne_l_ecran_dit_configure_sans_le_mot_de_passe() throws Exception {
        String corps = mockMvc.perform(get("/admin/lldap-config").with(user(adminServeur())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(corps).contains("data-annuaire=\"configure\"").contains("data-mot-de-passe=\"defini\"")
                .contains("data-origine-mot-de-passe=\"environnement\"")
                .contains("data-origine-url=\"environnement\"").contains("data-origine-utilisateur=\"environnement\"")
                .contains("valeur de l'environnement utilisée").doesNotContain("mdp-environnement-non-reel-4242");
        // L'adresse d'environnement n'est jamais copiee dans le champ (un enregistrement la figerait en base).
        assertThat(corps).doesNotContain("value=\"https://env.example.org");
    }

    @Test
    void effacer_le_mot_de_passe_en_base_dit_que_l_environnement_reprend() throws Exception {
        config.enregistrer(new ConfigurationLldap.ReglagesModifies("https://env.example.org:17170/x", "svc",
                "mdp-en-base-non-reel-1"), "test");
        var res = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/admin/lldap-config/effacer-mot-de-passe").with(user(adminServeur()))
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().is3xxRedirection()).andReturn();
        assertThat(res.getFlashMap().get("message").toString()).contains("environnement")
                .doesNotContain("mdp-environnement-non-reel-4242");
    }
}
