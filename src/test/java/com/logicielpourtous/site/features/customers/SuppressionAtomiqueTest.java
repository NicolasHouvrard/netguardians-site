package com.logicielpourtous.site.features.customers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Atomicite des suppressions : SANS transaction de test, un refus de la base (cle etrangere) doit annuler aussi la
 * suppression des comptes. Les donnees sont validees puis nettoyees a la main.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SuppressionAtomiqueTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private ContactRepository contactRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private RoleRepository roleRepository;

    @MockitoBean private IdentiteContrat identite;

    private Long fiche;
    private Long contactId;
    private Long userId;

    @BeforeEach
    void preparer() {
        String marque = UUID.randomUUID().toString();
        Customer c = new Customer();
        c.setCompanyName("Atomique " + marque);
        fiche = customerRepository.saveAndFlush(c).getId();
        User u = new User();
        u.setEmail("atomique-" + marque + "@exemple.org");
        u.setPassword("x");
        u.setFullName("Membre");
        u.setActive(true);
        u.setTenant(TenantsDeTest.premier(tenantRepository));
        u.getRoles().add(roleRepository.findByName("CLIENT").orElseGet(() -> roleRepository.save(new Role("CLIENT"))));
        u.setCustomerId(fiche);
        userId = userRepository.saveAndFlush(u).getId();
        Contact ct = new Contact();
        ct.setFirstName("A");
        ct.setLastName("B");
        ct.setEmail(u.getEmail());
        ct.setCustomer(customerRepository.findById(fiche).orElseThrow());
        ct.setUserId(userId);
        contactId = contactRepository.saveAndFlush(ct).getId();
        // Table de test dont une ligne reference la fiche : la base refusera sa suppression (cle etrangere).
        jdbc.execute("CREATE TABLE IF NOT EXISTS zz_test_atomicite (customer_id bigint REFERENCES customers(id))");
        jdbc.update("INSERT INTO zz_test_atomicite (customer_id) VALUES (?)", fiche);
        // ADMIN du partenaire principal : la fiche (sans proprietaire) lui est accessible.
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of("ROLE_ADMIN"), null, null, "PARTNER"));
    }

    @AfterEach
    void nettoyer() {
        jdbc.execute("DROP TABLE IF EXISTS zz_test_atomicite");
        jdbc.update("DELETE FROM contacts WHERE customer_id = ?", fiche);
        jdbc.update("DELETE FROM users WHERE id = ?", userId);
        jdbc.update("DELETE FROM customers WHERE id = ?", fiche);
    }

    private static CustomUserDetails admin() {
        User p = new User();
        p.setEmail("personnel-" + UUID.randomUUID() + "@exemple.org");
        p.setPassword("x");
        p.setFullName("Personnel");
        p.setActive(true);
        p.setRoles(Set.of(new Role("ROLE_ADMIN", "ROLE_ADMIN", "ESN")));
        return new CustomUserDetails(p);
    }

    @Test
    void refusDeLaBaseALaSuppressionDeFicheConserveLesComptes() {
        try {
            mockMvc.perform(post("/intra/customers/delete/{id}", fiche).with(user(admin())).with(csrf()));
        }
        catch (Exception attendue) {
            // la violation de cle etrangere remonte : c'est le refus de la base
        }

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE id = ?", Integer.class, fiche))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contacts WHERE id = ?", Integer.class, contactId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, userId))
                .isEqualTo(1);
    }
}
