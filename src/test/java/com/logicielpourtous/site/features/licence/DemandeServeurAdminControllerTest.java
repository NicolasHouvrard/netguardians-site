package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/** Ecran Maitre {@code /intra/licence/demandes-serveur} : reserve a l'ADMIN Serveur, traitement manuel. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DemandeServeurAdminControllerTest {

    private static final String PAGE = "/intra/licence/demandes-serveur";

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private CompteLicenceRepository comptes;
    @Autowired private LicenceServeurRepository serveurs;
    @Autowired private DemandeServeurRepository demandes;

    @Test
    void unSimpleAdminNeVoitPasLEcranMaitre() throws Exception {
        DemandeServeur d = demande("Acme", "m");
        mockMvc.perform(get(PAGE).with(user(principal("ADMIN")))).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/traiter").with(user(principal("ADMIN"))).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(principal("ADMIN"))).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/approuver").with(user(principal("ADMIN"))).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo(DemandeServeur.RECUE);
    }

    @Test
    void approuverCreeLeServeurEtEnregistreLAuteurDeLaSession() throws Exception {
        DemandeServeur d = demande("Acme", "m");
        CustomUserDetails admin = principal("ADMIN", "ADMIN_SERVEUR");

        mockMvc.perform(post(PAGE + "/" + d.getId() + "/approuver").with(user(admin)).with(csrf())
                        .param("traiteePar", "usurpateur").param("siren", "123456789"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));

        DemandeServeur apres = demandes.findById(d.getId()).orElseThrow();
        assertThat(apres.getStatut()).isEqualTo(DemandeServeur.TRAITEE);
        assertThat(apres.getTraiteePar()).isEqualTo(admin.getUsername());
        LicenceServeur cree = serveurs.findAll().stream()
                .filter(s -> d.getSiren().equals(s.getPartenairePrincipalSiren())).findFirst().orElseThrow();
        assertThat(cree.getPartenairePrincipalRaisonSociale()).isEqualTo("Acme");
        assertThat(cree.getCleApiHash()).isNull();
    }

    @Test
    void approuverUneDemandeDejaApprouvee_DonneUnMessageFixeSansRienCreer() throws Exception {
        DemandeServeur d = demande("Acme", "m");
        var admin = principal("ADMIN", "ADMIN_SERVEUR");
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/approuver").with(user(admin)).with(csrf()));
        long avant = serveurs.count();

        mockMvc.perform(post(PAGE + "/" + d.getId() + "/approuver").with(user(admin)).with(csrf()))
                .andExpect(flash().attributeExists("errorMessage"))
                .andExpect(flash().attributeCount(1));
        assertThat(serveurs.count()).isEqualTo(avant);
    }

    @Test
    void lEcranProposeLActionApprouver() throws Exception {
        DemandeServeur d = demande("Acme", "m");
        String html = mockMvc.perform(get(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains(PAGE + "/" + d.getId() + "/approuver");
    }

    @Test
    void unAdminServeurVoitLesDemandes() throws Exception {
        demande("Societe Visible", "motif visible");
        String html = mockMvc.perform(get(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Societe Visible").contains("motif visible");
    }

    @Test
    void lesTextesDesDemandesSontEchappes() throws Exception {
        demande("<script>alert(1)</script>", "<img src=x onerror=alert(2)>");
        String html = mockMvc.perform(get(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).doesNotContain("<script>alert(1)").doesNotContain("<img src=x")
                .contains("&lt;script&gt;alert(1)");
    }

    @Test
    void traiterEnregistreLAuteurDeLaSessionEtNeCreeAucuneLicence() throws Exception {
        DemandeServeur d = demande("Acme", "m");
        long licences = serveurs.count();
        long comptesAvant = comptes.count();
        CustomUserDetails admin = principal("ADMIN", "ADMIN_SERVEUR");

        mockMvc.perform(post(PAGE + "/" + d.getId() + "/traiter").with(user(admin)).with(csrf())
                        .param("traiteePar", "usurpateur"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));

        DemandeServeur apres = demandes.findById(d.getId()).orElseThrow();
        assertThat(apres.getStatut()).isEqualTo(DemandeServeur.TRAITEE);
        assertThat(apres.getTraiteePar()).isEqualTo(admin.getUsername()).isNotEqualTo("usurpateur");
        assertThat(apres.getTraiteeA()).isNotNull();
        assertThat(serveurs.count()).isEqualTo(licences);
        assertThat(comptes.count()).isEqualTo(comptesAvant);
    }

    @Test
    void lEcranDeFederationPorteLeLienVersLesDemandes() throws Exception {
        String html = mockMvc.perform(get("/intra/licence/federation").with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("href=\"/intra/licence/demandes-serveur\"");
    }

    @Test
    void refuserMarqueLaDemandeRefusee() throws Exception {
        DemandeServeur d = demande("Acme", "m");
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(principal("ADMIN", "ADMIN_SERVEUR")))
                        .with(csrf()))
                .andExpect(flash().attributeExists("successMessage"));
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo(DemandeServeur.REFUSEE);
    }

    @Test
    void uneDemandeDejaTranchee_NEstPasRetranchee() throws Exception {
        DemandeServeur d = demande("Acme", "m");
        var admin = principal("ADMIN", "ADMIN_SERVEUR");
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/traiter").with(user(admin)).with(csrf()));
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(admin)).with(csrf()))
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo(DemandeServeur.TRAITEE);
    }

    @Test
    void uneDemandeInconnueDonneUnMessageSansEffet() throws Exception {
        mockMvc.perform(post(PAGE + "/" + Long.MAX_VALUE + "/traiter").with(user(principal("ADMIN", "ADMIN_SERVEUR")))
                        .with(csrf()))
                .andExpect(flash().attributeExists("errorMessage"));
    }

    @Test
    void sansJetonCsrfLesPostSontRefuses() throws Exception {
        DemandeServeur d = demande("Acme", "m");
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/traiter").with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isForbidden());
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo(DemandeServeur.RECUE);
    }

    // ── utilitaires ──────────────────────────────────────────────────────────

    private DemandeServeur demande(String raison, String motif) {
        CompteLicence c = new CompteLicence();
        c.setLogin("compte-licence-" + UUID.randomUUID());
        c.setMotDePasseHash("x");
        c.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        c.setFrequence(CompteLicence.Frequence.MENSUEL);
        c.setNombreServeursAutorises(5);
        c.setActif(true);
        c = comptes.save(c);
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(c.getId());
        s.setRole(ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        s = serveurs.save(s);
        DemandeServeur d = new DemandeServeur();
        d.setLicenceServeurId(s.getId());
        d.setSiren("732829320");
        d.setRaisonSociale(raison);
        d.setEmail("contact@exemple.test");
        d.setMotif(motif);
        return demandes.saveAndFlush(d);
    }

    private CustomUserDetails principal(String... roles) {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("ds-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test");
        user.setActive(true);
        user.setTenant(tenant);
        Set<Role> ensemble = new HashSet<>();
        for (String r : roles) {
            ensemble.add(new Role(r, r, "ESN"));
        }
        user.setRoles(ensemble);
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }
}
