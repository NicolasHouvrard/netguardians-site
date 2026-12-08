package com.logicielpourtous.site.features.espace;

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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Contact;
import com.logicielpourtous.site.features.customers.ContactRepository;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import com.logicielpourtous.site.features.integration.ClientIntegrationRepository;
import com.logicielpourtous.site.features.portal.PortalUserService;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Comptes de portail : seuls les roles CLIENT et GESTIONNAIRE peuvent leur etre donnes, la gestion de l'equipe, de la
 * societe et de ses integrations est reservee au gestionnaire (et a l'administrateur), et un utilisateur garde la main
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
    @Autowired private ContactRepository contactRepository;
    @Autowired private ClientIntegrationRepository integrationRepository;
    @Autowired private PortalUserService portalUserService;

    private Customer societe;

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
        return new CustomUserDetails(u);
    }

    private CustomUserDetails client() { return membre("CLIENT"); }

    private CustomUserDetails gestionnaire() { return membre("GESTIONNAIRE"); }

    private CustomUserDetails personnelInterne() {
        User u = new User();
        u.setEmail(adresse());
        u.setPassword("x");
        u.setFullName("Interne");
        u.setActive(true);
        u.setRoles(Set.of(new Role("ROLE_USER", "ROLE_USER", "ESN")));
        return new CustomUserDetails(u);
    }

    private Contact contactSansCompte() {
        Contact c = new Contact();
        c.setFirstName("Jean");
        c.setLastName("Martin");
        c.setEmail(adresse());
        c.setCustomer(societe);
        return contactRepository.saveAndFlush(c);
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

    // ---------- Equipe ----------

    @Test
    void un_client_ne_voit_pas_la_page_equipe() throws Exception {
        assertThat(executer(get("/espace/team").with(user(client())))).isEqualTo(REFUSE);
    }

    @Test
    void un_client_ne_peut_ni_ajouter_ni_ouvrir_d_acces_dans_l_equipe() {
        String email = adresse();
        Contact contact = contactSansCompte();

        int ajout = executer(post("/espace/team/add").param("firstName", "A").param("lastName", "B")
                .param("email", email).param("role", "CLIENT").with(user(client())).with(csrf()));
        int acces = executer(post("/espace/team/contacts/{cid}/create-access", contact.getId())
                .param("role", "CLIENT").with(user(client())).with(csrf()));

        assertThat(ajout).isEqualTo(REFUSE);
        assertThat(acces).isEqualTo(REFUSE);
        assertThat(userRepository.findByEmail(email)).isEmpty();
        assertThat(userRepository.findByEmail(contact.getEmail())).isEmpty();
    }

    @Test
    void un_client_ne_peut_ni_modifier_ni_supprimer_ni_changer_le_role_d_un_membre() {
        Contact contact = contactSansCompte();
        for (String action : new String[] {"update", "revoke-access", "delete", "promote", "demote"}) {
            int statut = executer(post("/espace/team/contacts/{cid}/" + action, contact.getId())
                    .param("firstName", "X").param("lastName", "Y")
                    .with(user(client())).with(csrf()));
            assertThat(statut).as(action).isEqualTo(REFUSE);
        }
        assertThat(contactRepository.findById(contact.getId())).get()
                .extracting(Contact::getFirstName).isEqualTo("Jean");
    }

    @Test
    void un_gestionnaire_ajoute_un_utilisateur_et_un_gestionnaire() {
        String utilisateur = adresse();
        String autreGestionnaire = adresse();

        int a = executer(post("/espace/team/add").param("firstName", "U").param("lastName", "Un")
                .param("email", utilisateur).param("role", "CLIENT").with(user(gestionnaire())).with(csrf()));
        int b = executer(post("/espace/team/add").param("firstName", "G").param("lastName", "Deux")
                .param("email", autreGestionnaire).param("role", "GESTIONNAIRE")
                .with(user(gestionnaire())).with(csrf()));

        assertThat(a).isEqualTo(302);
        assertThat(b).isEqualTo(302);
        assertThat(rolesDe(utilisateur)).containsExactly("CLIENT");
        assertThat(rolesDe(autreGestionnaire)).containsExactly("GESTIONNAIRE");
        assertThat(userRepository.findByEmail(utilisateur)).get()
                .extracting(User::getCustomerId).isEqualTo(societe.getId());
    }

    @Test
    void un_gestionnaire_ouvre_un_acces_utilisateur_a_un_contact() {
        Contact contact = contactSansCompte();

        int statut = executer(post("/espace/team/contacts/{cid}/create-access", contact.getId())
                .param("role", "CLIENT").with(user(gestionnaire())).with(csrf()));

        assertThat(statut).isEqualTo(302);
        assertThat(rolesDe(contact.getEmail())).containsExactly("CLIENT");
    }

    @Test
    void un_gestionnaire_ne_peut_pas_creer_un_compte_avec_un_role_interne() {
        for (String role : new String[] {"ROLE_ADMIN", "ADMIN", "ROLE_USER", "USER", "COMMERCIAL"}) {
            String email = adresse();
            executer(post("/espace/team/add").param("firstName", "A").param("lastName", "B")
                    .param("email", email).param("role", role).with(user(gestionnaire())).with(csrf()));
            assertThat(rolesDe(email)).as(role).isSubsetOf("CLIENT", "GESTIONNAIRE");

            Contact contact = contactSansCompte();
            executer(post("/espace/team/contacts/{cid}/create-access", contact.getId())
                    .param("role", role).with(user(gestionnaire())).with(csrf()));
            assertThat(rolesDe(contact.getEmail())).as(role).isSubsetOf("CLIENT", "GESTIONNAIRE");
        }
    }

    // ---------- Societe et integrations ----------

    @Test
    void un_client_ne_modifie_pas_la_societe() {
        String avant = societe.getPhone();

        assertThat(executer(get("/espace/company").with(user(client())))).isEqualTo(REFUSE);
        assertThat(executer(post("/espace/company").param("phone", "0102030405")
                .with(user(client())).with(csrf()))).isEqualTo(REFUSE);
        String email = adresse();
        assertThat(executer(post("/espace/company/contacts").param("firstName", "A").param("lastName", "B")
                .param("email", email).with(user(client())).with(csrf()))).isEqualTo(REFUSE);
        assertThat(executer(post("/espace/company/sites").param("name", "Annexe")
                .with(user(client())).with(csrf()))).isEqualTo(REFUSE);

        assertThat(customerRepository.findById(societe.getId())).get()
                .extracting(Customer::getPhone).isEqualTo(avant);
        assertThat(userRepository.findByEmail(email)).isEmpty();
    }

    @Test
    void un_gestionnaire_modifie_la_societe() {
        int statut = executer(post("/espace/company").param("phone", "0102030405")
                .with(user(gestionnaire())).with(csrf()));

        assertThat(statut).isEqualTo(302);
        assertThat(customerRepository.findById(societe.getId())).get()
                .extracting(Customer::getPhone).isEqualTo("0102030405");
    }

    @Test
    void un_client_ne_declare_pas_d_integration_pour_la_societe() {
        int statut = executer(post("/espace/config").param("serviceType",
                        com.logicielpourtous.site.features.integration.ClientIntegration.ServiceType.values()[0].name())
                .with(user(client())).with(csrf()));

        assertThat(statut).isEqualTo(REFUSE);
        assertThat(integrationRepository.findByCustomerIdOrderByServiceTypeAscLabelAsc(societe.getId())).isEmpty();
    }

    @Test
    void un_gestionnaire_declare_une_integration_pour_la_societe() {
        int statut = executer(post("/espace/config").param("serviceType",
                        com.logicielpourtous.site.features.integration.ClientIntegration.ServiceType.values()[0].name())
                .with(user(gestionnaire())).with(csrf()));

        assertThat(statut).isEqualTo(302);
        assertThat(integrationRepository.findByCustomerIdOrderByServiceTypeAscLabelAsc(societe.getId())).hasSize(1);
    }

    // ---------- Profil ----------

    @Test
    void un_client_modifie_son_propre_profil() {
        String email = adresse();
        User u = portalUserService.createExplicit(email, "Avant", "mot-de-passe", societe.getId(), "CLIENT").user();
        userRepository.flush();

        int statut = executer(post("/espace/profile").param("fullName", "Apres")
                .with(user(new CustomUserDetails(u))).with(csrf()));

        assertThat(statut).isEqualTo(302);
        assertThat(userRepository.findByEmail(email)).get().extracting(User::getFullName).isEqualTo("Apres");
    }

    // ---------- Fiche client (intranet) ----------

    @Test
    void le_personnel_cree_des_acces_portail_mais_pas_de_compte_interne_depuis_la_fiche_client() {
        String utilisateur = adresse();
        String interne = adresse();

        executer(post("/intra/customers/{id}/contacts", societe.getId()).param("firstName", "U")
                .param("lastName", "Un").param("email", utilisateur).param("password", "mot-de-passe")
                .param("role", "GESTIONNAIRE").with(user(personnelInterne())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts", societe.getId()).param("firstName", "I")
                .param("lastName", "Deux").param("email", interne).param("password", "mot-de-passe")
                .param("role", "ROLE_ADMIN").with(user(personnelInterne())).with(csrf()));

        assertThat(rolesDe(utilisateur)).containsExactly("GESTIONNAIRE");
        assertThat(rolesDe(interne)).isSubsetOf("CLIENT", "GESTIONNAIRE");
    }

    // ---------- Service ----------

    @Test
    void le_service_ne_donne_a_un_compte_de_portail_que_les_roles_client_ou_gestionnaire() {
        String email = adresse();
        assertThatThrownBy(() -> portalUserService.createExplicit(email, "N", "mot-de-passe", societe.getId(),
                "ROLE_ADMIN")).isInstanceOf(IllegalArgumentException.class);
        assertThat(userRepository.findByEmail(email)).isEmpty();

        assertThat(portalUserService.createExplicit(adresse(), "N", "mot-de-passe", societe.getId(), "CLIENT")
                .user().getRoles()).extracting(Role::getName).containsExactly("CLIENT");
        assertThat(portalUserService.createExplicit(adresse(), "N", "mot-de-passe", societe.getId(), "GESTIONNAIRE")
                .user().getRoles()).extracting(Role::getName).containsExactly("GESTIONNAIRE");
    }
}
