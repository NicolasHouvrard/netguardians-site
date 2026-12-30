package com.logicielpourtous.site.features.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;

/**
 * Compte cree par l'intranet pour le client d'un sous-partenaire (societe dont le tenant proprietaire n'est pas le
 * premier tenant de la base) : la fiche porte le tenant de l'appartenance, donc la session a une societe active.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CompteIntranetTenantDeLaSocieteTest {

    @Autowired private PortalUserService portal;
    @Autowired private TenantRepository tenants;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomUserDetailsService detailsService;
    @Autowired private MockMvc mockMvc;

    @Test
    void laFicheDuComptePorteLeTenantProprietaireDeLaSocieteEtLaPageMembresEstUtilisable() throws Exception {
        tenant(); // un autre tenant, cree avant : « le premier de la base » n'est pas celui de la societe
        Tenant sousPartenaire = tenant();
        jdbc.update("INSERT INTO customers (companyname, active) VALUES ('Client du sous-partenaire', true)");
        Long ficheId = jdbc.queryForObject("SELECT max(id) FROM customers", Long.class);
        String tva = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
        Long societeId = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id, "
                + "fiche_type, fiche_id) VALUES (?, 'CLIENT', ?, 'customers', ?) RETURNING id", Long.class, tva,
                sousPartenaire.getId(), ficheId);
        String email = "intranet-" + UUID.randomUUID() + "@example.test";

        User cree = portal.createExplicit(email, "Membre Intranet", "MotDePasse!1", ficheId, "ROLE_CLIENT").user();

        Appartenance a = appartenances.findByUserIdOrderById(cree.getId()).get(0);
        assertThat(a.getSocieteId()).isEqualTo(societeId);
        assertThat(a.getTenant().getId()).isEqualTo(sousPartenaire.getId());
        assertThat(cree.getTenant().getId()).isEqualTo(sousPartenaire.getId());
        // Premier membre : gestionnaire d'office ; sa session a bien une societe (page des membres utilisable).
        assertThat(mockMvc.perform(get("/espace/membres").with(user(detailsService.charger(email, null))))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        return tenants.saveAndFlush(t);
    }
}
