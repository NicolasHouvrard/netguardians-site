package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.clients.ManagersService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Ecran « Membres » de la societe de la session : sur la vraie chaine de securite, avec de vraies donnees. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EspaceMembresControllerTest {

    private static final String GESTIONNAIRE = ManagersService.ROLE_MANAGER;
    private static final String CLIENT = ManagersService.ROLE_CLIENT;

    @Autowired private MockMvc mockMvc;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private IdentiteContrat identite;

    private Tenant tenant;
    private Long societe;
    private User gestionnaire;
    private User collaborateur;
    private Appartenance aGestionnaire;
    private Appartenance aCollaborateur;

    @BeforeEach
    void preparer() {
        tenant = tenant();
        societe = societe();
        gestionnaire = creerUser("g", "Gaspard");
        collaborateur = creerUser("c", "Colette");
        gestionnaire.getRoles().add(role(GESTIONNAIRE));
        users.saveAndFlush(gestionnaire);
        collaborateur.getRoles().add(role(CLIENT));
        users.saveAndFlush(collaborateur);
        aGestionnaire = appartenance(gestionnaire, tenant, societe, GESTIONNAIRE);
        aCollaborateur = appartenance(collaborateur, tenant, societe, CLIENT);
        session(gestionnaire, societe);
    }

    // ---- lecture ----

    @Test
    void leGestionnaireVoitLaListeEtLesBoutons() throws Exception {
        String html = mockMvc.perform(get("/espace/membres").with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("Gaspard").contains("Colette");
        assertThat(html).contains("/espace/membres/" + aCollaborateur.getId() + "/elever");
        assertThat(html).contains("/espace/membres/" + aGestionnaire.getId() + "/retrograder");
        assertThat(html).contains("/espace/membres/" + aCollaborateur.getId() + "/retirer");
        assertThat(html).contains("name=\"_csrf\"");
        assertThat(html.toLowerCase()).doesNotContain("type=\"password\"").doesNotContain("mot de passe");
    }

    @Test
    void leStatutDeLaReponseEst200PourLeGestionnaire() throws Exception {
        assertThat(mockMvc.perform(get("/espace/membres").with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void unCollaborateurSimpleEst403() throws Exception {
        session(collaborateur, societe);
        assertThat(mockMvc.perform(get("/espace/membres").with(user("x").roles("CLIENT")))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        // Meme avec le role web du gestionnaire, une session dont l'appartenance n'est pas gestionnaire est refusee.
        assertThat(mockMvc.perform(get("/espace/membres").with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void sansSocieteActiveLAccesEstRefuse() throws Exception {
        when(identite.courante()).thenThrow(new IllegalStateException("pas de session"));
        assertThat(mockMvc.perform(get("/espace/membres").with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        doReturn(new IdentiteCourante(gestionnaire.getId(), Set.of(), null, tenant.getId(), "MASTER")).when(identite).courante();
        assertThat(mockMvc.perform(get("/espace/membres").with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void nomEtAdresseHostilesSontEchappes() throws Exception {
        collaborateur.setFullName("<script>alert(1)</script>");
        collaborateur.setEmail("x\"><img src=x onerror=alert(2)>@exemple.org");
        users.saveAndFlush(collaborateur);

        String html = mockMvc.perform(get("/espace/membres").with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("<script>alert(1)</script>").doesNotContain("<img src=x");
        assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
    }

    // ---- ecritures ----

    @Test
    void postSansJetonCsrfEst403EtNEcritRien() throws Exception {
        int statut = mockMvc.perform(post("/espace/membres/{id}/elever", aCollaborateur.getId())
                .with(user("x").roles("GESTIONNAIRE"))).andReturn().getResponse().getStatus();
        assertThat(statut).isEqualTo(403);
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
    }

    @Test
    void eleverPuisRetrograderEtRetirer() throws Exception {
        MockHttpServletResponse r = poster("elever", aCollaborateur.getId());
        assertThat(r.getStatus()).isEqualTo(302);
        assertThat(r.getRedirectedUrl()).isEqualTo("/espace/membres");
        assertThat(rolesDe(aCollaborateur)).containsExactly(GESTIONNAIRE);

        poster("retrograder", aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);

        poster("retirer", aCollaborateur.getId());
        appartenances.flush();
        assertThat(appartenances.findById(aCollaborateur.getId())).isEmpty();
        assertThat(users.findById(collaborateur.getId())).isPresent();
    }

    @Test
    void messageFlashFixeEnCasDeSucces() throws Exception {
        MockHttpSession s = new MockHttpSession();
        mockMvc.perform(post("/espace/membres/{id}/elever", aCollaborateur.getId()).session(s)
                .with(user("x").roles("GESTIONNAIRE")).with(csrf()));
        String html = mockMvc.perform(get("/espace/membres").session(s).with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Le membre est maintenant gestionnaire.");
    }

    @Test
    void dernierGestionnaireMessageClairEtAucuneEcriture() throws Exception {
        MockHttpSession s = new MockHttpSession();
        MockHttpServletResponse r = mockMvc.perform(post("/espace/membres/{id}/retrograder", aGestionnaire.getId())
                .session(s).with(user("x").roles("GESTIONNAIRE")).with(csrf())).andReturn().getResponse();
        assertThat(r.getRedirectedUrl()).isEqualTo("/espace/membres");
        assertThat(rolesDe(aGestionnaire)).containsExactly(GESTIONNAIRE);
        String html = mockMvc.perform(get("/espace/membres").session(s).with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("dernier gestionnaire");

        poster("retirer", aGestionnaire.getId());
        assertThat(appartenances.findById(aGestionnaire.getId())).isPresent();
    }

    @Test
    void autreSocieteAutreTenantEtInconnuDonnentLaMemeReponseSansEcriture() throws Exception {
        Long autreSociete = societe();
        Appartenance autreSoc = appartenance(creerUser("e", "Etranger"), tenant, autreSociete, CLIENT);
        Appartenance autreTenant = appartenance(creerUser("p", "Partenaire"), tenant(), societe, CLIENT);

        MockHttpServletResponse inconnu = poster("elever", 999_999_999L);
        MockHttpServletResponse societeAutre = poster("elever", autreSoc.getId());
        MockHttpServletResponse tenantAutre = poster("elever", autreTenant.getId());

        assertThat(societeAutre.getStatus()).isEqualTo(inconnu.getStatus());
        assertThat(tenantAutre.getStatus()).isEqualTo(inconnu.getStatus());
        assertThat(societeAutre.getRedirectedUrl()).isEqualTo(inconnu.getRedirectedUrl());
        assertThat(tenantAutre.getRedirectedUrl()).isEqualTo(inconnu.getRedirectedUrl());
        assertThat(rolesDe(autreSoc)).containsExactly(CLIENT);
        assertThat(rolesDe(autreTenant)).containsExactly(CLIENT);
    }

    @Test
    void leMessageDeRefusNeContientNiCauseNiIdentifiant() throws Exception {
        MockHttpSession s = new MockHttpSession();
        mockMvc.perform(post("/espace/membres/{id}/retirer", 999_999_999L).session(s)
                .with(user("x").roles("GESTIONNAIRE")).with(csrf()));
        String html = mockMvc.perform(get("/espace/membres").session(s).with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Action impossible.").doesNotContain("999999999").doesNotContain("Acces refuse");
    }

    @Test
    void unCollaborateurSimpleNePeutRienEcrire() throws Exception {
        session(collaborateur, societe);
        assertThat(mockMvc.perform(post("/espace/membres/{id}/elever", aCollaborateur.getId())
                .with(user("x").roles("CLIENT")).with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(403);
        // Role web trop large mais droits relus en base : aucune ecriture.
        poster("elever", aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
    }

    // ---- droits relus a chaque requete ----

    @Test
    void unGestionnaireRetrogradeEstRefuseImmediatementSansReconnexion() throws Exception {
        poster("elever", aCollaborateur.getId());
        session(collaborateur, societe);
        MockHttpSession s = new MockHttpSession();
        assertThat(mockMvc.perform(get("/espace/membres").session(s).with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getStatus()).isEqualTo(200);

        session(gestionnaire, societe);
        poster("retrograder", aCollaborateur.getId());

        session(collaborateur, societe);
        assertThat(mockMvc.perform(get("/espace/membres").session(s).with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        poster("retirer", aGestionnaire.getId());
        assertThat(appartenances.findById(aGestionnaire.getId())).isPresent();
    }

    @Test
    void unGestionnaireRetireEstRefuseImmediatementSansReconnexion() throws Exception {
        poster("elever", aCollaborateur.getId());
        poster("retirer", aCollaborateur.getId());
        appartenances.flush();

        session(collaborateur, societe);
        assertThat(mockMvc.perform(get("/espace/membres").with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        MockHttpServletResponse ecriture = mockMvc.perform(post("/espace/membres/{id}/elever", aGestionnaire.getId())
                .with(user("x").roles("GESTIONNAIRE")).with(csrf())).andReturn().getResponse();
        // Refus neutre du service (PRG) : jamais un succes, et la page elle-meme reste fermee (403 ci-dessus).
        assertThat(ecriture.getStatus()).isEqualTo(302);
        assertThat(ecriture.getRedirectedUrl()).isEqualTo("/espace/membres");
        assertThat(rolesDe(aGestionnaire)).containsExactly(GESTIONNAIRE);
    }

    @Test
    void leGestionnaireQuiSeRetrogradeQuitteLaPageAdmin() throws Exception {
        poster("elever", aCollaborateur.getId());

        MockHttpServletResponse r = poster("retrograder", aGestionnaire.getId());

        assertThat(rolesDe(aGestionnaire)).containsExactly(CLIENT);
        assertThat(r.getRedirectedUrl()).isEqualTo("/espace");
        assertThat(mockMvc.perform(get("/espace/membres").with(user("x").roles("GESTIONNAIRE")))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void leGestionnaireQuiSeRetireQuitteLaPageAdmin() throws Exception {
        poster("elever", aCollaborateur.getId());

        MockHttpServletResponse r = poster("retirer", aGestionnaire.getId());

        assertThat(r.getRedirectedUrl()).isEqualTo("/espace");
        appartenances.flush();
        assertThat(appartenances.findById(aGestionnaire.getId())).isEmpty();
    }

    // ---- aides ----

    private MockHttpServletResponse poster(String action, Long id) throws Exception {
        return mockMvc.perform(post("/espace/membres/{id}/" + action, id).with(user("x").roles("GESTIONNAIRE"))
                .with(csrf())).andReturn().getResponse();
    }

    private void session(User u, Long societeId) {
        when(identite.courante()).thenReturn(new IdentiteCourante(u.getId(), Set.of(), societeId, tenant.getId(), "MASTER"));
    }

    private Set<String> rolesDe(Appartenance a) {
        appartenances.flush();
        return appartenances.findById(a.getId()).orElseThrow().getRoles().stream().map(Role::getName)
                .collect(java.util.stream.Collectors.toSet());
    }

    private Appartenance appartenance(User u, Tenant t, Long societeId, String... noms) {
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(t);
        a.setSocieteId(societeId);
        Set<Role> rs = new HashSet<>();
        for (String n : noms) {
            rs.add(role(n));
        }
        a.setRoles(rs);
        return appartenances.saveAndFlush(a);
    }

    private Role role(String nom) {
        return roles.findByName(nom).orElseGet(() -> roles.save(new Role(nom, nom, "CLIENT")));
    }

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        return tenants.save(t);
    }

    private Long societe() {
        String tva = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
        return jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class, tva, tenant.getId());
    }

    private User creerUser(String prefixe, String nom) {
        User u = new User();
        u.setEmail(prefixe + "-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName(nom);
        u.setActive(true);
        u.setTenant(tenant);
        return users.saveAndFlush(u);
    }
}
