package com.logicielpourtous.site.features.espace;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import com.logicielpourtous.site.features.portal.PortalUserService;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.ProprietaireFicheDeTest;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Comptes de portail : seuls les roles CLIENT et GESTIONNAIRE peuvent leur etre donnes, la gestion de la
 * societe est reservee au gestionnaire (et a l'administrateur), et un utilisateur garde la main
 * sur son propre profil. Vraie chaine web, transaction annulee en fin de test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RolesComptesPortailWebTest {

    private static final int REFUSE = 403;

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private PortalUserService portalUserService;
    @Autowired private JdbcTemplate jdbc;

    private Customer societe;
    private Long partenaire;

    @BeforeEach
    void societeDeTest() {
        TenantsDeTest.premier(tenantRepository);
        Customer c = new Customer();
        c.setCompanyName("Societe portail " + UUID.randomUUID());
        societe = customerRepository.saveAndFlush(c);
    }

    private static String adresse() {
        return "portail-" + UUID.randomUUID() + "@exemple.org";
    }

    private CustomUserDetails membre(String... roles) {
        User u = new User();
        u.setEmail(adresse());
        u.setPassword("x");
        u.setFullName("Membre");
        u.setActive(true);
        u.setCustomerId(societe.getId());
        Set<Role> r = new java.util.HashSet<>();
        for (String nom : roles) r.add(new Role(nom));
        u.setRoles(r);
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }

    private CustomUserDetails client() { return membre("CLIENT"); }

    private CustomUserDetails gestionnaire() { return membre("GESTIONNAIRE"); }

    /** Personnel du partenaire proprietaire de la fiche : la regle d'appartenance ne l'ouvre qu'a SES fiches. */
    private CustomUserDetails administrateurInterne() {
        return interne("ROLE_ADMIN");
    }

    private CustomUserDetails interne(String role) {
        if (partenaire == null) {
            partenaire = ProprietaireFicheDeTest.donnerUnPartenaire(jdbc, societe.getId());
        }
        return ProprietaireFicheDeTest.personnelDuPartenaire(TenantsDeTest.premier(tenantRepository), partenaire,
                role);
    }

    /** Statut HTTP de la reponse, ou -1 si la requete a ete rejetee par une exception. */
    private int executer(RequestBuilder requete) {
        try {
            MvcResult r = mockMvc.perform(requete).andReturn();
            return r.getResponse().getStatus();
        } catch (Exception e) {
            return -1;
        }
    }

    private Set<String> rolesDe(String email) {
        Optional<User> u = userRepository.findByEmail(email);
        return u.map(x -> x.getRoles().stream().map(Role::getName)
                        .collect(java.util.stream.Collectors.toSet()))
                .orElse(Set.of());
    }

    // ---------- Societe ----------

    @Test
    void un_client_ne_modifie_pas_la_societe() {
        String avant = societe.getPhone();

        assertThat(executer(get("/espace/company").with(user(client())))).isEqualTo(REFUSE);
        assertThat(executer(post("/espace/company").param("phone", "0102030405")
                .with(user(client())).with(csrf()))).isEqualTo(REFUSE);
        assertThat(executer(post("/espace/company/sites").param("name", "Annexe")
                .with(user(client())).with(csrf()))).isEqualTo(REFUSE);

        assertThat(customerRepository.findById(societe.getId())).get()
                .extracting(Customer::getPhone).isEqualTo(avant);
    }

    @Test
    void un_gestionnaire_modifie_la_societe() {
        int statut = executer(post("/espace/company").param("phone", "0102030405")
                .with(user(gestionnaire())).with(csrf()));

        assertThat(statut).isEqualTo(302);
        assertThat(customerRepository.findById(societe.getId())).get()
                .extracting(Customer::getPhone).isEqualTo("0102030405");
    }

    // ---------- Profil ----------

    @Test
    void un_client_modifie_son_propre_profil() {
        String email = adresse();
        User u = portalUserService.createExplicit(email, "Avant", "mot-de-passe", societe.getId(), "CLIENT").user();
        userRepository.flush();

        int statut = executer(post("/espace/profile").param("fullName", "Apres")
                .with(user(ComptesDeTest.persister(new CustomUserDetails(u)))).with(csrf()));

        assertThat(statut).isEqualTo(302);
        assertThat(userRepository.findByEmail(email)).get().extracting(User::getFullName).isEqualTo("Apres");
    }

    // ---------- Fiche client (intranet) ----------

    @Test
    void le_personnel_cree_des_acces_portail_mais_pas_de_compte_interne_depuis_la_fiche_client() {
        // Creer un acces portail (compte de connexion) est reserve a l'ADMIN du partenaire proprietaire de la fiche
        // (spec fiche-societe-coeur) ; un role interne reste refuse quel que soit l'appelant.
        String utilisateur = adresse();
        String interne = adresse();

        executer(post("/intra/customers/{id}/contacts", societe.getId()).param("firstName", "U")
                .param("lastName", "Un").param("email", utilisateur).param("password", "mot-de-passe")
                .param("role", "GESTIONNAIRE").with(user(administrateurInterne())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts", societe.getId()).param("firstName", "I")
                .param("lastName", "Deux").param("email", interne).param("password", "mot-de-passe")
                .param("role", "ROLE_ADMIN").with(user(administrateurInterne())).with(csrf()));

        assertThat(rolesDe(utilisateur)).containsExactly("ROLE_GESTIONNAIRE");
        assertThat(rolesDe(interne)).isSubsetOf("ROLE_CLIENT", "ROLE_GESTIONNAIRE");
    }

    // ---------- Service ----------

    @Test
    void le_service_ne_donne_a_un_compte_de_portail_que_les_roles_client_ou_gestionnaire() {
        String email = adresse();
        assertThatThrownBy(() -> portalUserService.createExplicit(email, "N", "mot-de-passe", societe.getId(),
                "ROLE_ADMIN")).isInstanceOf(IllegalArgumentException.class);
        assertThat(userRepository.findByEmail(email)).isEmpty();

        assertThat(portalUserService.createExplicit(adresse(), "N", "mot-de-passe", societe.getId(), "CLIENT")
                .user().getRoles()).extracting(Role::getName).containsExactly("ROLE_CLIENT");
        assertThat(portalUserService.createExplicit(adresse(), "N", "mot-de-passe", societe.getId(), "GESTIONNAIRE")
                .user().getRoles()).extracting(Role::getName).containsExactly("ROLE_GESTIONNAIRE");
    }
}
