package com.logicielpourtous.site.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Contact;
import com.logicielpourtous.site.features.customers.ContactRepository;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.Site;
import com.logicielpourtous.site.features.customers.SiteRepository;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import com.logicielpourtous.site.features.portal.PortalUserService;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.TenantsDeTest;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Jeton CSRF des ecrans de gestion, par grande famille d'ecrans : une requete modifiante sans jeton est refusee
 * (403), la meme avec jeton atteint le controleur. Les pages concernees exposent le jeton aux appels HTMX/fetch.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CsrfEcransGestionTest {

    private static final Pattern FORMULAIRE_POST = Pattern.compile("<form\\b[^>]*method=\"post\"[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern JETON_CACHE = Pattern.compile("name=\"_csrf\" value=");

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private PortalUserService portalUserService;
    @Autowired private ContactRepository contactRepository;
    @Autowired private SiteRepository siteRepository;
    @Autowired private RoleRepository roleRepository;

    @Test
    void suppressionsDeFicheEtDeContactsSeFontEnPost() throws Exception {
        TenantsDeTest.premier(tenantRepository);
        CustomUserDetails admin = admin();
        Customer f = fiche();
        Site site = new Site();
        site.setName("Siege");
        site.setCustomer(f);
        site = siteRepository.saveAndFlush(site);
        Contact contact = contact(f, null);
        Contact contactDuSite = contact(f, site);

        String suppressionContact = "/intra/customers/" + f.getId() + "/contacts/delete/" + contact.getId();
        String suppressionContactDuSite = "/intra/customers/" + f.getId() + "/sites/" + site.getId()
                + "/contacts/delete/" + contactDuSite.getId();
        String suppressionFiche = "/intra/customers/delete/" + f.getId();

        // Anciennes adresses en GET : refusees (405), rien n'est supprime.
        for (String adresse : new String[] {suppressionContact, suppressionContactDuSite, suppressionFiche}) {
            mockMvc.perform(get(adresse).with(user(admin))).andExpect(status().isMethodNotAllowed());
        }
        assertThat(contactRepository.findById(contact.getId())).isPresent();
        assertThat(contactRepository.findById(contactDuSite.getId())).isPresent();
        assertThat(customerRepository.findById(f.getId())).isPresent();

        verifier(() -> post(suppressionContact).with(user(admin)));
        verifier(() -> post(suppressionContactDuSite).with(user(admin)));
        assertThat(contactRepository.findById(contact.getId())).isEmpty();
        assertThat(contactRepository.findById(contactDuSite.getId())).isEmpty();

        Customer seule = fiche();
        verifier(() -> post("/intra/customers/delete/" + seule.getId()).with(user(admin)));
        assertThat(customerRepository.findById(seule.getId())).isEmpty();
    }

    @Test
    void rolesSystemeDeLAdministration() throws Exception {
        CustomUserDetails admin = admin();
        Role role = roleRepository.saveAndFlush(new Role("ROLE_CSRF_" + UUID.randomUUID().toString().substring(0, 8)));
        mockMvc.perform(get("/admin/settings/roles/delete/" + role.getId()).with(user(admin)))
                .andExpect(status().isMethodNotAllowed());
        verifier(() -> post("/admin/settings/roles/save").param("roleName", "CSRF" + UUID.randomUUID().toString()
                .substring(0, 6)).with(user(admin)));
        verifier(() -> post("/admin/settings/roles/delete/" + role.getId()).with(user(admin)));
        assertThat(roleRepository.findById(role.getId())).isEmpty();
    }

    private Contact contact(Customer fiche, Site site) {
        Contact c = new Contact();
        c.setFirstName("Paul");
        c.setLastName("Csrf");
        c.setCustomer(fiche);
        c.setSite(site);
        return contactRepository.saveAndFlush(c);
    }

    @Test
    void utilisateursRolesEtEquipes() throws Exception {
        CustomUserDetails admin = admin();
        verifier(() -> post("/intra/users/0/toggle-active").with(user(admin)));
        verifier(() -> post("/intra/roles/0/delete").with(user(admin)));
        verifier(() -> post("/intra/teams/0/delete").with(user(admin)));
    }

    @Test
    void fichesClientsContactsEtSites() throws Exception {
        CustomUserDetails admin = admin();
        Customer fiche = fiche();
        verifier(() -> post("/intra/customers").param("companyName", "Csrf " + UUID.randomUUID()).with(user(admin)));
        // Suppression d'un site depuis la fiche : appel HTMX en DELETE (controleur SiteController), qui ne vise
        // qu'un site de cette fiche : on en donne un (la premiere requete, sans jeton, est refusee avant tout effet).
        Site site = new Site();
        site.setName("Site csrf");
        site.setCustomer(fiche);
        Site cree = siteRepository.saveAndFlush(site);
        verifier(() -> delete("/intra/customers/" + fiche.getId() + "/sites/delete/" + cree.getId()).with(user(admin)));
    }

    @Test
    void messagerie() throws Exception {
        CustomUserDetails admin = admin();
        verifier(() -> post("/intra/mail/accounts/0/toggle").with(user(admin)));
    }

    @Test
    void pagesMenuImagesEtParametresDuSite() throws Exception {
        CustomUserDetails admin = admin();
        verifier(() -> post("/intra/pages/0/delete").with(user(admin)));
        verifier(() -> post("/intra/menu/items/0/delete").with(user(admin)));
        verifier(() -> post("/intra/images/delete").param("name", "absente-" + UUID.randomUUID() + ".png")
                .with(user(admin)));
        verifier(() -> post("/intra/settings/site").with(user(admin)));
    }

    @Test
    void espaceClient() throws Exception {
        CustomUserDetails client = client();
        verifier(() -> post("/espace/profile").param("fullName", "Profil csrf").with(user(client)));
    }

    @Test
    void compteEtMotDePasse() throws Exception {
        CustomUserDetails client = client();
        verifier(() -> post("/mon-compte/profile").param("fullName", "Compte csrf").with(user(client)));
        // Mots de passe differents : le controleur re-affiche le formulaire sans rien modifier.
        verifier(() -> post("/change-password").param("password", "aaaaaaaa").param("confirmPassword", "bbbbbbbb")
                .with(user(client)));
    }

    @Test
    void pagesCouvertesExposentLeJetonAuxAppelsHtmxEtFetch() throws Exception {
        Customer fiche = fiche();
        for (String page : new String[] {"/intra/customers/" + fiche.getId(), "/intra/users", "/intra/pages",
                "/intra/settings/site"}) {
            String html = mockMvc.perform(get(page).with(user(admin())))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(html).as(page).contains("<meta name=\"_csrf\"").contains("<meta name=\"_csrf_header\"")
                    .contains("/js/socle.js");
        }
    }

    @Test
    void pagesRenduesDonnentUnJetonAChaqueFormulairePost() throws Exception {
        CustomUserDetails admin = admin();
        Customer fiche = fiche();
        for (String page : new String[] {"/intra/users", "/intra/roles", "/intra/teams", "/intra/teams/new",
                "/intra/customers/" + fiche.getId(), "/intra/customers/new", "/intra/mail/accounts", "/intra/pages",
                "/intra/menu", "/intra/images", "/intra/images/picker", "/intra/settings/site", "/admin/settings/roles"}) {
            compterJetons(page, admin);
        }
        // Fiche societe de l'espace : gestionnaire du portail.
        CustomUserDetails client = portail("GESTIONNAIRE");
        for (String page : new String[] {"/espace/profile", "/espace/company", "/mon-compte",
                "/change-password"}) {
            compterJetons(page, client);
        }
    }

    private void compterJetons(String page, CustomUserDetails qui) throws Exception {
        var reponse = mockMvc.perform(get(page).with(user(qui))).andReturn().getResponse();
        assertThat(reponse.getStatus()).as(page).isEqualTo(200);
        String html = reponse.getContentAsString();
        int formulaires = compter(FORMULAIRE_POST, html);
        int jetons = compter(JETON_CACHE, html);
        assertThat(jetons).as("jetons _csrf de " + page + " pour " + formulaires + " formulaire(s) POST")
                .isGreaterThanOrEqualTo(formulaires);
    }

    private static int compter(Pattern motif, String texte) {
        Matcher m = motif.matcher(texte);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    /** Sans jeton : 403 ; avec jeton : le controleur repond (redirection, page ou fragment), jamais 403. */
    private void verifier(Supplier<MockHttpServletRequestBuilder> requete) throws Exception {
        mockMvc.perform(requete.get()).andExpect(status().isForbidden());
        int statut = mockMvc.perform(requete.get().with(csrf())).andReturn().getResponse().getStatus();
        assertThat(statut).as("avec jeton").isNotEqualTo(403).isLessThan(400);
    }

    private Customer fiche() {
        Customer c = new Customer();
        c.setCompanyName("Fiche csrf " + UUID.randomUUID());
        return customerRepository.saveAndFlush(c);
    }

    private CustomUserDetails client() {
        return portail("CLIENT");
    }

    private CustomUserDetails portail(String role) {
        TenantsDeTest.premier(tenantRepository);
        Customer societe = fiche();
        User u = portalUserService.createExplicit("csrf-" + UUID.randomUUID() + "@exemple.org", "Client csrf",
                "mot-de-passe", societe.getId(), role).user();
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }

    private CustomUserDetails admin() {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);

        User user = new User();
        user.setEmail("csrf-gestion-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test Admin");
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role("ADMIN", "Admin", "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }
}
