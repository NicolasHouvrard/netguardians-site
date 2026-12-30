package com.logicielpourtous.site.features.customers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Mots de passe et adresses poses par le personnel ou un administrateur depuis l'intranet : refuses pour un compte
 * ouvert seulement par la connexion unique, inchanges pour un compte ordinaire. Vraie chaine web, transaction annulee.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MotDePasseComptesSsoWebTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ComptesAdministrateurs comptes;
    @Autowired private UserRepository userRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private ContactRepository contactRepository;
    @PersistenceContext private EntityManager entityManager;

    /** Le code teste rattache les comptes qu'il cree au tenant du serveur : il en faut un, meme sur une base vide. */
    @BeforeEach
    void tenantDuServeur() {
        TenantsDeTest.premier(tenantRepository);
    }

    /** Compte, sa fiche client et son contact, tels que l'intranet les manipule. */
    private record Cible(Long customerId, Long contactId, Long userId, String email, String empreinte) {}

    private static String adresse() {
        return "e2-" + UUID.randomUUID() + "@exemple.org";
    }

    private Cible cible(boolean federe) {
        Customer client = new Customer();
        client.setCompanyName("Client e2 " + UUID.randomUUID());
        client = customerRepository.saveAndFlush(client);
        User u;
        if (federe) {
            u = userRepository.findById(comptes.creerAdministrateurSansMotDePasse(adresse())).orElseThrow();
        } else {
            u = new User();
            u.setEmail(adresse());
            u.setPassword("$2a$10$ancienneEmpreinteFictiveAncienneEmpreinteFictiveAnc");
            u.setFullName("Membre");
            u.setActive(true);
            u.setTenant(TenantsDeTest.premier(tenantRepository));
            u.getRoles().add(roleRepository.findByName("CLIENT")
                    .orElseGet(() -> roleRepository.save(new Role("CLIENT"))));
        }
        u.setCustomerId(client.getId());
        u = userRepository.saveAndFlush(u);
        Contact c = new Contact();
        c.setFirstName("A");
        c.setLastName("B");
        c.setEmail(u.getEmail());
        c.setCustomer(client);
        c.setUserId(u.getId());
        c = contactRepository.saveAndFlush(c);
        Cible cible = new Cible(client.getId(), c.getId(), u.getId(), u.getEmail(), u.getPassword());
        entityManager.flush();
        entityManager.clear();
        return cible;
    }

    private User relire(Cible c) {
        entityManager.flush();
        entityManager.clear();
        return userRepository.findById(c.userId()).orElseThrow();
    }

    private static CustomUserDetails personnel(String role) {
        User p = new User();
        p.setEmail("personnel-" + UUID.randomUUID() + "@exemple.org");
        p.setPassword("x");
        p.setFullName("Personnel");
        p.setActive(true);
        p.setRoles(Set.of(new Role(role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(p));
    }

    private static final List<String> ROLES_INTRANET = List.of("ROLE_USER", "ROLE_ADMIN");

    private void reinitialiserParFiche(Cible c, String role) throws Exception {
        mockMvc.perform(post("/intra/customers/{id}/contacts/{cid}/reset-password", c.customerId(), c.contactId())
                .param("password", "mot-de-passe-pose")
                .with(user(personnel(role))).with(csrf()));
    }

    private void modifierMembre(Cible c, String role, String nouvelleAdresse) throws Exception {
        mockMvc.perform(post("/intra/customers/{id}/team/{userId}/edit", c.customerId(), c.userId())
                .param("fullName", "Nom").param("email", nouvelleAdresse).param("password", "mot-de-passe-pose")
                .param("role", "CLIENT")
                .with(user(personnel(role))).with(csrf()));
    }

    // ---------- CustomerController.resetPassword ----------

    @Test
    void fiche_client_reinitialisation_refusee_pour_un_compte_federe() throws Exception {
        for (String role : ROLES_INTRANET) {
            Cible c = cible(true);

            reinitialiserParFiche(c, role);

            User apres = relire(c);
            assertThat(apres.getPassword()).as(role).isEqualTo(c.empreinte());
            assertThat(apres.isMustChangePassword()).as(role).isFalse();
        }
    }

    @Test
    void fiche_client_reinitialisation_inchangee_pour_un_compte_ordinaire() throws Exception {
        Cible c = cible(false);

        reinitialiserParFiche(c, "ROLE_ADMIN");

        User apres = relire(c);
        assertThat(apres.getPassword()).isNotEqualTo(c.empreinte());
        assertThat(apres.isMustChangePassword()).isTrue();
    }

    // ---------- CustomerController.editTeamMember ----------

    @Test
    void equipe_modification_refusee_pour_un_compte_federe() throws Exception {
        for (String role : ROLES_INTRANET) {
            Cible c = cible(true);

            modifierMembre(c, role, adresse());

            User apres = relire(c);
            assertThat(apres.getPassword()).as(role).isEqualTo(c.empreinte());
            assertThat(apres.getEmail()).as(role).isEqualTo(c.email());
            assertThat(apres.isMustChangePassword()).as(role).isFalse();
        }
    }

    @Test
    void equipe_modification_d_un_compte_ordinaire_efface_la_verification_de_la_nouvelle_adresse() throws Exception {
        Cible c = cible(false);
        String nouvelle = adresse();

        modifierMembre(c, "ROLE_ADMIN", nouvelle);

        User apres = relire(c);
        assertThat(apres.getEmail()).isEqualTo(nouvelle);
        assertThat(apres.getEmailVerifiedAt()).isNull();
        assertThat(apres.getPassword()).isNotEqualTo(c.empreinte());
        assertThat(apres.getFullName()).isEqualTo("Nom");
    }

    // ---------- IntraUserController.resetPassword ----------

    @Test
    void utilisateurs_reinitialisation_refusee_pour_un_compte_federe() throws Exception {
        Cible c = cible(true);

        mockMvc.perform(post("/intra/users/{id}/reset-password", c.userId())
                .with(user(personnel("ROLE_ADMIN"))).with(csrf()));

        assertThat(relire(c).getPassword()).isEqualTo(c.empreinte());
    }

    @Test
    void utilisateurs_reinitialisation_inchangee_pour_un_compte_ordinaire() throws Exception {
        Cible c = cible(false);

        mockMvc.perform(post("/intra/users/{id}/reset-password", c.userId())
                .with(user(personnel("ROLE_ADMIN"))).with(csrf()));

        assertThat(relire(c).getPassword()).isNotEqualTo(c.empreinte());
    }
}
