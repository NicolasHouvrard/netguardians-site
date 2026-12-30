package com.logicielpourtous.site.features.mail;

import com.logicielpourtous.site.support.ComptesDeTest;
import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Raccordement OAuth des boites mail : le retour du fournisseur n'est accepte que pour une demande
 * ouverte dans la meme session, par le meme utilisateur, une seule fois, sur un compte qu'il peut gerer.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MailOAuthStateTest {

    private static final String GOOGLE_CALLBACK = "/intra/mail/oauth/google/callback";
    private static final String MS_CALLBACK = "/intra/mail/oauth/microsoft/callback";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private MailAccountRepository accountRepository;

    @MockitoBean
    private GoogleMailService googleMailService;

    @MockitoBean
    private MicrosoftMailService microsoftMailService;

    // ── Parcours nominaux ─────────────────────────────────────────────────────

    @Test
    void technicien_raccorde_son_compte_personnel() throws Exception {
        compte(MailAccount.AuthType.GOOGLE_OAUTH2, null);
        CustomUserDetails technicien = utilisateur(nouvelId(), "TECHNICIEN");
        MockHttpSession session = new MockHttpSession();

        String state = initier("/intra/mail/personal/auth/google", technicien, session);
        MvcResult retour = revenir(GOOGLE_CALLBACK, state, technicien, session);

        assertEquals("/mon-compte?tab=agenda", retour.getResponse().getRedirectedUrl());
        assertEquals("Votre agenda Google est connecté.", retour.getFlashMap().get("successMessage"));
        verify(googleMailService).exchangeCode(
                argThat(a -> technicien.getUserId().equals(a.getUserId())),
                eq("code-recu"),
                argThat(uri -> uri.endsWith(GOOGLE_CALLBACK)));
    }

    @Test
    void administrateur_raccorde_un_compte_partage_google() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.GOOGLE_OAUTH2, null);
        CustomUserDetails admin = utilisateur(nouvelId(), "ADMIN");
        MockHttpSession session = new MockHttpSession();

        String state = initier("/intra/mail/accounts/" + partage.getId() + "/auth/google", admin, session);
        MvcResult retour = revenir(GOOGLE_CALLBACK, state, admin, session);

        assertEquals("/intra/mail/accounts", retour.getResponse().getRedirectedUrl());
        assertEquals("Compte Google connecté avec succès.", retour.getFlashMap().get("successMessage"));
        verify(googleMailService).exchangeCode(
                argThat(a -> partage.getId().equals(a.getId())),
                eq("code-recu"),
                argThat(uri -> uri.endsWith(GOOGLE_CALLBACK)));
    }

    @Test
    void administrateur_raccorde_un_compte_partage_microsoft() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.MICROSOFT_OAUTH2, null);
        CustomUserDetails admin = utilisateur(nouvelId(), "ADMIN");
        MockHttpSession session = new MockHttpSession();

        String state = initier("/intra/mail/accounts/" + partage.getId() + "/auth/microsoft", admin, session);
        MvcResult retour = revenir(MS_CALLBACK, state, admin, session);

        assertEquals("/intra/mail/accounts", retour.getResponse().getRedirectedUrl());
        assertEquals("Compte Microsoft connecté avec succès.", retour.getFlashMap().get("successMessage"));
        verify(microsoftMailService).exchangeCode(
                argThat(a -> partage.getId().equals(a.getId())),
                eq("code-recu"),
                argThat(uri -> uri.endsWith(MS_CALLBACK)));
    }

    // ── Forme et conservation de la demande ───────────────────────────────────

    @Test
    void chaque_demande_recoit_un_state_aleatoire_et_la_session_reste_serialisable() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.GOOGLE_OAUTH2, null);
        CustomUserDetails admin = utilisateur(nouvelId(), "ADMIN");
        MockHttpSession session = new MockHttpSession();
        String url = "/intra/mail/accounts/" + partage.getId() + "/auth/google";

        String premier = initier(url, admin, session);
        String second = initier(url, admin, session);

        assertTrue(premier.matches("[A-Za-z0-9_-]{22,}"), "au moins 128 bits encodes : " + premier);
        assertTrue(!premier.equals(second), "deux demandes, deux valeurs");
        try (ObjectOutputStream flux = new ObjectOutputStream(new ByteArrayOutputStream())) {
            for (String nom : Collections.list(session.getAttributeNames())) {
                if (!nom.startsWith("SPRING_SECURITY") && !nom.contains("FlashMap")) {
                    flux.writeObject(session.getAttribute(nom));
                }
            }
        }
    }

    @Test
    void plusieurs_demandes_en_cours_coexistent_dans_la_limite_de_dix() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.GOOGLE_OAUTH2, null);
        CustomUserDetails admin = utilisateur(nouvelId(), "ADMIN");
        MockHttpSession session = new MockHttpSession();
        List<String> states = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            states.add(initier("/intra/mail/accounts/" + partage.getId() + "/auth/google", admin, session));
        }

        assertRefus(revenir(GOOGLE_CALLBACK, states.get(0), admin, session), "Google");
        verifyNoInteractions(googleMailService);
        for (String state : states.subList(1, 11)) {
            assertEquals("Compte Google connecté avec succès.",
                    revenir(GOOGLE_CALLBACK, state, admin, session).getFlashMap().get("successMessage"));
        }
    }

    // ── Refus ─────────────────────────────────────────────────────────────────

    @Test
    void state_egal_a_un_identifiant_de_compte_est_refuse() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.GOOGLE_OAUTH2, null);

        MvcResult retour = revenir(GOOGLE_CALLBACK, String.valueOf(partage.getId()),
                utilisateur(nouvelId(), "ADMIN"), new MockHttpSession());

        assertRefus(retour, "Google");
        verifyNoInteractions(googleMailService);
    }

    @Test
    void state_d_une_autre_session_est_refuse() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.GOOGLE_OAUTH2, null);
        CustomUserDetails admin = utilisateur(nouvelId(), "ADMIN");
        String state = initier("/intra/mail/accounts/" + partage.getId() + "/auth/google",
                admin, new MockHttpSession());

        assertRefus(revenir(GOOGLE_CALLBACK, state, admin, new MockHttpSession()), "Google");
        verifyNoInteractions(googleMailService);
    }

    @Test
    void state_ouvert_par_un_autre_utilisateur_est_refuse() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.GOOGLE_OAUTH2, null);
        MockHttpSession session = new MockHttpSession();
        String state = initier("/intra/mail/accounts/" + partage.getId() + "/auth/google",
                utilisateur(nouvelId(), "ADMIN"), session);

        assertRefus(revenir(GOOGLE_CALLBACK, state, utilisateur(nouvelId(), "ADMIN"), session), "Google");
        verifyNoInteractions(googleMailService);
    }

    @Test
    void state_ne_sert_qu_une_fois() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.GOOGLE_OAUTH2, null);
        CustomUserDetails admin = utilisateur(nouvelId(), "ADMIN");
        MockHttpSession session = new MockHttpSession();
        String state = initier("/intra/mail/accounts/" + partage.getId() + "/auth/google", admin, session);

        revenir(GOOGLE_CALLBACK, state, admin, session);
        assertRefus(revenir(GOOGLE_CALLBACK, state, admin, session), "Google");

        verify(googleMailService).exchangeCode(
                argThat(a -> partage.getId().equals(a.getId())), eq("code-recu"),
                argThat(uri -> uri.endsWith(GOOGLE_CALLBACK)));
    }

    @Test
    void non_administrateur_ne_raccorde_pas_un_compte_partage() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.GOOGLE_OAUTH2, null);
        Long id = nouvelId();
        MockHttpSession session = new MockHttpSession();
        String state = initier("/intra/mail/accounts/" + partage.getId() + "/auth/google",
                utilisateur(id, "ADMIN"), session);

        // Meme personne, qui n'a plus le role ADMIN au retour du fournisseur : renvoyee vers son agenda, pas en 403.
        assertRefus(revenir(GOOGLE_CALLBACK, state, utilisateur(id, "TECHNICIEN"), session), "Google", AGENDA);
        verifyNoInteractions(googleMailService);
    }

    @Test
    void non_administrateur_ne_raccorde_pas_le_compte_d_un_collegue() throws Exception {
        MailAccount autre = compte(MailAccount.AuthType.MICROSOFT_OAUTH2, nouvelId());
        Long id = nouvelId();
        MockHttpSession session = new MockHttpSession();
        String state = initier("/intra/mail/accounts/" + autre.getId() + "/auth/microsoft",
                utilisateur(id, "ADMIN"), session);

        assertRefus(revenir(MS_CALLBACK, state, utilisateur(id, "TECHNICIEN"), session), "Microsoft", AGENDA);
        verifyNoInteractions(microsoftMailService);
    }

    @Test
    void microsoft_refuse_un_state_egal_a_un_identifiant_de_compte() throws Exception {
        MailAccount partage = compte(MailAccount.AuthType.MICROSOFT_OAUTH2, null);

        MvcResult retour = revenir(MS_CALLBACK, String.valueOf(partage.getId()),
                utilisateur(nouvelId(), "ADMIN"), new MockHttpSession());

        assertRefus(retour, "Microsoft");
        verifyNoInteractions(microsoftMailService);
    }

    @Test
    void demande_expiree_d_un_non_administrateur_revient_sur_son_agenda() throws Exception {
        MailAccount perso = compte(MailAccount.AuthType.GOOGLE_OAUTH2, nouvelId());
        CustomUserDetails technicien = utilisateur(perso.getUserId(), "TECHNICIEN");
        String state = initier("/intra/mail/personal/auth/google", technicien, new MockHttpSession());

        // Nouvelle session (demande perdue) : refus, mais sur une page que le compte peut ouvrir.
        assertRefus(revenir(GOOGLE_CALLBACK, state, technicien, new MockHttpSession()), "Google", AGENDA);
        verifyNoInteractions(googleMailService);
    }

    @Test
    void refus_du_fournisseur_pour_un_non_administrateur_revient_sur_son_agenda() throws Exception {
        CustomUserDetails technicien = utilisateur(nouvelId(), "TECHNICIEN");
        for (String callback : List.of(GOOGLE_CALLBACK, MS_CALLBACK)) {
            MvcResult retour = mockMvc.perform(get(callback).param("error", "access_denied")
                    .with(user(technicien)).session(new MockHttpSession())).andReturn();
            assertEquals(AGENDA, retour.getResponse().getRedirectedUrl(), callback);
        }
        CustomUserDetails admin = utilisateur(nouvelId(), "ADMIN");
        MvcResult retour = mockMvc.perform(get(GOOGLE_CALLBACK).param("error", "access_denied")
                .with(user(admin)).session(new MockHttpSession())).andReturn();
        assertEquals("/intra/mail/accounts", retour.getResponse().getRedirectedUrl());
    }

    // ── Outils ────────────────────────────────────────────────────────────────

    private static final String AGENDA = "/mon-compte?tab=agenda";

    private String initier(String url, CustomUserDetails appelant, MockHttpSession session) throws Exception {
        String redirection = mockMvc.perform(get(url).with(user(appelant)).session(session))
                .andReturn().getResponse().getRedirectedUrl();
        return UriComponentsBuilder.fromUriString(redirection).build().getQueryParams().getFirst("state");
    }

    private MvcResult revenir(String callback, String state, CustomUserDetails appelant,
                              MockHttpSession session) throws Exception {
        return mockMvc.perform(get(callback).param("code", "code-recu").param("state", state)
                        .with(user(appelant)).session(session))
                .andReturn();
    }

    private void assertRefus(MvcResult retour, String fournisseur) {
        assertRefus(retour, fournisseur, "/intra/mail/accounts");
    }

    private void assertRefus(MvcResult retour, String fournisseur, String retourAttendu) {
        assertEquals(retourAttendu, retour.getResponse().getRedirectedUrl());
        assertEquals("Réponse " + fournisseur + " invalide.", retour.getFlashMap().get("errorMessage"));
    }

    private MailAccount compte(MailAccount.AuthType type, Long proprietaire) {
        MailAccount compte = new MailAccount();
        compte.setName("Boite " + UUID.randomUUID());
        compte.setAuthType(type);
        compte.setUsername("boite@example.test");
        compte.setClientId("client-de-test");
        compte.setClientSecret("secret-de-test");
        compte.setUserId(proprietaire);
        return accountRepository.saveAndFlush(compte);
    }

    private static Long nouvelId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, 2_000_000_000L);
    }

    private CustomUserDetails utilisateur(Long id, String role) {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);

        User user = new User();
        ReflectionTestUtils.setField(user, "id", id);
        user.setEmail("oauth-mail-" + UUID.randomUUID() + "@example.test");
        user.setPassword("test");
        user.setFullName("Utilisateur de test");
        user.setActive(true);
        user.setTenant(tenant);
        user.setRoles(Set.of(new Role(role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(user));
    }
}
