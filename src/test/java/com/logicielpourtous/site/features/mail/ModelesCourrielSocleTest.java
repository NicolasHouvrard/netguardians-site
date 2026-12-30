package com.logicielpourtous.site.features.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Ecran des modeles de courriel (vague 4 de reduction au socle) : il ne propose plus que les trois modeles du socle
 * (mot de passe, validation d'adresse, rattachement) ; ceux des modules retires (reservation, tickets, facture,
 * devis) ont disparu de l'enumeration et de la base (V24).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ModelesCourrielSocleTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;

    private CustomUserDetails compte(String role) {
        Tenant tenant = new Tenant();
        tenant.setName("Tenant modeles courriel");
        tenant.setSchemaName("test_modeles_courriel_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User user = new User();
        user.setEmail("modeles-courriel-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test " + role);
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role("ROLE_" + role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }

    @Test
    void liste_des_modeles_du_socle() throws Exception {
        String corps = mockMvc.perform(get("/intra/mail/templates").with(user(compte("ADMIN"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()
                .replace("&#39;", "'"); // th:text echappe l'apostrophe

        assertThat(corps).contains("Réinitialisation du mot de passe", "Validation de l'adresse email",
                "Demande de rattachement à une société");
        assertThat(corps).doesNotContain("Confirmation de réservation", "Nouveau ticket créé", "Facture envoyée",
                "Devis envoyé");
    }
}
