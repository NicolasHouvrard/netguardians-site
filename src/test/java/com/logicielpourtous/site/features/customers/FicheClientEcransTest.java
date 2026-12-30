package com.logicielpourtous.site.features.customers;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Les ecrans de fiche societe (/intra/customers) fonctionnent sans lien vers les modules metier
 * (demandes, abonnements, NinjaOne, ESN, prospects) : vague 0 de reduction du socle.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FicheClientEcransTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private CustomUserDetails admin() {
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

    private Customer fiche() {
        Customer c = new Customer();
        c.setCompanyName("Fiche ecrans " + UUID.randomUUID());
        return customerRepository.saveAndFlush(c);
    }

    @Test
    void fiche_client_s_affiche_sans_module_metier() throws Exception {
        Customer c = fiche();

        String corps = mockMvc.perform(get("/intra/customers/" + c.getId()).with(user(admin())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(corps).contains(c.getCompanyName());
        for (String lien : List.of("/intra/tickets", "/intra/subscriptions", "/intra/customers/config",
                "to-esn", "/intra/integrations", "ninja-org")) {
            assertThat(corps).as("la fiche ne doit plus contenir « %s »", lien).doesNotContain(lien);
        }
    }

    @Test
    void formulaire_de_creation_s_affiche() throws Exception {
        mockMvc.perform(get("/intra/customers/add").with(user(admin())))
                .andExpect(status().isOk());

        String corps = mockMvc.perform(get("/intra/customers/new").with(user(admin())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(corps).as("plus de champs prospect").doesNotContain("/intra/prospects");
    }

    @Test
    void creation_d_un_client() throws Exception {
        String nom = "Client cree " + UUID.randomUUID();

        String redirection = mockMvc.perform(post("/intra/customers").with(user(admin())).with(csrf())
                        .param("companyName", nom))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();

        Customer cree = customerRepository.findAll().stream()
                .filter(x -> nom.equals(x.getCompanyName()))
                .findFirst().orElseThrow();
        assertThat(redirection).isEqualTo("/intra/customers/" + cree.getId());
        assertThat(cree.isCustomer()).isTrue();
    }

    @Test
    void liste_s_affiche() throws Exception {
        Customer c = fiche();

        String corps = mockMvc.perform(get("/intra/customers").with(user(admin())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(corps).contains(c.getCompanyName());
    }

    @Test
    void liste_montre_aussi_une_fiche_non_cliente() throws Exception {
        Customer c = fiche();
        jdbcTemplate.update("UPDATE customers SET is_customer = false WHERE id = ?", c.getId());

        String corps = mockMvc.perform(get("/intra/customers").with(user(admin())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(corps).contains(c.getCompanyName());
    }
}
