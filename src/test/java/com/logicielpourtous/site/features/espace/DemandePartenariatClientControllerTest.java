package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.clients.DemandePartenariat;
import com.logicielpourtous.site.features.clients.DemandePartenariatRepository;
import com.logicielpourtous.site.features.clients.DemandePartenariatService;
import com.logicielpourtous.site.features.clients.PartenaireReferentService;
import com.logicielpourtous.site.features.clients.ValidationDemandePartenariat;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.ComptesDeTest;
import com.logicielpourtous.site.support.TenantsDeTest;

/** Écran client {@code /espace/demande-partenariat} : la société vient de la session, jamais du formulaire. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DemandePartenariatClientControllerTest {

    private static final String PAGE = "/espace/demande-partenariat";
    private static final AtomicInteger COMPTEUR = new AtomicInteger(0);

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private DemandePartenariatService service;
    @Autowired private DemandePartenariatRepository demandes;
    @MockitoSpyBean private PartenaireReferentService referent;
    @MockitoBean private ValidationDemandePartenariat garde;

    private Tenant tenantPrincipal;
    private Long principal;
    private Long clientA;
    private Long clientB;

    @BeforeEach
    void preparer() {
        tenantPrincipal = TenantsDeTest.nouveau(tenants);
        principal = societe(null);
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenantPrincipal.getId(), principal);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", principal);
        clientA = societe(principal);
        clientB = societe(principal);
        doReturn(principal).when(referent).partenaireDefaut();
        doReturn(true).when(referent).principalEstDesigne();
        when(garde.verifier(any())).thenReturn(new ValidationDemandePartenariat.Validation(true, "ok"));
    }

    private String sirenNeuf() {
        for (int n = 850000000 + COMPTEUR.incrementAndGet() * 7919 + (int) (Math.random() * 100000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0
                    && jdbc.queryForObject("SELECT count(*) FROM demandes_partenariat WHERE siren = ?", Long.class, s) == 0) {
                return s;
            }
        }
    }

    /** Société; cliente du principal quand {@code partenaire} est renseigné. */
    private Long societe(Long partenaire) {
        String siren = sirenNeuf();
        Long id = jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type, proprietaire_tenant_id) "
                + "VALUES (?, ?, 'CLIENT', ?) RETURNING id", Long.class, siren, "FRT" + siren,
                partenaire == null ? null : tenantPrincipal.getId());
        if (partenaire != null) {
            jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'CLIENT')", id);
            jdbc.update("INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine) "
                    + "VALUES (?, ?, 'PARTENAIRE')", id, partenaire);
        }
        return id;
    }

    private CustomUserDetails manager(Long societeId) {
        return ComptesDeTest.compte(users, roles, appartenances, tenantPrincipal, societeId, "ROLE_GESTIONNAIRE");
    }

    @Test
    void unManagerDeposeLaDemandeDeSaSociete() throws Exception {
        mockMvc.perform(post(PAGE).with(user(manager(clientA))).with(csrf()).param("email", "contact@example.test")
                .param("nomContact", "Claire Dupont"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));
        assertThat(service.deLaSociete(clientA)).hasSize(1);
        assertThat(service.deLaSociete(clientA).get(0).getSource()).isEqualTo("CLIENT");
    }

    @Test
    void unClientNePeutPasDeposerPourUneAutreSociete() throws Exception {
        // Le formulaire désigne la société B : seule la société de la session (A) compte.
        mockMvc.perform(post(PAGE).with(user(manager(clientA))).with(csrf()).param("email", "contact@example.test")
                .param("nomContact", "Claire Dupont").param("societeId", String.valueOf(clientB))
                .param("societeDemandeuseId", String.valueOf(clientB)));
        assertThat(service.deLaSociete(clientB)).isEmpty();
        assertThat(service.deLaSociete(clientA)).hasSize(1);
    }

    @Test
    void unNonManagerNePeutPasDeposer() throws Exception {
        CustomUserDetails simple = ComptesDeTest.compte(users, roles, appartenances, tenantPrincipal, clientA,
                "ROLE_CLIENT");
        mockMvc.perform(post(PAGE).with(user(simple)).with(csrf()).param("email", "contact@example.test")
                .param("nomContact", "Claire Dupont")).andExpect(status().isForbidden());
        assertThat(service.deLaSociete(clientA)).isEmpty();
    }

    @Test
    void unCompteSansSocieteActiveRecoitUn403() throws Exception {
        CustomUserDetails sans = ComptesDeTest.compte(users, roles, appartenances, tenantPrincipal, null,
                "ROLE_GESTIONNAIRE");
        mockMvc.perform(post(PAGE).with(user(sans)).with(csrf()).param("email", "contact@example.test")
                .param("nomContact", "Claire Dupont")).andExpect(status().isForbidden());
    }

    @Test
    void sansJetonCsrfLeDepotEstRefuse() throws Exception {
        mockMvc.perform(post(PAGE).with(user(manager(clientA))).param("email", "contact@example.test")
                .param("nomContact", "Claire Dupont")).andExpect(status().isForbidden());
        assertThat(service.deLaSociete(clientA)).isEmpty();
    }

    @Test
    void unClientNeVoitQueSaDemande() throws Exception {
        service.deposerParClient(clientA, "a@example.test", "Alice Ahmed");
        service.deposerParClient(clientB, "b@example.test", "Bruno Bernard");
        String page = mockMvc.perform(get(PAGE).with(user(manager(clientA)))).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(page).contains("a@example.test").doesNotContain("b@example.test").doesNotContain("Bruno Bernard");
    }

    @Test
    void lesFormulairesSontEchappes() throws Exception {
        DemandePartenariat d = service.deposerParClient(clientA, "a@example.test", "<img src=x onerror=alert(1)>");
        service.refuser(d.getId(), "<b>non</b>", "utilisateur #1");
        String page = mockMvc.perform(get(PAGE).with(user(manager(clientA)))).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(page).doesNotContain("<img src=x").doesNotContain("<b>non</b>").contains("&lt;b&gt;non&lt;/b&gt;");
    }

    @Test
    void uneDemandeEnAttenteEmpecheUnSecondDepotAvecMessage() throws Exception {
        service.deposerParClient(clientA, "a@example.test", "Alice Ahmed");
        mockMvc.perform(post(PAGE).with(user(manager(clientA))).with(csrf()).param("email", "autre@example.test")
                .param("nomContact", "Autre")).andExpect(flash().attributeExists("errorMessage"));
        assertThat(demandes.findBySocieteDemandeuseIdOrderByCreeADesc(clientA)).hasSize(1);
    }

    @Test
    void laPageSAffichePourUnManagerSansDemande() throws Exception {
        mockMvc.perform(get(PAGE).with(user(manager(clientA)))).andExpect(status().isOk());
    }
}
