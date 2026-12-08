package com.logicielpourtous.site.features.customers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Comptes geres depuis les ecrans clients (fiche client de l'intranet, equipe de l'espace client) : le personnel et le
 * gestionnaire gerent les comptes CLIENT et GESTIONNAIRE ; les autres comptes ne se gerent la que par un administrateur.
 * Les formulaires de contact ne fixent pas le compte lie. Vraie chaine web, transaction annulee en fin de test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ComptesGeresDepuisLesEcransClientsWebTest {

    private static final String EMPREINTE = "$2a$10$empreinteDeDepartFictiveEmpreinteDeDepartFictiveEmp";

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private ContactRepository contactRepository;
    @Autowired private SiteRepository siteRepository;
    @PersistenceContext private EntityManager entityManager;

    private Customer societe;

    @BeforeEach
    void societeDeTest() {
        TenantsDeTest.premier(tenantRepository);
        Customer c = new Customer();
        c.setCompanyName("Societe comptes " + UUID.randomUUID());
        societe = customerRepository.saveAndFlush(c);
    }

    // ---------- Donnees ----------

    private static String adresse() {
        return "comptes-" + UUID.randomUUID() + "@exemple.org";
    }

    private Role role(String nom) {
        return roleRepository.findByName(nom).orElseGet(() -> roleRepository.save(new Role(nom)));
    }

    /** Compte enregistre, rattache ou non a la societe de test. */
    private User compte(Long customerId, String... roles) {
        User u = new User();
        u.setEmail(adresse());
        u.setPassword(EMPREINTE);
        u.setFullName("Titulaire");
        u.setActive(true);
        u.setTenant(TenantsDeTest.premier(tenantRepository));
        u.setCustomerId(customerId);
        for (String r : roles) u.getRoles().add(role(r));
        return userRepository.saveAndFlush(u);
    }

    private Contact contactLie(User u) {
        Contact c = new Contact();
        c.setFirstName("Jean");
        c.setLastName("Martin");
        c.setEmail(u.getEmail());
        c.setCustomer(societe);
        c.setUserId(u.getId());
        return contactRepository.saveAndFlush(c);
    }

    private User relire(Long id) {
        entityManager.flush();
        entityManager.clear();
        return userRepository.findById(id).orElse(null);
    }

    private Set<String> roles(User u) {
        return u.getRoles().stream().map(Role::getName).collect(Collectors.toSet());
    }

    // ---------- Appelants ----------

    private static CustomUserDetails interne(String role) {
        User p = new User();
        p.setEmail("appelant-" + UUID.randomUUID() + "@exemple.org");
        p.setPassword("x");
        p.setFullName("Appelant");
        p.setActive(true);
        p.setRoles(Set.of(new Role(role, role, "ESN")));
        return new CustomUserDetails(p);
    }

    private static CustomUserDetails personnel() { return interne("ROLE_USER"); }

    private static CustomUserDetails administrateur() { return interne("ROLE_ADMIN"); }

    private CustomUserDetails gestionnaire() {
        User u = new User();
        u.setEmail(adresse());
        u.setPassword("x");
        u.setFullName("Gestionnaire");
        u.setActive(true);
        u.setCustomerId(societe.getId());
        u.setRoles(Set.of(new Role("GESTIONNAIRE")));
        return new CustomUserDetails(u);
    }

    private void executer(RequestBuilder requete) {
        try {
            mockMvc.perform(requete).andReturn();
        } catch (Exception e) {
            // requete rejetee : seul l'etat de la base compte
        }
    }

    // ---------- Fiche client : rattachement d'un compte existant ----------

    @Test
    void le_personnel_ne_rattache_a_une_fiche_que_des_comptes_client_ou_gestionnaire() {
        User interneLibre = compte(null, "ROLE_USER");
        User adminLibre = compte(null, "ROLE_ADMIN");
        User clientLibre = compte(null, "CLIENT");

        for (User u : new User[] {interneLibre, adminLibre, clientLibre}) {
            executer(post("/intra/customers/{id}/portal-user", societe.getId()).param("email", u.getEmail())
                    .param("role", "GESTIONNAIRE").with(user(personnel())).with(csrf()));
        }

        assertThat(relire(interneLibre.getId()).getCustomerId()).isNull();
        assertThat(roles(relire(interneLibre.getId()))).containsExactly("ROLE_USER");
        assertThat(relire(adminLibre.getId()).getCustomerId()).isNull();
        assertThat(roles(relire(adminLibre.getId()))).containsExactly("ROLE_ADMIN");
        assertThat(relire(clientLibre.getId()).getCustomerId()).isEqualTo(societe.getId());
        assertThat(roles(relire(clientLibre.getId()))).contains("GESTIONNAIRE");
    }

    @Test
    void un_administrateur_rattache_un_compte_interne_a_une_fiche() {
        User interneLibre = compte(null, "ROLE_USER");

        executer(post("/intra/customers/{id}/portal-user", societe.getId()).param("email", interneLibre.getEmail())
                .param("role", "CLIENT").with(user(administrateur())).with(csrf()));

        assertThat(relire(interneLibre.getId()).getCustomerId()).isEqualTo(societe.getId());
    }

    // ---------- Fiche client : actions sur un compte rattache ----------

    @Test
    void le_personnel_ne_modifie_pas_un_compte_interne_rattache_a_une_fiche() {
        for (String roleCible : new String[] {"ROLE_USER", "ROLE_ADMIN"}) {
            User cible = compte(societe.getId(), roleCible);
            Contact contact = contactLie(cible);
            Long id = societe.getId();

            executer(post("/intra/customers/{id}/team/{uid}/edit", id, cible.getId()).param("fullName", "Autre")
                    .param("email", adresse()).param("password", "mot-de-passe-pose").param("role", "CLIENT")
                    .with(user(personnel())).with(csrf()));
            executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", id, contact.getId())
                    .param("password", "mot-de-passe-pose").with(user(personnel())).with(csrf()));
            executer(post("/intra/customers/{id}/contacts/{cid}/update", id, contact.getId())
                    .param("firstName", "Autre").param("lastName", "Nom").param("email", adresse())
                    .with(user(personnel())).with(csrf()));
            for (String action : new String[] {"promote", "demote"}) {
                executer(post("/intra/customers/{id}/contacts/{cid}/" + action, id, contact.getId())
                        .with(user(personnel())).with(csrf()));
                executer(post("/intra/customers/{id}/team/{uid}/" + action, id, cible.getId())
                        .with(user(personnel())).with(csrf()));
            }

            User apres = relire(cible.getId());
            assertThat(apres.getPassword()).as(roleCible).isEqualTo(EMPREINTE);
            assertThat(apres.getEmail()).as(roleCible).isEqualTo(cible.getEmail());
            assertThat(apres.getFullName()).as(roleCible).isEqualTo("Titulaire");
            assertThat(roles(apres)).as(roleCible).containsExactly(roleCible);
        }
    }

    @Test
    void le_personnel_ne_supprime_pas_un_compte_interne_rattache_a_une_fiche() {
        Long id = societe.getId();
        User parRevocation = compte(id, "ROLE_ADMIN");
        Contact c1 = contactLie(parRevocation);
        User parSuppressionContact = compte(id, "ROLE_ADMIN");
        Contact c2 = contactLie(parSuppressionContact);
        User parEquipe = compte(id, "ROLE_USER");
        User parLienPortail = compte(id, "ROLE_USER");

        executer(post("/intra/customers/{id}/contacts/{cid}/revoke-access", id, c1.getId())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/delete", id, c2.getId())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/team/{uid}/delete", id, parEquipe.getId())
                .with(user(personnel())).with(csrf()));
        executer(get("/intra/customers/{id}/portal-user/{uid}/delete", id, parLienPortail.getId())
                .with(user(personnel())));

        assertThat(relire(parRevocation.getId())).isNotNull();
        assertThat(relire(parSuppressionContact.getId())).isNotNull();
        assertThat(relire(parEquipe.getId())).isNotNull();
        assertThat(relire(parLienPortail.getId())).isNotNull();
    }

    @Test
    void un_administrateur_reinitialise_le_mot_de_passe_d_un_compte_interne_rattache() {
        User cible = compte(societe.getId(), "ROLE_USER");
        Contact contact = contactLie(cible);

        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", societe.getId(), contact.getId())
                .param("password", "mot-de-passe-pose").with(user(administrateur())).with(csrf()));

        assertThat(relire(cible.getId()).getPassword()).isNotEqualTo(EMPREINTE);
    }

    @Test
    void le_personnel_gere_les_acces_d_un_contact_client() {
        Long id = societe.getId();
        User cible = compte(id, "CLIENT");
        Contact contact = contactLie(cible);
        String nouvelle = adresse();

        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", id, contact.getId())
                .param("password", "mot-de-passe-pose").with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/promote", id, contact.getId())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/team/{uid}/edit", id, cible.getId()).param("fullName", "Nouveau Nom")
                .param("email", nouvelle).param("role", "GESTIONNAIRE").with(user(personnel())).with(csrf()));

        User apres = relire(cible.getId());
        assertThat(apres.getPassword()).isNotEqualTo(EMPREINTE);
        assertThat(roles(apres)).containsExactly("GESTIONNAIRE");
        assertThat(apres.getEmail()).isEqualTo(nouvelle);
        assertThat(apres.getFullName()).isEqualTo("Nouveau Nom");

        executer(post("/intra/customers/{id}/contacts/{cid}/revoke-access", id, contact.getId())
                .with(user(personnel())).with(csrf()));

        assertThat(relire(cible.getId())).isNull();
    }

    // ---------- Formulaires de contact ----------

    @Test
    void les_formulaires_de_contact_ne_fixent_pas_le_compte_lie() {
        User admin = compte(null, "ROLE_ADMIN");
        Site site = new Site();
        site.setName("Siege");
        site.setCustomer(societe);
        site = siteRepository.saveAndFlush(site);
        Long id = societe.getId();

        executer(post("/intra/customers/{id}/contacts/save", id).param("firstName", "A").param("lastName", "Un")
                .param("userId", admin.getId().toString()).with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/sites/{sid}/contacts/save", id, site.getId()).param("firstName", "B")
                .param("lastName", "Deux").param("userId", admin.getId().toString())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/quick-save", id).param("firstName", "C")
                .param("lastName", "Trois").param("userId", admin.getId().toString())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/save").param("companyName", "Societe " + UUID.randomUUID())
                .param("contacts[0].firstName", "D").param("contacts[0].userId", admin.getId().toString())
                .with(user(personnel())).with(csrf()));

        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findAll()).noneMatch(c -> admin.getId().equals(c.getUserId()));
    }

    @Test
    void la_modification_d_un_contact_par_son_formulaire_conserve_son_acces_portail() {
        User client = compte(societe.getId(), "CLIENT");
        Contact contact = contactLie(client);

        executer(post("/intra/customers/{id}/contacts/save", societe.getId())
                .param("id", contact.getId().toString()).param("firstName", "Jeanne").param("lastName", "Martin")
                .param("email", client.getEmail()).param("phone", "0102030405")
                .with(user(personnel())).with(csrf()));

        entityManager.flush();
        entityManager.clear();
        Contact apres = contactRepository.findById(contact.getId()).orElseThrow();
        assertThat(apres.getFirstName()).isEqualTo("Jeanne");
        assertThat(apres.getPhone()).isEqualTo("0102030405");
        assertThat(apres.getUserId()).isEqualTo(client.getId());
        assertThat(apres.getCustomer().getId()).isEqualTo(societe.getId());
    }

    // ---------- Espace client : equipe du gestionnaire ----------

    @Test
    void un_gestionnaire_ne_modifie_ni_ne_supprime_un_compte_interne_lie_a_un_contact() {
        User accesEsn = compte(societe.getId(), "CLIENT", "ROLE_USER");
        Contact contact = contactLie(accesEsn);
        User autre = compte(societe.getId(), "CLIENT", "ROLE_USER");
        Contact contactAutre = contactLie(autre);

        executer(post("/espace/team/contacts/{cid}/update", contact.getId()).param("firstName", "Autre")
                .param("lastName", "Nom").param("email", adresse()).with(user(gestionnaire())).with(csrf()));
        executer(post("/espace/team/contacts/{cid}/promote", contact.getId())
                .with(user(gestionnaire())).with(csrf()));
        executer(post("/espace/team/contacts/{cid}/demote", contact.getId())
                .with(user(gestionnaire())).with(csrf()));
        executer(post("/espace/team/contacts/{cid}/revoke-access", contact.getId())
                .with(user(gestionnaire())).with(csrf()));
        executer(post("/espace/team/contacts/{cid}/delete", contactAutre.getId())
                .with(user(gestionnaire())).with(csrf()));

        User apres = relire(accesEsn.getId());
        assertThat(apres).isNotNull();
        assertThat(apres.getEmail()).isEqualTo(accesEsn.getEmail());
        assertThat(apres.getFullName()).isEqualTo("Titulaire");
        assertThat(roles(apres)).containsExactlyInAnyOrder("CLIENT", "ROLE_USER");
        assertThat(relire(autre.getId())).isNotNull();
    }

    @Test
    void un_gestionnaire_gere_les_comptes_de_son_equipe() {
        User membre = compte(societe.getId(), "CLIENT");
        Contact contact = contactLie(membre);
        String nouvelle = adresse();

        executer(post("/espace/team/contacts/{cid}/update", contact.getId()).param("firstName", "Paul")
                .param("lastName", "Durand").param("email", nouvelle).with(user(gestionnaire())).with(csrf()));
        executer(post("/espace/team/contacts/{cid}/promote", contact.getId())
                .with(user(gestionnaire())).with(csrf()));

        User apres = relire(membre.getId());
        assertThat(apres.getEmail()).isEqualTo(nouvelle);
        assertThat(apres.getFullName()).isEqualTo("Paul Durand");
        assertThat(roles(apres)).containsExactly("GESTIONNAIRE");

        executer(post("/espace/team/contacts/{cid}/delete", contact.getId())
                .with(user(gestionnaire())).with(csrf()));

        assertThat(relire(membre.getId())).isNull();
    }
}
