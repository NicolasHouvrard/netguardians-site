package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Ecran I-4 {@code /intra/licence/serveurs} : gestion du registre local des {@code
 * SecondaryServer} (module {@code licence}), sinon gerable seulement via SQL manuel, et generation
 * de jeton d'installation cote PARTNER. (L'ecran des conflits de synchronisation a ete retire.)
 *
 * <p>Classe de test externe au role MASTER par defaut (aucun {@code app.role} configure dans les
 * proprietes de test — voir {@code ServerRoleProperties}) : l'ecran principal est donc
 * teste ici SANS garde de role (coherent avec le fait qu'il est disponible quel que soit le
 * role). Le role PARTNER (bouton de generation de jeton) est teste dans {@link PartnerRoleTest},
 * avec un {@link LicenceClient} de test (pas de vrai appel HTTP sortant) injecte via {@code
 * @TestConfiguration} — meme patron d'authentification admin que {@code CompteLicenceAdminControllerTest}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class GestionServeursControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private SecondaryServerRepository secondaryServerRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private ReglageServeurRepository reglages;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void avertissementAffichePartenairePrincipalNonResoluQuandLeSirenRecuNeSResoutPas() throws Exception {
        jdbcTemplate.update("DELETE FROM reglages_serveur");
        ReglageServeur r = new ReglageServeur();
        r.setPartenairePrincipalSiren("877665544");
        reglages.saveAndFlush(r);

        mockMvc.perform(get("/intra/licence/serveurs").with(user(adminPrincipal(tenantRepository))).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Partenaire principal non résolu")))
                .andExpect(content().string(containsString("877665544")));
    }

    @Test
    void avertissementAbsentQuandAucunSirenNEstRecu() throws Exception {
        jdbcTemplate.update("DELETE FROM reglages_serveur");

        mockMvc.perform(get("/intra/licence/serveurs").with(user(adminPrincipal(tenantRepository))).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Partenaire principal non résolu"))));
    }

    // ── Step 1 : écran serveurs ────────────────────────────────────────────────

    @Test
    void listServeurs_showsStatutAndCustomerId() throws Exception {
        Customer customer = customer("Client serveur liste");
        SecondaryServer serveur = secondaryServer("Secondaire liste " + UUID.randomUUID(), ServerRole.CLIENT, customer.getId());

        mockMvc.perform(get("/intra/licence/serveurs").with(user(adminPrincipal(tenantRepository))).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(serveur.getNom())))
                .andExpect(content().string(containsString("ACTIF")))
                .andExpect(content().string(containsString(String.valueOf(customer.getId()))));
    }

    @Test
    void revokeServeur_setsStatutRevoque() throws Exception {
        SecondaryServer serveur = secondaryServer("Secondaire a revoquer " + UUID.randomUUID(), ServerRole.PARTNER, null);

        mockMvc.perform(post("/intra/licence/serveurs/{id}/revoquer", serveur.getId())
                        .with(user(adminPrincipal(tenantRepository))).with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(secondaryServerRepository.findById(serveur.getId()).orElseThrow().getStatut())
                .isEqualTo(SecondaryServer.SecondaryServerStatut.REVOQUE);
    }

    @Test
    void generateManualCode_createsUsableEnrollmentCode() throws Exception {
        String nom = "Nouveau secondaire " + UUID.randomUUID();

        mockMvc.perform(post("/intra/licence/serveurs")
                        .with(user(adminPrincipal(tenantRepository))).with(csrf())
                        .param("nom", nom)
                        .param("role", "CLIENT"))
                .andExpect(status().is3xxRedirection());

        SecondaryServer cree = secondaryServerRepository.findAll().stream()
                .filter(s -> nom.equals(s.getNom()))
                .findFirst().orElseThrow();
        assertThat(cree.getRole()).isEqualTo(ServerRole.CLIENT);
        assertThat(cree.getStatut()).isEqualTo(SecondaryServer.SecondaryServerStatut.ACTIF);
        assertThat(cree.getEnrollmentCode()).isNotBlank();
        assertThat(cree.getEnrollmentCodeExpiresAt()).isAfter(Instant.now());

        // Le code genere est consomme par le vrai POST /api/sync/enroll deja existant.
        mockMvc.perform(post("/api/sync/enroll")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enrollmentCode\":\"" + cree.getEnrollmentCode() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiKey").exists());

        assertThat(secondaryServerRepository.findById(cree.getId()).orElseThrow().getEnrollmentCode()).isNull();
    }

    @Test
    void createServeur_invalidRole_isRejectedWithoutCreatingARow() throws Exception {
        String nom = "Role invalide " + UUID.randomUUID();

        mockMvc.perform(post("/intra/licence/serveurs")
                        .with(user(adminPrincipal(tenantRepository))).with(csrf())
                        .param("nom", nom)
                        .param("role", "MASTER"))
                .andExpect(status().is3xxRedirection());

        assertThat(secondaryServerRepository.findAll().stream().noneMatch(s -> nom.equals(s.getNom()))).isTrue();
    }

    @Test
    void createServeur_unknownCustomerId_isRejectedWithoutCreatingARow() throws Exception {
        String nom = "Client inconnu " + UUID.randomUUID();

        mockMvc.perform(post("/intra/licence/serveurs")
                        .with(user(adminPrincipal(tenantRepository))).with(csrf())
                        .param("nom", nom)
                        .param("role", "CLIENT")
                        .param("customerId", "999999999"))
                .andExpect(status().is3xxRedirection());

        assertThat(secondaryServerRepository.findAll().stream().noneMatch(s -> nom.equals(s.getNom()))).isTrue();
    }

    // ── Step 5 : bouton PARTNER masqué quand le rôle n'est pas PARTNER (rôle par défaut = MASTER) ──

    @Test
    void generateJetonButton_notShownWhenRoleIsNotPartner() throws Exception {
        mockMvc.perform(get("/intra/licence/serveurs").with(user(adminPrincipal(tenantRepository))).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Générer un jeton d'installation"))));
    }

    @Test
    void generateJeton_notPartnerRole_isNotFound() throws Exception {
        mockMvc.perform(post("/intra/licence/serveurs/jetons")
                        .with(user(adminPrincipal(tenantRepository))).with(csrf())
                        .param("customerId", "1"))
                .andExpect(status().isNotFound());
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    private Customer customer(String nom) {
        Customer c = new Customer();
        c.setCompanyName(nom + " " + UUID.randomUUID());
        return customerRepository.save(c);
    }

    private SecondaryServer secondaryServer(String nom, ServerRole role, Long customerId) {
        SecondaryServer s = new SecondaryServer();
        s.setNom(nom);
        s.setRole(role);
        s.setCustomerId(customerId);
        return secondaryServerRepository.save(s);
    }

    private static CustomUserDetails adminPrincipal(TenantRepository tenantRepository) {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);

        User user = new User();
        user.setEmail("admin-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test Admin");
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role("ADMIN", "Admin", "ESN")));

        return ComptesDeTest.persister(new CustomUserDetails(user));
    }

    // ── Step 5 : rôle PARTNER — génération de jeton (LicenceClient de test, pas de vrai HTTP) ──

    @Nested
    @TestPropertySource(properties = "app.role=partner")
    @Transactional
    class PartnerRoleTest {

        @Autowired private MockMvc mockMvc;
        @Autowired private TenantRepository tenantRepository;
        @Autowired private CustomerRepository customerRepository;

        @Test
        void generateJetonForCustomer_onPartnerInstance_callsMpAndDisplaysToken() throws Exception {
            Customer customer = new Customer();
            customer.setCompanyName("Client jeton " + UUID.randomUUID());
            customer = customerRepository.save(customer);

            MvcResult result = mockMvc.perform(post("/intra/licence/serveurs/jetons")
                            .with(user(adminPrincipal(tenantRepository))).with(csrf())
                            .param("customerId", String.valueOf(customer.getId())))
                    .andExpect(status().is3xxRedirection())
                    .andReturn();

            Object flash = result.getFlashMap().get("successMessage");
            assertThat((String) flash).contains(FakeLicenceClientConfig.JETON_RENVOYE);
        }

        @Test
        void generateJetonButton_shownOnPartnerInstance() throws Exception {
            mockMvc.perform(get("/intra/licence/serveurs").with(user(adminPrincipal(tenantRepository))).with(csrf()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Générer un jeton d'installation")));
        }

        // Round de revue de securite (brief) : un customerId invalide/perime ne doit PAS declencher
        // d'appel au maitre.
        @Test
        void generateJeton_unknownCustomer_doesNotCallLicenceClient() throws Exception {
            int avant = FakeLicenceClientConfig.APPELS.get();

            mockMvc.perform(post("/intra/licence/serveurs/jetons")
                            .with(user(adminPrincipal(tenantRepository))).with(csrf())
                            .param("customerId", "999999999"))
                    .andExpect(status().is3xxRedirection());

            assertThat(FakeLicenceClientConfig.APPELS.get()).isEqualTo(avant);
        }

        @TestConfiguration
        static class FakeLicenceClientConfig {
            static final String JETON_RENVOYE = "jeton-de-test-simule";
            static final AtomicInteger APPELS = new AtomicInteger();

            @Bean
            LicenceClient licenceClient(EtatLicenceLocaleRepository etatLicenceLocaleRepository, ObjectMapper objectMapper) {
                return new LicenceClient("http://maitre-test-non-appele", etatLicenceLocaleRepository, objectMapper) {
                    @Override
                    public JetonGenere genererJeton(Long customerId) {
                        APPELS.incrementAndGet();
                        return new JetonGenere(JETON_RENVOYE, Instant.now().plusSeconds(3600));
                    }
                };
            }
        }
    }
}
