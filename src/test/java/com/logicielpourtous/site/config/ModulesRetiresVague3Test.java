package com.logicielpourtous.site.config;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import com.logicielpourtous.site.features.licence.SecondaryServer;
import com.logicielpourtous.site.features.licence.SecondaryServerRepository;
import com.logicielpourtous.site.features.licence.SyncApiKeys;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

/**
 * Routes des modules retirés en vague 3 : absentes ou fermées, routes voisines du socle intactes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ModulesRetiresVague3Test {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private SecondaryServerRepository secondaryServerRepository;
    @Autowired private CustomerRepository customerRepository;

    private CustomUserDetails compte(String role) {
        Tenant tenant = new Tenant();
        tenant.setName("Tenant modules retirés");
        tenant.setSchemaName("test_modules_retires_v3_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("modules-retires-v3-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test " + role);
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role("ROLE_" + role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }

    @Test
    void synchronisation_des_tickets_retiree() throws Exception {
        String cle = SyncApiKeys.generate();
        SecondaryServer serveur = new SecondaryServer();
        serveur.setNom("Serveur actif test vague 3");
        serveur.setRole(ServerRole.CLIENT);
        serveur.setApiKeyHash(SyncApiKeys.hash(cle));
        serveur.setStatut(SecondaryServer.SecondaryServerStatut.ACTIF);
        secondaryServerRepository.saveAndFlush(serveur);

        mockMvc.perform(post("/api/sync/events")
                        .header("X-Sync-Api-Key", cle)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void enrolement_intact() throws Exception {
        mockMvc.perform(post("/api/sync/enroll")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enrollmentCode\":\"code-inconnu-vague-3\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void routes_voisines_du_socle_intactes() throws Exception {
        mockMvc.perform(get("/intra/customers").with(user(compte("ADMIN"))))
                .andExpect(status().isOk());
    }

    @Test
    void inscription_esn_retiree() throws Exception {
        mockMvc.perform(get("/intra/registrations").with(user(compte("ADMIN"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/register/confirm"))
                // plus publique : l'anonyme est renvoye vers la connexion
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/register"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Je suis une ESN"))))
                .andExpect(content().string(not(containsString("name=\"plan\""))));
    }

    @Test
    void inscription_client_intacte() throws Exception {
        mockMvc.perform(get("/register"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"password\"")));
    }

    @Test
    void ecrans_intra_du_bloc_retires() throws Exception {
        for (String chemin : new String[] {
                "/intra/tickets", "/intra/subscriptions", "/intra/accounting/plan", "/intra/invoices",
                "/intra/orders", "/intra/shop/orders", "/intra/products", "/intra/suppliers",
                "/intra/supplier-invoices", "/intra/sync", "/intra/interventions", "/intra/marketplace",
                "/intra/appointments", "/intra/devices", "/intra/esns", "/intra/payment", "/intra/vat-rates",
                "/admin/ninja", "/admin/subscription-plans", "/admin/subscription-categories",
                "/admin/request-manager"}) {
            mockMvc.perform(get(chemin).with(user(compte("ADMIN"))))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void onglets_de_la_fiche_client_retires() throws Exception {
        Customer fiche = new Customer();
        fiche.setCompanyName("Fiche vague 3 " + UUID.randomUUID());
        fiche = customerRepository.saveAndFlush(fiche);
        // Les chemins nus n'avaient deja pas de route GET ; les sous-ecrans /requests/add et
        // /subscriptions/list existaient (200) et prouvent le retrait.
        for (String onglet : new String[] {"requests", "subscriptions", "requests/add", "subscriptions/list"}) {
            mockMvc.perform(get("/intra/customers/" + fiche.getId() + "/" + onglet).with(user(compte("ADMIN"))))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void espace_materiel_retire() throws Exception {
        mockMvc.perform(get("/espace/devices").with(user(compte("GESTIONNAIRE"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void routes_publiques_du_bloc_fermees() throws Exception {
        // /boutique tombe dans /{slug} : aucune page publique de ce slug, donc 404
        mockMvc.perform(get("/boutique"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/boutique/panier"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("/login")));
        mockMvc.perform(get("/api/v1/shop/products"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("/login")));
        mockMvc.perform(post("/api/stripe/webhook/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("/login")));
        mockMvc.perform(get("/public/demande"))
                .andExpect(status().isNotFound());
    }

    @Test
    void socle_intact() throws Exception {
        for (String chemin : new String[] {"/intra/customers", "/intra/teams", "/intra/mail/templates", "/intra/users"}) {
            mockMvc.perform(get(chemin).with(user(compte("ADMIN"))))
                    .andExpect(status().isOk());
        }
        for (String chemin : new String[] {"/", "/sitemap.xml", "/register"}) {
            mockMvc.perform(get(chemin))
                    .andExpect(status().isOk());
        }
    }
}
