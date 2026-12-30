package com.logicielpourtous.site.features.espace;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Contact;
import com.logicielpourtous.site.features.customers.ContactRepository;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import com.logicielpourtous.site.features.customers.Site;
import com.logicielpourtous.site.features.customers.SiteRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import com.logicielpourtous.site.support.TenantsDeTest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Ecrans de l'espace client et rattachement de compte : le personnel interne n'atteint que les fiches de son
 * perimetre (regle d'appartenance) ; l'usage normal d'un gestionnaire sur sa propre societe est inchange.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EspaceFichesIsolationTest {

    private static final AtomicLong COMPTEUR = new AtomicLong();

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private ContactRepository contactRepository;
    @Autowired private SiteRepository siteRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private RoleRepository roleRepository;
    @PersistenceContext private EntityManager entityManager;

    @MockitoBean private IdentiteContrat identite;

    private Long partenaire;
    private Long autrePartenaire;
    private Long ficheMienne;
    private Long ficheAutre;
    private Long ficheOrpheline;
    private String marque;

    @BeforeEach
    void preparer() {
        TenantsDeTest.premier(tenantRepository);
        marque = "zq" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        partenaire = societe(true, false);
        autrePartenaire = societe(true, false);
        Long client = societe(false, true);
        Long clientAutre = societe(false, true);
        lier(client, partenaire);
        lier(clientAutre, autrePartenaire);
        ficheMienne = fiche("Mienne " + marque);
        ficheAutre = fiche("Autrui " + marque);
        ficheOrpheline = fiche("Orpheline " + marque);
        registrer(client, ficheMienne);
        registrer(clientAutre, ficheAutre);
        agir("ROLE_ADMIN");
    }

    // ---------- selecteur de client ----------

    @Test
    void basculerSurLaFicheDUnAutrePartenaireRefuse() throws Exception {
        MockHttpSession session = new MockHttpSession();

        MvcResult res = mockMvc.perform(post("/espace/switch-client").param("clientId", String.valueOf(ficheAutre))
                .session(session).with(user(interne("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        assertThat(session.getAttribute("portalViewClientId")).isNull();
    }

    @Test
    void basculerSurSaFicheAutorise() throws Exception {
        MockHttpSession session = new MockHttpSession();

        MvcResult res = mockMvc.perform(post("/espace/switch-client").param("clientId", String.valueOf(ficheMienne))
                .session(session).with(user(interne("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        assertThat(session.getAttribute("portalViewClientId")).isEqualTo(ficheMienne);
    }

    // ---------- ecrans de la societe affichee ----------

    @Test
    void ecransDeLaSocieteNAtteignentPasLaFicheDUnAutrePartenaire() throws Exception {
        Compte c = compte(ficheAutre);
        Long site = siteDe(ficheAutre);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("portalViewClientId", ficheAutre);
        String base = "/espace/company";

        int vue = mockMvc.perform(get(base).session(session).with(user(interne("ROLE_ADMIN"))))
                .andReturn().getResponse().getStatus();
        MvcResult maj = mockMvc.perform(post(base + "/contacts/{cid}/update", c.contactId()).session(session)
                .param("firstName", "Pirate").param("lastName", "X").param("email", "p-" + marque + "@exemple.org")
                .with(user(interne("ROLE_ADMIN"))).with(csrf())).andReturn();
        MvcResult supprContact = mockMvc.perform(post(base + "/contacts/{cid}/delete", c.contactId())
                .session(session).with(user(interne("ROLE_ADMIN"))).with(csrf())).andReturn();
        MvcResult supprSite = mockMvc.perform(post(base + "/sites/{sid}/delete", site).session(session)
                .with(user(interne("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(vue).isNotEqualTo(200);
        assertThat(maj.getResponse().getStatus()).isNotEqualTo(200);
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getFirstName()).isEqualTo("A");
        assertThat(userRepository.findById(c.userId())).isPresent();
        assertThat(siteRepository.findById(site)).isPresent();
        assertThat(supprContact.getResponse().getStatus()).isNotEqualTo(200);
        assertThat(supprSite.getResponse().getStatus()).isNotEqualTo(200);
    }

    @Test
    void gestionnaireNeSupprimePlusUnContactAvecCompteRouteAbsenteEtCompteIntact() throws Exception {
        Compte c = compte(ficheMienne);

        MvcResult res = mockMvc.perform(post("/espace/company/contacts/{cid}/delete", c.contactId())
                .with(user(gestionnaire(ficheMienne))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId())).isPresent();
        assertThat(userRepository.findById(c.userId())).isPresent();
    }

    @Test
    void gestionnaireNeModifiePlusUnContactAvecCompteRouteAbsenteEtCompteIntact() throws Exception {
        Compte c = compte(ficheMienne);
        String avant = userRepository.findById(c.userId()).orElseThrow().getEmail();

        MvcResult res = mockMvc.perform(post("/espace/company/contacts/{cid}/update", c.contactId())
                .param("firstName", "Nouveau").param("lastName", "Nom").param("email", "n-" + marque + "@exemple.org")
                .with(user(gestionnaire(ficheMienne))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        entityManager.clear();
        User u = userRepository.findById(c.userId()).orElseThrow();
        assertThat(u.getEmail()).isEqualTo(avant);
        assertThat(u.getFullName()).isNotEqualTo("Nouveau Nom");
    }

    @Test
    void gestionnaireNePeutPasSupprimerUnSiteDontUnContactAUnCompte() throws Exception {
        Compte c = compte(ficheMienne);
        Long site = siteDe(ficheMienne);
        jdbc.update("UPDATE contacts SET site_id = ? WHERE id = ?", site, c.contactId());
        entityManager.clear();

        MvcResult res = mockMvc.perform(post("/espace/company/sites/{sid}/delete", site)
                .with(user(gestionnaire(ficheMienne))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(siteRepository.findById(site)).isPresent();
        assertThat(contactRepository.findById(c.contactId())).isPresent();
        assertThat(userRepository.findById(c.userId())).isPresent();
    }

    // ---------- gestion des comptes de l'intranet : ADMIN du partenaire principal ----------

    private void agirPrincipal() {
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of("ROLE_ADMIN"), null, null, "PARTNER"));
    }

    @Test
    void gestionDesUtilisateursReserveeAAdminPrincipal() throws Exception {
        Long compteId = userSansContact();
        agir("ROLE_ADMIN"); // admin d'un partenaire secondaire
        List<org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder> routes = List.of(
                get("/intra/users"),
                post("/intra/users").param("fullName", "N").param("email", "c-" + marque + "@exemple.org")
                        .param("password", "mot-de-passe"),
                post("/intra/users/{id}/link-customer", compteId).param("customerId", String.valueOf(ficheMienne)),
                post("/intra/users/{id}/unlink-customer", compteId),
                post("/intra/users/{id}/roles", compteId),
                post("/intra/users/{id}/toggle-active", compteId),
                post("/intra/users/{id}/reset-password", compteId).param("password", "mot-de-passe-pose"),
                post("/intra/users/{id}/delete", compteId));
        for (var route : routes) {
            MvcResult res = mockMvc.perform(route.with(user(interne("ROLE_ADMIN"))).with(csrf())).andReturn();
            assertThat(res.getResponse().getStatus()).as(route.toString()).isEqualTo(404);
        }
        entityManager.flush();
        entityManager.clear();
        assertThat(userRepository.findById(compteId)).isPresent();
        assertThat(userRepository.findByEmail("c-" + marque + "@exemple.org")).isEmpty();

        agirPrincipal();
        assertThat(mockMvc.perform(get("/intra/users").with(user(interne("ROLE_ADMIN")))).andReturn()
                .getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void rattachementAUneFicheDUnAutrePartenaireRefuse() throws Exception {
        agirPrincipal();
        Long compteId = userSansContact();

        MvcResult res = mockMvc.perform(post("/intra/users/{id}/link-customer", compteId)
                .param("customerId", String.valueOf(ficheAutre)).with(user(interne("ROLE_ADMIN"))).with(csrf()))
                .andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        assertThat(contactRepository.findByUserId(compteId)).isEmpty();
    }

    @Test
    void rattachementAUneFicheDeSonPerimetreAutorise() throws Exception {
        agirPrincipal();
        Long compteId = userSansContact();

        MvcResult res = mockMvc.perform(post("/intra/users/{id}/link-customer", compteId)
                .param("customerId", String.valueOf(ficheOrpheline)).with(user(interne("ROLE_ADMIN"))).with(csrf()))
                .andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        assertThat(contactRepository.findByUserId(compteId)).isPresent();
    }

    @Test
    void rattachementNeDeplacePasUnContactDUneFicheHorsPerimetre() throws Exception {
        agirPrincipal();
        Compte c = compte(ficheAutre);

        MvcResult res = mockMvc.perform(post("/intra/users/{id}/link-customer", c.userId())
                .param("customerId", String.valueOf(ficheOrpheline)).with(user(interne("ROLE_ADMIN"))).with(csrf()))
                .andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getCustomer().getId())
                .isEqualTo(ficheAutre);
    }

    @Test
    void rattachementNeRecupherePasUnCompteSansContactDUneFicheHorsPerimetre() throws Exception {
        agirPrincipal();
        Long compteId = userSansContact();
        jdbc.update("UPDATE users SET customer_id = ? WHERE id = ?", ficheAutre, compteId);
        entityManager.clear();

        MvcResult res = mockMvc.perform(post("/intra/users/{id}/link-customer", compteId)
                .param("customerId", String.valueOf(ficheOrpheline)).with(user(interne("ROLE_ADMIN"))).with(csrf()))
                .andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        assertThat(contactRepository.findByUserId(compteId)).isEmpty();
    }

    @Test
    void creationDUtilisateurSurUneFicheHorsPerimetreRefusee() throws Exception {
        agirPrincipal();

        MvcResult res = mockMvc.perform(post("/intra/users").param("fullName", "N")
                .param("email", "d-" + marque + "@exemple.org").param("password", "mot-de-passe")
                .param("customerId", String.valueOf(ficheAutre)).with(user(interne("ROLE_ADMIN"))).with(csrf()))
                .andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        assertThat(userRepository.findByEmail("d-" + marque + "@exemple.org")).isEmpty();
    }

    @Test
    void reglagesDeLEntrepriseEtGestionDesServeursReservesAAdminPrincipal() throws Exception {
        agir("ROLE_ADMIN"); // admin d'un partenaire secondaire
        for (String chemin : List.of("/intra/settings/company", "/intra/licence/serveurs")) {
            MvcResult res = mockMvc.perform(get(chemin).with(user(interne("ROLE_ADMIN")))).andReturn();
            assertThat(res.getResponse().getStatus()).as(chemin).isEqualTo(404);
        }
        MvcResult serveur = mockMvc.perform(post("/intra/licence/serveurs").param("name", "S")
                .with(user(interne("ROLE_ADMIN"))).with(csrf())).andReturn();
        MvcResult societe = mockMvc.perform(post("/intra/settings/company").param("name", "E")
                .param("customerId", String.valueOf(ficheAutre)).with(user(interne("ROLE_ADMIN"))).with(csrf()))
                .andReturn();
        assertThat(serveur.getResponse().getStatus()).isEqualTo(404);
        assertThat(societe.getResponse().getStatus()).isEqualTo(404);

        agirPrincipal();
        assertThat(mockMvc.perform(get("/intra/licence/serveurs").with(user(interne("ROLE_ADMIN")))).andReturn()
                .getResponse().getStatus()).isNotEqualTo(404);
    }

    @Test
    void menuDuSelecteurNEstPlusExposeAuxPages() throws Exception {
        MvcResult res = mockMvc.perform(get("/intra/customers").with(user(interne("ROLE_ADMIN")))).andReturn();

        assertThat(res.getModelAndView().getModel()).doesNotContainKey("allClients");
    }

    // ---------- outils ----------

    private void agir(String role) {
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of(role), partenaire, null, "PARTNER"));
    }

    private static CustomUserDetails interne(String role) {
        User p = new User();
        p.setEmail("interne-" + UUID.randomUUID() + "@exemple.org");
        p.setPassword("x");
        p.setFullName("Interne");
        p.setActive(true);
        p.setRoles(Set.of(new Role(role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(p));
    }

    private CustomUserDetails gestionnaire(Long ficheId) {
        User p = new User();
        p.setEmail("gest-" + UUID.randomUUID() + "@exemple.org");
        p.setPassword("x");
        p.setFullName("Gestionnaire");
        p.setActive(true);
        p.setCustomerId(ficheId);
        Set<Role> roles = new HashSet<>();
        roles.add(new Role("GESTIONNAIRE"));
        p.setRoles(roles);
        return ComptesDeTest.persister(new CustomUserDetails(p));
    }

    private record Compte(Long contactId, Long userId) {}

    private Long userSansContact() {
        User u = new User();
        u.setEmail("libre-" + UUID.randomUUID() + "@exemple.org");
        u.setPassword("x");
        u.setFullName("Libre Compte");
        u.setActive(true);
        u.setTenant(TenantsDeTest.premier(tenantRepository));
        u.getRoles().add(roleRepository.findByName("CLIENT").orElseGet(() -> roleRepository.save(new Role("CLIENT"))));
        Long id = userRepository.saveAndFlush(u).getId();
        entityManager.clear();
        return id;
    }

    private Compte compte(Long ficheId) {
        Customer client = customerRepository.findById(ficheId).orElseThrow();
        User u = new User();
        u.setEmail("compte-" + UUID.randomUUID() + "@exemple.org");
        u.setPassword("$2a$10$ancienneEmpreinteFictiveAncienneEmpreinteFictiveAnc");
        u.setFullName("Membre");
        u.setActive(true);
        u.setTenant(TenantsDeTest.premier(tenantRepository));
        u.getRoles().add(roleRepository.findByName("CLIENT").orElseGet(() -> roleRepository.save(new Role("CLIENT"))));
        u.setCustomerId(ficheId);
        u = userRepository.saveAndFlush(u);
        Contact c = new Contact();
        c.setFirstName("A");
        c.setLastName("B");
        c.setEmail(u.getEmail());
        c.setCustomer(client);
        c.setUserId(u.getId());
        c = contactRepository.saveAndFlush(c);
        entityManager.flush();
        entityManager.clear();
        return new Compte(c.getId(), u.getId());
    }

    private Long siteDe(Long ficheId) {
        Site site = new Site();
        site.setName("Site " + marque);
        site.setCustomer(customerRepository.findById(ficheId).orElseThrow());
        Long id = siteRepository.saveAndFlush(site).getId();
        entityManager.clear();
        return id;
    }

    private Long societe(boolean estPartenaire, boolean estClient) {
        String siren = String.format("7%08d", (System.nanoTime() / 1000 + COMPTEUR.incrementAndGet()) % 100_000_000L);
        Long id = jdbc.queryForObject(
                "INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id", Long.class,
                siren, "FR" + siren);
        if (estPartenaire) {
            jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", id);
        }
        if (estClient) {
            jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'CLIENT')", id);
        }
        return id;
    }

    private void lier(Long clientId, Long partenaireId) {
        jdbc.update("INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine) VALUES (?, ?, 'PARTENAIRE')",
                clientId, partenaireId);
    }

    private Long fiche(String nom) {
        return jdbc.queryForObject("INSERT INTO customers (active, companyname) VALUES (true, ?) RETURNING id",
                Long.class, nom);
    }

    private void registrer(Long societeId, Long ficheId) {
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", ficheId,
                societeId);
    }
}
