package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.clients.InvitationSociete;
import com.logicielpourtous.site.features.clients.InvitationSocieteRepository;
import com.logicielpourtous.site.features.clients.ManagersService;
import com.logicielpourtous.site.features.clients.MembresSocieteService;
import com.logicielpourtous.site.features.commun.CreationIdentiteInvitee;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.mail.EnvoiMailSysteme;
import com.logicielpourtous.site.features.mail.MailTemplateService;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Invitation depuis l'ecran des membres (Maitre) : reponse neutre, droits, CSRF, echappement, auto-action. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EspaceMembresInvitationsTest {

    private static final String GESTIONNAIRE = ManagersService.ROLE_MANAGER;
    private static final String CLIENT = ManagersService.ROLE_CLIENT;
    private static final String NEUTRE = "Si l'adresse est valide, une invitation a été envoyée";
    private static final String NEUTRE_HTML = "Si l&#39;adresse est valide, une invitation a été envoyée";

    @Autowired private MockMvc mockMvc;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private InvitationSocieteRepository invitations;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private IdentiteContrat identite;
    @MockitoBean private EnvoiMailSysteme envoi;
    @MockitoBean private CreationIdentiteInvitee creationIdentite;
    @MockitoSpyBean private MembresSocieteService membresService;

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
        gestionnaire = creerUser("g", "Gaspard", tenant);
        collaborateur = creerUser("c", "Colette", tenant);
        aGestionnaire = appartenance(gestionnaire, tenant, societe, GESTIONNAIRE);
        aCollaborateur = appartenance(collaborateur, tenant, societe, CLIENT);
        session(gestionnaire, societe);
        when(envoi.envoyer(anyString(), any(MailTemplateService.RenderedMail.class))).thenReturn(true);
        when(creationIdentite.assurer(anyString(), any())).thenReturn(true);
        when(creationIdentite.eligible(anyString())).thenReturn(true);
    }

    // ---- formulaire et carte ----

    @Test
    void leFormulaireEtLaCarteApparaissentSurLeMaitre() throws Exception {
        String html = page(null);

        assertThat(html).contains("action=\"/espace/membres/inviter\"").contains("name=\"email\"")
                .contains("name=\"nom\"").contains("name=\"role\"").contains("value=\"COLLABORATEUR\"")
                .contains("value=\"GESTIONNAIRE\"").contains("Invitations en attente");
        assertThat(html).doesNotContain("value=\"ADMIN\"").doesNotContain("value=\"PRINCIPAL\"");
        assertThat(html.toLowerCase()).doesNotContain("type=\"password\"").doesNotContain("mot de passe");
    }

    @Test
    void lInvitationEnAttenteEstListeAvecSesBoutons() throws Exception {
        poster("/espace/membres/inviter", "alice@exemple.test", "Alice", "GESTIONNAIRE", null);
        InvitationSociete i = uneInvitation();

        String html = page(null);

        assertThat(html).contains("Alice").contains("alice@exemple.test").contains("Gestionnaire");
        assertThat(html).contains(DateTimeFormatter.ofPattern("dd/MM/yyyy")
                .format(i.getExpireA().atZone(ZoneId.of("Europe/Paris"))));
        assertThat(html).contains("/espace/membres/invitations/" + i.getId() + "/annuler")
                .contains("/espace/membres/invitations/" + i.getId() + "/renvoyer");
        assertThat(html).contains("name=\"_csrf\"");
    }

    @Test
    void nomHostileDUneInvitationEstEchappe() throws Exception {
        poster("/espace/membres/inviter", "x@exemple.test", "<script>alert(1)</script>", "COLLABORATEUR", null);
        // Le nom saisi est ecarte a l'enregistrement ; une ligne deja stockee avec un nom hostile reste echappee a l'affichage.
        InvitationSociete i = uneInvitation();
        assertThat(i.getNom()).isNull();
        i.setNom("<script>alert(1)</script>");
        invitations.saveAndFlush(i);

        String html = page(null);

        assertThat(html).doesNotContain("<script>alert(1)</script>");
        assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
    }

    // ---- inviter ----

    @Test
    void inviterRedirigeAvecUnFlashNeutreFixe() throws Exception {
        MockHttpSession s = new MockHttpSession();
        MockHttpServletResponse r = poster("/espace/membres/inviter", "nouveau@exemple.test", "Nina",
                "COLLABORATEUR", s);

        assertThat(r.getStatus()).isEqualTo(302);
        assertThat(r.getRedirectedUrl()).isEqualTo("/espace/membres");
        assertThat(page(s)).contains(NEUTRE_HTML);
        assertThat(uneInvitation().getRole()).isEqualTo(CLIENT);
    }

    @Test
    void lAdresseDUnMembreDonneLeMemeFlashSansNouvelleInvitation() throws Exception {
        MockHttpSession s = new MockHttpSession();
        MockHttpServletResponse r = poster("/espace/membres/inviter", collaborateur.getEmail(), "Colette",
                "COLLABORATEUR", s);

        assertThat(r.getRedirectedUrl()).isEqualTo("/espace/membres");
        assertThat(page(s)).contains(NEUTRE_HTML);
        assertThat(invitationsDeLaSociete()).isEmpty();
    }

    @Test
    void sansRoleLeCollaborateurEstChoisiEtUnRoleInconnuNeCreeRien() throws Exception {
        poster("/espace/membres/inviter", "a@exemple.test", "A", null, null);
        assertThat(invitationsDeLaSociete()).extracting(InvitationSociete::getRole).containsExactly(CLIENT);

        MockHttpSession s = new MockHttpSession();
        poster("/espace/membres/inviter", "b@exemple.test", "B", "ADMIN", s);
        poster("/espace/membres/inviter", "c@exemple.test", "C", "ROLE_ADMIN", s);
        assertThat(invitationsDeLaSociete()).hasSize(1);
        assertThat(page(s)).contains("Action impossible.");
    }

    @Test
    void unCollaborateurSimpleEst403SurLesTroisRoutes() throws Exception {
        poster("/espace/membres/inviter", "a@exemple.test", "A", "COLLABORATEUR", null);
        InvitationSociete i = uneInvitation();
        session(collaborateur, societe);

        for (String chemin : List.of("/espace/membres/inviter", "/espace/membres/invitations/" + i.getId() + "/annuler",
                "/espace/membres/invitations/" + i.getId() + "/renvoyer")) {
            assertThat(mockMvc.perform(post(chemin).param("email", "z@exemple.test").param("nom", "Z")
                    .with(user("x").roles("CLIENT")).with(csrf())).andReturn().getResponse().getStatus())
                    .as(chemin).isEqualTo(403);
            // Role web trop large : les droits relus en base refusent, sans ecriture.
            MockHttpSession s = new MockHttpSession();
            MockHttpServletResponse r = mockMvc.perform(post(chemin).param("email", "z@exemple.test").param("nom", "Z")
                    .session(s).with(user("x").roles("GESTIONNAIRE")).with(csrf())).andReturn().getResponse();
            assertThat(r.getStatus()).as(chemin).isEqualTo(302);
            assertThat(r.getRedirectedUrl()).as(chemin).isEqualTo("/espace/membres");
            assertThat(flash(s)).as(chemin).isEqualTo("Action impossible.");
        }
        assertThat(invitationsDeLaSociete()).hasSize(1);
        assertThat(uneInvitation().getEtat()).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
    }

    @Test
    void postSansCsrfEst403EtNEcritRien() throws Exception {
        poster("/espace/membres/inviter", "a@exemple.test", "A", "COLLABORATEUR", null);
        InvitationSociete i = uneInvitation();

        for (String chemin : List.of("/espace/membres/inviter", "/espace/membres/invitations/" + i.getId() + "/annuler",
                "/espace/membres/invitations/" + i.getId() + "/renvoyer")) {
            assertThat(mockMvc.perform(post(chemin).param("email", "z@exemple.test").param("nom", "Z")
                    .with(user("x").roles("GESTIONNAIRE"))).andReturn().getResponse().getStatus())
                    .as(chemin).isEqualTo(403);
        }
        assertThat(invitationsDeLaSociete()).hasSize(1);
        assertThat(uneInvitation().getEtat()).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
    }

    // ---- annuler / renvoyer ----

    @Test
    void annulerEtRenvoyerUneInvitationDeLaSociete() throws Exception {
        poster("/espace/membres/inviter", "a@exemple.test", "A", "COLLABORATEUR", null);
        InvitationSociete i = uneInvitation();

        MockHttpSession s = new MockHttpSession();
        MockHttpServletResponse renvoi = poster("/espace/membres/invitations/" + i.getId() + "/renvoyer", null, null,
                null, s);
        assertThat(renvoi.getRedirectedUrl()).isEqualTo("/espace/membres");
        assertThat(page(s)).contains("Si l&#39;invitation peut être renvoyée, elle l&#39;a été.");

        MockHttpSession s2 = new MockHttpSession();
        MockHttpServletResponse annulation = poster("/espace/membres/invitations/" + i.getId() + "/annuler", null,
                null, null, s2);
        assertThat(annulation.getRedirectedUrl()).isEqualTo("/espace/membres");
        assertThat(page(s2)).contains("Si l&#39;invitation était en attente, elle a été annulée.");
        assertThat(invitations.findById(i.getId()).orElseThrow().getEtat()).isEqualTo(InvitationSociete.Etat.ANNULEE);
        assertThat(page(null)).doesNotContain("a@exemple.test");
    }

    @Test
    void uneInvitationDUneAutreSocieteDonneLeMemeRefusNeutreQuUnIdentifiantInconnuSansEcriture() throws Exception {
        Long autreSociete = societe();
        User autreGestionnaire = creerUser("h", "Hector", tenant);
        appartenance(autreGestionnaire, tenant, autreSociete, GESTIONNAIRE);
        session(autreGestionnaire, autreSociete);
        poster("/espace/membres/inviter", "etranger@exemple.test", "Etranger", "COLLABORATEUR", null);
        InvitationSociete etrangere = invitations.findBySocieteIdAndTenantIdAndEtatOrderByCreeADesc(autreSociete,
                tenant.getId(), InvitationSociete.Etat.EN_ATTENTE).get(0);
        session(gestionnaire, societe);
        int envois = org.mockito.Mockito.mockingDetails(envoi).getInvocations().size();

        for (String action : List.of("annuler", "renvoyer")) {
            MockHttpSession s1 = new MockHttpSession();
            MockHttpSession s2 = new MockHttpSession();
            MockHttpServletResponse autre = poster("/espace/membres/invitations/" + etrangere.getId() + "/" + action,
                    null, null, null, s1);
            MockHttpServletResponse inconnue = poster("/espace/membres/invitations/999999999/" + action, null, null,
                    null, s2);
            assertThat(autre.getStatus()).isEqualTo(inconnue.getStatus());
            assertThat(autre.getRedirectedUrl()).isEqualTo(inconnue.getRedirectedUrl());
            String h1 = page(s1);
            assertThat(h1).contains("Action impossible.").doesNotContain("etranger@exemple.test").doesNotContain(NEUTRE_HTML);
            assertThat(page(s2)).contains("Action impossible.");
        }
        assertThat(invitations.findById(etrangere.getId()).orElseThrow().getEtat())
                .isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
        assertThat(org.mockito.Mockito.mockingDetails(envoi).getInvocations().size()).isEqualTo(envois);
        assertThat(page(null)).doesNotContain("etranger@exemple.test");
    }

    // ---- auto-action : aucune lecture de la liste avant le verrou ----

    @Test
    void lAutoRetrogradationSortDeLEcranSansLireLaListe() throws Exception {
        poster("/espace/membres/" + aCollaborateur.getId() + "/elever", null, null, null, null);
        org.mockito.Mockito.clearInvocations(membresService);

        MockHttpServletResponse r = poster("/espace/membres/" + aGestionnaire.getId() + "/retrograder", null, null,
                null, null);

        assertThat(r.getRedirectedUrl()).isEqualTo("/espace");
        verify(membresService, never()).lister();
    }

    @Test
    void lAutoRetraitSortDeLEcranSansLireLaListe() throws Exception {
        poster("/espace/membres/" + aCollaborateur.getId() + "/elever", null, null, null, null);
        org.mockito.Mockito.clearInvocations(membresService);

        MockHttpServletResponse r = poster("/espace/membres/" + aGestionnaire.getId() + "/retirer", null, null, null,
                null);

        assertThat(r.getRedirectedUrl()).isEqualTo("/espace");
        verify(membresService, never()).lister();
    }

    @Test
    void retrograderOuRetirerUnAutreResteSurLEcran() throws Exception {
        poster("/espace/membres/" + aCollaborateur.getId() + "/elever", null, null, null, null);

        MockHttpServletResponse r = poster("/espace/membres/" + aCollaborateur.getId() + "/retrograder", null, null,
                null, null);
        assertThat(r.getRedirectedUrl()).isEqualTo("/espace/membres");
        r = poster("/espace/membres/" + aCollaborateur.getId() + "/retirer", null, null, null, null);
        assertThat(r.getRedirectedUrl()).isEqualTo("/espace/membres");
    }

    // ---- aides ----

    private Object flash(MockHttpSession s) {
        Object f = s.getAttribute("org.springframework.web.servlet.support.SessionFlashMapManager.FLASH_MAPS");
        return ((java.util.List<?>) f).stream().map(m -> ((java.util.Map<?, ?>) m).get("errorMessage")).findFirst()
                .orElse(null);
    }

    private String page(MockHttpSession s) throws Exception {
        var req = get("/espace/membres").with(user("x").roles("GESTIONNAIRE"));
        if (s != null) {
            req = req.session(s);
        }
        return mockMvc.perform(req).andReturn().getResponse().getContentAsString();
    }

    private MockHttpServletResponse poster(String chemin, String email, String nom, String role, MockHttpSession s)
            throws Exception {
        var req = post(chemin).with(user("x").roles("GESTIONNAIRE")).with(csrf());
        if (email != null) {
            req = req.param("email", email);
        }
        if (nom != null) {
            req = req.param("nom", nom);
        }
        if (role != null) {
            req = req.param("role", role);
        }
        if (s != null) {
            req = req.session(s);
        }
        return mockMvc.perform(req).andReturn().getResponse();
    }

    private List<InvitationSociete> invitationsDeLaSociete() {
        return invitations.findBySocieteIdAndTenantIdAndEtatOrderByCreeADesc(societe, tenant.getId(),
                InvitationSociete.Etat.EN_ATTENTE);
    }

    private InvitationSociete uneInvitation() {
        return invitations.findBySocieteIdAndTenantIdAndEtatOrderByCreeADesc(societe, tenant.getId(),
                InvitationSociete.Etat.EN_ATTENTE).stream().findFirst()
                .orElseGet(() -> invitations.findAll().stream().filter(i -> societe.equals(i.getSocieteId()))
                        .findFirst().orElseThrow());
    }

    private void session(User u, Long societeId) {
        when(identite.courante()).thenReturn(new IdentiteCourante(u.getId(), Set.of(), societeId, tenant.getId(), "MASTER"));
    }

    private Appartenance appartenance(User u, Tenant t, Long societeId, String nom) {
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(t);
        a.setSocieteId(societeId);
        Set<Role> rs = new HashSet<>();
        rs.add(role(nom));
        a.setRoles(rs);
        u.getRoles().add(role(nom));
        users.saveAndFlush(u);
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

    private User creerUser(String prefixe, String nom, Tenant t) {
        User u = new User();
        u.setEmail(prefixe + "-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName(nom);
        u.setActive(true);
        u.setTenant(t);
        return users.saveAndFlush(u);
    }
}
