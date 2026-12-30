package com.logicielpourtous.site.features.customers;

import com.logicielpourtous.site.support.ComptesDeTest;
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
        jdbc.execute("DROP TABLE IF EXISTS zz_test_atomicite_contact");
        jdbc.execute("DROP TABLE IF EXISTS zz_test_atomicite");
        jdbc.update("DELETE FROM contacts WHERE customer_id = ?", fiche);
        jdbc.update("DELETE FROM users WHERE id = ?", userId);
        // Comptes de session enregistres par ComptesDeTest.persister (classe sans transaction de test).
        jdbc.update("DELETE FROM users_roles WHERE user_id IN (SELECT id FROM users WHERE email LIKE 'gest-%@exemple.org')");
        jdbc.update("DELETE FROM users WHERE email LIKE 'gest-%@exemple.org'");
        ComptesDeTest.nettoyerRolesCrees(jdbc);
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

    private Throwable supprimerLaFiche() {
        try {
            mockMvc.perform(post("/intra/customers/delete/{id}", fiche).with(user(admin())).with(csrf()));
        }
        catch (Exception e) {
            return e;
        }
        return null;
    }

    private static boolean causeEstUneCleEtrangere(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof org.springframework.dao.DataIntegrityViolationException) {
                return true;
            }
        }
        return false;
    }

    private int compter(String table, Long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id = ?", Integer.class, id);
    }

    @Test
    void refusDeLaBaseALaSuppressionDeFicheConserveLesComptes() {
        Throwable erreur = supprimerLaFiche();

        // Le refus vient bien de la cle etrangere, pas d'un refus d'acces en amont.
        assertThat(erreur).isNotNull();
        assertThat(causeEstUneCleEtrangere(erreur)).as(String.valueOf(erreur)).isTrue();
        assertThat(compter("customers", fiche)).isEqualTo(1);
        assertThat(compter("contacts", contactId)).isEqualTo(1);
        assertThat(compter("users", userId)).isEqualTo(1);
    }

    @Test
    void temoinSansCleEtrangereLaSuppressionReussit() {
        jdbc.update("DELETE FROM zz_test_atomicite WHERE customer_id = ?", fiche);

        Throwable erreur = supprimerLaFiche();

        assertThat(erreur).isNull();
        assertThat(compter("customers", fiche)).isZero();
        assertThat(compter("contacts", contactId)).isZero();
        assertThat(compter("users", userId)).isZero();
    }

    @Test
    void refusDeLaBaseALaSuppressionDUnContactConserveLeCompte() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS zz_test_atomicite_contact (contact_id bigint REFERENCES contacts(id))");
        jdbc.update("INSERT INTO zz_test_atomicite_contact (contact_id) VALUES (?)", contactId);
        try {
            Throwable erreur = null;
            try {
                mockMvc.perform(post("/intra/customers/{id}/contacts/{cid}/delete", fiche, contactId)
                        .with(user(admin())).with(csrf()));
            }
            catch (Exception e) {
                erreur = e;
            }
            assertThat(erreur).isNotNull();
            assertThat(causeEstUneCleEtrangere(erreur)).as(String.valueOf(erreur)).isTrue();
            assertThat(compter("contacts", contactId)).isEqualTo(1);
            assertThat(compter("users", userId)).isEqualTo(1);
        }
        finally {
            jdbc.execute("DROP TABLE IF EXISTS zz_test_atomicite_contact");
        }
    }

    @Test
    void refusDeLaBaseALaSuppressionDUnContactDeLEspaceConserveLeCompte() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS zz_test_atomicite_contact (contact_id bigint REFERENCES contacts(id))");
        jdbc.update("INSERT INTO zz_test_atomicite_contact (contact_id) VALUES (?)", contactId);
        User gestionnaire = new User();
        gestionnaire.setEmail("gest-" + UUID.randomUUID() + "@exemple.org");
        gestionnaire.setPassword("x");
        gestionnaire.setFullName("Gestionnaire");
        gestionnaire.setActive(true);
        gestionnaire.setCustomerId(fiche);
        gestionnaire.setRoles(new java.util.HashSet<>(Set.of(new Role("GESTIONNAIRE"))));
        try {
            Throwable erreur = null;
            try {
                mockMvc.perform(post("/espace/company/contacts/{cid}/delete", contactId)
                        .with(user(ComptesDeTest.persister(new CustomUserDetails(gestionnaire)))).with(csrf()));
            }
            catch (Exception e) {
                erreur = e;
            }
            assertThat(erreur).isNotNull();
            assertThat(causeEstUneCleEtrangere(erreur)).as(String.valueOf(erreur)).isTrue();
            assertThat(compter("contacts", contactId)).isEqualTo(1);
            assertThat(compter("users", userId)).isEqualTo(1);
        }
        finally {
            jdbc.execute("DROP TABLE IF EXISTS zz_test_atomicite_contact");
        }
    }
}
