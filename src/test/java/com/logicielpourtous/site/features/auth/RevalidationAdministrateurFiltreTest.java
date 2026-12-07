package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
    void un_administrateur_local_de_secours_n_est_pas_concerne() throws Exception {
        User admin = adminLocal();
        CustomUserDetails d = ouvrir(admin.getEmail());
        assertThat(d.isSsoSeulement()).isFalse();
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());

        assertThat(session.isInvalid()).isFalse();
    }
}
