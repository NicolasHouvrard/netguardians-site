package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.config.CompteUniqueLogoutHandler;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Session d'un administrateur federe (compte de la connexion unique) : chaque requete relit en base l'etat actif et
 * le role administrateur ; s'ils ont disparu, la session est fermee. Vraie chaine web, transaction annulee.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RevalidationAdministrateurFiltreTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ComptesAdministrateurs comptes;
    @Autowired private CustomUserDetailsService userDetailsService;
    @Autowired private UserRepository userRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private AppartenanceRepository appartenanceRepository;
    @PersistenceContext private EntityManager entityManager;

    /** Le code teste rattache les comptes qu'il cree au tenant du serveur : il en faut un, meme sur une base vide. */
    @BeforeEach
    void tenantDuServeur() {
        TenantsDeTest.premier(tenantRepository);
    }

    private static String adresse() {
        return "revalidation-" + UUID.randomUUID() + "@exemple.org";
    }

    /** Principal tel qu'en session : copie detachee, independante des ecritures ulterieures en base. */
    private CustomUserDetails ouvrir(String email) {
        entityManager.flush();
        CustomUserDetails d = (CustomUserDetails) userDetailsService.loadUserByUsername(email);
        entityManager.clear();
        return d;
    }

    /** Session ouverte par Authelia (marqueur pose par le gestionnaire de connexion). */
    private static MockHttpSession sessionAuthelia() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(CompteUniqueLogoutHandler.COMPTE_UNIQUE, Boolean.TRUE);
        return session;
    }

    @Test
    void la_session_d_un_administrateur_federe_reste_ouverte_tant_que_son_role_existe() throws Exception {
        String email = adresse();
        comptes.creerAdministrateurSansMotDePasse(email);
        CustomUserDetails d = ouvrir(email);
        MockHttpSession session = sessionAuthelia();

        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());

        assertThat(session.isInvalid()).isFalse();
    }

    @Test
    void une_session_d_administrateur_federe_non_ouverte_par_authelia_est_fermee() throws Exception {
        String email = adresse();
        comptes.creerAdministrateurSansMotDePasse(email);
        CustomUserDetails d = ouvrir(email);
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void un_compte_promu_recharge_sans_authelia_n_a_pas_de_session_administrateur() throws Exception {
        User membre = membre();
        CustomUserDetails avant = ouvrir(membre.getEmail());
        assertThat(avant.isSsoSeulement()).isFalse();

        comptes.accorderAdministrateur(membre.getEmail());
        // Principal recharge apres la promotion (ex. changement de societe) dans une session ouverte autrement.
        CustomUserDetails apres = ouvrir(membre.getEmail());
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(get("/admin/apparence").with(user(apres)).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void une_session_admin_dont_le_compte_est_devenu_connexion_unique_est_fermee() throws Exception {
        // Principal de session qui ignore encore l'etat connexion unique : l'etat est relu en base.
        User admin = adminLocal();
        CustomUserDetails d = ouvrir(admin.getEmail());
        assertThat(d.isSsoSeulement()).isFalse();
        admin = userRepository.findById(admin.getId()).orElseThrow();
        admin.setSsoSeulement(true);
        userRepository.saveAndFlush(admin);
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void apres_retrait_du_role_la_requete_suivante_ferme_la_session() throws Exception {
        String email = adresse();
        long id = comptes.creerAdministrateurSansMotDePasse(email);
        CustomUserDetails d = ouvrir(email);
        MockHttpSession session = sessionAuthelia();
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());

        comptes.retirerAdministrateur(id);

        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void apres_desactivation_la_requete_suivante_ferme_la_session() throws Exception {
        String email = adresse();
        long id = comptes.creerAdministrateurSansMotDePasse(email);
        CustomUserDetails d = ouvrir(email);
        MockHttpSession session = sessionAuthelia();

        comptes.desactiver(id);

        mockMvc.perform(get("/accueil").with(user(d)).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        assertThat(session.isInvalid()).isTrue();
    }

    private User adminLocal() {
        User admin = new User();
        admin.setEmail(adresse());
        admin.setPassword("x");
        admin.setFullName("Secours");
        admin.setActive(true);
        admin.setTenant(TenantsDeTest.premier(tenantRepository));
        admin.getRoles().add(roleRepository.findByName("ROLE_ADMIN").orElseThrow());
        return userRepository.saveAndFlush(admin);
    }

    /** Compte ordinaire actif (e-mail verifie a la creation), avec un tenant. */
    private User membre() {
        User u = new User();
        u.setEmail(adresse());
        u.setPassword("x");
        u.setFullName("Membre");
        u.setActive(true);
        u.setTenant(TenantsDeTest.premier(tenantRepository));
        u.getRoles().add(roleRepository.findByName("ROLE_USER").orElseThrow());
        return userRepository.saveAndFlush(u);
    }

    @Test
    void un_administrateur_local_inchange_reste_servi_sans_boucle() throws Exception {
        User admin = adminLocal();
        CustomUserDetails d = ouvrir(admin.getEmail());
        assertThat(d.isSsoSeulement()).isFalse();
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());

        assertThat(session.isInvalid()).isFalse();
    }

    // ---- administrateur local : relu en base a chaque requete ----

    private void exigerSessionFermee(CustomUserDetails d, MockHttpSession session) throws Exception {
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void un_administrateur_local_desactive_apres_connexion_est_coupe_a_la_requete_suivante() throws Exception {
        User admin = adminLocal();
        CustomUserDetails d = ouvrir(admin.getEmail());
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());

        admin = userRepository.findById(admin.getId()).orElseThrow();
        admin.setActive(false);
        userRepository.saveAndFlush(admin);

        exigerSessionFermee(d, session);
    }

    @Test
    void un_administrateur_local_supprime_est_coupe() throws Exception {
        User admin = adminLocal();
        CustomUserDetails d = ouvrir(admin.getEmail());
        userRepository.deleteById(admin.getId());
        userRepository.flush();

        exigerSessionFermee(d, new MockHttpSession());
    }

    @Test
    void un_administrateur_local_retrograde_est_coupe() throws Exception {
        User admin = adminLocal();
        CustomUserDetails d = ouvrir(admin.getEmail());
        admin = userRepository.findById(admin.getId()).orElseThrow();
        admin.getRoles().clear();
        admin.getRoles().add(roleRepository.findByName("ROLE_USER").orElseThrow());
        userRepository.saveAndFlush(admin);

        exigerSessionFermee(d, new MockHttpSession());
    }

    @Test
    void la_coupure_d_un_administrateur_local_repond_401_et_hx_redirect_en_htmx() throws Exception {
        User admin = adminLocal();
        CustomUserDetails d = ouvrir(admin.getEmail());
        admin = userRepository.findById(admin.getId()).orElseThrow();
        admin.setActive(false);
        userRepository.saveAndFlush(admin);
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(get("/admin/apparence").header("HX-Request", "true").with(user(d)).session(session))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("HX-Redirect", "/login"));
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void les_chemins_de_connexion_et_les_statiques_ne_bouclent_pas_pour_un_administrateur_coupe() throws Exception {
        User admin = adminLocal();
        CustomUserDetails d = ouvrir(admin.getEmail());
        admin = userRepository.findById(admin.getId()).orElseThrow();
        admin.setActive(false);
        userRepository.saveAndFlush(admin);

        for (String chemin : new String[] {"/login", "/error", "/css/inexistant.css", "/actuator/health"}) {
            MockHttpSession session = new MockHttpSession();
            mockMvc.perform(get(chemin).with(user(d)).session(session)).andDo(r -> {
                assertThat(r.getResponse().getHeader("HX-Redirect")).as(chemin).isNull();
                assertThat(session.isInvalid()).as(chemin).isFalse();
            });
        }
    }

    @Test
    void une_erreur_de_lecture_ne_tolere_que_le_compte_de_secours_local() throws Exception {
        ComptesAdministrateurs enPanne = org.mockito.Mockito.mock(ComptesAdministrateurs.class);
        org.mockito.Mockito.when(enPanne.trouverParId(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new IllegalStateException("base indisponible"));
        RevalidationAdministrateurFiltre filtre = new RevalidationAdministrateurFiltre(enPanne);

        User secours = adminLocal();
        CustomUserDetails local = ouvrir(secours.getEmail());
        assertThat(servi(filtre, local, new MockHttpSession())).isTrue();

        String email = adresse();
        comptes.creerAdministrateurSansMotDePasse(email);
        CustomUserDetails federe = ouvrir(email);
        assertThat(servi(filtre, federe, sessionAuthelia())).isFalse();
    }

    @Test
    void un_administrateur_retrograde_sur_sa_fiche_est_coupe_meme_si_son_appartenance_garde_le_role() throws Exception {
        User admin = adminLocal();
        Appartenance a = new Appartenance();
        a.setUserId(admin.getId());
        a.setTenant(admin.getTenant());
        a.setRoles(new java.util.HashSet<>(admin.getRoles()));
        appartenanceRepository.saveAndFlush(a);
        CustomUserDetails d = ouvrir(admin.getEmail());
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());

        // Ecran standard des roles : seule la fiche est modifiee.
        admin = userRepository.findById(admin.getId()).orElseThrow();
        admin.getRoles().clear();
        admin.getRoles().add(roleRepository.findByName("ROLE_USER").orElseThrow());
        userRepository.saveAndFlush(admin);

        exigerSessionFermee(d, session);
    }

    @Test
    void un_role_retire_en_base_alors_que_role_admin_reste_ferme_la_session() throws Exception {
        User admin = adminLocal();
        admin.getRoles().add(roleRepository.findByName("ROLE_ADMIN_SERVEUR").orElseThrow());
        userRepository.saveAndFlush(admin);
        CustomUserDetails d = ouvrir(admin.getEmail());
        assertThat(d.getAuthorities()).extracting(Object::toString).contains("ROLE_ADMIN_SERVEUR");
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());

        admin = userRepository.findById(admin.getId()).orElseThrow();
        admin.getRoles().removeIf(r -> "ROLE_ADMIN_SERVEUR".equals(r.getName()));
        userRepository.saveAndFlush(admin);

        exigerSessionFermee(d, session);
    }

    @Test
    void une_panne_de_lecture_des_appartenances_ne_tolere_que_les_administrateurs_locaux() throws Exception {
        var appartenancesEnPanne = org.mockito.Mockito.mock(AppartenanceRepository.class);
        var usersEnPanne = org.mockito.Mockito.mock(UserRepository.class);
        org.mockito.Mockito.when(usersEnPanne.findById(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new IllegalStateException("base indisponible"));
        RevalidationAppartenancesFiltre filtre = new RevalidationAppartenancesFiltre(appartenancesEnPanne, usersEnPanne);

        CustomUserDetails local = ouvrir(adminLocal().getEmail());
        assertThat(servi(filtre, local, new MockHttpSession())).isTrue();

        String email = adresse();
        comptes.creerAdministrateurSansMotDePasse(email);
        assertThat(servi(filtre, ouvrir(email), sessionAuthelia())).isFalse();
    }

    @Test
    void une_erreur_hors_lecture_ne_tolere_pas_l_administrateur_local() throws Exception {
        // La lecture reussit, mais la comparaison echoue (fiche illisible) : refus ferme, meme pour un compte local.
        var appartenancesVides = org.mockito.Mockito.mock(AppartenanceRepository.class);
        var usersMock = org.mockito.Mockito.mock(UserRepository.class);
        User fiche = org.mockito.Mockito.mock(User.class);
        org.mockito.Mockito.when(fiche.isActive()).thenReturn(true);
        @SuppressWarnings("unchecked")
        java.util.Set<com.logicielpourtous.site.features.role.Role> illisible = org.mockito.Mockito.mock(java.util.Set.class);
        org.mockito.Mockito.when(illisible.iterator()).thenThrow(new IllegalStateException("fiche illisible"));
        org.mockito.Mockito.when(fiche.getRoles()).thenReturn(illisible);
        org.mockito.Mockito.when(usersMock.findById(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(java.util.Optional.of(fiche));
        RevalidationAppartenancesFiltre filtre = new RevalidationAppartenancesFiltre(appartenancesVides, usersMock);

        CustomUserDetails local = ouvrir(adminLocal().getEmail());
        assertThat(servi(filtre, local, new MockHttpSession())).isFalse();
    }

    /** Vrai si la requete passe la chaine ; faux si le filtre ferme la session. */
    private static boolean servi(org.springframework.web.filter.OncePerRequestFilter filtre, CustomUserDetails d, MockHttpSession session)
            throws Exception {
        var contexte = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        contexte.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                d, null, d.getAuthorities()));
        org.springframework.security.core.context.SecurityContextHolder.setContext(contexte);
        try {
            var requete = new org.springframework.mock.web.MockHttpServletRequest("GET", "/admin/apparence");
            requete.setSession(session);
            var reponse = new org.springframework.mock.web.MockHttpServletResponse();
            var chaine = new org.springframework.mock.web.MockFilterChain();
            filtre.doFilter(requete, reponse, chaine);
            return chaine.getRequest() != null;
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }
}
