package com.logicielpourtous.site.features.customers;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.TenantRepository;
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
 * Contacts et sites des fiches clients : chaque route verifie d'abord la fiche (regle d'appartenance), puis que le
 * contact ou le site demande appartient bien a cette fiche. Refus : 404 uniforme, aucun effet. Vraie chaine web,
 * identite simulee (meme role cote Spring et cote regle).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ContactSiteIsolationTest {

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
    private Long ficheMienne;
    private Long ficheAutre;
    private String marque;

    @BeforeEach
    void preparer() {
        TenantsDeTest.premier(tenantRepository);
        marque = "zs" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        partenaire = societe(true, false);
        Long autrePartenaire = societe(true, false);
        Long client = societe(false, true);
        Long clientAutre = societe(false, true);
        lier(client, partenaire);
        lier(clientAutre, autrePartenaire);
        ficheMienne = fiche("Mienne " + marque);
        ficheAutre = fiche("Autrui " + marque);
        registrer(client, ficheMienne);
        registrer(clientAutre, ficheAutre);
        agir("ROLE_USER");
    }

    // ---------- fiche hors perimetre ----------

    @Test
    void ficheHorsPerimetre404() throws Exception {
        agir("ROLE_ADMIN");
        Compte c = compte(ficheAutre);
        Long site = siteDe(ficheAutre);
        String base = "/intra/customers/" + ficheAutre;
        List<MockHttpServletRequestBuilder> routes = List.of(
                get(base + "/contacts/add"),
                post(base + "/contacts/save"),
                post(base + "/contacts/" + c.contactId() + "/update"),
                get(base + "/contacts/edit/" + c.contactId()),
                get(base + "/contacts/quick-form"),
                post(base + "/contacts/quick-save"),
                post(base + "/contacts/delete/" + c.contactId()),
                get(base + "/sites/" + site + "/contacts"),
                get(base + "/sites/" + site + "/contacts/new"),
                post(base + "/sites/" + site + "/contacts/save"),
                get(base + "/sites/" + site + "/contacts/edit/" + c.contactId()),
                post(base + "/sites/" + site + "/contacts/delete/" + c.contactId()),
                get(base + "/sites/quick-form"),
                post(base + "/sites/quick-save"),
                get(base + "/sites/new"),
                get(base + "/sites/edit/" + site),
                post(base + "/sites/save"),
                delete(base + "/sites/delete/" + site));
        for (MockHttpServletRequestBuilder route : routes) {
            MvcResult res = mockMvc.perform(parametres(route).with(user(personnel("ROLE_ADMIN"))).with(csrf()))
                    .andReturn();
            assertThat(res.getResponse().getStatus()).as(descr(route)).isEqualTo(404);
        }
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getUserId()).isEqualTo(c.userId());
        assertThat(userRepository.findById(c.userId())).isPresent();
        assertThat(siteRepository.findById(site).orElseThrow().getName()).isEqualTo("Site " + marque);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contacts WHERE customer_id = ?", Integer.class,
                ficheAutre)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sites WHERE customer_id = ?", Integer.class,
                ficheAutre)).isEqualTo(1);
    }

    @Test
    void ficheHorsPerimetreIndiscernableDUneFicheInconnue() throws Exception {
        MvcResult inconnue = mockMvc.perform(get("/intra/customers/{id}/contacts/add", -1L)
                .with(user(personnel("ROLE_USER")))).andReturn();
        MvcResult autre = mockMvc.perform(get("/intra/customers/{id}/contacts/add", ficheAutre)
                .with(user(personnel("ROLE_USER")))).andReturn();
        MvcResult inconnueSite = mockMvc.perform(get("/intra/customers/{id}/sites/new", -1L)
                .with(user(personnel("ROLE_USER")))).andReturn();
        MvcResult autreSite = mockMvc.perform(get("/intra/customers/{id}/sites/new", ficheAutre)
                .with(user(personnel("ROLE_USER")))).andReturn();

        assertThat(autre.getResponse().getStatus()).isEqualTo(404);
        assertIdentiques(inconnue, autre);
        assertThat(autreSite.getResponse().getStatus()).isEqualTo(404);
        assertIdentiques(inconnueSite, autreSite);
    }

    // ---------- identifiants d'une autre fiche dans l'adresse d'une fiche autorisee ----------

    @Test
    void contactDUneAutreFicheRefuseSurFicheAutorisee() throws Exception {
        agir("ROLE_ADMIN");
        Compte c = compte(ficheAutre);
        Long siteMien = siteDe(ficheMienne);
        String base = "/intra/customers/" + ficheMienne;
        List<MockHttpServletRequestBuilder> routes = List.of(
                post(base + "/contacts/" + c.contactId() + "/update"),
                get(base + "/contacts/edit/" + c.contactId()),
                post(base + "/contacts/delete/" + c.contactId()),
                post(base + "/contacts/save").param("id", String.valueOf(c.contactId())),
                post(base + "/sites/" + siteMien + "/contacts/save").param("id", String.valueOf(c.contactId())),
                get(base + "/sites/" + siteMien + "/contacts/edit/" + c.contactId()),
                post(base + "/sites/" + siteMien + "/contacts/delete/" + c.contactId()));
        for (MockHttpServletRequestBuilder route : routes) {
            MvcResult res = mockMvc.perform(parametres(route).with(user(personnel("ROLE_ADMIN"))).with(csrf()))
                    .andReturn();
            assertThat(res.getResponse().getStatus()).as(descr(route)).isEqualTo(404);
        }
        entityManager.flush();
        entityManager.clear();
        Contact apres = contactRepository.findById(c.contactId()).orElseThrow();
        assertThat(apres.getFirstName()).isEqualTo("A");
        assertThat(apres.getCustomer().getId()).isEqualTo(ficheAutre);
        assertThat(apres.getUserId()).isEqualTo(c.userId());
        assertThat(userRepository.findById(c.userId())).isPresent();
    }

    @Test
    void siteDUneAutreFicheRefuse() throws Exception {
        agir("ROLE_ADMIN");
        Long siteAutre = siteDe(ficheAutre);
        Compte contactMien = compte(ficheMienne);
        String base = "/intra/customers/" + ficheMienne;
        List<MockHttpServletRequestBuilder> routes = List.of(
                get(base + "/sites/edit/" + siteAutre),
                post(base + "/sites/save").param("id", String.valueOf(siteAutre)),
                delete(base + "/sites/delete/" + siteAutre),
                get(base + "/sites/" + siteAutre + "/contacts"),
                get(base + "/sites/" + siteAutre + "/contacts/new"),
                post(base + "/sites/" + siteAutre + "/contacts/save"),
                get(base + "/sites/" + siteAutre + "/contacts/edit/" + contactMien.contactId()),
                post(base + "/sites/" + siteAutre + "/contacts/delete/" + contactMien.contactId()),
                // site d'une autre fiche glisse comme site de rattachement d'un contact de la fiche
                post(base + "/contacts/save").param("selectedSiteId", String.valueOf(siteAutre)),
                post(base + "/contacts/" + contactMien.contactId() + "/update")
                        .param("selectedSiteId", String.valueOf(siteAutre)),
                post(base + "/contacts/quick-save").param("selectedSiteId", String.valueOf(siteAutre)),
                post(base + "/sites/" + siteAutre + "/contacts/save")
                        .param("selectedSiteId", String.valueOf(siteAutre)));
        for (MockHttpServletRequestBuilder route : routes) {
            MvcResult res = mockMvc.perform(parametres(route).with(user(personnel("ROLE_ADMIN"))).with(csrf()))
                    .andReturn();
            assertThat(res.getResponse().getStatus()).as(descr(route)).isEqualTo(404);
        }
        entityManager.flush();
        entityManager.clear();
        Site apres = siteRepository.findById(siteAutre).orElseThrow();
        assertThat(apres.getName()).isEqualTo("Site " + marque);
        assertThat(apres.getCustomer().getId()).isEqualTo(ficheAutre);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contacts WHERE customer_id = ? AND site_id = ?",
                Integer.class, ficheMienne, siteAutre)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contacts WHERE customer_id = ?", Integer.class,
                ficheMienne)).isEqualTo(1);
    }

    @Test
    void enregistrementDeSiteAvecIdentifiantEtrangerNeModifiePasLAutreSite() throws Exception {
        Long siteAutre = siteDe(ficheAutre);
        String base = "/intra/customers/" + ficheMienne;

        MvcResult sauve = mockMvc.perform(post(base + "/sites/save").param("id", String.valueOf(siteAutre))
                .param("name", "Pirate").with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
        MvcResult rapide = mockMvc.perform(post(base + "/sites/quick-save").param("id", String.valueOf(siteAutre))
                .param("name", "Pirate").with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(sauve.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        entityManager.clear();
        assertThat(siteRepository.findById(siteAutre).orElseThrow().getName()).isEqualTo("Site " + marque);
        assertThat(siteRepository.findById(siteAutre).orElseThrow().getCustomer().getId()).isEqualTo(ficheAutre);
        // Le quick-save ne peut pas non plus ecraser : l'identifiant du formulaire est ignore.
        assertThat(rapide.getResponse().getStatus()).isNotEqualTo(500);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sites WHERE customer_id = ? AND name = 'Pirate'",
                Integer.class, ficheAutre)).isZero();
    }

    // ---------- sa propre fiche : tout fonctionne ----------

    @Test
    void routesDeSaFicheRepondent() throws Exception {
        Compte sansCompte = contactSansCompte(ficheMienne);
        Long site = siteDe(ficheMienne);
        String base = "/intra/customers/" + ficheMienne;
        List<MockHttpServletRequestBuilder> lectures = List.of(
                get(base + "/contacts/add"),
                get(base + "/contacts/edit/" + sansCompte.contactId()),
                get(base + "/contacts/quick-form"),
                get(base + "/sites/" + site + "/contacts"),
                get(base + "/sites/" + site + "/contacts/new"),
                get(base + "/sites/" + site + "/contacts/edit/" + sansCompte.contactId()),
                get(base + "/sites/quick-form"),
                get(base + "/sites/new"),
                get(base + "/sites/edit/" + site));
        for (MockHttpServletRequestBuilder route : lectures) {
            MvcResult res = mockMvc.perform(route.with(user(personnel("ROLE_USER")))).andReturn();
            assertThat(res.getResponse().getStatus()).as(descr(route)).isEqualTo(200);
        }
        MvcResult maj = mockMvc.perform(post(base + "/contacts/" + sansCompte.contactId() + "/update")
                .param("firstName", "Nouveau").param("lastName", "Nom").param("selectedSiteId", String.valueOf(site))
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
        assertThat(maj.getResponse().getStatus()).isEqualTo(302);
        MvcResult majSite = mockMvc.perform(post(base + "/sites/save").param("id", String.valueOf(site))
                .param("name", "Renomme " + marque).header("HX-Request", "true").with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
        assertThat(majSite.getResponse().getStatus()).isEqualTo(200);
        entityManager.flush();
        entityManager.clear();
        Contact c = contactRepository.findById(sansCompte.contactId()).orElseThrow();
        assertThat(c.getFirstName()).isEqualTo("Nouveau");
        assertThat(c.getSite().getId()).isEqualTo(site);
        assertThat(siteRepository.findById(site).orElseThrow().getName()).isEqualTo("Renomme " + marque);
        assertThat(siteRepository.findById(site).orElseThrow().getCustomer().getId()).isEqualTo(ficheMienne);

        MvcResult suppr = mockMvc.perform(post(base + "/contacts/delete/" + sansCompte.contactId())
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
        assertThat(suppr.getResponse().getStatus()).isEqualTo(302);
        // Chaque requete reelle a son propre contexte de persistance : on l'imite entre les deux appels.
        entityManager.flush();
        entityManager.clear();
        MvcResult supprSite = mockMvc.perform(delete(base + "/sites/delete/" + site)
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
        assertThat(supprSite.getResponse().getStatus()).isEqualTo(200);
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contacts WHERE id = ?", Integer.class,
                sansCompte.contactId())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sites WHERE id = ?", Integer.class, site)).isZero();
    }

    // ---------- comptes de connexion : ADMIN seulement ----------

    @Test
    void suppressionDeContactAvecCompteReserveeAAdmin() throws Exception {
        Compte c = compte(ficheMienne);
        Long site = siteDe(ficheMienne);
        String base = "/intra/customers/" + ficheMienne;

        for (String chemin : List.of(base + "/contacts/delete/" + c.contactId(),
                base + "/sites/" + site + "/contacts/delete/" + c.contactId())) {
            MvcResult res = mockMvc.perform(post(chemin).with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
            assertThat(res.getResponse().getStatus()).as(chemin).isEqualTo(404);
        }
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId())).isPresent();
        assertThat(userRepository.findById(c.userId())).isPresent();

        agir("ROLE_ADMIN");
        MvcResult ok = mockMvc.perform(post(base + "/contacts/delete/" + c.contactId())
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();
        assertThat(ok.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId())).isEmpty();
        assertThat(userRepository.findById(c.userId())).isEmpty();
    }

    @Test
    void modificationDeContactAvecCompteReserveeAAdmin() throws Exception {
        Compte c = compte(ficheMienne);
        String base = "/intra/customers/" + ficheMienne + "/contacts/" + c.contactId() + "/update";

        MvcResult refus = mockMvc.perform(post(base).param("firstName", "Autre").param("lastName", "Nom")
                .param("email", "autre-" + marque + "@exemple.org")
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(refus.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        entityManager.clear();
        assertThat(userRepository.findById(c.userId()).orElseThrow().getEmail()).isEqualTo(c.email());
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getFirstName()).isEqualTo("A");
    }

    @Test
    void modificationDeContactAvecCompteParLesFormulairesReserveeAAdmin() throws Exception {
        Compte c = compte(ficheMienne);
        Long site = siteDe(ficheMienne);
        String base = "/intra/customers/" + ficheMienne;
        List<String> chemins = List.of(base + "/contacts/save", base + "/sites/" + site + "/contacts/save");
        for (String chemin : chemins) {
            MvcResult refus = mockMvc.perform(post(chemin).param("id", String.valueOf(c.contactId()))
                    .param("firstName", "Autre").param("lastName", "Nom")
                    .param("email", "autre-" + marque + "@exemple.org")
                    .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
            assertThat(refus.getResponse().getStatus()).as(chemin).isEqualTo(404);
        }
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getFirstName()).isEqualTo("A");
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getEmail()).isEqualTo(c.email());
        assertThat(userRepository.findById(c.userId()).orElseThrow().getEmail()).isEqualTo(c.email());

        // L'ADMIN passe par les memes garde-fous que /update : contact ET compte mis a jour.
        agir("ROLE_ADMIN");
        MvcResult ok = mockMvc.perform(post(base + "/contacts/save").param("id", String.valueOf(c.contactId()))
                .param("firstName", "Autre").param("lastName", "Nom")
                .param("email", "autre-" + marque + "@exemple.org")
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();
        assertThat(ok.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getFirstName()).isEqualTo("Autre");
        assertThat(userRepository.findById(c.userId()).orElseThrow().getFullName()).isEqualTo("Autre Nom");
        assertThat(userRepository.findById(c.userId()).orElseThrow().getEmail())
                .isEqualTo("autre-" + marque + "@exemple.org");
    }

    @Test
    void modificationDeContactSansCompteParLesFormulairesInchangee() throws Exception {
        Compte c = contactSansCompte(ficheMienne);
        String base = "/intra/customers/" + ficheMienne;

        MvcResult ok = mockMvc.perform(post(base + "/contacts/save").param("id", String.valueOf(c.contactId()))
                .param("firstName", "Autre").param("lastName", "Nom").param("email", c.email())
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(ok.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getFirstName()).isEqualTo("Autre");
    }

    @Test
    void creationDeContactParUnNonAdminNeCreeAucunCompte() throws Exception {
        String base = "/intra/customers/" + ficheMienne;
        String e1 = "n1-" + marque + "@exemple.org";
        String e2 = "n2-" + marque + "@exemple.org";
        String e3 = "n3-" + marque + "@exemple.org";

        MvcResult a = mockMvc.perform(post(base + "/contacts/save").param("firstName", "A").param("lastName", "B")
                .param("email", e1).param("esnAccess", "true").with(user(personnel("ROLE_USER"))).with(csrf()))
                .andReturn();
        MvcResult b = mockMvc.perform(post(base + "/contacts/quick-save").param("firstName", "A")
                .param("lastName", "B").param("email", e2).with(user(personnel("ROLE_USER"))).with(csrf()))
                .andReturn();
        Long site = siteDe(ficheMienne);
        MvcResult d = mockMvc.perform(post(base + "/sites/" + site + "/contacts/save").param("firstName", "A")
                .param("lastName", "B").param("email", e3).param("esnAccess", "true")
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(a.getResponse().getStatus()).isEqualTo(302);
        assertThat(b.getResponse().getStatus()).isEqualTo(200);
        assertThat(d.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        assertThat(userRepository.findByEmail(e1)).isEmpty();
        assertThat(userRepository.findByEmail(e2)).isEmpty();
        assertThat(userRepository.findByEmail(e3)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contacts WHERE customer_id = ? AND email IN (?,?,?)",
                Integer.class, ficheMienne, e1, e2, e3)).isEqualTo(3);
    }

    @Test
    void creationDeContactParAdminCreeLeCompte() throws Exception {
        agir("ROLE_ADMIN");
        String e1 = "a1-" + marque + "@exemple.org";

        MvcResult a = mockMvc.perform(post("/intra/customers/{id}/contacts/save", ficheMienne)
                .param("firstName", "A").param("lastName", "B").param("email", e1)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(a.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        assertThat(userRepository.findByEmail(e1)).isPresent();
    }

    // ---------- outils ----------

    /** Parametres de formulaire quelconques pour les routes qui en lisent (sans effet sur les routes qui n'en lisent pas). */
    private static MockHttpServletRequestBuilder parametres(MockHttpServletRequestBuilder route) {
        return route.param("firstName", "Pirate").param("lastName", "Pirate").param("name", "Pirate")
                .param("email", "p@exemple.org");
    }

    private static String descr(MockHttpServletRequestBuilder route) {
        return String.valueOf(route.buildRequest(new org.springframework.mock.web.MockServletContext()).getMethod()
                + " " + route.buildRequest(new org.springframework.mock.web.MockServletContext()).getRequestURI());
    }

    private static void assertIdentiques(MvcResult a, MvcResult b) throws Exception {
        MockHttpServletResponse ra = a.getResponse();
        MockHttpServletResponse rb = b.getResponse();
        assertThat(ra.getStatus()).isEqualTo(rb.getStatus());
        assertThat(ra.getErrorMessage()).isEqualTo(rb.getErrorMessage());
        assertThat(ra.getForwardedUrl()).isEqualTo(rb.getForwardedUrl());
        assertThat(ra.getContentAsString()).isEqualTo(rb.getContentAsString());
        assertThat(ra.getRedirectedUrl()).isEqualTo(rb.getRedirectedUrl());
    }

    private void agir(String role) {
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of(role), partenaire, null, "PARTNER"));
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

    private record Compte(Long contactId, Long userId, String email) {}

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
        return new Compte(c.getId(), u.getId(), u.getEmail());
    }

    private Compte contactSansCompte(Long ficheId) {
        Customer client = customerRepository.findById(ficheId).orElseThrow();
        Contact c = new Contact();
        c.setFirstName("C");
        c.setLastName("D");
        c.setEmail("sans-compte-" + UUID.randomUUID() + "@exemple.org");
        c.setCustomer(client);
        c = contactRepository.saveAndFlush(c);
        entityManager.flush();
        entityManager.clear();
        return new Compte(c.getId(), null, c.getEmail());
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
        String siren = String.format("8%08d", (System.nanoTime() / 1000 + COMPTEUR.incrementAndGet()) % 100_000_000L);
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
        return jdbc.queryForObject(
                "INSERT INTO customers (active, companyname, email) VALUES (true, ?, ?) RETURNING id", Long.class,
                nom, "f-" + UUID.randomUUID() + "@exemple.org");
    }

    private void registrer(Long societeId, Long ficheId) {
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", ficheId,
                societeId);
    }
}
