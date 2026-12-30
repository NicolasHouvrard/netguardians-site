package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.CreationIdentiteInvitee;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.licence.LicenceCles;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Ouverture du lien d'invitation par une personne SANS session : un mini-ecran protege (CSRF, no-store, no-referrer)
 * cree l'identite a ce moment-la seulement ; rien n'existe avant l'ouverture, et toute reponse reste uniforme.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AcceptationInvitationAnonymeTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private InvitationSocieteRepository invitations;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private CreationIdentiteInvitee creationIdentite;

    private Tenant tenant;
    private Long societe;
    private User gestionnaire;

    @BeforeEach
    void preparer() {
        TenantsDeTest.premier(tenants);
        tenant = TenantsDeTest.nouveau(tenants);
        String tva = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
        societe = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class, tva, tenant.getId());
        User g = new User();
        g.setEmail("g-" + UUID.randomUUID() + "@exemple.test");
        g.setPassword("x");
        g.setFullName("Gestionnaire");
        g.setActive(true);
        g.setTenant(tenant);
        gestionnaire = users.saveAndFlush(g);
        Appartenance a = new Appartenance();
        a.setUserId(gestionnaire.getId());
        a.setTenant(tenant);
        a.setSocieteId(societe);
        Set<Role> rs = new HashSet<>();
        rs.add(roles.findByName(ManagersService.ROLE_MANAGER)
                .orElseGet(() -> roles.save(new Role(ManagersService.ROLE_MANAGER, ManagersService.ROLE_MANAGER, "CLIENT"))));
        a.setRoles(rs);
        appartenances.saveAndFlush(a);
        when(creationIdentite.eligible(anyString())).thenReturn(true);
        when(creationIdentite.assurer(anyString(), any())).thenReturn(true);
    }

    @Test
    void unAnonymeVoitLeMiniEcranProtegeSansAucuneDonneeDeLInvitation() throws Exception {
        String mail = adresse();
        String jeton = invitation(mail, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(get("/compte/invitation/" + jeton).accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store")))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(MockMvcResultMatchers.content().string(Matchers.allOf(
                        Matchers.containsString("/continuer"), Matchers.containsString("name=\"_csrf\""),
                        Matchers.not(Matchers.containsString(mail)), Matchers.not(Matchers.containsString("Gestionnaire")))));
        verify(creationIdentite, never()).assurer(anyString(), any());
        assertThat(users.findAllByEmailIgnoreCase(mail)).isEmpty();
    }

    @Test
    void lOuvertureDuLienCreeLIdentiteEtUneSeuleFoisParFenetre() throws Exception {
        String mail = adresse();
        String jeton = invitation(mail, Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/continuer").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store")));
        mockMvc.perform(post("/compte/invitation/" + jeton + "/continuer").with(csrf())).andExpect(status().isOk());

        verify(creationIdentite, times(1)).assurer(eq(mail), eq("Invite"));
    }

    @Test
    void sansJetonCsrfLaPreparationEstRefusee() throws Exception {
        String jeton = invitation(adresse(), Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/continuer")).andExpect(status().isForbidden());

        verify(creationIdentite, never()).assurer(anyString(), any());
    }

    @Test
    void jetonInconnuExpireOuInviteurRetrogradeDonnentLeMemeQuatreCentQuatreSansCreation() throws Exception {
        String expire = invitation(adresse(), Instant.now().minus(Duration.ofMinutes(1)));
        String retrograde = invitation(adresse(), Instant.now().plus(Duration.ofDays(7)));
        appartenances.findByUserIdAndSocieteId(gestionnaire.getId(), societe).forEach(appartenances::delete);
        appartenances.flush();

        for (String jeton : new String[] { LicenceCles.generate(), "court", expire, retrograde }) {
            mockMvc.perform(get("/compte/invitation/" + jeton).accept(MediaType.TEXT_HTML))
                    .andExpect(status().isNotFound());
            mockMvc.perform(post("/compte/invitation/" + jeton + "/continuer").with(csrf()))
                    .andExpect(status().isNotFound());
        }
        verify(creationIdentite, never()).assurer(anyString(), any());
    }

    @Test
    void uneAdresseNonEligibleDonneQuatreCentQuatreSansCreation() throws Exception {
        String mail = adresse();
        String jeton = invitation(mail, Instant.now().plus(Duration.ofDays(7)));
        when(creationIdentite.eligible(mail)).thenReturn(false);

        mockMvc.perform(post("/compte/invitation/" + jeton + "/continuer").with(csrf()))
                .andExpect(status().isNotFound());
        verify(creationIdentite, never()).assurer(anyString(), any());
    }

    @Test
    void lAcceptationResteReserveAUneSessionDeLAdresseInvitee() throws Exception {
        String jeton = invitation(adresse(), Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(post("/compte/invitation/" + jeton + "/accepter").with(csrf()))
                .andExpect(MockMvcResultMatchers.redirectedUrl("/login"));
        mockMvc.perform(post("/compte/invitation/" + jeton + "/refuser").with(csrf()))
                .andExpect(MockMvcResultMatchers.redirectedUrl("/login"));
    }

    private static String adresse() {
        return "nouveau-" + UUID.randomUUID() + "@exemple.test";
    }

    private String invitation(String email, Instant expireA) {
        String jeton = LicenceCles.generate();
        InvitationSociete i = new InvitationSociete();
        i.setSocieteId(societe);
        i.setTenantId(tenant.getId());
        i.setEmail(email.toLowerCase());
        i.setNom("Invite");
        i.setRole(ManagersService.ROLE_CLIENT);
        i.setInviteParUserId(gestionnaire.getId());
        i.setJetonHash(LicenceCles.hash(jeton));
        i.setEtat(InvitationSociete.Etat.EN_ATTENTE);
        i.setCreeA(Instant.now().minus(Duration.ofMinutes(1)));
        i.setExpireA(expireA);
        invitations.saveAndFlush(i);
        return jeton;
    }
}
