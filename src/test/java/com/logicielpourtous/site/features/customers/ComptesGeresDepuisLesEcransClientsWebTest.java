package com.logicielpourtous.site.features.customers;

import com.logicielpourtous.site.support.ComptesDeTest;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.ProprietaireFicheDeTest;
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
    @Autowired private AppartenanceRepository appartenanceRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.logicielpourtous.site.features.portal.PortalUserService portalUserService;
    @PersistenceContext private EntityManager entityManager;

    private Customer societe;
    /** Partenaire proprietaire des fiches de test : la regle d'appartenance ne laisse le personnel qu'a SES fiches. */
    private Long partenaire;

    @BeforeEach
    void societeDeTest() {
        TenantsDeTest.premier(tenantRepository);
        Customer c = new Customer();
        c.setCompanyName("Societe comptes " + UUID.randomUUID());
        societe = customerRepository.saveAndFlush(c);
        partenaire = ProprietaireFicheDeTest.donnerUnPartenaire(jdbc, societe.getId());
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

    /** Appartenance du compte a la fiche donnee d'un tenant, avec ces roles. */
    private void appartenance(User u, Tenant tenant, Long customerId, String... roles) {
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(tenant);
        a.setCustomerId(customerId);
        for (String r : roles) a.getRoles().add(role(r));
        appartenanceRepository.saveAndFlush(a);
    }

    private Customer autreSociete() {
        Customer c = new Customer();
        c.setCompanyName("Autre societe " + UUID.randomUUID());
        Customer autre = customerRepository.saveAndFlush(c);
        // Meme partenaire : ces tests verifient l'isolation entre fiches, pas celle entre partenaires.
        ProprietaireFicheDeTest.rattacher(jdbc, autre.getId(), partenaire);
        return autre;
    }

    private Site site(Customer c, String nom) {
        Site s = new Site();
        s.setName(nom);
        s.setCustomer(c);
        return siteRepository.saveAndFlush(s);
    }

    private Contact contactSansCompte(Customer c) {
        Contact ct = new Contact();
        ct.setFirstName("Paul");
        ct.setLastName("Simple");
        ct.setCustomer(c);
        return contactRepository.saveAndFlush(ct);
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

    /** Membre du personnel du partenaire proprietaire des fiches de test. */
    private CustomUserDetails interne(String role) {
        return ProprietaireFicheDeTest.personnelDuPartenaire(TenantsDeTest.premier(tenantRepository), partenaire, role);
    }

    private CustomUserDetails personnel() { return interne("ROLE_USER"); }

    private CustomUserDetails administrateur() { return interne("ROLE_ADMIN"); }

    private CustomUserDetails gestionnaire() {
        User u = new User();
        u.setEmail(adresse());
        u.setPassword("x");
        u.setFullName("Gestionnaire");
        u.setActive(true);
        u.setCustomerId(societe.getId());
        u.setRoles(Set.of(new Role("GESTIONNAIRE")));
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }

    private int executer(RequestBuilder requete) {
        try {
            return mockMvc.perform(requete).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            // requete rejetee : seul l'etat de la base compte
            return -1;
        }
    }

    // ---------- Fiche client : pas de rattachement par adresse ----------

    private int statut(RequestBuilder requete) {
        try {
            return mockMvc.perform(requete).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            return -1;
        }
    }

    @Test
    void la_fiche_client_n_offre_pas_de_rattachement_ni_de_retrait_de_compte_par_adresse() {
        User clientLibre = compte(null, "CLIENT");
        User rattache = compte(societe.getId(), "CLIENT");

        for (CustomUserDetails appelant : new CustomUserDetails[] {personnel(), administrateur()}) {
            assertThat(statut(post("/intra/customers/{id}/portal-user", societe.getId())
                    .param("email", clientLibre.getEmail()).param("role", "GESTIONNAIRE")
                    .with(user(appelant)).with(csrf()))).isIn(404, 405);
            assertThat(statut(get("/intra/customers/{id}/portal-user/{uid}/delete", societe.getId(), rattache.getId())
                    .with(user(appelant)))).isIn(404, 405);
        }

        assertThat(relire(clientLibre.getId()).getCustomerId()).isNull();
        assertThat(roles(relire(clientLibre.getId()))).containsExactly("CLIENT");
        assertThat(relire(rattache.getId())).isNotNull();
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

        executer(post("/intra/customers/{id}/contacts/{cid}/revoke-access", id, c1.getId())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/delete", id, c2.getId())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/team/{uid}/delete", id, parEquipe.getId())
                .with(user(personnel())).with(csrf()));

        assertThat(relire(parRevocation.getId())).isNotNull();
        assertThat(relire(parSuppressionContact.getId())).isNotNull();
        assertThat(relire(parEquipe.getId())).isNotNull();
    }

    @Test
    void le_personnel_simple_ne_gere_pas_les_comptes_de_connexion_d_un_contact_client() {
        Long id = societe.getId();
        User cible = compte(id, "CLIENT");
        Contact contact = contactLie(cible);

        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", id, contact.getId())
                .param("password", "mot-de-passe-pose").with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/promote", id, contact.getId())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/team/{uid}/edit", id, cible.getId()).param("fullName", "Autre")
                .param("email", adresse()).param("role", "GESTIONNAIRE").with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/revoke-access", id, contact.getId())
                .with(user(personnel())).with(csrf()));

        inchange(cible);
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
    void un_administrateur_simple_ne_touche_pas_au_compte_d_un_detenteur_du_role_admin_serveur() {
        Long id = societe.getId();
        User cible = compte(id, "ROLE_ADMIN_SERVEUR");
        Contact contact = contactLie(cible);
        User membre = compte(id, "ROLE_ADMIN_SERVEUR");
        contactLie(membre);

        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", id, contact.getId())
                .param("password", "mot-de-passe-pose").with(user(administrateur())).with(csrf()));
        executer(post("/intra/customers/{id}/team/{uid}/edit", id, membre.getId()).param("fullName", "Autre")
                .param("email", adresse()).param("password", "mot-de-passe-pose").param("role", "CLIENT")
                .with(user(administrateur())).with(csrf()));
        executer(post("/intra/customers/{id}/team/{uid}/delete", id, membre.getId())
                .with(user(administrateur())).with(csrf()));

        assertThat(relire(cible.getId()).getPassword()).isEqualTo(EMPREINTE);
        assertThat(relire(membre.getId())).isNotNull();
        assertThat(relire(membre.getId()).getPassword()).isEqualTo(EMPREINTE);
    }

    @Test
    void un_detenteur_du_role_admin_serveur_agit_depuis_les_ecrans_de_fiche() {
        Long id = societe.getId();
        User cible = compte(id, "ROLE_ADMIN_SERVEUR");
        Contact contact = contactLie(cible);
        CustomUserDetails appelant = ProprietaireFicheDeTest.personnelDuPartenaire(
                TenantsDeTest.premier(tenantRepository), partenaire, "ROLE_ADMIN", "ROLE_ADMIN_SERVEUR");

        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", id, contact.getId())
                .param("password", "mot-de-passe-pose").with(user(appelant)).with(csrf()));

        assertThat(relire(cible.getId()).getPassword()).isNotEqualTo(EMPREINTE);
    }

    @Test
    void le_personnel_gere_les_acces_d_un_contact_client() {
        // Regle du chantier fiche-societe-coeur : tout ce qui touche aux comptes de connexion est reserve a l'ADMIN
        // (du partenaire proprietaire de la fiche) tant que les droits fins n'existent pas ; le personnel simple est refuse.
        Long id = societe.getId();
        User cible = compte(id, "CLIENT");
        Contact contact = contactLie(cible);
        String nouvelle = adresse();

        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", id, contact.getId())
                .param("password", "mot-de-passe-pose").with(user(administrateur())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/promote", id, contact.getId())
                .with(user(administrateur())).with(csrf()));
        executer(post("/intra/customers/{id}/team/{uid}/edit", id, cible.getId()).param("fullName", "Nouveau Nom")
                .param("email", nouvelle).param("role", "GESTIONNAIRE").with(user(administrateur())).with(csrf()));

        User apres = relire(cible.getId());
        assertThat(apres.getPassword()).isNotEqualTo(EMPREINTE);
        assertThat(roles(apres)).containsExactly("ROLE_GESTIONNAIRE");
        assertThat(apres.getEmail()).isEqualTo(nouvelle);
        assertThat(apres.getFullName()).isEqualTo("Nouveau Nom");

        executer(post("/intra/customers/{id}/contacts/{cid}/revoke-access", id, contact.getId())
                .with(user(administrateur())).with(csrf()));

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
        // Regle du chantier fiche-societe-coeur : tout ce qui touche aux comptes de connexion est reserve a l'ADMIN
        // (du partenaire proprietaire de la fiche) tant que les droits fins n'existent pas ; le personnel simple est refuse.
        User client = compte(societe.getId(), "CLIENT");
        Contact contact = contactLie(client);

        executer(post("/intra/customers/{id}/contacts/save", societe.getId())
                .param("id", contact.getId().toString()).param("firstName", "Jeanne").param("lastName", "Martin")
                .param("email", client.getEmail()).param("phone", "0102030405")
                .with(user(administrateur())).with(csrf()));

        entityManager.flush();
        entityManager.clear();
        Contact apres = contactRepository.findById(contact.getId()).orElseThrow();
        assertThat(apres.getFirstName()).isEqualTo("Jeanne");
        assertThat(apres.getPhone()).isEqualTo("0102030405");
        assertThat(apres.getUserId()).isEqualTo(client.getId());
        assertThat(apres.getCustomer().getId()).isEqualTo(societe.getId());
    }

    // ---------- Espace client : fiche societe du gestionnaire ----------

    @Test
    void un_gestionnaire_ne_modifie_ni_ne_supprime_un_compte_interne_lie_a_un_contact() {
        User accesEsn = compte(societe.getId(), "CLIENT", "ROLE_USER");
        Contact contact = contactLie(accesEsn);
        User autre = compte(societe.getId(), "CLIENT", "ROLE_USER");
        Contact contactAutre = contactLie(autre);

        executer(post("/espace/company/contacts/{cid}/update", contact.getId()).param("firstName", "Autre")
                .param("lastName", "Nom").param("email", adresse()).with(user(gestionnaire())).with(csrf()));
        executer(post("/espace/company/contacts/{cid}/delete", contactAutre.getId())
                .with(user(gestionnaire())).with(csrf()));

        User apres = relire(accesEsn.getId());
        assertThat(apres).isNotNull();
        assertThat(apres.getEmail()).isEqualTo(accesEsn.getEmail());
        assertThat(apres.getFullName()).isEqualTo("Titulaire");
        assertThat(roles(apres)).containsExactlyInAnyOrder("CLIENT", "ROLE_USER");
        assertThat(relire(autre.getId())).isNotNull();
    }

    @Test
    void retrograder_le_dernier_gestionnaire_par_l_edition_dit_que_rien_n_est_enregistre() throws Exception {
        String adresseAlice = adresse();
        User alice = portalUserService.createExplicit(adresseAlice, "Alice Gestionnaire", "mot-de-passe", societe.getId(),
                "GESTIONNAIRE").user();
        portalUserService.createExplicit(adresse(), "Bob Client", "mot-de-passe", societe.getId(), "CLIENT");
        Contact contact = contactLie(alice);
        assertThat(contact).isNotNull();
        assertThat(appartenanceRepository.findByUserIdOrderById(alice.getId())).hasSize(1);

        org.springframework.test.web.servlet.MvcResult resultat = mockMvc.perform(
                post("/intra/customers/{id}/team/{uid}/edit", societe.getId(), alice.getId())
                        .param("fullName", "Autre Nom").param("email", adresseAlice).param("role", "CLIENT")
                        .with(user(administrateur())).with(csrf())).andReturn();

        assertThat(String.valueOf(resultat.getFlashMap().get("errorMessage")))
                .contains("dernier gestionnaire").contains("Aucune modification");
        assertThat(relire(alice.getId()).getFullName()).isEqualTo("Alice Gestionnaire");
    }

    @Test
    void les_routes_de_contacts_de_la_fiche_societe_n_existent_plus_et_le_compte_reste_intact() {
        User membre = compte(societe.getId(), "CLIENT");
        Contact contact = contactLie(membre);

        int modification = executer(post("/espace/company/contacts/{cid}/update", contact.getId())
                .param("firstName", "Paul").param("lastName", "Durand").param("email", adresse())
                .with(user(gestionnaire())).with(csrf()));
        int suppression = executer(post("/espace/company/contacts/{cid}/delete", contact.getId())
                .with(user(gestionnaire())).with(csrf()));

        assertThat(modification).isEqualTo(404);
        assertThat(suppression).isEqualTo(404);
        inchange(membre);
        assertThat(contactRepository.findById(contact.getId())).isPresent();
    }

    @Test
    void la_suppression_d_un_site_dont_un_contact_a_un_compte_est_refusee_sans_rien_supprimer() {
        User membre = compte(societe.getId(), "CLIENT");
        Contact contact = contactLie(membre);
        Site s = site(societe, "Siege");
        contact.setSite(s);
        contactRepository.saveAndFlush(contact);

        int statut = executer(post("/espace/company/sites/{sid}/delete", s.getId())
                .with(user(gestionnaire())).with(csrf()));

        assertThat(statut).isEqualTo(302);
        inchange(membre);
        assertThat(contactRepository.findById(contact.getId())).isPresent();
        assertThat(siteRepository.findById(s.getId())).isPresent();
    }

    @Test
    void la_suppression_d_un_site_sans_compte_de_contact_reste_possible() {
        Site s = site(societe, "Annexe");
        Contact c = contactSansCompte(societe);
        c.setSite(s);
        contactRepository.saveAndFlush(c);

        executer(post("/espace/company/sites/{sid}/delete", s.getId()).with(user(gestionnaire())).with(csrf()));

        assertThat(siteRepository.findById(s.getId())).isEmpty();
    }

    // ---------- Appartenances du compte ----------

    /** Tentatives du personnel et d'un gestionnaire de la societe sur le compte lie a ce contact. */
    private void tentativesDuPersonnelEtDuGestionnaire(User cible, Contact contact) {
        Long id = societe.getId();
        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", id, contact.getId())
                .param("password", "mot-de-passe-pose").with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/update", id, contact.getId())
                .param("firstName", "Autre").param("lastName", "Nom").param("email", adresse())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/team/{uid}/edit", id, cible.getId()).param("fullName", "Autre")
                .param("email", adresse()).param("password", "mot-de-passe-pose").param("role", "GESTIONNAIRE")
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/promote", id, contact.getId())
                .with(user(personnel())).with(csrf()));
        executer(post("/espace/company/contacts/{cid}/update", contact.getId()).param("firstName", "Autre")
                .param("lastName", "Nom").param("email", adresse()).with(user(gestionnaire())).with(csrf()));
        executer(post("/espace/company/contacts/{cid}/delete", contact.getId())
                .with(user(gestionnaire())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/revoke-access", id, contact.getId())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/team/{uid}/delete", id, cible.getId())
                .with(user(personnel())).with(csrf()));
    }

    private void inchange(User avant) {
        User apres = relire(avant.getId());
        assertThat(apres).isNotNull();
        assertThat(apres.getPassword()).isEqualTo(EMPREINTE);
        assertThat(apres.getEmail()).isEqualTo(avant.getEmail());
        assertThat(apres.getFullName()).isEqualTo("Titulaire");
        assertThat(roles(apres)).containsExactly("CLIENT");
    }

    @Test
    void un_compte_dont_une_appartenance_porte_un_role_interne_ne_se_gere_que_par_un_administrateur() {
        Tenant tenant = TenantsDeTest.premier(tenantRepository);
        User cible = compte(societe.getId(), "CLIENT");
        appartenance(cible, tenant, societe.getId(), "CLIENT", "ROLE_USER");
        Contact contact = contactLie(cible);

        tentativesDuPersonnelEtDuGestionnaire(cible, contact);

        inchange(cible);

        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", societe.getId(), contact.getId())
                .param("password", "mot-de-passe-pose").with(user(administrateur())).with(csrf()));
        assertThat(relire(cible.getId()).getPassword()).isNotEqualTo(EMPREINTE);
    }

    @Test
    void un_compte_aussi_membre_d_une_autre_societe_ne_se_gere_que_par_un_administrateur() {
        Tenant autreTenant = TenantsDeTest.nouveau(tenantRepository);
        User cible = compte(societe.getId(), "CLIENT");
        appartenance(cible, TenantsDeTest.premier(tenantRepository), societe.getId(), "CLIENT");
        appartenance(cible, autreTenant, 424242L, "GESTIONNAIRE");
        Contact contact = contactLie(cible);

        tentativesDuPersonnelEtDuGestionnaire(cible, contact);

        inchange(cible);

        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", societe.getId(), contact.getId())
                .param("password", "mot-de-passe-pose").with(user(administrateur())).with(csrf()));
        assertThat(relire(cible.getId()).getPassword()).isNotEqualTo(EMPREINTE);
    }

    @Test
    void un_compte_rattache_a_une_autre_fiche_ne_se_gere_pas_depuis_celle_ci() {
        User cible = compte(autreSociete().getId(), "CLIENT");
        Contact contact = contactLie(cible);

        tentativesDuPersonnelEtDuGestionnaire(cible, contact);

        inchange(cible);
    }

    @Test
    void un_compte_client_avec_son_appartenance_d_origine_se_gere_par_le_personnel_et_pas_par_la_fiche_societe() {
        // Regle du chantier fiche-societe-coeur : tout ce qui touche aux comptes de connexion est reserve a l'ADMIN
        // (du partenaire proprietaire de la fiche) tant que les droits fins n'existent pas ; le personnel simple est refuse.
        User parPersonnel = compte(societe.getId(), "CLIENT");
        appartenance(parPersonnel, TenantsDeTest.premier(tenantRepository), societe.getId(), "CLIENT");
        Contact c1 = contactLie(parPersonnel);
        User parGestionnaire = compte(societe.getId(), "CLIENT");
        appartenance(parGestionnaire, TenantsDeTest.premier(tenantRepository), societe.getId(), "CLIENT");
        Contact c2 = contactLie(parGestionnaire);
        String adresse1 = adresse();
        String adresse2 = adresse();

        executer(post("/intra/customers/{id}/contacts/{cid}/update", societe.getId(), c1.getId())
                .param("firstName", "Lea").param("lastName", "Petit").param("email", adresse1)
                .with(user(administrateur())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/{cid}/reset-password", societe.getId(), c1.getId())
                .param("password", "mot-de-passe-pose").with(user(administrateur())).with(csrf()));
        int refuse = executer(post("/espace/company/contacts/{cid}/update", c2.getId()).param("firstName", "Marc")
                .param("lastName", "Grand").param("email", adresse2).with(user(gestionnaire())).with(csrf()));

        User apres1 = relire(parPersonnel.getId());
        assertThat(apres1.getEmail()).isEqualTo(adresse1);
        assertThat(apres1.getPassword()).isNotEqualTo(EMPREINTE);
        User apres2 = relire(parGestionnaire.getId());
        // Route de la fiche societe absente : l'adresse du compte n'a pas change, seul le personnel le gere.
        assertThat(refuse).isEqualTo(404);
        assertThat(apres2.getEmail()).isEqualTo(parGestionnaire.getEmail()).isNotEqualTo(adresse2);
    }

    // ---------- Contacts de la fiche de l'adresse ----------

    @Test
    void le_formulaire_complet_retire_le_site_d_un_contact_quand_aucun_site_n_est_choisi() {
        Contact contact = contactSansCompte(societe);
        contact.setSite(site(societe, "Siege"));
        contactRepository.saveAndFlush(contact);

        executer(post("/intra/customers/{id}/contacts/save", societe.getId()).param("id", contact.getId().toString())
                .param("firstName", "Paul").param("lastName", "Simple").param("selectedSiteId", "")
                .with(user(personnel())).with(csrf()));

        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(contact.getId()).orElseThrow().getSite()).isNull();
    }

    @Test
    void la_modification_et_la_suppression_d_un_contact_ne_visent_que_la_fiche_de_l_adresse() {
        Customer autre = autreSociete();
        Site siteAutre = site(autre, "Annexe");
        Contact contactAutre = contactSansCompte(autre);
        Contact contactAutreSite = contactSansCompte(autre);
        contactAutreSite.setSite(siteAutre);
        contactRepository.saveAndFlush(contactAutreSite);
        Site siteSociete = site(societe, "Siege");
        Long id = societe.getId();

        executer(post("/intra/customers/{id}/contacts/{cid}/update", id, contactAutre.getId())
                .param("firstName", "Change").param("lastName", "Nom").with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/contacts/delete/{cid}", id, contactAutre.getId())
                .with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/sites/{sid}/contacts/delete/{cid}", id, siteSociete.getId(),
                contactAutreSite.getId()).with(user(personnel())).with(csrf()));

        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(contactAutre.getId()).orElseThrow().getFirstName()).isEqualTo("Paul");
        assertThat(contactRepository.findById(contactAutreSite.getId())).isPresent();

        Contact propre = contactSansCompte(societe);
        Contact propreSite = contactSansCompte(societe);
        propreSite.setSite(siteSociete);
        contactRepository.saveAndFlush(propreSite);
        executer(post("/intra/customers/{id}/contacts/{cid}/update", id, propre.getId())
                .param("firstName", "Change").param("lastName", "Nom").with(user(personnel())).with(csrf()));
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(propre.getId()).orElseThrow().getFirstName()).isEqualTo("Change");

        executer(post("/intra/customers/{id}/contacts/delete/{cid}", id, propre.getId()).with(user(personnel())).with(csrf()));
        executer(post("/intra/customers/{id}/sites/{sid}/contacts/delete/{cid}", id, siteSociete.getId(),
                propreSite.getId()).with(user(personnel())).with(csrf()));
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(propre.getId())).isEmpty();
        assertThat(contactRepository.findById(propreSite.getId())).isEmpty();
    }

    @Test
    void les_actions_d_equipe_de_la_fiche_visent_les_comptes_lies_a_un_contact_de_cette_fiche() {
        // Regle du chantier fiche-societe-coeur : tout ce qui touche aux comptes de connexion est reserve a l'ADMIN
        // (du partenaire proprietaire de la fiche) tant que les droits fins n'existent pas ; le personnel simple est refuse.
        Long id = societe.getId();
        User sansContact = compte(id, "CLIENT");
        User avecContact = compte(id, "CLIENT");
        contactLie(avecContact);

        for (User u : new User[] {sansContact, avecContact}) {
            executer(post("/intra/customers/{id}/team/{uid}/edit", id, u.getId()).param("fullName", "Nouveau Nom")
                    .param("email", u.getEmail()).param("role", "CLIENT").with(user(administrateur())).with(csrf()));
        }

        assertThat(relire(sansContact.getId()).getFullName()).isEqualTo("Titulaire");
        assertThat(relire(avecContact.getId()).getFullName()).isEqualTo("Nouveau Nom");
    }
}
