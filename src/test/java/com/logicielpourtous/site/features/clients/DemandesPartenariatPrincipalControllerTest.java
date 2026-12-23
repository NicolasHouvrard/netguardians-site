package com.logicielpourtous.site.features.clients;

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
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.ComptesDeTest;
import com.logicielpourtous.site.support.TenantsDeTest;

/** Écran {@code /intra/demandes-partenariat} : réservé à l'admin principal, auteur issu de la session, CSRF actif. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DemandesPartenariatPrincipalControllerTest {

    private static final String PAGE = "/intra/demandes-partenariat";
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
    private Long autreSociete;

    @BeforeEach
    void preparer() {
        tenantPrincipal = TenantsDeTest.nouveau(tenants);
        principal = societe();
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenantPrincipal.getId(), principal);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", principal);
        autreSociete = societe();
        doReturn(principal).when(referent).partenaireDefaut();
        doReturn(true).when(referent).principalEstDesigne();
        when(garde.verifier(any())).thenReturn(new ValidationDemandePartenariat.Validation(true, "ok"));
    }

    private String sirenNeuf() {
        for (int n = 840000000 + COMPTEUR.incrementAndGet() * 7919 + (int) (Math.random() * 100000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0
                    && jdbc.queryForObject("SELECT count(*) FROM demandes_partenariat WHERE siren = ?", Long.class, s) == 0) {
                return s;
            }
        }
    }

    private Long societe() {
        String siren = sirenNeuf();
        return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id",
                Long.class, siren, "FRT" + siren);
    }

    /** Admin sans société active : admin du partenaire principal. */
    private CustomUserDetails adminPrincipal() {
        return ComptesDeTest.compte(users, roles, appartenances, tenantPrincipal, null, "ROLE_ADMIN");
    }

    /** Admin d'une autre société que le partenaire principal. */
    private CustomUserDetails adminNonPrincipal() {
        return ComptesDeTest.compte(users, roles, appartenances, tenantPrincipal, autreSociete, "ROLE_ADMIN");
    }

    private DemandePartenariat demandeEnAttente(String raison) {
        DemandePartenariat d = service.saisirParPrincipal(sirenNeuf(), raison,
                "demande-" + COMPTEUR.incrementAndGet() + "@example.test", "Alice Martin");
        return d;
    }

    @Test
    void unAdminNonPrincipalRecoitUn403() throws Exception {
        DemandePartenariat d = demandeEnAttente("Société A");
        CustomUserDetails admin = adminNonPrincipal();
        mockMvc.perform(get(PAGE).with(user(admin))).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).with(user(admin)).with(csrf()).param("siren", sirenNeuf())
                .param("raisonSociale", "X").param("email", "x@example.test").param("nom", "X"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/accepter").with(user(admin)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(admin)).with(csrf()).param("motif", "non"))
                .andExpect(status().isForbidden());
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo("EN_ATTENTE");
    }

    private CustomUserDetails gestionnairePrincipal(Long societeActive) {
        return ComptesDeTest.compte(users, roles, appartenances, tenantPrincipal, societeActive,
                "ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
    }

    @Test
    void unGestionnairePrincipalDansLaSocietePrincipalVoitEtDecide() throws Exception {
        DemandePartenariat d = demandeEnAttente("Société Gestion");
        CustomUserDetails g = gestionnairePrincipal(principal);
        mockMvc.perform(get(PAGE).with(user(g))).andExpect(status().isOk());
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(g)).with(csrf()).param("motif", "non"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE));
        DemandePartenariat refusee = demandes.findById(d.getId()).orElseThrow();
        assertThat(refusee.getStatut()).isEqualTo("REFUSEE");
        assertThat(refusee.getTranchePar()).isEqualTo("utilisateur #" + g.getUserId());
        mockMvc.perform(post(PAGE).with(user(g)).with(csrf()).param("siren", sirenNeuf())
                .param("raisonSociale", "Saisie").param("email", "saisie@example.test").param("nom", "S"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("successMessage"));
    }

    @Test
    void unPorteurDuRoleDansUneAutreSocieteRecoitUn403() throws Exception {
        DemandePartenariat d = demandeEnAttente("Société Autre");
        CustomUserDetails g = gestionnairePrincipal(autreSociete);
        mockMvc.perform(get(PAGE).with(user(g))).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/accepter").with(user(g)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(g)).with(csrf()).param("motif", "non"))
                .andExpect(status().isForbidden());
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo("EN_ATTENTE");
    }

    @Test
    void unPorteurDuRoleSansSocieteActiveRecoitUn403() throws Exception {
        CustomUserDetails g = gestionnairePrincipal(null);
        mockMvc.perform(get(PAGE).with(user(g))).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).with(user(g)).with(csrf()).param("siren", sirenNeuf())
                .param("raisonSociale", "X").param("email", "x@example.test").param("nom", "X"))
                .andExpect(status().isForbidden());
    }

    @Test
    void sansJetonCsrfUnGestionnairePrincipalEstRefuse() throws Exception {
        DemandePartenariat d = demandeEnAttente("Société Csrf");
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(gestionnairePrincipal(principal)))
                .param("motif", "non")).andExpect(status().isForbidden());
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo("EN_ATTENTE");
    }

    @Test
    void unCompteSansRoleAdminRecoitUn403() throws Exception {
        CustomUserDetails gestionnaire = ComptesDeTest.compte(users, roles, appartenances, tenantPrincipal, autreSociete,
                "ROLE_GESTIONNAIRE");
        mockMvc.perform(get(PAGE).with(user(gestionnaire))).andExpect(status().isForbidden());
    }

    @Test
    void sansJetonCsrfLesPostSontRefuses() throws Exception {
        DemandePartenariat d = demandeEnAttente("Société B");
        CustomUserDetails admin = adminPrincipal();
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(admin)).param("motif", "non"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/accepter").with(user(admin))).andExpect(status().isForbidden());
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo("EN_ATTENTE");
    }

    @Test
    void l_admin_principal_voit_accepte_et_refuse() throws Exception {
        CustomUserDetails admin = adminPrincipal();
        DemandePartenariat aAccepter = demandeEnAttente("Société à accepter");
        DemandePartenariat aRefuser = demandeEnAttente("Société à refuser");

        String page = mockMvc.perform(get(PAGE).with(user(admin))).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(page).contains("Société à accepter").contains("Société à refuser");

        mockMvc.perform(post(PAGE + "/" + aRefuser.getId() + "/refuser").with(user(admin)).with(csrf())
                .param("motif", "Dossier incomplet"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));
        DemandePartenariat refusee = demandes.findById(aRefuser.getId()).orElseThrow();
        assertThat(refusee.getStatut()).isEqualTo("REFUSEE");
        assertThat(refusee.getMotifRefus()).isEqualTo("Dossier incomplet");

        mockMvc.perform(post(PAGE + "/" + aAccepter.getId() + "/accepter").with(user(admin)).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));
        DemandePartenariat acceptee = demandes.findById(aAccepter.getId()).orElseThrow();
        assertThat(acceptee.getStatut()).isEqualTo("ACCEPTEE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class,
                acceptee.getSiren())).isEqualTo(1L);
    }

    @Test
    void lAuteurVientDeLaSessionEtJamaisDuFormulaire() throws Exception {
        CustomUserDetails admin = adminPrincipal();
        DemandePartenariat d = demandeEnAttente("Société C");
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(admin)).with(csrf())
                .param("motif", "Non").param("auteur", "usurpateur").param("tranchePar", "usurpateur"));
        assertThat(demandes.findById(d.getId()).orElseThrow().getTranchePar())
                .isEqualTo("utilisateur #" + admin.getUserId());
    }

    @Test
    void lAdminPrincipalSaisitUneDemande() throws Exception {
        String siren = sirenNeuf();
        mockMvc.perform(post(PAGE).with(user(adminPrincipal())).with(csrf()).param("siren", siren)
                .param("raisonSociale", "Nouvelle Société").param("email", "nouvelle@example.test")
                .param("nom", "Bob Durand"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attributeExists("successMessage"));
        assertThat(service.enAttente()).anyMatch(d -> siren.equals(d.getSiren()) && "PRINCIPAL".equals(d.getSource()));
    }

    @Test
    void uneSaisieInvalideDonneUnMessageEtNEcritRien() throws Exception {
        long avant = demandes.count();
        mockMvc.perform(post(PAGE).with(user(adminPrincipal())).with(csrf()).param("siren", "123")
                .param("raisonSociale", "X").param("email", "x@example.test").param("nom", "X"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));
        assertThat(demandes.count()).isEqualTo(avant);
    }

    @Test
    void unMotifTropLongEstRefuse() throws Exception {
        CustomUserDetails admin = adminPrincipal();
        DemandePartenariat d = demandeEnAttente("Société D");
        mockMvc.perform(post(PAGE + "/" + d.getId() + "/refuser").with(user(admin)).with(csrf())
                .param("motif", "m".repeat(1001)))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo("EN_ATTENTE");
    }

    @Test
    void lesFormulairesSontEchappes() throws Exception {
        demandeEnAttente("<script>alert('x')</script>");
        String page = mockMvc.perform(get(PAGE).with(user(adminPrincipal()))).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(page).doesNotContain("<script>alert('x')</script>").contains("&lt;script&gt;");
    }

    @Test
    void uneDemandeInconnueNePlantePas() throws Exception {
        mockMvc.perform(post(PAGE + "/999999999/accepter").with(user(adminPrincipal())).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));
    }

    @Test
    void latuileApparaitSeulementPourLAdminPrincipal() throws Exception {
        String hrefTuile = "href=\"/intra/demandes-partenariat\"";
        String pagePrincipal = mockMvc.perform(get("/accueil").with(user(adminPrincipal()))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(pagePrincipal).contains(hrefTuile);
        String pageAutre = mockMvc.perform(get("/accueil").with(user(adminNonPrincipal()))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(pageAutre).doesNotContain(hrefTuile);
    }
}
