package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.clients.InvitationSociete;
import com.logicielpourtous.site.features.clients.InvitationSocieteRepository;
import com.logicielpourtous.site.features.clients.ManagersService;
import com.logicielpourtous.site.features.commun.ComptesIdentites;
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
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Parcours d'invitation de bout en bout SANS identite simulee : chaque requete recharge le compte comme a la connexion
 * (session -> CustomUserDetails -> IdentiteContratImpl reels, filtres de revalidation reels). Seuls l'envoi du courriel
 * (le lien est relu dans le message) et la creation d'identite d'une personne sans compte (port de test : compte local
 * sans droit, sans annuaire) sont remplaces. Aucun tenant n'est suppose en base.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class InvitationBoutEnBoutTest {

    private static final String GESTIONNAIRE = ManagersService.ROLE_MANAGER;
    private static final String CLIENT = ManagersService.ROLE_CLIENT;
    private static final String NEUTRE_HTML = "Si l&#39;adresse est valide, une invitation a été envoyée";
    private static final Pattern LIEN = Pattern.compile("/compte/invitation/([A-Za-z0-9_-]{20,128})");

    @Autowired private MockMvc mockMvc;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private InvitationSocieteRepository invitations;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomUserDetailsService detailsService;
    @Autowired private ComptesIdentites comptesIdentites;
    @MockitoBean private EnvoiMailSysteme envoi;
    @MockitoBean private CreationIdentiteInvitee creationIdentite;

    private Tenant tenant;
    private Long societeA;
    private Long societeB;
    private User gestionnaireA;
    private Appartenance appGestionnaireA;
    private User gestionnaireB;

    @BeforeEach
    void preparer() {
        TenantsDeTest.premier(tenants);
        tenant = TenantsDeTest.nouveau(tenants);
        societeA = societe();
        societeB = societe();
        gestionnaireA = creerUser("ga", "Gaspard");
        appGestionnaireA = appartenance(gestionnaireA, societeA, GESTIONNAIRE);
        gestionnaireB = creerUser("gb", "Berthe");
        appartenance(gestionnaireB, societeB, GESTIONNAIRE);
        when(envoi.envoyer(anyString(), any(MailTemplateService.RenderedMail.class))).thenReturn(true);
        when(creationIdentite.eligible(anyString())).thenReturn(true);
        // Port de test : une adresse sans compte recoit un compte local sans droit (l'annuaire n'existe pas ici).
        doAnswer(inv -> {
            comptesIdentites.assurerCompteLocal(inv.getArgument(0), inv.getArgument(1));
            return true;
        }).when(creationIdentite).assurer(anyString(), any());
    }

    @Test
    void personneAvecCompteExistant_inviteeAccepteEtDevientCollaborateur() throws Exception {
        User invite = creerUser("i", "Ivana Invitee");

        parcours(invite, invite.getEmail());
    }

    @Test
    void personneSansCompte_compteCreeParLePortPuisAcceptation() throws Exception {
        String adresse = "nouvelle-" + UUID.randomUUID() + "@exemple.test";
        assertThat(users.findAllByEmailIgnoreCase(adresse)).isEmpty();

        // La page de l'inviteur donne la meme reponse neutre que pour un compte existant.
        String jeton = inviter(adresse, "Nadia Nouvelle");
        // Rien n'existe tant que le lien n'a pas ete ouvert.
        verify(creationIdentite, org.mockito.Mockito.never()).assurer(anyString(), any());
        assertThat(users.findAllByEmailIgnoreCase(adresse)).isEmpty();

        // Ouverture du lien sans session : l'identite est creee (port de test : compte local sans droit).
        assertThat(mockMvc.perform(get("/compte/invitation/" + jeton)).andReturn().getResponse().getStatus())
                .isEqualTo(200);
        assertThat(mockMvc.perform(post("/compte/invitation/" + jeton + "/continuer").with(csrf())).andReturn()
                .getResponse().getStatus()).isEqualTo(200);
        verify(creationIdentite).assurer(anyString(), any());
        List<User> crees = users.findAllByEmailIgnoreCase(adresse);
        assertThat(crees).hasSize(1);
        User invite = crees.get(0);
        assertThat(appartenances.findByUserIdOrderById(invite.getId())).isEmpty();

        accepterEtVerifier(invite, jeton);
    }

    @Test
    void inviteurRetrograde_sesInvitationsSontInutilisables() throws Exception {
        // Un second gestionnaire pour que la retrogradation soit permise.
        User autreGestionnaire = creerUser("g2", "Gisele");
        appartenance(autreGestionnaire, societeA, GESTIONNAIRE);
        User invite = creerUser("i", "Ivana Invitee");
        String jeton = inviter(invite.getEmail(), "Ivana Invitee");

        MockHttpServletResponse r = mockMvc.perform(post("/espace/membres/" + appGestionnaireA.getId() + "/retrograder")
                .with(csrf()).with(user(charge(autreGestionnaire)))).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(302);

        UserDetails session = charge(invite);
        assertThat(mockMvc.perform(get("/compte/invitation/" + jeton).with(user(session))).andReturn().getResponse()
                .getStatus()).isEqualTo(404);
        assertThat(mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(csrf()).with(user(session)))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(appartenances.findByUserIdAndSocieteId(invite.getId(), societeA)).isEmpty();
    }

    // ---- parcours commun ----

    private void parcours(User invite, String adresse) throws Exception {
        String jeton = inviter(adresse, invite.getFullName());
        accepterEtVerifier(invite, jeton);
    }

    /** Le gestionnaire de A invite (reponse neutre) ; renvoie le jeton lu dans le courriel recu. */
    private String inviter(String adresse, String nom) throws Exception {
        MockHttpSession session = new MockHttpSession();
        MockHttpServletResponse r = mockMvc.perform(post("/espace/membres/inviter").session(session).with(csrf())
                .with(user(charge(gestionnaireA))).param("email", adresse).param("nom", nom)
                .param("role", "COLLABORATEUR")).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(302);
        assertThat(r.getRedirectedUrl()).isEqualTo("/espace/membres");
        String page = mockMvc.perform(get("/espace/membres").session(session).with(user(charge(gestionnaireA))))
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains(NEUTRE_HTML);

        ArgumentCaptor<MailTemplateService.RenderedMail> courriel = ArgumentCaptor
                .forClass(MailTemplateService.RenderedMail.class);
        verify(envoi).envoyer(org.mockito.ArgumentMatchers.eq(adresse.toLowerCase()), courriel.capture());
        Matcher m = LIEN.matcher(courriel.getValue().html());
        assertThat(m.find()).as("lien d'invitation dans le courriel").isTrue();
        return m.group(1);
    }

    private void accepterEtVerifier(User invite, String jeton) throws Exception {
        // Avant : B ne voit ni l'invitation en attente ni la personne.
        assertThat(pageMembres(gestionnaireB)).doesNotContain(invite.getEmail()).doesNotContain(invite.getFullName());

        // L'invitee ouvre le lien (adresse identique, session de son compte) et accepte.
        UserDetails avant = charge(invite);
        assertThat(mockMvc.perform(get("/compte/invitation/" + jeton).with(user(avant))).andReturn().getResponse()
                .getStatus()).isEqualTo(200);
        MockHttpServletResponse accept = mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(csrf())
                .with(user(avant))).andReturn().getResponse();
        assertThat(accept.getRedirectedUrl()).isEqualTo("/compte/invitation?resultat=acceptee");
        assertThat(invitations.findAll().stream().filter(i -> societeA.equals(i.getSocieteId())).toList())
                .extracting(InvitationSociete::getEtat).containsExactly(InvitationSociete.Etat.ACCEPTEE);

        // Droits de depart minimaux : collaborateur seul, pas d'acces a la gestion des membres.
        CustomUserDetails apres = (CustomUserDetails) charge(invite);
        assertThat(apres.nomsDeRolesNormalises()).containsExactly(CLIENT);
        List<Appartenance> liste = appartenances.findByUserIdAndSocieteId(invite.getId(), societeA);
        assertThat(liste).hasSize(1);
        assertThat(liste.get(0).getRoles()).extracting(Role::getName).containsExactly("ROLE_CLIENT");
        assertThat(mockMvc.perform(get("/espace/membres").with(user(apres))).andReturn().getResponse().getStatus())
                .isEqualTo(403);

        // Le lien rejoue ne vaut plus.
        assertThat(mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(csrf()).with(user(apres)))
                .andReturn().getResponse().getStatus()).isEqualTo(404);

        // A voit le nouveau membre ; B ne voit rien de A.
        assertThat(pageMembres(gestionnaireA)).contains(invite.getFullName());
        String pageB = pageMembres(gestionnaireB);
        assertThat(pageB).contains("Berthe").doesNotContain(invite.getFullName()).doesNotContain(invite.getEmail())
                .doesNotContain("Gaspard");

        // Le gestionnaire retire la personne : refusee des la requete suivante (session fermee).
        MockHttpServletResponse retrait = mockMvc.perform(post("/espace/membres/" + liste.get(0).getId() + "/retirer")
                .with(csrf()).with(user(charge(gestionnaireA)))).andReturn().getResponse();
        assertThat(retrait.getStatus()).isEqualTo(302);
        assertThat(appartenances.findByUserIdAndSocieteId(invite.getId(), societeA)).isEmpty();
        MockHttpServletResponse refus = mockMvc.perform(get("/espace/membres").with(user(apres))).andReturn()
                .getResponse();
        assertThat(refus.getStatus()).isEqualTo(302);
        assertThat(refus.getRedirectedUrl()).isEqualTo("/login");
    }

    // ---- aides ----

    private String pageMembres(User u) throws Exception {
        MockHttpServletResponse r = mockMvc.perform(get("/espace/membres").with(user(charge(u)))).andReturn()
                .getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return r.getContentAsString();
    }

    private UserDetails charge(User u) {
        return detailsService.charger(u.getEmail(), null);
    }

    private Appartenance appartenance(User u, Long societeId, String nom) {
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(tenant);
        a.setSocieteId(societeId);
        Set<Role> rs = new HashSet<>();
        rs.add(role(nom));
        a.setRoles(rs);
        return appartenances.saveAndFlush(a);
    }

    private Role role(String nom) {
        return roles.findByName(nom).orElseGet(() -> roles.save(new Role(nom, nom, "CLIENT")));
    }

    private Long societe() {
        String tva = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
        return jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class, tva, tenant.getId());
    }

    /** Compte dont la fiche porte le role gestionnaire quand il en a un (sinon sans role). */
    private User creerUser(String prefixe, String nom) {
        User u = new User();
        u.setEmail(prefixe + "-" + UUID.randomUUID() + "@exemple.test");
        u.setPassword("test");
        u.setFullName(nom);
        u.setActive(true);
        u.setTenant(tenant);
        if (prefixe.startsWith("g")) {
            u.getRoles().add(role(GESTIONNAIRE));
        }
        return users.saveAndFlush(u);
    }
}
