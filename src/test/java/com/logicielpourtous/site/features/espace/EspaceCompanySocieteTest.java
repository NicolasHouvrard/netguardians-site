package com.logicielpourtous.site.features.espace;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * /espace/company : un seul ecran, deux cas. Fiche client existante = comportement actuel ; appartenance de societe
 * partenaire/globale SANS fiche client = fiche de la societe du registre en lecture seule (valeurs echappees).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EspaceCompanySocieteTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private SocieteIdentiteRepository registre;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.logicielpourtous.site.features.user.AppartenanceRepository appartenances;

    private Tenant tenant;
    private String siren;
    private Long societeId;

    @BeforeEach
    void preparer() {
        tenant = TenantsDeTest.premier(tenantRepository);
        siren = String.valueOf(800_000_000L + (System.nanoTime() % 99_999_999L));
        SocieteIdentite s = new SocieteIdentite();
        s.setSiren(siren);
        s.setTva("<b>x</b>FR" + siren);
        societeId = registre.saveAndFlush(s).getId();
    }

    private void capacite(String capacite) {
        jdbc.update("INSERT INTO public.societe_capacites (societe_id, capacite, cree_a) VALUES (?, ?, now())",
                societeId, capacite);
    }

    private CustomUserDetails compte(Long customerId, Long societe, String role) {
        User u = new User();
        u.setEmail("co-" + UUID.randomUUID() + "@exemple.org");
        u.setPassword("x");
        u.setFullName("Membre");
        u.setActive(true);
        u.setCustomerId(customerId);
        u.setTenant(tenant);
        u.setRoles(new java.util.HashSet<>(Set.of(new Role(role))));
        // Compte et appartenance enregistres : la session est revalidee en base a chaque requete.
        ComptesDeTest.persister(new CustomUserDetails(u));
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(tenant);
        a.setCustomerId(customerId);
        a.setSocieteId(societe);
        a.setRoles(new java.util.HashSet<>(u.getRoles()));
        if (u.getId() == null) {
            // Administrateur : non revalide par le filtre, donc pas enregistre (appartenance fabriquee).
            ReflectionTestUtils.setField(a, "id", 9_900_001L);
            return new CustomUserDetails(u, List.of(a), 9_900_001L);
        }
        a = appartenances.saveAndFlush(a);
        return new CustomUserDetails(u, List.of(a), a.getId());
    }

    @Test
    void gestionnairePartenaireSansFiche_voitLaFicheSocieteEnLectureSeuleEchappee() throws Exception {
        capacite("PARTENAIRE");
        String html = mockMvc.perform(get("/espace/company").with(user(compte(null, societeId, "GESTIONNAIRE"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains(siren, "PARTENAIRE", "&lt;b&gt;x&lt;/b&gt;FR");
        assertThat(html).doesNotContain("<b>x</b>FR").doesNotContain("Compte non lié");
        assertThat(html).doesNotContain("<form action=\"/espace/company\"");
    }

    @Test
    void clientAvecFiche_comportementInchange() throws Exception {
        Customer c = new Customer();
        c.setCompanyName("Fiche Inchangee " + UUID.randomUUID());
        c = customerRepository.saveAndFlush(c);
        String html = mockMvc.perform(get("/espace/company").with(user(compte(c.getId(), null, "GESTIONNAIRE"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Informations de contact");
    }

    @Test
    void gestionnaireSansFicheNiCapacitePartenaire_resteSurPageNonLie() throws Exception {
        String html = mockMvc.perform(get("/espace/company").with(user(compte(null, societeId, "GESTIONNAIRE"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).doesNotContain(siren).contains("Compte non lié à un client");
    }

    @Test
    void compteSansDroitGestionnaire_refus() throws Exception {
        capacite("PARTENAIRE");
        mockMvc.perform(get("/espace/company").with(user(compte(null, societeId, "CLIENT"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void societeGlobaleSeule_voitLaFicheSociete() throws Exception {
        capacite("GLOBALE");
        String html = mockMvc.perform(get("/espace/company").with(user(compte(null, societeId, "GESTIONNAIRE"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains(siren, "GLOBALE");
    }

    @Test
    void roleAdminSansFiche_resteRedirigeVersAccueil_sansConsulterLeRegistre() throws Exception {
        capacite("PARTENAIRE");
        mockMvc.perform(get("/espace/company").with(user(compte(null, societeId, "ADMIN"))))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/accueil"));
    }

    @Test
    void parametreSocieteIdEtVueClientEnSession_sontIgnoresPourUnCompteNonInterne() throws Exception {
        capacite("PARTENAIRE");
        SocieteIdentite autre = new SocieteIdentite();
        String sirenAutre = String.valueOf(700_000_000L + (System.nanoTime() % 99_999_999L));
        autre.setSiren(sirenAutre);
        autre.setTva("FR" + sirenAutre);
        Long autreId = registre.saveAndFlush(autre).getId();
        jdbc.update("INSERT INTO public.societe_capacites (societe_id, capacite, cree_a) VALUES (?, 'PARTENAIRE', now())", autreId);
        Customer c = new Customer();
        c.setCompanyName("Fiche Etrangere " + UUID.randomUUID());
        c = customerRepository.saveAndFlush(c);
        org.springframework.mock.web.MockHttpSession session = new org.springframework.mock.web.MockHttpSession();
        session.setAttribute("portalViewClientId", c.getId());
        String html = mockMvc.perform(get("/espace/company").param("societeId", String.valueOf(autreId))
                        .session(session).with(user(compte(null, societeId, "GESTIONNAIRE"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains(siren).doesNotContain(sirenAutre).doesNotContain("Fiche Etrangere");
    }
}
