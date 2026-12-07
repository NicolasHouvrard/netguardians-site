package com.logicielpourtous.site.features.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.rememberme.TokenBasedRememberMeServices;
import org.springframework.test.web.servlet.MockMvc;

import com.logicielpourtous.site.config.SecurityConfig;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs.StatutCompte;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Comptes administrateurs poses par la synchronisation, sur la vraie base et la vraie chaine de securite. Tout est
 * ecrit dans une transaction annulee en fin de test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ComptesAdministrateursImplTest {

    @Autowired private ComptesAdministrateurs comptes;
    @Autowired private CustomUserDetailsService userDetailsService;
    @Autowired private AuthenticationManager authenticationManager;
    @Autowired private UserRepository userRepository;
    @Autowired private AppartenanceRepository appartenanceRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private MockMvc mockMvc;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbc;
    @PersistenceContext private EntityManager entityManager;

    /** Le code teste rattache les comptes qu'il cree au tenant du serveur : il en faut un, meme sur une base vide. */
    @BeforeEach
    void tenantDuServeur() {
        TenantsDeTest.premier(tenantRepository);
    }

    private static String email() {
        return "federe-" + UUID.randomUUID() + "@exemple.org";
    }

    private static boolean porte(CustomUserDetails d, String autorite) {
        return d.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch(autorite::equals);
    }

    /** (actif, administrateur, e-mail verifie) du compte de cette adresse. */
    private java.util.Optional<List<Boolean>> etat(String email) {
        return comptes.trouver(email).map(s -> List.of(s.actif(), s.administrateur(), s.emailVerifie()));
    }

    private Long id(String email) {
        return comptes.trouver(email).orElseThrow().userId();
    }

    private User utilisateur(String email, boolean actif, String... roles) {
        Tenant t = new Tenant();
        t.setName("T");
        t.setSchemaName("t_" + UUID.randomUUID());
        t = tenantRepository.save(t);
        User u = new User();
        u.setEmail(email);
        u.setPassword("x");
        u.setFullName("P");
        u.setActive(actif);
        u.setTenant(t);
        for (String r : roles) {
            u.getRoles().add(roleRepository.findByName(r).orElseGet(() -> roleRepository.save(new Role(r, r, "ESN"))));
        }
        return userRepository.saveAndFlush(u);
    }

    @Test
    void le_compte_cree_porte_ROLE_ADMIN() throws Exception {
        long avant = comptes.compterAdministrateursActifs();
        String email = email();

        long id = comptes.creerAdministrateurSansMotDePasse(email);

        // Chemin reel : chargement par le service de connexion.
        CustomUserDetails d = (CustomUserDetails) userDetailsService.loadUserByUsername(email);
        assertThat(porte(d, "ROLE_ADMIN")).isTrue();
        assertThat(d.hasEsnRole()).isTrue();
        assertThat(porte(d, "ROLE_ESN_USER")).isTrue();
        assertThat(d.isEnabled()).isTrue();
        assertThat(d.selectionRequise()).isFalse();
        assertThat(d.getTenant()).isNotNull();
        assertThat(d.getTenant().getSchemaName()).isNotBlank();

        // Meme structure qu'un compte administrateur local : role ROLE_ADMIN, tenant et une appartenance portant le role.
        User u = userRepository.findByEmail(email).orElseThrow();
        assertThat(u.getEmailVerifiedAt()).isNotNull();
        assertThat(u.isMustChangePassword()).isFalse();
        assertThat(u.isSsoSeulement()).isTrue();
        assertThat(u.getId()).isEqualTo(id);
        assertThat(comptes.trouverParId(id)).hasValueSatisfying(s -> {
            assertThat(s.email()).isEqualTo(email);
            assertThat(s.userId()).isEqualTo(id);
            assertThat(s.administrateur()).isTrue();
        });
        List<Appartenance> apps = appartenanceRepository.findByUserIdOrderById(u.getId());
        assertThat(apps).hasSize(1);
        assertThat(apps.get(0).getTenant().getId()).isEqualTo(u.getTenant().getId());
        assertThat(apps.get(0).getRoles()).extracting(Role::getName).containsExactly("ROLE_ADMIN");

        assertThat(etat(email)).contains(List.of(true, true, true));
        assertThat(etat("  " + email.toUpperCase() + " ")).contains(List.of(true, true, true));
        assertThat(comptes.compterAdministrateursActifs()).isEqualTo(avant + 1);

        // La vraie configuration de securite lui ouvre l'administration (session ouverte par Authelia).
        org.springframework.mock.web.MockHttpSession session = new org.springframework.mock.web.MockHttpSession();
        session.setAttribute(com.logicielpourtous.site.config.CompteUniqueLogoutHandler.COMPTE_UNIQUE, Boolean.TRUE);
        mockMvc.perform(get("/admin/apparence").with(user(d)).session(session)).andExpect(status().isOk());
    }

    @Test
    void le_compte_cree_n_a_aucun_mot_de_passe_utilisable() {
        String email = email();
        comptes.creerAdministrateurSansMotDePasse(email);

        String empreinte = userRepository.findByEmail(email).orElseThrow().getPassword();
        assertThat(empreinte).startsWith("$2");

        for (String saisie : new String[] {"", " ", "x", "password", "admin", email, "null", empreinte}) {
            assertThatThrownBy(() -> authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(email, saisie)))
                    .as("saisie %s", saisie)
                    .isInstanceOf(BadCredentialsException.class);
        }
    }

    @Test
    void accorder_puis_retirer_ne_touche_que_le_role_administrateur() {
        String email = email();
        User u = utilisateur(email, true, "ROLE_USER");
        assertThat(etat(email)).contains(List.of(true, false, true));

        comptes.accorderAdministrateur(email);
        CustomUserDetails d = (CustomUserDetails) userDetailsService.loadUserByUsername(email);
        assertThat(porte(d, "ROLE_ADMIN")).isTrue();
        assertThat(porte(d, "ROLE_USER")).isTrue();
        assertThat(etat(email)).contains(List.of(true, true, true));

        comptes.retirerAdministrateur(id(email));
        d = (CustomUserDetails) userDetailsService.loadUserByUsername(email);
        assertThat(porte(d, "ROLE_ADMIN")).isFalse();
        assertThat(porte(d, "ROLE_USER")).isTrue();
        assertThat(etat(email)).contains(List.of(true, false, true));
        // Le retrait ne restaure pas l'ancien mot de passe remplace lors de la promotion.
        User apres = userRepository.findById(u.getId()).orElseThrow();
        assertThat(apres.getPassword()).isNotEqualTo("x").startsWith("$2");
        // Le compte reste ouvert par la connexion unique seulement (aucun mot de passe local ne peut lui etre pose).
        assertThat(apres.isSsoSeulement()).isTrue();
    }

    @Test
    void la_promotion_marque_le_compte_connexion_unique_seulement() {
        String email = email();
        User u = utilisateur(email, true, "ROLE_USER");
        assertThat(u.isSsoSeulement()).isFalse();

        long id = comptes.accorderAdministrateur(email);

        assertThat(id).isEqualTo(u.getId());
        assertThat(userRepository.findById(u.getId()).orElseThrow().isSsoSeulement()).isTrue();
    }

    @Test
    void un_administrateur_par_son_appartenance_est_compte() {
        long avant = comptes.compterAdministrateursActifs();
        User u = utilisateur(email(), true, "ROLE_USER");
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(u.getTenant());
        a.getRoles().add(roleRepository.findByName("ROLE_ADMIN").orElseThrow());
        appartenanceRepository.saveAndFlush(a);

        assertThat(etat(u.getEmail())).contains(List.of(true, true, true));
        assertThat(comptes.compterAdministrateursActifs()).isEqualTo(avant + 1);
    }

    private User utilisateurAvecMotDePasse(String email, String motDePasse) {
        User u = utilisateur(email, true, "ROLE_USER");
        u.setPassword(passwordEncoder.encode(motDePasse));
        u.setResetToken("jeton-de-reinitialisation-" + UUID.randomUUID());
        u.setResetTokenExpiresAt(java.time.LocalDateTime.now().plusHours(1));
        return userRepository.saveAndFlush(u);
    }

    private void authentifier(String email, String saisie) {
        authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(email, saisie));
    }

    /** Cookie « se souvenir de moi » emis par la chaine web pour ce compte, tel qu'apres une connexion locale. */
    private jakarta.servlet.http.Cookie cookieSeSouvenir(TokenBasedRememberMeServices services, String email) {
        MockHttpServletRequest requete = new MockHttpServletRequest();
        requete.setParameter("remember-me", "true");
        MockHttpServletResponse reponse = new MockHttpServletResponse();
        UserDetails d = userDetailsService.loadUserByUsername(email);
        services.loginSuccess(requete, reponse,
                UsernamePasswordAuthenticationToken.authenticated(d, null, d.getAuthorities()));
        return reponse.getCookie("remember-me");
    }

    private boolean cookieAccepte(TokenBasedRememberMeServices services, jakarta.servlet.http.Cookie cookie) {
        MockHttpServletRequest requete = new MockHttpServletRequest();
        requete.setCookies(cookie);
        return services.autoLogin(requete, new MockHttpServletResponse()) != null;
    }

    @Test
    void la_promotion_rend_le_mot_de_passe_local_inutilisable_et_invalide_les_jetons() {
        String email = email();
        User u = utilisateurAvecMotDePasse(email, "ancien-mot-de-passe-connu");
        authentifier(email, "ancien-mot-de-passe-connu"); // utilisable avant
        TokenBasedRememberMeServices services =
                new TokenBasedRememberMeServices(SecurityConfig.CLE_REMEMBER_ME, userDetailsService);
        jakarta.servlet.http.Cookie cookie = cookieSeSouvenir(services, email);
        assertThat(cookie).isNotNull();
        assertThat(cookieAccepte(services, cookie)).isTrue();

        comptes.accorderAdministrateur(email);

        for (String saisie : new String[] {"ancien-mot-de-passe-connu", "", "x", email}) {
            assertThatThrownBy(() -> authentifier(email, saisie)).as("saisie %s", saisie)
                    .isInstanceOf(BadCredentialsException.class);
        }
        User apres = userRepository.findById(u.getId()).orElseThrow();
        assertThat(apres.getResetToken()).isNull();
        assertThat(apres.getResetTokenExpiresAt()).isNull();
        assertThat(cookieAccepte(services, cookie)).isFalse();
    }

    @Test
    void la_promotion_est_refusee_si_l_email_n_est_pas_verifie() {
        String email = email();
        User u = utilisateurAvecMotDePasse(email, "mot-de-passe-du-tiers");
        jdbc.update("UPDATE public.users SET email_verified_at = NULL WHERE id = ?", u.getId());
        entityManager.clear();
        assertThat(etat(email)).contains(List.of(true, false, false));

        assertThatThrownBy(() -> comptes.accorderAdministrateur(email)).isInstanceOf(IllegalStateException.class);

        entityManager.clear();
        assertThat(etat(email)).contains(List.of(true, false, false));
        authentifier(email, "mot-de-passe-du-tiers"); // rien n'a change
    }

    @Test
    void accorder_a_un_compte_deja_administrateur_ne_change_rien() {
        String email = email();
        User u = utilisateur(email, true, "ROLE_ADMIN");
        u.setPassword(passwordEncoder.encode("secret-du-local"));
        userRepository.saveAndFlush(u);

        comptes.accorderAdministrateur(email);

        authentifier(email, "secret-du-local");
        assertThat(etat(email)).contains(List.of(true, true, true));
    }

    @Test
    void desactiver_ne_supprime_pas_le_compte() {
        String email = email();
        comptes.creerAdministrateurSansMotDePasse(email);
        comptes.retirerAdministrateur(id(email));
        comptes.desactiver(id(email));

        assertThat(etat(email)).contains(List.of(false, false, true));
        assertThat(userDetailsService.loadUserByUsername(email).isEnabled()).isFalse();
    }

    @Test
    void reactiver_rend_le_compte_actif_et_administrateur() {
        String email = email();
        long avant = comptes.compterAdministrateursActifs();
        comptes.creerAdministrateurSansMotDePasse(email);
        comptes.retirerAdministrateur(id(email));
        comptes.desactiver(id(email));
        entityManager.flush();
        entityManager.clear();

        comptes.reactiverAdministrateur(id(email));
        entityManager.flush();
        entityManager.clear();

        assertThat(etat(email)).contains(List.of(true, true, true));
        assertThat(comptes.trouver(email).orElseThrow().ssoSeulement()).isTrue();
        assertThat(comptes.compterAdministrateursActifs()).isEqualTo(avant + 1);
        User u = userRepository.findByEmail(email).orElseThrow();
        assertThat(appartenanceRepository.findByUserIdOrderById(u.getId()).get(0).getRoles())
                .extracting(Role::getName).containsExactly("ROLE_ADMIN");
        CustomUserDetails d = (CustomUserDetails) userDetailsService.loadUserByUsername(email);
        assertThat(d.isEnabled()).isTrue();
        assertThat(porte(d, "ROLE_ADMIN")).isTrue();
    }

    @Test
    void reactiver_refuse_un_compte_ordinaire() {
        String email = email();
        utilisateur(email, false, "ROLE_USER");

        assertThatThrownBy(() -> comptes.reactiverAdministrateur(id(email)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(comptes.trouver(email).orElseThrow().actif()).isFalse();
        assertThat(comptes.trouver(email).orElseThrow().administrateur()).isFalse();
    }

    @Test
    void un_compte_inactif_administrateur_n_est_pas_compte() {
        long avant = comptes.compterAdministrateursActifs();
        utilisateur(email(), false, "ROLE_ADMIN");
        utilisateur(email(), true, "ROLE_USER");

        assertThat(comptes.compterAdministrateursActifs()).isEqualTo(avant);
    }

    @Test
    void creer_refuse_un_compte_existant() {
        String email = email();
        utilisateur(email, true, "ROLE_USER");

        assertThatThrownBy(() -> comptes.creerAdministrateurSansMotDePasse(email))
                .isInstanceOf(IllegalStateException.class);
        assertThat(etat(email)).contains(List.of(true, false, true));
        assertThat(Set.copyOf(userRepository.findAllByEmailIgnoreCase(email))).hasSize(1);
    }
}
