package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.clients.ManagersService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Une session web est figee a la connexion : une personne retiree ou retrogradee perd ses acces a la requete SUIVANTE,
 * sur toute la chaine web (pas seulement l'ecran des membres), sans attendre sa reconnexion.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RevalidationAppartenancesTest {

    private static final String GESTIONNAIRE = ManagersService.ROLE_MANAGER;
    private static final String CLIENT = ManagersService.ROLE_CLIENT;

    @Autowired private MockMvc mockMvc;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomUserDetailsService detailsService;
    @Autowired private ManagersService managers;

    private Tenant tenant;
    private Long societe;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;
    private User autreGestionnaire;
    private User membre;
    private UserDetails sessionMembre;

    @BeforeEach
    void preparer() {
        tenant = tenant();
        societe = societe();
        autreGestionnaire = creerUser("g", "Gaspard", tenant, GESTIONNAIRE);
        appartenance(autreGestionnaire, tenant, societe, GESTIONNAIRE);
        membre = creerUser("m", "Mireille", tenant, GESTIONNAIRE);
        appartenance(membre, tenant, societe, GESTIONNAIRE);
        sessionMembre = charge(membre);
        // La session garde son instantane : on detache les entites pour que les ecritures suivantes ne le modifient pas.
        entityManager.flush();
        entityManager.clear();
    }

    private MockHttpServletResponse requete(String chemin, UserDetails session) throws Exception {
        return mockMvc.perform(get(chemin).with(user(session))).andReturn().getResponse();
    }

    private static boolean renvoieVersLaConnexion(MockHttpServletResponse r) {
        return r.getStatus() == 302 && r.getRedirectedUrl() != null && r.getRedirectedUrl().endsWith("/login");
    }

    @Test
    void unCompteInchangeNEstPasGene() throws Exception {
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isFalse();
        assertThat(renvoieVersLaConnexion(requete("/intra/customers", sessionMembre))).isFalse();
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isFalse();
    }

    @Test
    void unGestionnaireRetireParUnAutreEstRenvoyeVersLaConnexionALaRequeteSuivante() throws Exception {
        assertThat(renvoieVersLaConnexion(requete("/intra/customers", sessionMembre))).isFalse();

        managers.retirerUtilisateur(membre.getId(), societe, tenant.getId());

        assertThat(renvoieVersLaConnexion(requete("/intra/customers", sessionMembre))).isTrue();
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isTrue();
    }

    @Test
    void unGestionnaireRetrogradeEstRenvoyeVersLaConnexionALaRequeteSuivante() throws Exception {
        managers.retrograderManager(membre.getId(), societe, tenant.getId());

        assertThat(renvoieVersLaConnexion(requete("/intra/customers", sessionMembre))).isTrue();
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isTrue();
    }

    @Test
    void unCompteRechargeApresRetrogradationNEstPlusRenvoye() throws Exception {
        managers.retrograderManager(membre.getId(), societe, tenant.getId());
        UserDetails frais = charge(membre);
        assertThat(renvoieVersLaConnexion(requete("/espace/company", frais))).isFalse();
        assertThat(requete("/intra/customers", frais).getStatus()).isEqualTo(403);
    }

    @Test
    void unCompteDontLaFicheSeuleAChangeEstRenvoyeVersLaConnexion() throws Exception {
        User fiche = users.findById(membre.getId()).orElseThrow();
        fiche.getRoles().removeIf(r -> GESTIONNAIRE.equals(r.getName()));
        fiche.getRoles().add(role(CLIENT));
        users.saveAndFlush(fiche);
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isTrue();
    }

    @Test
    void unCompteDesactiveEstRenvoyeVersLaConnexion() throws Exception {
        User fiche = users.findById(membre.getId()).orElseThrow();
        fiche.setActive(false);
        users.saveAndFlush(fiche);
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isTrue();
    }

    @Test
    void laSessionEstInvalideeEtLaPageDeConnexionNeBouclePas() throws Exception {
        managers.retirerUtilisateur(membre.getId(), societe, tenant.getId());
        MockHttpSession session = new MockHttpSession();
        MockHttpServletResponse r = mockMvc.perform(get("/espace/company").session(session).with(user(sessionMembre)))
                .andReturn().getResponse();
        assertThat(renvoieVersLaConnexion(r)).isTrue();
        assertThat(session.isInvalid()).isTrue();

        // Meme avec un principal perime, /login et /logout ne redirigent jamais vers /login.
        assertThat(renvoieVersLaConnexion(requete("/login", sessionMembre))).isFalse();
        assertThat(mockMvc.perform(post("/logout").with(user(sessionMembre)).with(csrf())).andReturn().getResponse()
                .getRedirectedUrl()).isEqualTo("/login?logout");
    }

    @Test
    void uneRequeteHtmxRecoitUn401AvecLaRedirectionHtmx() throws Exception {
        managers.retirerUtilisateur(membre.getId(), societe, tenant.getId());
        MockHttpServletResponse r = mockMvc.perform(get("/espace/company").header("HX-Request", "true")
                .with(user(sessionMembre))).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(401);
        assertThat(r.getHeader("HX-Redirect")).endsWith("/login");
    }

    // ---- rattachement de la fiche et normalisation des roles ----

    @Test
    void uneFicheRerattacheeAUneAutreFicheClientCoupeLaSession() throws Exception {
        User fiche = users.findById(membre.getId()).orElseThrow();
        fiche.setCustomerId(424_242L);
        users.saveAndFlush(fiche);
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isTrue();
    }

    @Test
    void uneFicheDeplaceeVersUnAutreTenantCoupeLaSession() throws Exception {
        User fiche = users.findById(membre.getId()).orElseThrow();
        fiche.setTenant(tenant());
        users.saveAndFlush(fiche);
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isTrue();
    }

    @Test
    void uneAppartenanceRerattacheeAUneAutreSocieteCoupeLaSession() throws Exception {
        jdbc.update("UPDATE appartenances SET societe_id = ? WHERE user_id = ?", societe(), membre.getId());
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isTrue();
    }

    @Test
    void uneAppartenanceRerattacheeAUneAutreFicheClientCoupeLaSession() throws Exception {
        jdbc.update("UPDATE appartenances SET customer_id = 424242 WHERE user_id = ?", membre.getId());
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isTrue();
    }

    @Test
    void unRoleAuNomIrregulierNeCoupePasUneSessionInchangee() throws Exception {
        for (String nom : new String[] {"role_irregulier", "  ROLE_AVEC_ESPACES ", " minuscule "}) {
            User u = creerUser("i", "Irreguliere", tenant, nom);
            appartenance(u, tenant, societe, nom);
            UserDetails session = charge(u);
            entityManager.flush();
            entityManager.clear();
            assertThat(renvoieVersLaConnexion(requete("/espace/company", session))).as(nom).isFalse();
            assertThat(renvoieVersLaConnexion(requete("/espace/company", session))).as(nom).isFalse();
        }
    }

    @Test
    void unPersonnelInterneAuRoleIrregulierSansAppartenanceNEstPasCoupe() throws Exception {
        User u = creerUser("p", "Personnel", tenant, " role_Interne ");
        UserDetails session = charge(u);
        entityManager.flush();
        entityManager.clear();
        assertThat(renvoieVersLaConnexion(requete("/accueil", session))).isFalse();
    }

    // ---- sessions de connexion unique (principal sans appartenance en session) ----

    /** Principal OIDC charge comme apres une connexion unique : la fiche seule, sans liste d'appartenances. */
    private com.logicielpourtous.site.features.auth.CustomOidcUser sso(User u) {
        User fiche = users.findById(u.getId()).orElseThrow();
        var principal = new com.logicielpourtous.site.features.auth.CustomOidcUser(
                org.mockito.Mockito.mock(org.springframework.security.oauth2.core.oidc.user.OidcUser.class), fiche,
                fiche.getEmail());
        entityManager.flush();
        entityManager.clear();
        return principal;
    }

    @Test
    void uneSessionSsoInchangeeNEstPasGeneeMaisRetrograderLaCoupe() throws Exception {
        var principal = sso(membre);
        assertThat(renvoieVersLaConnexion(requete("/espace/company", principal))).isFalse();

        managers.retrograderManager(membre.getId(), societe, tenant.getId());

        assertThat(renvoieVersLaConnexion(requete("/espace/company", principal))).isTrue();
        assertThat(renvoieVersLaConnexion(requete("/intra/customers", principal))).isTrue();
    }

    @Test
    void uneSessionSsoDontLeCompteEstDesactiveEstCoupee() throws Exception {
        var principal = sso(membre);
        User fiche = users.findById(membre.getId()).orElseThrow();
        fiche.setActive(false);
        users.saveAndFlush(fiche);
        assertThat(renvoieVersLaConnexion(requete("/espace/company", principal))).isTrue();
    }

    @Test
    void uneSessionSsoDeVenueMultiSocietesEstCoupee() throws Exception {
        var principal = sso(membre);
        appartenance(membre, tenant(), societe(), CLIENT);
        assertThat(renvoieVersLaConnexion(requete("/espace/company", principal))).isTrue();
    }

    @Test
    void unCompteSupprimeEstRenvoyeVersLaConnexionALaRequeteSuivante() throws Exception {
        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isFalse();
        jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN (SELECT id FROM appartenances WHERE user_id = ?)",
                membre.getId());
        jdbc.update("DELETE FROM appartenances WHERE user_id = ?", membre.getId());
        jdbc.update("DELETE FROM users_roles WHERE user_id = ?", membre.getId());
        jdbc.update("DELETE FROM users WHERE id = ?", membre.getId());
        entityManager.clear();

        assertThat(renvoieVersLaConnexion(requete("/espace/company", sessionMembre))).isTrue();
        assertThat(renvoieVersLaConnexion(requete("/intra/customers", sessionMembre))).isTrue();
    }

    // ---- aides ----

    private UserDetails charge(User u) {
        return detailsService.charger(u.getEmail(), null);
    }

    private UserDetails charge(User u, Appartenance active) {
        return detailsService.charger(u.getEmail(), active.getId());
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

    /** Compte dont la fiche porte les roles donnes, dans le tenant donne. */
    private User creerUser(String prefixe, String nom, Tenant t, String... rolesFiche) {
        User u = new User();
        u.setEmail(prefixe + "-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName(nom);
        u.setActive(true);
        u.setTenant(t);
        for (String r : rolesFiche) {
            u.getRoles().add(role(r));
        }
        return users.saveAndFlush(u);
    }
}
