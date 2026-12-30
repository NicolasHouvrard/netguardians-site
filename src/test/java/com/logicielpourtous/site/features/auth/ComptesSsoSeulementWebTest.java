package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Contact;
import com.logicielpourtous.site.features.customers.ContactRepository;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import com.logicielpourtous.site.features.licence.AdministrateurFedereLocalRepository;
import com.logicielpourtous.site.features.licence.LicenceClient;
import com.logicielpourtous.site.features.licence.SynchronisationAdministrateurs;
import com.logicielpourtous.site.features.mail.MailTemplateService;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Comptes ouverts seulement par la connexion unique (administrateurs federes) : aucun mot de passe local ne peut leur
 * etre pose, leur adresse ne peut pas etre changee, et un changement d'adresse d'un autre compte efface sa
 * verification. Vraie chaine web, transaction annulee en fin de test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ComptesSsoSeulementWebTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ComptesAdministrateurs comptes;
    @Autowired private UserRepository userRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private ContactRepository contactRepository;
    @Autowired private CustomUserDetailsService userDetailsService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AdministrateurFedereLocalRepository locaux;
    @PersistenceContext private EntityManager entityManager;
    @MockitoBean private MailTemplateService templateService;

    /** Le code teste rattache les comptes qu'il cree au tenant du serveur : il en faut un, meme sur une base vide. */
    @BeforeEach
    void tenantDuServeur() {
        TenantsDeTest.premier(tenantRepository);
    }

    private static String adresse() {
        return "sso-" + UUID.randomUUID() + "@exemple.org";
    }

    private User federe() {
        String email = adresse();
        long id = comptes.creerAdministrateurSansMotDePasse(email);
        return userRepository.findById(id).orElseThrow();
    }

    private User local(String motDePasse) {
        Tenant t = new Tenant();
        t.setName("T");
        t.setSchemaName("t_" + UUID.randomUUID());
        t = tenantRepository.save(t);
        User u = new User();
        u.setEmail(adresse());
        u.setPassword(passwordEncoder.encode(motDePasse));
        u.setFullName("P");
        u.setActive(true);
        u.setTenant(t);
        u.getRoles().add(roleRepository.findByName("ROLE_USER").orElseThrow());
        return userRepository.saveAndFlush(u);
    }

    private User recharger(User u) {
        entityManager.flush();
        entityManager.clear();
        return userRepository.findById(u.getId()).orElseThrow();
    }

    private Contact contactDe(User u) {
        Customer client = new Customer();
        client.setCompanyName("Client sso " + UUID.randomUUID());
        client = customerRepository.saveAndFlush(client);
        Contact c = new Contact();
        c.setFirstName("A");
        c.setLastName("B");
        c.setEmail(u.getEmail());
        c.setCustomer(client);
        c.setUserId(u.getId());
        return contactRepository.saveAndFlush(c);
    }

    private CustomUserDetails adminLocal() {
        User a = new User();
        a.setEmail(adresse());
        a.setPassword("x");
        a.setFullName("Admin");
        a.setActive(true);
        a.setRoles(Set.of(new Role("ROLE_ADMIN", "ROLE_ADMIN", "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(a));
    }

    private String modifierParIntra(Contact c, String nouvelleAdresse) throws Exception {
        return mockMvc.perform(post("/intra/customers/{c}/contacts/{ct}/update", c.getCustomer().getId(), c.getId())
                        .param("firstName", "A").param("lastName", "B").param("email", nouvelleAdresse)
                        .with(user(adminLocal())).with(csrf()))
                .andReturn().getResponse().getRedirectedUrl();
    }

    /** Ancienne route de la fiche societe : n'existe plus, renvoie le statut HTTP (404 attendu). */
    private int modifierParEspace(Contact c, String nouvelleAdresse) throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("portalViewClientId", c.getCustomer().getId());
        return mockMvc.perform(post("/espace/company/contacts/{ct}/update", c.getId())
                        .param("firstName", "A").param("lastName", "B").param("email", nouvelleAdresse)
                        .session(session).with(user(adminLocal())).with(csrf()))
                .andReturn().getResponse().getStatus();
    }

    // ---------- I3 : aucun mot de passe local ----------

    @Test
    void reinitialisation_refusee_pour_un_compte_federe_avec_la_reponse_generique() throws Exception {
        User f = federe();
        String inconnu = mockMvc.perform(post("/reset-password").param("email", adresse()).with(csrf()))
                .andReturn().getResponse().getRedirectedUrl();

        String reponse = mockMvc.perform(post("/reset-password").param("email", f.getEmail()).with(csrf()))
                .andReturn().getResponse().getRedirectedUrl();

        assertThat(reponse).isEqualTo(inconnu).isEqualTo("/reset-password?sent");
        assertThat(recharger(f).getResetToken()).isNull();
        verify(templateService, never()).render(any(), any());
    }

    @Test
    void un_jeton_de_reinitialisation_ne_pose_aucun_mot_de_passe_sur_un_compte_federe() throws Exception {
        User f = federe();
        String empreinte = f.getPassword();
        f.setResetToken("jeton-" + UUID.randomUUID());
        f.setResetTokenExpiresAt(LocalDateTime.now().plusMinutes(10));
        userRepository.saveAndFlush(f);

        mockMvc.perform(post("/reset-password/confirm").param("token", f.getResetToken())
                .param("password", "nouveau-mot-de-passe").param("passwordConfirm", "nouveau-mot-de-passe")
                .with(csrf()));

        assertThat(recharger(f).getPassword()).isEqualTo(empreinte);
    }

    @Test
    void changement_de_mot_de_passe_refuse_pour_un_compte_federe() throws Exception {
        User f = federe();
        String empreinte = f.getPassword();
        CustomUserDetails d = (CustomUserDetails) userDetailsService.loadUserByUsername(f.getEmail());
        // Session ouverte par Authelia : seule session admise pour un administrateur federe.
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(com.logicielpourtous.site.config.CompteUniqueLogoutHandler.COMPTE_UNIQUE, Boolean.TRUE);

        mockMvc.perform(post("/change-password").param("password", "nouveau-mot-de-passe")
                .param("confirmPassword", "nouveau-mot-de-passe").with(user(d)).session(session).with(csrf()));
        mockMvc.perform(post("/espace/profile").param("fullName", "Nom").param("password", "nouveau-mot-de-passe")
                .with(user(d)).session(session).with(csrf()));

        assertThat(recharger(f).getPassword()).isEqualTo(empreinte);
    }

    // ---------- I4 : changement d'adresse ----------

    @Test
    void intra_refuse_de_changer_l_adresse_d_un_compte_federe() throws Exception {
        User f = federe();
        String avant = f.getEmail();
        Contact c = contactDe(f);

        modifierParIntra(c, adresse());

        assertThat(recharger(f).getEmail()).isEqualTo(avant);
    }

    @Test
    void espace_ne_change_plus_l_adresse_d_un_compte_federe_route_absente() throws Exception {
        User f = federe();
        String avant = f.getEmail();
        Contact c = contactDe(f);

        assertThat(modifierParEspace(c, adresse())).isEqualTo(404);

        assertThat(recharger(f).getEmail()).isEqualTo(avant);
    }

    @Test
    void intra_un_changement_d_adresse_efface_la_verification() throws Exception {
        User u = local("p");
        assertThat(u.getEmailVerifiedAt()).isNotNull();
        String nouvelle = adresse();

        modifierParIntra(contactDe(u), nouvelle);

        User apres = recharger(u);
        assertThat(apres.getEmail()).isEqualTo(nouvelle);
        assertThat(apres.getEmailVerifiedAt()).isNull();
        // Une mise a jour ulterieure du compte actif ne le declare pas verifie pour autant.
        apres.setFullName("Autre");
        userRepository.saveAndFlush(apres);
        assertThat(recharger(apres).getEmailVerifiedAt()).isNull();
    }

    @Test
    void espace_ne_change_plus_l_adresse_ni_la_verification_d_un_compte_local_route_absente() throws Exception {
        User u = local("p");
        String avant = u.getEmail();

        assertThat(modifierParEspace(contactDe(u), adresse())).isEqualTo(404);

        User apres = recharger(u);
        assertThat(apres.getEmail()).isEqualTo(avant);
        assertThat(apres.getEmailVerifiedAt()).isNotNull();
    }

    @Test
    void renommer_un_compte_vers_une_adresse_federee_ne_le_promeut_pas() throws Exception {
        User tiers = local("mot-de-passe-du-tiers");
        String federee = adresse();

        modifierParIntra(contactDe(tiers), federee);
        LicenceClient client = mock(LicenceClient.class);
        when(client.lireAdministrateurs())
                .thenReturn(Optional.of(new LicenceClient.AdministrateursLus(1L, List.of(federee))));
        new SynchronisationAdministrateurs(client, comptes, locaux, TransactionOperations.withoutTransaction())
                .synchroniser();

        User apres = recharger(tiers);
        assertThat(apres.getEmail()).isEqualTo(federee);
        assertThat(apres.getRoles()).extracting(Role::getName).doesNotContain("ROLE_ADMIN");
        assertThat(passwordEncoder.matches("mot-de-passe-du-tiers", apres.getPassword())).isTrue();
        assertThat(locaux.findById(federee)).isEmpty();
    }
}
