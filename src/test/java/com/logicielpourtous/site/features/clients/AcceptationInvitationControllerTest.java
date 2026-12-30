package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ComptesIdentites;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.licence.LicenceCles;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Page d'acceptation d'une invitation de membre ({@code /compte/invitation/{jeton}}) : vraie chaine web, vraie base,
 * transaction annulee en fin de test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AcceptationInvitationControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private InvitationSocieteRepository invitations;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder encodeur;
    @Autowired private CustomUserDetailsService userDetailsService;
    @Autowired private ComptesIdentites comptesIdentites;
    @Autowired private IdentiteContrat identiteContrat;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager em;

    private Tenant tenant;
    private Long societe;
    private User gestionnaire;

    @BeforeEach
    void preparer() {
        TenantsDeTest.premier(tenants);
        tenant = TenantsDeTest.nouveau(tenants);
        societe = societe(tenant);
        gestionnaire = creerUser("g");
        appartenance(gestionnaire, tenant, societe, ManagersService.ROLE_MANAGER);
    }

    // ---- cas nominaux ----

    @Test
    void uneInvitationCollaborateurAcceptee_creeUneSeuleAppartenanceAvecLeBonRole() throws Exception {
        User invite = creerUser("i");
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));
        UserDetails session = connecte(invite);

        mockMvc.perform(get("/compte/invitation/" + jeton).accept(MediaType.TEXT_HTML).with(user(session)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store")))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(MockMvcResultMatchers.content().string(Matchers.allOf(
                        Matchers.containsString("/accepter"), Matchers.containsString("/refuser"))));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(session)).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));

        List<Appartenance> liste = appartenances.findByUserIdAndSocieteId(invite.getId(), societe);
        assertThat(liste).hasSize(1);
        assertThat(liste.get(0).getTenant().getId()).isEqualTo(tenant.getId());
        assertThat(noms(liste.get(0))).containsExactly(ManagersService.ROLE_CLIENT);
        // L'empreinte est retiree : le lien ne vaut plus.
        assertThat(invitations.findByJetonHash(LicenceCles.hash(jeton))).isEmpty();
        assertThat(etatDe(invite.getEmail())).isEqualTo(InvitationSociete.Etat.ACCEPTEE);
    }

    @Test
    void uneInvitationGestionnaireAcceptee_donneLeRoleGestionnaireSeul() throws Exception {
        User invite = creerUser("i");
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_MANAGER, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));

        List<Appartenance> liste = appartenances.findByUserIdAndSocieteId(invite.getId(), societe);
        assertThat(liste).hasSize(1);
        assertThat(noms(liste.get(0))).containsExactly(ManagersService.ROLE_MANAGER);
    }

    @Test
    void leDoublePostNeCreeQueUnMembre() throws Exception {
        User invite = creerUser("i");
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));
        UserDetails session = connecte(invite);

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(session)).with(csrf()))
                .andExpect(status().is3xxRedirection());
        // Session rechargee (la fiche a ete alignee) : le second envoi arrive au controleur, qui repond 404.
        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(status().isNotFound());

        assertThat(appartenances.findByUserIdAndSocieteId(invite.getId(), societe)).hasSize(1);
    }

    @Test
    void refuserNeCreeRien() throws Exception {
        User invite = creerUser("i");
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/refuser").with(user(connecte(invite))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/compte/invitation?resultat=refusee"));

        assertThat(appartenances.findByUserIdAndSocieteId(invite.getId(), societe)).isEmpty();
        assertThat(etatDe(invite.getEmail())).isEqualTo(InvitationSociete.Etat.REFUSEE);
        // Le lien ne vaut plus.
        mockMvc.perform(get("/compte/invitation/" + jeton).accept(MediaType.TEXT_HTML).with(user(connecte(invite))))
                .andExpect(status().isNotFound());
    }

    @Test
    void uneAdresseDejaMembreDeLaSocieteEtDuTenantPasseEnAccepteeSansDoublon() throws Exception {
        User invite = creerUser("i");
        appartenance(invite, tenant, societe, ManagersService.ROLE_CLIENT);
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_MANAGER, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));

        List<Appartenance> liste = appartenances.findByUserIdAndSocieteId(invite.getId(), societe);
        assertThat(liste).hasSize(1);
        // Aucune elevation par ce chemin.
        assertThat(noms(liste.get(0))).containsExactly(ManagersService.ROLE_CLIENT);
        assertThat(etatDe(invite.getEmail())).isEqualTo(InvitationSociete.Etat.ACCEPTEE);
    }

    // ---- 404 identique ----

    @Test
    void toutRefusEstLeMemeQuatreCentQuatre() throws Exception {
        User invite = creerUser("i");
        String valide = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));
        UserDetails session = connecte(invite);
        String reference = corps(get("/compte/invitation/" + LicenceCles.generate()).accept(MediaType.TEXT_HTML)
                .with(user(session)), 404);

        // mal forme
        assertThat(corps(get("/compte/invitation/court").accept(MediaType.TEXT_HTML).with(user(session)), 404))
                .isEqualTo(reference);
        // expire
        User autre = creerUser("e");
        String expire = invitation(autre.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().minus(Duration.ofMinutes(1)));
        assertThat(corps(get("/compte/invitation/" + expire).accept(MediaType.TEXT_HTML).with(user(connecte(autre))), 404))
                .isEqualTo(reference);
        assertThat(corps(post("/compte/invitation/" + expire + "/accepter").with(user(connecte(autre))).with(csrf()), 404))
                .isEqualTo(reference);
        // mauvaise adresse de session
        User tiers = creerUser("t");
        assertThat(corps(get("/compte/invitation/" + valide).accept(MediaType.TEXT_HTML).with(user(connecte(tiers))), 404))
                .isEqualTo(reference);
        assertThat(corps(post("/compte/invitation/" + valide + "/accepter").with(user(connecte(tiers))).with(csrf()), 404))
                .isEqualTo(reference);
        assertThat(corps(post("/compte/invitation/" + valide + "/refuser").with(user(connecte(tiers))).with(csrf()), 404))
                .isEqualTo(reference);
        // deja utilise
        mockMvc.perform(post("/compte/invitation/" + valide + "/refuser").with(user(session)).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(corps(get("/compte/invitation/" + valide).accept(MediaType.TEXT_HTML).with(user(session)), 404))
                .isEqualTo(reference);

        assertThat(appartenances.findByUserIdAndSocieteId(tiers.getId(), societe)).isEmpty();
        assertThat(appartenances.findByUserIdAndSocieteId(autre.getId(), societe)).isEmpty();
    }

    @Test
    void unVisiteurAnonymeNAccedeNiALaPageNiAuxActions() throws Exception {
        User invite = creerUser("i");
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));

        // Sans session : seul le mini-ecran « continuer » s'ouvre (aucune donnee) ; accepter et refuser exigent la connexion.
        mockMvc.perform(get("/compte/invitation/" + jeton).accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.content().string(Matchers.not(Matchers.containsString("/accepter"))));
        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(csrf()))
                .andExpect(redirectedUrl("/login"));

        assertThat(appartenances.findByUserIdAndSocieteId(invite.getId(), societe)).isEmpty();
        assertThat(etatDe(invite.getEmail())).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
    }

    @Test
    void uneSocieteDisparueOuUnTenantChangeDonneLeMemeQuatreCentQuatre() throws Exception {
        User invite = creerUser("i");
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));
        UserDetails session = connecte(invite);
        String reference = corps(get("/compte/invitation/" + LicenceCles.generate()).accept(MediaType.TEXT_HTML)
                .with(user(session)), 404);

        // Tenant proprietaire change.
        Tenant autre = TenantsDeTest.nouveau(tenants);
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", autre.getId(), societe);
        assertThat(corps(post("/compte/invitation/" + jeton + "/accepter").with(user(session)).with(csrf()), 404))
                .isEqualTo(reference);
        assertThat(appartenances.findByUserIdAndSocieteId(invite.getId(), societe)).isEmpty();
        assertThat(etatDe(invite.getEmail())).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);

        // Proprietaire NULL (le Maitre) mais inviteur membre d'un AUTRE tenant que celui de l'invitation : refus.
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = NULL WHERE id = ?", societe);
        jdbc.update("UPDATE appartenances SET tenant_id = ? WHERE user_id = ? AND societe_id = ?", autre.getId(),
                gestionnaire.getId(), societe);
        em.clear();
        assertThat(corps(post("/compte/invitation/" + jeton + "/accepter").with(user(session)).with(csrf()), 404))
                .isEqualTo(reference);
        assertThat(appartenances.findByUserIdAndSocieteId(invite.getId(), societe)).isEmpty();
        assertThat(etatDe(invite.getEmail())).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
    }

    @Test
    void uneSocieteSansTenantProprietaire_estAccepteeAvecLeTenantDeLInvitation() throws Exception {
        // Client inscrit seul : proprietaire NULL ; l'invite a une fiche dans un AUTRE tenant.
        Tenant autre = TenantsDeTest.nouveau(tenants);
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = NULL WHERE id = ?", societe);
        User invite = creerUser("i");
        invite.setTenant(autre);
        users.saveAndFlush(invite);
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));

        List<Appartenance> liste = appartenances.findByUserIdAndSocieteId(invite.getId(), societe);
        assertThat(liste).hasSize(1);
        assertThat(liste.get(0).getTenant().getId()).isEqualTo(tenant.getId());
        CustomUserDetails apres = (CustomUserDetails) connecte(invite);
        assertThat(apres.getTenant().getId()).isEqualTo(tenant.getId());
        assertThat(apres.nomsDeRolesNormalises()).containsExactly(ManagersService.ROLE_CLIENT);
    }

    @Test
    void uneSocieteSupprimeeEmporteSesInvitations() throws Exception {
        User invite = creerUser("i");
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));
        jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN "
                + "(SELECT id FROM appartenances WHERE societe_id = ?)", societe);
        jdbc.update("DELETE FROM appartenances WHERE societe_id = ?", societe);
        jdbc.update("DELETE FROM societes_identites WHERE id = ?", societe);

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void unCompteAdministrateurEstRefuseSansEffet() throws Exception {
        for (String roleAdmin : List.of("ROLE_ADMIN_SERVEUR", "ROLE_ADMIN")) {
            User admin = creerUser("a");
            admin.getRoles().add(roles.findByName(roleAdmin).orElseGet(() -> roles.save(new Role(roleAdmin, roleAdmin, "ADMIN"))));
            users.saveAndFlush(admin);
            String jeton = invitation(admin.getEmail(), ManagersService.ROLE_MANAGER, Instant.now().plus(Duration.ofDays(7)));

            mockMvc.perform(get("/compte/invitation/" + jeton).accept(MediaType.TEXT_HTML).with(user(connecte(admin))))
                    .andExpect(status().isNotFound());
            mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(admin))).with(csrf()))
                    .andExpect(status().isNotFound());

            assertThat(appartenances.findByUserIdAndSocieteId(admin.getId(), societe)).isEmpty();
            assertThat(etatDe(admin.getEmail())).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
        }
    }

    @Test
    void unAdministrateurPorteParUneAppartenanceEstRefuse() throws Exception {
        User admin = creerUser("a");
        Tenant autre = TenantsDeTest.nouveau(tenants);
        Long autreSociete = societe(autre);
        appartenance(admin, autre, autreSociete, "ROLE_ADMIN_SERVEUR");
        String jeton = invitation(admin.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(admin))).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(appartenances.findByUserIdAndSocieteId(admin.getId(), societe)).isEmpty();
    }

    // ---- droits effectifs de la session (la fiche porte les droits quand il n'y a qu'une appartenance) ----

    @Test
    void uneFicheQuiPorteDejaGestionnaireNeLeResteJamaisPourUnCollaborateur() throws Exception {
        User invite = creerUser("i");
        invite.getRoles().add(role("ROLE_GESTIONNAIRE"));
        users.saveAndFlush(invite);
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));

        CustomUserDetails apres = (CustomUserDetails) connecte(invite);
        assertThat(apres.nomsDeRolesNormalises()).containsExactly(ManagersService.ROLE_CLIENT);
        assertThat(identiteApres(apres).societeId()).isEqualTo(societe);
        assertThat(identiteApres(apres).roles()).doesNotContain(ManagersService.ROLE_MANAGER);
    }

    @Test
    void uneFicheDePersonnelOuDUneAutreSocieteEstRefusee() throws Exception {
        User personnel = creerUser("p");
        personnel.getRoles().add(roles.findByName("ROLE_COMMERCIAL").orElseGet(() -> roles.save(new Role("ROLE_COMMERCIAL", "Commercial", "ESN"))));
        users.saveAndFlush(personnel);
        String j1 = invitation(personnel.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));
        mockMvc.perform(post("/compte/invitation/" + j1 + "/accepter").with(user(connecte(personnel))).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(appartenances.findByUserIdAndSocieteId(personnel.getId(), societe)).isEmpty();

        // Fiche client d'un autre espace.
        User autre = creerUser("a");
        autre.setCustomerId(jdbc.queryForObject("SELECT coalesce(max(id), 0) + 1000 FROM customers", Long.class));
        users.saveAndFlush(autre);
        String j2 = invitation(autre.getEmail(), ManagersService.ROLE_MANAGER, Instant.now().plus(Duration.ofDays(7)));
        mockMvc.perform(post("/compte/invitation/" + j2 + "/accepter").with(user(connecte(autre))).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(appartenances.findByUserIdAndSocieteId(autre.getId(), societe)).isEmpty();
    }

    @Test
    void unInviteCreeParLInvitationAUneSessionUtilisableApresAcceptation() throws Exception {
        // Compte tel que cree pour une adresse inconnue : connexion unique, aucun role, tenant du serveur.
        String email = "cree-" + UUID.randomUUID() + "@exemple.test";
        comptesIdentites.assurerCompteLocal(email, "Cree");
        User cree = users.findAllByEmailIgnoreCase(email).get(0);
        String jeton = invitation(email, ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));
        CustomUserDetails avant = (CustomUserDetails) connecte(cree);
        assertThat(avant.aucunRoleEffectif()).isTrue();

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(avant)).with(csrf()))
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));

        CustomUserDetails apres = (CustomUserDetails) connecte(cree);
        assertThat(apres.aucunRoleEffectif()).isFalse();
        assertThat(apres.nomsDeRolesNormalises()).containsExactly(ManagersService.ROLE_CLIENT);
        assertThat(apres.getTenant().getId()).isEqualTo(tenant.getId());
        assertThat(identiteApres(apres).societeId()).isEqualTo(societe);
        // Plus confine par le filtre des comptes sans droit.
        mockMvc.perform(get("/accueil").accept(MediaType.TEXT_HTML).with(user(apres)))
                .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl()).isNotEqualTo("/compte/acceptation"));
    }

    @Test
    void laSocieteDUnAutreTenantQueLeServeurEstPresenteDansLaSession() throws Exception {
        User invite = creerUser("i");
        invite.setTenant(TenantsDeTest.premier(tenants));
        users.saveAndFlush(invite);
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_MANAGER, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));

        CustomUserDetails apres = (CustomUserDetails) connecte(invite);
        assertThat(apres.getTenant().getId()).isEqualTo(tenant.getId());
        assertThat(apres.nomsDeRolesNormalises()).contains(ManagersService.ROLE_MANAGER)
                .doesNotContain(ManagersService.ROLE_CLIENT);
        assertThat(identiteApres(apres).societeId()).isEqualTo(societe);
    }

    @Test
    void uneAppartenanceSupplementaireRecoitLaFicheDeLaSocieteSansToucherALaFicheDuCompte() throws Exception {
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 987654 WHERE id = ?", societe);
        User invite = creerUser("i");
        Tenant autre = TenantsDeTest.nouveau(tenants);
        appartenance(invite, autre, societe(autre), ManagersService.ROLE_CLIENT);
        invite.setTenant(autre);
        users.saveAndFlush(invite);
        Long ficheAvant = invite.getCustomerId();
        Set<String> rolesAvant = invite.getRoles().stream().map(Role::getName).collect(Collectors.toSet());
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));

        Appartenance nouvelle = appartenances.findByUserIdAndSocieteId(invite.getId(), societe).get(0);
        assertThat(nouvelle.getCustomerId()).isEqualTo(987654L);
        User fiche = users.findById(invite.getId()).orElseThrow();
        assertThat(fiche.getCustomerId()).isEqualTo(ficheAvant);
        assertThat(fiche.getTenant().getId()).isEqualTo(autre.getId());
        assertThat(fiche.getRoles().stream().map(Role::getName).collect(Collectors.toSet())).isEqualTo(rolesAvant);
        // Apres choix de la nouvelle societe, l'espace client a sa fiche.
        CustomUserDetails choisie = ((CustomUserDetails) connecte(invite)).avecAppartenanceActive(nouvelle.getId());
        assertThat(choisie.getCustomerId()).isEqualTo(987654L);
    }

    @Test
    void refuserAppliqueLeMemeFiltreInviteurQueLaConsultation() throws Exception {
        User inviteur = creerUser("v");
        appartenance(inviteur, tenant, societe, ManagersService.ROLE_CLIENT);
        User invite = creerUser("i");
        String jeton = invitationPar(inviteur, invite.getEmail());

        mockMvc.perform(post("/compte/invitation/" + jeton + "/refuser").with(user(connecte(invite))).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(etatDe(invite.getEmail())).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
    }

    // ---- inviteur, adresse verifiee, administrateur ----

    @Test
    void sansInviteurValideLAcceptationEstRefusee() throws Exception {
        for (int cas = 0; cas < 3; cas++) {
            User inviteur = creerUser("v" + cas);
            Appartenance app = appartenance(inviteur, tenant, societe, ManagersService.ROLE_MANAGER);
            User invite = creerUser("i");
            String jeton = invitationPar(inviteur, invite.getEmail());
            if (cas == 0) {
                jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id = ?", app.getId());
                jdbc.update("DELETE FROM appartenances WHERE id = ?", app.getId());
            }
            else if (cas == 1) {
                app.getRoles().clear();
                app.getRoles().add(role(ManagersService.ROLE_CLIENT));
                appartenances.saveAndFlush(app);
            }
            else {
                inviteur.setActive(false);
                users.saveAndFlush(inviteur);
            }
            mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                    .andExpect(status().isNotFound());
            assertThat(appartenances.findByUserIdAndSocieteId(invite.getId(), societe)).isEmpty();
            assertThat(etatDe(invite.getEmail())).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
        }
    }

    @Test
    void unAutreGestionnaireQuiRenvoieRevalideLInvitation() throws Exception {
        User invite = creerUser("i");
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));
        // L'inviteur d'origine est retire ; un autre gestionnaire actif est devenu le dernier expediteur.
        jdbc.update("UPDATE invitation_societe SET invite_par_user_id = NULL WHERE societe_id = ?", societe);
        em.clear();
        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(status().isNotFound());
        User autre = creerUser("g2");
        appartenance(autre, tenant, societe, ManagersService.ROLE_MANAGER);
        jdbc.update("UPDATE invitation_societe SET invite_par_user_id = ? WHERE societe_id = ?", autre.getId(), societe);
        em.clear();

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));
    }

    @Test
    void uneAdresseNonVerifieeEstRefusee() throws Exception {
        User invite = creerUser("i");
        jdbc.update("UPDATE users SET email_verified_at = NULL WHERE id = ?", invite.getId());
        em.clear();
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(appartenances.findByUserIdAndSocieteId(invite.getId(), societe)).isEmpty();
    }

    @Test
    void unAncienRoleAdministrateurSansPrefixeEstRefuse() throws Exception {
        User admin = creerUser("a");
        admin.getRoles().add(roles.findByName("admin").orElseGet(() -> roles.save(new Role("admin", "admin", "ADMIN"))));
        users.saveAndFlush(admin);
        String jeton = invitation(admin.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(admin))).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(appartenances.findByUserIdAndSocieteId(admin.getId(), societe)).isEmpty();
    }

    // ---- CSRF, page de succes ----

    @Test
    void lesPostExigentLeJetonCsrf() throws Exception {
        User invite = creerUser("i");
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(connecte(invite))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/compte/invitation/" + jeton + "/refuser").with(user(connecte(invite))))
                .andExpect(status().isForbidden());

        assertThat(etatDe(invite.getEmail())).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
    }

    @Test
    void laPageDeSuccesSeRendSansSession() throws Exception {
        mockMvc.perform(get("/compte/invitation").param("resultat", "acceptee").accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store")))
                .andExpect(MockMvcResultMatchers.content().string(Matchers.containsString("Invitation acceptée")));
        mockMvc.perform(get("/compte/invitation").param("resultat", "refusee").accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk());
        mockMvc.perform(get("/compte/invitation").param("resultat", "n'importe quoi").accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.content().string(Matchers.not(Matchers.containsString("n'importe quoi"))));
    }

    @Test
    void laPageDeSuccesSeRendAvecLaSessionPerimeeDeLInviteApresAcceptation() throws Exception {
        User invite = creerUser("i");
        // Deja membre d'une autre societe : sa session porte une appartenance, l'acceptation en ajoute une seconde.
        Tenant autre = TenantsDeTest.nouveau(tenants);
        appartenance(invite, autre, societe(autre), ManagersService.ROLE_CLIENT);
        String jeton = invitation(invite.getEmail(), ManagersService.ROLE_CLIENT, Instant.now().plus(Duration.ofDays(7)));
        // Session ouverte AVANT l'acceptation : la revalidation la fermerait des la requete suivante.
        UserDetails avant = connecte(invite);
        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(user(avant)).with(csrf()))
                .andExpect(redirectedUrl("/compte/invitation?resultat=acceptee"));

        // La session est bien perimee (toute autre page renvoie vers la connexion), mais pas la page de resultat.
        mockMvc.perform(get("/accueil").accept(MediaType.TEXT_HTML).with(user(avant))).andExpect(redirectedUrl("/login"));
        mockMvc.perform(get("/compte/invitation").param("resultat", "acceptee").accept(MediaType.TEXT_HTML).with(user(avant)))
                .andExpect(status().isOk());
    }

    // ---- utilitaires ----

    private String corps(MockHttpServletRequestBuilder requete, int statut) throws Exception {
        String html = mockMvc.perform(requete).andExpect(status().is(statut))
                .andReturn().getResponse().getContentAsString();
        return html.replaceAll("<meta name=\"_csrf\"[^>]*>", "")
                .replaceAll("<input type=\"hidden\" name=\"_csrf\"[^>]*>", "");
    }

    private InvitationSociete.Etat etatDe(String email) {
        return InvitationSociete.Etat.valueOf(jdbc.queryForObject(
                "SELECT etat FROM invitation_societe WHERE societe_id = ? AND email = ? ORDER BY id DESC LIMIT 1",
                String.class, societe, email.toLowerCase()));
    }

    private static Set<String> noms(Appartenance a) {
        return a.getRoles().stream().map(Role::getName).collect(Collectors.toSet());
    }

    private Role role(String nom) {
        return roles.findByName(nom).orElseGet(() -> roles.save(new Role(nom, nom, "CLIENT")));
    }

    /** Identite courante telle que la verrait la session rechargee de cette personne. */
    private IdentiteContrat.IdentiteCourante identiteApres(CustomUserDetails compte) {
        org.springframework.security.core.context.SecurityContext ancien =
                org.springframework.security.core.context.SecurityContextHolder.getContext();
        try {
            org.springframework.security.core.context.SecurityContext ctx =
                    org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
            ctx.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    compte, null, compte.getAuthorities()));
            org.springframework.security.core.context.SecurityContextHolder.setContext(ctx);
            return identiteContrat.courante();
        }
        finally {
            org.springframework.security.core.context.SecurityContextHolder.setContext(ancien);
        }
    }

    private String invitationPar(User inviteur, String email) {
        String jeton = LicenceCles.generate();
        InvitationSociete i = new InvitationSociete();
        i.setSocieteId(societe);
        i.setTenantId(tenant.getId());
        i.setEmail(email.toLowerCase());
        i.setRole(ManagersService.ROLE_CLIENT);
        i.setInviteParUserId(inviteur.getId());
        i.setJetonHash(LicenceCles.hash(jeton));
        i.setEtat(InvitationSociete.Etat.EN_ATTENTE);
        i.setCreeA(Instant.now().minus(Duration.ofMinutes(1)));
        i.setExpireA(Instant.now().plus(Duration.ofDays(7)));
        invitations.saveAndFlush(i);
        return jeton;
    }

    private UserDetails connecte(User u) {
        return userDetailsService.loadUserByUsername(u.getEmail());
    }

    /** Invitation en attente ; renvoie le jeton en clair (seule l'empreinte est enregistree). */
    private String invitation(String email, String role, Instant expireA) {
        String jeton = LicenceCles.generate();
        InvitationSociete i = new InvitationSociete();
        i.setSocieteId(societe);
        i.setTenantId(tenant.getId());
        i.setEmail(email.toLowerCase());
        i.setNom("Invite");
        i.setRole(role);
        i.setInviteParUserId(gestionnaire.getId());
        i.setJetonHash(LicenceCles.hash(jeton));
        i.setEtat(InvitationSociete.Etat.EN_ATTENTE);
        i.setCreeA(Instant.now().minus(Duration.ofMinutes(1)));
        i.setExpireA(expireA);
        invitations.saveAndFlush(i);
        return jeton;
    }

    private Appartenance appartenance(User u, Tenant t, Long societeId, String... noms) {
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(t);
        a.setSocieteId(societeId);
        Set<Role> rs = new HashSet<>();
        for (String n : noms) {
            rs.add(roles.findByName(n).orElseGet(() -> roles.save(new Role(n, n, "CLIENT"))));
        }
        a.setRoles(rs);
        return appartenances.saveAndFlush(a);
    }

    private Long societe(Tenant proprietaire) {
        String tva = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
        return jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class, tva, proprietaire.getId());
    }

    /** Compte local (mot de passe, pas Authelia) sans appartenance. */
    private User creerUser(String prefixe) {
        User u = new User();
        u.setEmail(prefixe + "-" + UUID.randomUUID() + "@exemple.test");
        u.setPassword(encodeur.encode("x"));
        u.setFullName("Nom");
        u.setActive(true);
        u.setTenant(tenant);
        return users.saveAndFlush(u);
    }
}
