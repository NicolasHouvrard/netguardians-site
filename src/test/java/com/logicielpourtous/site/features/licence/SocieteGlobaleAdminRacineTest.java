package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.clients.ActivationRacineService;
import com.logicielpourtous.site.features.clients.ActivationRacineService.DeclarationRacine;
import com.logicielpourtous.site.features.clients.ActivationRacineService.Issue;
import com.logicielpourtous.site.features.clients.ActivationRacineService.ResultatRacine;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Ecran de la societe globale : declarer ou activer la racine des partenaires. Le service d'activation est simule
 * (ses regles sont testees a part) ; le reste (garde, CSRF, PRG, gabarit) utilise la vraie chaine.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SocieteGlobaleAdminRacineTest {

    private static final String PAGE = "/intra/licence/societe-globale";
    private static final String DECLARER = PAGE + "/declarer";
    private static final String ACTIVER = PAGE + "/activer";

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private ActivationRacineService activation;

    @BeforeEach
    void vider() {
        jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'GLOBALE'");
    }

    private Long globale(boolean partenaire) {
        String siren = "8" + String.format("%08d", Math.abs(UUID.randomUUID().getMostSignificantBits()) % 100000000);
        jdbc.update("INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'PARTENAIRE')", siren, "FR" + siren);
        Long id = jdbc.queryForObject("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'GLOBALE')", id);
        if (partenaire) {
            jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", id);
        }
        return id;
    }

    @Test
    void sansAdminServeurAccesRefuse() throws Exception {
        mockMvc.perform(post(DECLARER).with(user(principal("ADMIN"))).with(csrf()).param("siren", "834567891"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(ACTIVER).with(user(principal("ADMIN"))).with(csrf()))
                .andExpect(status().isForbidden());
        verify(activation, never()).declarerEtActiver(any());
        verify(activation, never()).activerRacineExistante();
    }

    @Test
    void sansCsrfRefuse() throws Exception {
        mockMvc.perform(post(DECLARER).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).param("siren", "834567891"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(ACTIVER).with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isForbidden());
        verify(activation, never()).declarerEtActiver(any());
        verify(activation, never()).activerRacineExistante();
    }

    @Test
    void declarationValideAppelleLeServiceEtRedirige() throws Exception {
        when(activation.declarerEtActiver(any())).thenReturn(new ResultatRacine(Issue.ACTIVEE, 1L));
        mockMvc.perform(post(DECLARER).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                        .param("siren", "834567891").param("tva", "FR12345678901"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));
        ArgumentCaptor<DeclarationRacine> c = ArgumentCaptor.forClass(DeclarationRacine.class);
        verify(activation).declarerEtActiver(c.capture());
        assertThat(c.getValue().siren()).isEqualTo("834567891");
        assertThat(c.getValue().tva()).isEqualTo("FR12345678901");
    }

    @Test
    void refusAfficheUnMessageFixeSansReflechirLaSaisie() throws Exception {
        when(activation.declarerEtActiver(any())).thenReturn(new ResultatRacine(Issue.REFUSEE, null));
        mockMvc.perform(post(DECLARER).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                        .param("siren", "<script>alert(1)</script>").param("tva", "<b>x</b>"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("errorMessage"))
                .andExpect(result -> assertThat(String.valueOf(result.getFlashMap().get("errorMessage")))
                        .doesNotContain("script").doesNotContain("<b>"));
    }

    @Test
    void doubleSoumissionDejaActiveEstUnMessageSansErreur() throws Exception {
        when(activation.declarerEtActiver(any())).thenReturn(new ResultatRacine(Issue.DEJA_ACTIVE, 1L));
        mockMvc.perform(post(DECLARER).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                        .param("siren", "834567891"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));
    }

    @Test
    void exceptionDIntegriteDonneUnMessageNeutre() throws Exception {
        when(activation.declarerEtActiver(any())).thenThrow(new DataIntegrityViolationException("détail interne uk_xxx"));
        mockMvc.perform(post(DECLARER).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                        .param("siren", "834567891"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE))
                .andExpect(result -> assertThat(String.valueOf(result.getFlashMap().get("errorMessage")))
                        .isNotBlank().doesNotContain("uk_xxx"));
        when(activation.activerRacineExistante()).thenThrow(new DataIntegrityViolationException("x"));
        mockMvc.perform(post(ACTIVER).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));
    }

    @Test
    void activerAppelleLeServiceEtRedirige() throws Exception {
        when(activation.activerRacineExistante()).thenReturn(new ResultatRacine(Issue.ACTIVEE, 1L));
        mockMvc.perform(post(ACTIVER).with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));
        verify(activation).activerRacineExistante();
    }

    @Test
    void sansGlobaleLeFormulaireDeDeclarationEstAfficheSansRaisonSocialeNiBouton() throws Exception {
        String html = page();
        assertThat(html).contains("action=\"" + DECLARER + "\"").doesNotContain("raisonSociale")
                .doesNotContain("action=\"" + ACTIVER + "\"");
    }

    @Test
    void globaleSansPartenaireAfficheLeBoutonEtPasLeFormulaire() throws Exception {
        globale(false);
        String html = page();
        assertThat(html).contains("action=\"" + ACTIVER + "\"").doesNotContain("action=\"" + DECLARER + "\"")
                .contains("racine des partenaires");
    }

    @Test
    void globaleDejaRacineNAfficheNiBoutonNiFormulaire() throws Exception {
        globale(true);
        String html = page();
        assertThat(html).doesNotContain("action=\"" + ACTIVER + "\"").doesNotContain("action=\"" + DECLARER + "\"");
    }

    @Test
    void lAvertissementListeLesMembresEchappes() throws Exception {
        Long id = globale(false);
        Tenant pub = tenantRepository.findBySchemaName("public").orElseGet(() -> {
            Tenant t = new Tenant();
            t.setName("Public de test");
            t.setSchemaName("public");
            return tenantRepository.saveAndFlush(t);
        });
        String courriel = "membre-" + UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO users (email, password, full_name, active, tenant_id) VALUES (?, 'x', ?, true, ?)",
                courriel, "<img src=x onerror=alert(1)>", pub.getId());
        Long uid = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, courriel);
        jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id, cree_a) VALUES (?, ?, ?, now())",
                uid, pub.getId(), id);
        String html = page();
        assertThat(html).contains("périmètre partenaire").contains("&lt;img src=x onerror=alert(1)&gt;")
                .doesNotContain("<img src=x");
    }

    @Test
    void lAncienTexteNiClienteNiPartenaireADisparu() throws Exception {
        assertThat(page()).doesNotContain("ni cliente ni partenaire");
    }

    private String page() throws Exception {
        return mockMvc.perform(get(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private CustomUserDetails principal(String... roles) {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("sg-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test");
        user.setActive(true);
        user.setTenant(tenant);
        Set<Role> ensemble = new java.util.HashSet<>();
        for (String r : roles) {
            ensemble.add(new Role(r, r, "ESN"));
        }
        user.setRoles(ensemble);
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }
}
