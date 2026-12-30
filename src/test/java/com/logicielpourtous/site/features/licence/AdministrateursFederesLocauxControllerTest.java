package com.logicielpourtous.site.features.licence;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/** Ecran en lecture seule des administrateurs federes d'un serveur. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdministrateursFederesLocauxControllerTest {

    private static final String URL = "/admin/administrateurs-federes";

    @Autowired private MockMvc mockMvc;
    @Autowired private AdministrateurFedereLocalRepository repository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;

    @Test
    void l_ecran_liste_les_comptes_synchronises_avec_leur_etat() throws Exception {
        String inconnu = "inconnu-" + UUID.randomUUID() + "@exemple.fr";
        ligne(inconnu, null, true, false);
        User present = compteLocal("present-" + UUID.randomUUID() + "@exemple.fr");
        ligne(present.getEmail(), present.getId(), false, false);

        mockMvc.perform(get(URL).with(user(principal("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(inconnu)))
                .andExpect(content().string(containsString("Compte introuvable")))
                .andExpect(content().string(containsString("Compte créé par la synchronisation")))
                .andExpect(content().string(containsString(present.getEmail())))
                .andExpect(content().string(containsString("Rôle ajouté à un compte existant")))
                .andExpect(content().string(containsString("Actif, sans rôle administrateur")));
    }

    @Test
    void l_ecran_est_reserve_aux_administrateurs_et_n_ecrit_rien() throws Exception {
        mockMvc.perform(get(URL).with(user(principal("COMMERCIAL"))))
                .andExpect(status().isForbidden());
        // Lecture seule : aucune route d'ecriture n'existe.
        mockMvc.perform(post(URL).with(user(principal("ADMIN"))).with(csrf()))
                .andExpect(status().is4xxClientError());
        // La barre commune contient le formulaire de deconnexion : on l'ecarte, puis plus aucun formulaire ne doit rester.
        String page = mockMvc.perform(get(URL).with(user(principal("ADMIN")))).andReturn().getResponse()
                .getContentAsString();
        String sansDeconnexion = page.replaceAll("(?s)<form[^>]*action=\"/logout\"[^>]*>.*?</form>", "");
        assertThat(sansDeconnexion).doesNotContain("<form");
    }

    private void ligne(String email, Long userId, boolean cree, boolean desactive) {
        AdministrateurFedereLocal l = new AdministrateurFedereLocal();
        l.setEmail(email);
        l.setUserId(userId);
        l.setCompteCreeParSynchro(cree);
        l.setRoleAjouteParSynchro(!cree);
        l.setDesactiveParSynchro(desactive);
        repository.save(l);
    }

    private User compteLocal(String email) {
        User u = new User();
        u.setEmail(email);
        u.setPassword("test");
        u.setFullName("Compte local");
        u.setActive(true);
        u.setTenant(tenant());
        return userRepository.save(u);
    }

    private Tenant tenant() {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        return tenantRepository.save(tenant);
    }

    private CustomUserDetails principal(String role) {
        User user = new User();
        user.setEmail("admin-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test Admin");
        user.setActive(true);
        user.setTenant(tenant());
        user.setRoles(Set.of(new Role(role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }
}
