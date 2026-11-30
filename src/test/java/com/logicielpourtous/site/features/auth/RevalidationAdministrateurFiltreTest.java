package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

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

    @Test
    void la_session_d_un_administrateur_federe_reste_ouverte_tant_que_son_role_existe() throws Exception {
        String email = adresse();
        comptes.creerAdministrateurSansMotDePasse(email);
        CustomUserDetails d = ouvrir(email);
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());

        assertThat(session.isInvalid()).isFalse();
    }

    @Test
    void apres_retrait_du_role_la_requete_suivante_ferme_la_session() throws Exception {
        String email = adresse();
        long id = comptes.creerAdministrateurSansMotDePasse(email);
        CustomUserDetails d = ouvrir(email);
        MockHttpSession session = new MockHttpSession();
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
        MockHttpSession session = new MockHttpSession();

        comptes.desactiver(id);

        mockMvc.perform(get("/accueil").with(user(d)).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void un_administrateur_local_de_secours_n_est_pas_concerne() throws Exception {
        User admin = new User();
        admin.setEmail(adresse());
        admin.setPassword("x");
        admin.setFullName("Secours");
        admin.setActive(true);
        admin.setTenant(tenantRepository.findFirstByOrderByIdAsc().orElseThrow());
        admin.getRoles().add(roleRepository.findByName("ROLE_ADMIN").orElseThrow());
        userRepository.saveAndFlush(admin);
        CustomUserDetails d = ouvrir(admin.getEmail());
        assertThat(d.isSsoSeulement()).isFalse();
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());

        assertThat(session.isInvalid()).isFalse();
    }
}
