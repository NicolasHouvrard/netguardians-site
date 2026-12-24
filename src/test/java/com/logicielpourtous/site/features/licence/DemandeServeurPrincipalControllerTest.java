package com.logicielpourtous.site.features.licence;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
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
import com.logicielpourtous.site.features.clients.PartenaireReferentService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.ComptesDeTest;
import com.logicielpourtous.site.support.TenantsDeTest;

/** Action « demander un nouveau serveur » du partenaire principal : admin principal seulement, CSRF actif. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DemandeServeurPrincipalControllerTest {

    private static final String PAGE = "/intra/licence/nouveau-serveur";

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private AppartenanceRepository appartenances;
    @MockitoSpyBean private PartenaireReferentService referent;
    @MockitoBean private LicenceClient licenceClient;

    private Tenant tenant;
    private Long principal;
    private Long autre;

    @BeforeEach
    void preparer() {
        tenant = TenantsDeTest.nouveau(tenants);
        principal = societe("732829320");
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", principal);
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenant.getId(), principal);
        autre = societe("834567892");
        doReturn(principal).when(referent).partenaireDefaut();
        doReturn(true).when(referent).principalEstDesigne();
    }

    private Long societe(String siren) {
        jdbc.update("DELETE FROM societes_identites WHERE siren = ?", siren);
        return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id",
                Long.class, siren, "FR" + siren);
    }

    private CustomUserDetails adminPrincipal() {
        return ComptesDeTest.compte(users, roles, appartenances, tenant, null, "ROLE_ADMIN");
    }

    private CustomUserDetails adminAutre() {
        return ComptesDeTest.compte(users, roles, appartenances, tenant, autre, "ROLE_ADMIN");
    }

    private CustomUserDetails gestionnairePrincipal(Long societeActive) {
        return ComptesDeTest.compte(users, roles, appartenances, tenant, societeActive,
                "ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
    }

    @Test
    void unGestionnairePrincipalDansLaSocietePrincipalEnvoieLaDemande() throws Exception {
        when(licenceClient.envoyerDemandeServeur(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(LicenceClient.ResultatDemandeServeur.ENVOYEE);
        CustomUserDetails g = gestionnairePrincipal(principal);
        mockMvc.perform(get(PAGE).with(user(g))).andExpect(status().isOk());
        mockMvc.perform(post(PAGE).with(user(g)).with(csrf())
                        .param("siren", "732829320").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                        .param("motif", "un serveur"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("successMessage"));
        verify(licenceClient).envoyerDemandeServeur("732829320", "Acme", "a@exemple.test", "un serveur");
    }

    @Test
    void unPorteurDuRoleDansUneAutreSocieteOuSansSocieteRecoitUn403() throws Exception {
        for (CustomUserDetails g : new CustomUserDetails[] { gestionnairePrincipal(autre), gestionnairePrincipal(null) }) {
            mockMvc.perform(get(PAGE).with(user(g))).andExpect(status().isForbidden());
            mockMvc.perform(post(PAGE).with(user(g)).with(csrf())
                            .param("siren", "732829320").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                            .param("motif", "m"))
                    .andExpect(status().isForbidden());
        }
        verify(licenceClient, never()).envoyerDemandeServeur(any(), any(), any(), any());
    }

    @Test
    void sansJetonCsrfUnGestionnairePrincipalEstRefuse() throws Exception {
        mockMvc.perform(post(PAGE).with(user(gestionnairePrincipal(principal)))
                        .param("siren", "732829320").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                        .param("motif", "m"))
                .andExpect(status().isForbidden());
        verify(licenceClient, never()).envoyerDemandeServeur(any(), any(), any(), any());
    }

    @Test
    void lAdminPrincipalEnvoieLaDemandeAuMaitre() throws Exception {
        when(licenceClient.envoyerDemandeServeur(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(LicenceClient.ResultatDemandeServeur.ENVOYEE);

        mockMvc.perform(post(PAGE).with(user(adminPrincipal())).with(csrf())
                        .param("siren", "732829320").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                        .param("motif", "un serveur"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));

        verify(licenceClient).envoyerDemandeServeur("732829320", "Acme", "a@exemple.test", "un serveur");
    }

    @Test
    void unRefusDuMaitreEstAfficheSansRienEnvoyerDeTrop() throws Exception {
        when(licenceClient.envoyerDemandeServeur(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(LicenceClient.ResultatDemandeServeur.LIMITE_ATTEINTE);
        mockMvc.perform(post(PAGE).with(user(adminPrincipal())).with(csrf())
                        .param("siren", "732829320").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                        .param("motif", "m"))
                .andExpect(flash().attributeExists("errorMessage"));
    }

    @Test
    void uneCleNonAccepteeDonneUnMessageDistinctDeLIndisponibilite() throws Exception {
        when(licenceClient.envoyerDemandeServeur(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(LicenceClient.ResultatDemandeServeur.CLE_NON_ACCEPTEE);
        var flash = mockMvc.perform(post(PAGE).with(user(adminPrincipal())).with(csrf())
                        .param("siren", "732829320").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                        .param("motif", "m"))
                .andReturn().getFlashMap();
        String message = String.valueOf(flash.get("errorMessage"));
        org.assertj.core.api.Assertions.assertThat(message).contains("reconnu").doesNotContain("injoignable");
    }

    @Test
    void lesSautsDeLigneDuNavigateurNeComptentQueParUnCaractere() throws Exception {
        when(licenceClient.envoyerDemandeServeur(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(LicenceClient.ResultatDemandeServeur.ENVOYEE);
        String motif = "a\r\n".repeat(500); // 1000 caracteres cote navigateur, 1500 une fois envoyes
        mockMvc.perform(post(PAGE).with(user(adminPrincipal())).with(csrf())
                        .param("siren", "732829320").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                        .param("motif", motif))
                .andExpect(flash().attributeExists("successMessage"));
        verify(licenceClient).envoyerDemandeServeur("732829320", "Acme", "a@exemple.test", "a\n".repeat(500));
    }

    @Test
    void laSaisieEstConserveeEtEchappeeApresUneErreur() throws Exception {
        var flash = mockMvc.perform(post(PAGE).with(user(adminPrincipal())).with(csrf())
                        .param("siren", "000").param("raisonSociale", "<b>Acme</b>").param("email", "a@exemple.test")
                        .param("motif", "mon motif"))
                .andExpect(flash().attributeExists("errorMessage"))
                .andReturn().getFlashMap();
        String html = mockMvc.perform(get(PAGE).with(user(adminPrincipal())).flashAttrs(flash))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(html).contains("&lt;b&gt;Acme&lt;/b&gt;").contains("mon motif")
                .doesNotContain("<b>Acme</b>");
    }

    @Test
    void lEcranDesDemandesDePartenariatPorteLeLienVersLaDemandeDeServeur() throws Exception {
        String html = mockMvc.perform(get("/intra/demandes-partenariat").with(user(adminPrincipal())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(html).contains("href=\"/intra/licence/nouveau-serveur\"");
    }

    @Test
    void unSirenInvalideNEstMemePasEnvoye() throws Exception {
        mockMvc.perform(post(PAGE).with(user(adminPrincipal())).with(csrf())
                        .param("siren", "834567890").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                        .param("motif", "m"))
                .andExpect(flash().attributeExists("errorMessage"));
        verify(licenceClient, never()).envoyerDemandeServeur(any(), any(), any(), any());
    }

    @Test
    void unAdminNonPrincipalRecoitUn403() throws Exception {
        mockMvc.perform(get(PAGE).with(user(adminAutre()))).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).with(user(adminAutre())).with(csrf())
                        .param("siren", "732829320").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                        .param("motif", "m"))
                .andExpect(status().isForbidden());
        verify(licenceClient, never()).envoyerDemandeServeur(any(), any(), any(), any());
    }

    @Test
    void unCompteSansRoleAdminRecoitUn403() throws Exception {
        CustomUserDetails gestionnaire = ComptesDeTest.compte(users, roles, appartenances, tenant, autre,
                "ROLE_GESTIONNAIRE");
        mockMvc.perform(get(PAGE).with(user(gestionnaire))).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).with(user(gestionnaire)).with(csrf())).andExpect(status().isForbidden());
    }

    @Test
    void sansJetonCsrfLePostEstRefuse() throws Exception {
        mockMvc.perform(post(PAGE).with(user(adminPrincipal()))
                        .param("siren", "732829320").param("raisonSociale", "Acme").param("email", "a@exemple.test")
                        .param("motif", "m"))
                .andExpect(status().isForbidden());
        verify(licenceClient, never()).envoyerDemandeServeur(any(), any(), any(), any());
    }

    @Test
    void lAdminPrincipalVoitLaPage() throws Exception {
        mockMvc.perform(get(PAGE).with(user(adminPrincipal()))).andExpect(status().isOk());
    }
}
