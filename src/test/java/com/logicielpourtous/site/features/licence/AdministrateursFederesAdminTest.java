package com.logicielpourtous.site.features.licence;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

/** Routes du Maitre pour la liste des administrateurs federes et la case par serveur. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdministrateursFederesAdminTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private CompteLicenceRepository compteLicenceRepository;
    @Autowired private LicenceServeurRepository licenceServeurRepository;
    @Autowired private AdministrateurFedereRepository administrateurFedereRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    void ajout_par_la_route_normalise_et_s_affiche_sur_la_fiche() throws Exception {
        CompteLicence compte = compte();
        mockMvc.perform(post("/intra/licence/comptes/{id}/administrateurs", compte.getId())
                        .with(user(principal("ADMIN"))).with(csrf())
                        .param("email", " Dora@Exemple.FR "))
                .andExpect(status().is3xxRedirection());
        assertThat(administrateurFedereRepository.findEmailsByCompteId(compte.getId()))
                .containsExactly("dora@exemple.fr");

        mockMvc.perform(get("/intra/licence/comptes/{id}", compte.getId()).with(user(principal("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("dora@exemple.fr")));
    }

    @Test
    void un_email_invalide_est_refuse_avec_message_et_sans_creation() throws Exception {
        CompteLicence compte = compte();
        mockMvc.perform(post("/intra/licence/comptes/{id}/administrateurs", compte.getId())
                        .with(user(principal("ADMIN"))).with(csrf())
                        .param("email", "pas-un-email"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(administrateurFedereRepository.findEmailsByCompteId(compte.getId())).isEmpty();
    }

    @Test
    void la_route_exige_role_admin_et_csrf() throws Exception {
        CompteLicence compte = compte();
        // Sans jeton CSRF : 403.
        mockMvc.perform(post("/intra/licence/comptes/{id}/administrateurs", compte.getId())
                        .with(user(principal("ADMIN"))).param("email", "e@exemple.fr"))
                .andExpect(status().isForbidden());
        // Non-admin, avec jeton : 403.
        mockMvc.perform(post("/intra/licence/comptes/{id}/administrateurs", compte.getId())
                        .with(user(principal("COMMERCIAL"))).with(csrf()).param("email", "e@exemple.fr"))
                .andExpect(status().isForbidden());
        // Meme chose pour le retrait et la bascule.
        mockMvc.perform(post("/intra/licence/comptes/{id}/administrateurs/1/supprimer", compte.getId())
                        .with(user(principal("ADMIN"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/intra/licence/comptes/{id}/serveurs/1/administrateurs-federes", compte.getId())
                        .with(user(principal("COMMERCIAL"))).with(csrf()).param("actif", "false"))
                .andExpect(status().isForbidden());
        assertThat(administrateurFedereRepository.findEmailsByCompteId(compte.getId())).isEmpty();
    }

    @Test
    void retirer_n_agit_que_sur_le_compte_vise() throws Exception {
        CompteLicence compteA = compte();
        CompteLicence compteB = compte();
        AdministrateurFedere ligne = new AdministrateurFedere();
        ligne.setCompteLicenceId(compteB.getId());
        ligne.setEmail("eve@exemple.fr");
        ligne = administrateurFedereRepository.save(ligne);

        mockMvc.perform(post("/intra/licence/comptes/{id}/administrateurs/{adminId}/supprimer",
                        compteA.getId(), ligne.getId())
                        .with(user(principal("ADMIN"))).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(administrateurFedereRepository.findById(ligne.getId())).isPresent();

        mockMvc.perform(post("/intra/licence/comptes/{id}/administrateurs/{adminId}/supprimer",
                        compteB.getId(), ligne.getId())
                        .with(user(principal("ADMIN"))).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(administrateurFedereRepository.findById(ligne.getId())).isEmpty();
    }

    @Test
    void la_bascule_de_la_case_met_a_jour_le_serveur() throws Exception {
        CompteLicence compte = compte();
        LicenceServeur serveur = serveur(compte);
        assertThat(serveur.isAdministrateursFederes()).isTrue();

        mockMvc.perform(post("/intra/licence/comptes/{c}/serveurs/{s}/administrateurs-federes",
                        compte.getId(), serveur.getId())
                        .with(user(principal("ADMIN"))).with(csrf())
                        .param("actif", "false"))
                .andExpect(status().is3xxRedirection());
        assertThat(licenceServeurRepository.findById(serveur.getId()).orElseThrow().isAdministrateursFederes()).isFalse();

        mockMvc.perform(post("/intra/licence/comptes/{c}/serveurs/{s}/administrateurs-federes",
                        compte.getId(), serveur.getId())
                        .with(user(principal("ADMIN"))).with(csrf())
                        .param("actif", "true"))
                .andExpect(status().is3xxRedirection());
        assertThat(licenceServeurRepository.findById(serveur.getId()).orElseThrow().isAdministrateursFederes()).isTrue();
    }

    @Test
    void la_bascule_refuse_un_serveur_d_un_autre_compte() throws Exception {
        CompteLicence compteA = compte();
        LicenceServeur serveurDeB = serveur(compte());
        mockMvc.perform(post("/intra/licence/comptes/{c}/serveurs/{s}/administrateurs-federes",
                        compteA.getId(), serveurDeB.getId())
                        .with(user(principal("ADMIN"))).with(csrf())
                        .param("actif", "false"))
                .andExpect(status().isNotFound());
        assertThat(licenceServeurRepository.findById(serveurDeB.getId()).orElseThrow().isAdministrateursFederes()).isTrue();
    }

    @Test
    void la_route_de_portee_exige_role_admin_et_csrf() throws Exception {
        CompteLicence compte = compte();
        LicenceServeur serveur = serveur(compte);
        serveur(compte); // second serveur : "certains" reste un vrai sous-ensemble (sinon normalise en "tous")
        AdministrateurFedere ligne = administrateur(compte, "fay@exemple.fr");
        String url = "/intra/licence/comptes/{c}/administrateurs/{a}/portee";

        mockMvc.perform(post(url, compte.getId(), ligne.getId()).with(user(principal("ADMIN")))
                        .param("portee", "certains").param("serveurIds", serveur.getId().toString()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(url, compte.getId(), ligne.getId()).with(user(principal("COMMERCIAL"))).with(csrf())
                        .param("portee", "certains").param("serveurIds", serveur.getId().toString()))
                .andExpect(status().isForbidden());
        assertThat(administrateurFedereRepository.findById(ligne.getId()).orElseThrow().getServeurIds()).isEmpty();

        mockMvc.perform(post(url, compte.getId(), ligne.getId()).with(user(principal("ADMIN"))).with(csrf())
                        .param("portee", "certains").param("serveurIds", serveur.getId().toString()))
                .andExpect(status().is3xxRedirection());
        assertThat(administrateurFedereRepository.findById(ligne.getId()).orElseThrow().getServeurIds())
                .containsExactly(serveur.getId());

        mockMvc.perform(post(url, compte.getId(), ligne.getId()).with(user(principal("ADMIN"))).with(csrf())
                        .param("portee", "tous"))
                .andExpect(status().is3xxRedirection());
        assertThat(administrateurFedereRepository.findById(ligne.getId()).orElseThrow().getServeurIds()).isEmpty();

        // Serveur d'un autre compte : refuse, portee inchangee.
        LicenceServeur etranger = serveur(compte());
        mockMvc.perform(post(url, compte.getId(), ligne.getId()).with(user(principal("ADMIN"))).with(csrf())
                        .param("portee", "certains").param("serveurIds", etranger.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(administrateurFedereRepository.findById(ligne.getId()).orElseThrow().getServeurIds()).isEmpty();
    }

    @Test
    void certains_serveurs_sans_case_cochee_est_refuse_et_ne_change_rien() throws Exception {
        CompteLicence compte = compte();
        LicenceServeur serveur = serveur(compte);
        AdministrateurFedere ligne = administrateur(compte, "hal@exemple.fr");
        ligne.getServeurIds().add(serveur.getId());
        administrateurFedereRepository.saveAndFlush(ligne);

        mockMvc.perform(post("/intra/licence/comptes/{c}/administrateurs/{a}/portee", compte.getId(), ligne.getId())
                        .with(user(principal("ADMIN"))).with(csrf())
                        .param("portee", "certains"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(administrateurFedereRepository.findById(ligne.getId()).orElseThrow().getServeurIds())
                .containsExactly(serveur.getId());
    }

    @Test
    void la_fiche_affiche_le_choix_de_portee() throws Exception {
        CompteLicence compte = compte();
        serveur(compte);
        administrateur(compte, "gus@exemple.fr");
        mockMvc.perform(get("/intra/licence/comptes/{id}", compte.getId()).with(user(principal("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tous les serveurs")));
    }

    private AdministrateurFedere administrateur(CompteLicence compte, String email) {
        AdministrateurFedere ligne = new AdministrateurFedere();
        ligne.setCompteLicenceId(compte.getId());
        ligne.setEmail(email);
        return administrateurFedereRepository.save(ligne);
    }

    private CompteLicence compte() {
        CompteLicence compte = new CompteLicence();
        compte.setLogin("compte-adm-web-" + UUID.randomUUID());
        compte.setMotDePasseHash(passwordEncoder.encode("x"));
        compte.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        compte.setFrequence(CompteLicence.Frequence.MENSUEL);
        compte.setNombreServeursAutorises(3);
        return compteLicenceRepository.save(compte);
    }

    private LicenceServeur serveur(CompteLicence compte) {
        LicenceServeur serveur = new LicenceServeur();
        serveur.setCompteId(compte.getId());
        serveur.setRole(ServerRole.PARTNER);
        serveur.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        serveur.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        return licenceServeurRepository.save(serveur);
    }

    private CustomUserDetails principal(String role) {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("admin-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test Admin");
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role(role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }
}
