package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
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

/** Formulaire « partenaire principal » de l'ecran de federation : SIREN, raison sociale et e-mail. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FederationAdminControllerPartenairePrincipalTest {

    private static final String PAGE = "/intra/licence/federation";

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private LicenceServeurRepository licenceServeurRepository;

    @Test
    void enregistreSirenRaisonSocialeEtEmailEtLesAffiche() throws Exception {
        LicenceServeur serveur = serveur();

        mockMvc.perform(post(PAGE + "/serveurs/{id}/partenaire-principal", serveur.getId())
                        .with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                        .param("siren", "732 829 320")
                        .param("raisonSociale", "Dupont SARL")
                        .param("email", "contact@dupont.fr"))
                .andExpect(flash().attributeExists("successMessage"));

        LicenceServeur relu = licenceServeurRepository.findById(serveur.getId()).orElseThrow();
        assertThat(relu.getPartenairePrincipalSiren()).isEqualTo("732829320");
        assertThat(relu.getPartenairePrincipalRaisonSociale()).isEqualTo("Dupont SARL");
        assertThat(relu.getPartenairePrincipalEmail()).isEqualTo("contact@dupont.fr");

        mockMvc.perform(get(PAGE).with(user(principal("ADMIN", "ADMIN_SERVEUR"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Dupont SARL")))
                .andExpect(content().string(containsString("contact@dupont.fr")));
    }

    @Test
    void sirenSansEmailEstRefuseSansRienEcrire() throws Exception {
        LicenceServeur serveur = serveur();

        mockMvc.perform(post(PAGE + "/serveurs/{id}/partenaire-principal", serveur.getId())
                        .with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                        .param("siren", "732829320")
                        .param("raisonSociale", "Dupont SARL")
                        .param("email", ""))
                .andExpect(flash().attributeExists("errorMessage"));

        assertThat(licenceServeurRepository.findById(serveur.getId()).orElseThrow().getPartenairePrincipalSiren())
                .isNull();
    }

    @Test
    void unSirenDejaPrincipalAilleursAfficheUnMessageSansRienEcrire() throws Exception {
        LicenceServeur premier = serveur();
        LicenceServeur second = serveur();
        for (LicenceServeur s : new LicenceServeur[] {premier, second}) {
            mockMvc.perform(post(PAGE + "/serveurs/{id}/partenaire-principal", s.getId())
                    .with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                    .param("siren", "732829320").param("raisonSociale", "Dupont SARL")
                    .param("email", "contact@dupont.fr"));
        }

        assertThat(licenceServeurRepository.findById(premier.getId()).orElseThrow().getPartenairePrincipalSiren())
                .isEqualTo("732829320");
        assertThat(licenceServeurRepository.findById(second.getId()).orElseThrow().getPartenairePrincipalSiren())
                .isNull();
    }

    @Test
    void emailInvalideAfficheUneErreurSansRienEcrire() throws Exception {
        LicenceServeur serveur = serveur();

        mockMvc.perform(post(PAGE + "/serveurs/{id}/partenaire-principal", serveur.getId())
                        .with(user(principal("ADMIN", "ADMIN_SERVEUR"))).with(csrf())
                        .param("siren", "732829320")
                        .param("raisonSociale", "Dupont SARL")
                        .param("email", "pas-un-email"))
                .andExpect(flash().attribute("errorMessage", "E-mail du partenaire principal invalide."));

        LicenceServeur relu = licenceServeurRepository.findById(serveur.getId()).orElseThrow();
        assertThat(relu.getPartenairePrincipalSiren()).isNull();
        assertThat(relu.getPartenairePrincipalRaisonSociale()).isNull();
        assertThat(relu.getPartenairePrincipalEmail()).isNull();
    }

    @Test
    void unSimpleAdminRecoitUn403SurLAffichageDeLEcran() throws Exception {
        mockMvc.perform(get(PAGE).with(user(principal("ADMIN"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void unNonAdminServeurRecoitUn403()throws Exception {
        LicenceServeur serveur = serveur();

        mockMvc.perform(post(PAGE + "/serveurs/{id}/partenaire-principal", serveur.getId())
                        .with(user(principal("ADMIN"))).with(csrf())
                        .param("siren", "732829320")
                        .param("raisonSociale", "Dupont SARL")
                        .param("email", "contact@dupont.fr"))
                .andExpect(status().isForbidden());

        LicenceServeur relu = licenceServeurRepository.findById(serveur.getId()).orElseThrow();
        assertThat(relu.getPartenairePrincipalSiren()).isNull();
        assertThat(relu.getPartenairePrincipalEmail()).isNull();
    }

    private LicenceServeur serveur() {
        LicenceServeur s = new LicenceServeur();
        s.setRole(ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setAdresseDeclaree("100.64.9.9");
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        return licenceServeurRepository.saveAndFlush(s);
    }

    private CustomUserDetails principal(String... roles) {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);

        User user = new User();
        user.setEmail("fed-pp-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test " + String.join("+", roles));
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
