package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.ComptesIdentites;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Compte sans droit du Maitre (connexion unique seulement, aucun role effectif) : confine a la page d'acceptation,
 * a la deconnexion et aux ressources statiques. Les autres comptes ne sont pas concernes. Vraie chaine, vraie base.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ComptesSansDroitFiltreTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ComptesIdentites comptesIdentites;
    @Autowired private CustomUserDetailsService userDetailsService;
    @Autowired private UserRepository userRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    /** Le code teste rattache les comptes qu'il cree au tenant du serveur : il en faut un, meme sur une base vide. */
    @BeforeEach
    void tenantDuServeur() {
        TenantsDeTest.premier(tenantRepository);
    }

    @Test
    void un_compte_sans_droit_ne_peut_atteindre_ni_p_ni_api_plugins_ni_api_navigation_ni_accueil() throws Exception {
        CustomUserDetails sansDroit = sansDroit();

        // Navigation de page : renvoyee vers la page d'acceptation.
        mockMvc.perform(page("/accueil").with(user(sansDroit))).andExpect(redirectedUrl("/compte/acceptation"));
        mockMvc.perform(page("/intra/dashboard").with(user(sansDroit))).andExpect(redirectedUrl("/compte/acceptation"));
        mockMvc.perform(page("/mon-compte").with(user(sansDroit))).andExpect(redirectedUrl("/compte/acceptation"));
        mockMvc.perform(page("/accueil").with(user(sansDroit)).header("HX-Request", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string("HX-Redirect", "/compte/acceptation"));

        // Pages de plugin, API (chaine web et chaines a jeton), pont de jeton, ecriture : 403.
        mockMvc.perform(page("/p/demo/accueil").with(user(sansDroit))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/plugins/demo/donnees").with(user(sansDroit))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/navigation").with(user(sansDroit))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/navigation/tuiles").with(user(sansDroit))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/mobile/profil").with(user(sansDroit))).andExpect(status().isForbidden());
        mockMvc.perform(get("/auth/session-token").accept(MediaType.APPLICATION_JSON).with(user(sansDroit)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/accueil").with(user(sansDroit))).andExpect(status().isForbidden());

        // Ce qui reste ouvert : la page d'acceptation, les ressources statiques, la deconnexion.
        mockMvc.perform(page("/compte/acceptation").with(user(sansDroit))).andExpect(status().isOk());
        mockMvc.perform(page("/compte/acceptation/" + "a".repeat(43)).with(user(sansDroit)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/css/socle.css").with(user(sansDroit))).andExpect(status().isOk());
        MockHttpServletResponse deconnexion = mockMvc.perform(post("/logout").with(user(sansDroit))
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse();
        assertThat(deconnexion.getRedirectedUrl()).doesNotContain("/compte/acceptation");
    }

    @Test
    void apres_connexion_le_compte_sans_droit_revient_au_lien_d_acceptation() throws Exception {
        String lien = "/compte/acceptation/" + "b".repeat(43);
        MockHttpSession session = new MockHttpSession();
        // Lien ouvert avant connexion : la demande est memorisee puis la personne est envoyee a la connexion.
        mockMvc.perform(page(lien).session(session)).andExpect(redirectedUrl("/login"));

        // Apres connexion, la destination ordinaire (/accueil) la ramene au lien qu'elle avait ouvert.
        mockMvc.perform(page("/accueil").session(session).with(user(sansDroit()))).andExpect(redirectedUrl(lien));
        // Une seule fois : ensuite, la page d'acceptation generale.
        mockMvc.perform(page("/accueil").session(session).with(user(sansDroit())))
                .andExpect(redirectedUrl("/compte/acceptation"));
    }

    @Test
    void un_compte_sans_droit_atteint_le_lien_d_invitation_et_la_page_de_resultat() throws Exception {
        CustomUserDetails sansDroit = sansDroit();
        // Le filtre laisse passer ; le controleur repond son 404 uniforme pour un jeton inconnu.
        mockMvc.perform(page("/compte/invitation/" + "a".repeat(43)).with(user(sansDroit)))
                .andExpect(status().isNotFound());
        mockMvc.perform(page("/compte/invitation").param("resultat", "acceptee").with(user(sansDroit)))
                .andExpect(status().isOk());
        // Pas d'ouverture plus large : un autre chemin sous /compte reste confine.
        mockMvc.perform(page("/compte/autre").with(user(sansDroit))).andExpect(redirectedUrl("/compte/acceptation"));
    }

    @Test
    void apres_connexion_le_compte_sans_droit_revient_au_lien_d_invitation() throws Exception {
        String lien = "/compte/invitation/" + "c".repeat(43);
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(page(lien).session(session)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());

        mockMvc.perform(page("/accueil").session(session).with(user(sansDroit()))).andExpect(redirectedUrl(lien));
        mockMvc.perform(page("/accueil").session(session).with(user(sansDroit())))
                .andExpect(redirectedUrl("/compte/acceptation"));
    }

    @Test
    void le_filtre_ne_touche_pas_un_compte_avec_un_role() throws Exception {
        // Connexion unique seulement, avec un role : rien ne change.
        CustomUserDetails avecRole = compte(true, true);
        assertNonConfine(page("/intra/customers/inexistant-" + UUID.randomUUID()).with(user(avecRole)));
        assertNonConfine(get("/api/navigation/inexistant").with(user(avecRole)));
        // Compte ordinaire (mot de passe local) sans role : pas concerne non plus.
        CustomUserDetails ordinaireSansRole = compte(false, false);
        assertNonConfine(page("/autre/inexistant-" + UUID.randomUUID()).with(user(ordinaireSansRole)));
        // Visiteur anonyme : la regle habituelle (connexion), pas la page d'acceptation.
        mockMvc.perform(page("/accueil")).andExpect(redirectedUrl("/login"));
        mockMvc.perform(page("/compte/acceptation")).andExpect(redirectedUrl("/login"));
    }

    // ── utilitaires ──────────────────────────────────────────────────────────

    private void assertNonConfine(MockHttpServletRequestBuilder requete) throws Exception {
        MockHttpServletResponse r = mockMvc.perform(requete).andReturn().getResponse();
        assertThat(r.getRedirectedUrl()).as("redirection").isNull();
        assertThat(r.getHeader("HX-Redirect")).isNull();
        assertThat(r.getStatus()).as("statut").isNotEqualTo(403);
    }

    private static MockHttpServletRequestBuilder page(String chemin) {
        return get(chemin).accept(MediaType.TEXT_HTML);
    }

    private CustomUserDetails sansDroit() {
        String email = "sans-droit-" + UUID.randomUUID() + "@exemple.test";
        comptesIdentites.assurerCompteLocal(email, "Sans droit");
        CustomUserDetails compte = (CustomUserDetails) userDetailsService.loadUserByUsername(email);
        assertThat(compte.isSsoSeulement()).isTrue();
        assertThat(compte.getAuthorities()).isEmpty();
        return compte;
    }

    private CustomUserDetails compte(boolean ssoSeulement, boolean avecRole) {
        User u = new User();
        u.setEmail("compte-" + UUID.randomUUID() + "@exemple.test");
        u.setPassword(passwordEncoder.encode("x"));
        u.setFullName("P");
        u.setActive(true);
        u.setSsoSeulement(ssoSeulement);
        u.setTenant(TenantsDeTest.premier(tenantRepository));
        if (avecRole) {
            u.getRoles().add(roleRepository.findByName("ROLE_USER").orElseThrow());
        }
        userRepository.saveAndFlush(u);
        return (CustomUserDetails) userDetailsService.loadUserByUsername(u.getEmail());
    }
}
