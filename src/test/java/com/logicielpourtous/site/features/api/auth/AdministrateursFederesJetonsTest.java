package com.logicielpourtous.site.features.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.jayway.jsonpath.JsonPath;
import com.logicielpourtous.site.config.CompteUniqueLogoutHandler;
import com.logicielpourtous.site.config.JwtTokenProvider;
import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Jetons de l'API pour les administrateurs federes (comptes de la connexion unique seulement) : ils ne
 * s'authentifient que par Authelia. Un jeton ne vaut pour un tel compte que s'il a ete emis depuis une session
 * ouverte par Authelia ; Google n'ouvre pas ces comptes. Vraie chaine, transaction annulee.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdministrateursFederesJetonsTest {

    private static final String MOT_DE_PASSE = "Secret-123!";
    /** Secret HMAC de test (au moins 32 octets), pose sur le bean puis restaure : pas de contexte Spring de plus. */
    private static final String SECRET_DE_TEST = "secret-de-test-administrateurs-federes-32-octets";

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private CustomUserDetailsService userDetailsService;
    @Autowired private ComptesAdministrateurs comptes;
    @Autowired private AuthApiController authApiController;
    @PersistenceContext private EntityManager entityManager;

    /** Le code teste rattache les comptes qu'il cree au tenant du serveur : il en faut un, meme sur une base vide. */
    @BeforeEach
    void tenantDuServeur() {
        TenantsDeTest.premier(tenantRepository);
    }

    private final GoogleAuthService googleAuthService = mock(GoogleAuthService.class);
    private Object secretOrigine;
    private Object googleOrigine;
    private Object googleJetonActifOrigine;

    @BeforeEach
    void preparer() {
        secretOrigine = ReflectionTestUtils.getField(jwtTokenProvider, "secret");
        ReflectionTestUtils.setField(jwtTokenProvider, "secret", SECRET_DE_TEST);
        Object controleur = AopTestUtils.getUltimateTargetObject(authApiController);
        googleOrigine = ReflectionTestUtils.getField(controleur, "googleAuthService");
        ReflectionTestUtils.setField(controleur, "googleAuthService", googleAuthService);
        googleJetonActifOrigine = ReflectionTestUtils.getField(controleur, "googleJetonActif");
        ReflectionTestUtils.setField(controleur, "googleJetonActif", true);
    }

    @AfterEach
    void restaurer() {
        ReflectionTestUtils.setField(jwtTokenProvider, "secret", secretOrigine);
        Object controleur = AopTestUtils.getUltimateTargetObject(authApiController);
        ReflectionTestUtils.setField(controleur, "googleAuthService", googleOrigine);
        ReflectionTestUtils.setField(controleur, "googleJetonActif", googleJetonActifOrigine);
    }

    // ── Jetons emis avant la promotion ────────────────────────────────────────

    @Test
    void un_jeton_emis_avant_la_promotion_n_ouvre_plus_rien_apres() throws Exception {
        User u = membre();
        String jeton = JsonPath.read(mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + u.getEmail() + "\",\"password\":\"" + MOT_DE_PASSE + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + jeton)).andExpect(status().isOk());

        promouvoir(u);

        refuse(get("/api/auth/me"), jeton);
        refuse(get("/api/plateforme/sonde"), jeton);
    }

    @Test
    void une_session_ouverte_avant_la_promotion_n_obtient_pas_de_jeton_utilisable() throws Exception {
        User u = membre();
        CustomUserDetails avant = details(u);

        promouvoir(u);

        MvcResult r = mockMvc.perform(get("/auth/session-token").with(user(avant))
                .header("Accept", "application/json")).andReturn();
        if (r.getResponse().getStatus() == 200) {
            String jeton = JsonPath.read(r.getResponse().getContentAsString(), "$.token");
            refuse(get("/api/auth/me"), jeton);
            refuse(get("/api/plateforme/sonde"), jeton);
        } else if (r.getResponse().getStatus() == 302) {
            // Session perimee (compte promu depuis la connexion) : fermee par la revalidation, renvoi vers la connexion.
            assertThat(r.getResponse().getRedirectedUrl()).endsWith("/login");
        } else {
            assertThat(r.getResponse().getStatus()).isIn(401, 403);
        }
    }

    @Test
    void une_session_rechargee_apres_la_promotion_sans_authelia_n_obtient_pas_de_jeton_utilisable() throws Exception {
        User u = membre();
        promouvoir(u);
        CustomUserDetails apres = details(u);

        MvcResult r = mockMvc.perform(get("/auth/session-token").with(user(apres))
                .session(new MockHttpSession()).header("Accept", "application/json")).andReturn();
        if (r.getResponse().getStatus() == 200) {
            String jeton = JsonPath.read(r.getResponse().getContentAsString(), "$.token");
            refuse(get("/api/plateforme/sonde"), jeton);
        }
    }

    // ── Jetons emis depuis une session Authelia ───────────────────────────────

    @Test
    void une_session_authelia_obtient_un_jeton_d_administrateur() throws Exception {
        String email = "federe-" + UUID.randomUUID() + "@exemple.org";
        comptes.creerAdministrateurSansMotDePasse(email);
        entityManager.flush();
        entityManager.clear();
        CustomUserDetails d = (CustomUserDetails) userDetailsService.loadUserByUsername(email);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(CompteUniqueLogoutHandler.COMPTE_UNIQUE, Boolean.TRUE);

        String reponse = mockMvc.perform(get("/auth/session-token").with(user(d)).session(session)
                        .header("Accept", "application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String jeton = JsonPath.read(reponse, "$.token");

        assertThat(jwtTokenProvider.estJetonCompteUnique(jeton)).isTrue();
        // Autorisation ADMIN franchie : 404 (aucune route, plateforme inactive dans ces tests), et non 401/403.
        mockMvc.perform(get("/api/plateforme/sonde").header("Authorization", "Bearer " + jeton))
                .andExpect(status().isNotFound());
    }

    @Test
    void un_jeton_ordinaire_ne_vaut_pas_pour_un_compte_de_connexion_unique() throws Exception {
        String email = "federe-" + UUID.randomUUID() + "@exemple.org";
        comptes.creerAdministrateurSansMotDePasse(email);
        entityManager.flush();
        entityManager.clear();
        CustomUserDetails d = (CustomUserDetails) userDetailsService.loadUserByUsername(email);

        String ordinaire = jwtTokenProvider.jetonDuCompte(d);
        String authelia = jwtTokenProvider.jetonDuCompte(d, true);

        assertThat(jwtTokenProvider.estJetonCompteUnique(ordinaire)).isFalse();
        refuse(get("/api/auth/me"), ordinaire);
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + authelia)).andExpect(status().isOk());
    }

    // ── Google ────────────────────────────────────────────────────────────────

    @Test
    void google_n_ouvre_pas_un_compte_de_connexion_unique() throws Exception {
        String email = "federe-" + UUID.randomUUID() + "@exemple.org";
        comptes.creerAdministrateurSansMotDePasse(email);
        entityManager.flush();
        when(googleAuthService.verify(anyString()))
                .thenReturn(new GoogleAuthService.GoogleUserInfo("sub-f", email, "Federe"));

        mockMvc.perform(post("/api/auth/google").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void google_ouvre_toujours_un_compte_ordinaire() throws Exception {
        User u = membre();
        when(googleAuthService.verify(anyString()))
                .thenReturn(new GoogleAuthService.GoogleUserInfo("sub-m", u.getEmail(), "Membre"));

        mockMvc.perform(post("/api/auth/google").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"x\"}"))
                .andExpect(status().isOk());
    }

    // ── Outils ────────────────────────────────────────────────────────────────

    /** Compte ordinaire actif (donc e-mail verifie), avec mot de passe, client d'une societe. */
    private User membre() {
        Tenant t = new Tenant();
        String suffixe = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        t.setName("Societe " + suffixe);
        t.setSchemaName("test_federe_" + suffixe);
        t = tenantRepository.save(t);
        Role client = roleRepository.findByName("CLIENT")
                .orElseGet(() -> roleRepository.save(new Role("CLIENT", "CLIENT", "CLIENT")));
        User u = new User();
        u.setEmail("membre-" + UUID.randomUUID() + "@exemple.fr");
        u.setPassword(passwordEncoder.encode(MOT_DE_PASSE));
        u.setFullName("Membre");
        u.setActive(true);
        u.setTenant(t);
        u.setRoles(new HashSet<>(Set.of(client)));
        return userRepository.saveAndFlush(u);
    }

    private void promouvoir(User u) {
        comptes.accorderAdministrateur(u.getEmail());
        entityManager.flush();
        entityManager.clear();
    }

    /** Principal tel qu'en session : copie detachee. */
    private CustomUserDetails details(User u) {
        entityManager.flush();
        CustomUserDetails d = (CustomUserDetails) userDetailsService.loadUserByUsername(u.getEmail());
        entityManager.clear();
        return d;
    }

    private void refuse(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder requete,
                        String jeton) throws Exception {
        int statut = mockMvc.perform(requete.header("Authorization", "Bearer " + jeton))
                .andReturn().getResponse().getStatus();
        assertThat(statut).as("statut de " + requete).isIn(401, 403);
    }
}
