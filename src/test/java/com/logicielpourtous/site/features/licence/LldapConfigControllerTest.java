package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.licence.ConfigurationLldap.ReglagesModifies;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Ecran de reglage de l'annuaire lldap. Adresses, identifiants et mots de passe factices ; aucun appel reseau. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class LldapConfigControllerTest {

    private static final String PAGE = "/admin/lldap-config";
    private static final String MDP = "mdp-de-test-non-reel-0123456789";
    private static final String URL = "https://annuaire.example.org:17170";

    @Autowired private MockMvc mockMvc;
    @Autowired private ConfigurationLldap config;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private jakarta.persistence.EntityManager em;
    @MockitoBean private AnnuaireLldap annuaire;

    private ListAppender<ILoggingEvent> journal;

    @BeforeEach
    void preparer() {
        config.invalider();
        journal = new ListAppender<>();
        journal.start();
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(journal);
    }

    @AfterEach
    void nettoyer() {
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(journal);
        config.invalider();
    }

    private CustomUserDetails compte(String... roles) {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User u = new User();
        u.setEmail("lldap-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Test");
        u.setActive(true);
        u.setTenant(tenant);
        u.setRoles(java.util.Arrays.stream(roles).map(r -> new Role(r, r, "ESN")).collect(Collectors.toSet()));
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }

    private CustomUserDetails adminServeur() {
        return compte("ADMIN", "ADMIN_SERVEUR");
    }

    private String logs() {
        return journal.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.joining("\n"));
    }

    private void preparerReglages() {
        config.enregistrer(new ReglagesModifies(URL, "svc-test", MDP), "test");
    }

    private String chiffre() {
        em.flush();
        return jdbc.queryForObject("SELECT service_password FROM public.reglages_lldap WHERE id = 1", String.class);
    }

    private long version() {
        return config.lireReglagesEnBase().version();
    }

    // --- GET ---

    @Test
    void la_page_affiche_adresse_et_identifiant_jamais_le_mot_de_passe_et_interdit_le_cache() throws Exception {
        preparerReglages();
        MvcResult res = mockMvc.perform(get(PAGE).with(user(adminServeur()))).andExpect(status().isOk()).andReturn();
        String corps = res.getResponse().getContentAsString();
        assertThat(corps).contains(URL).contains("svc-test").contains("data-mot-de-passe=\"defini\"")
                .doesNotContain(MDP).doesNotContain(chiffre());
        assertThat(res.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(res.getResponse().getHeader("Pragma")).isEqualTo("no-cache");
        assertThat(res.getResponse().getHeader("Expires")).isEqualTo("0");
        // Champ en ecriture seule : jamais pre-rempli, gestionnaire de mots de passe tenu a l'ecart.
        assertThat(corps).containsPattern("<input[^>]*type=\"password\"[^>]*>");
        assertThat(corps).containsPattern("<input[^>]*name=\"nouveauMotDePasse\"[^>]*autocomplete=\"new-password\"");
        assertThat(corps).doesNotContainPattern("name=\"nouveauMotDePasse\"[^>]*value=");
        // Aide : saisie du mot de passe dans la meme requete pour une premiere adresse ou un changement d'origine.
        assertThat(corps).contains("le mot de passe doit être saisi dans la même requête");
    }

    @Test
    void sans_reglage_la_page_indique_mot_de_passe_non_defini() throws Exception {
        String corps = mockMvc.perform(get(PAGE).with(user(adminServeur()))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(corps).contains("data-mot-de-passe=\"non-defini\"");
    }

    // --- POST /reglages ---

    @Test
    void enregistrement_valide_ecrit_incremente_la_version_et_redirige() throws Exception {
        long avant = version();
        MvcResult res = mockMvc.perform(post(PAGE + "/reglages").param("url", URL).param("utilisateur", "svc-test")
                .param("nouveauMotDePasse", MDP).with(user(adminServeur())).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE)).andReturn();
        assertThat(version()).isGreaterThan(avant);
        assertThat(config.lireReglagesEnBase().url()).isEqualTo(URL);
        assertThat(config.lireReglagesEnBase().motDePasseDefini()).isTrue();
        assertThat(chiffre()).isNotEqualTo(MDP);
        assertThat(res.getFlashMap().toString()).doesNotContain(MDP).doesNotContain(URL);
    }

    @Test
    void mot_de_passe_vide_laisse_le_mot_de_passe_inchange() throws Exception {
        preparerReglages();
        String avant = chiffre();
        mockMvc.perform(post(PAGE + "/reglages").param("url", URL).param("utilisateur", "autre-svc")
                .param("nouveauMotDePasse", "").with(user(adminServeur())).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(chiffre()).isEqualTo(avant);
        assertThat(config.lireReglagesEnBase().utilisateur()).isEqualTo("autre-svc");
    }

    @Test
    void aucune_modification_ne_change_pas_la_version() throws Exception {
        preparerReglages();
        long avant = version();
        mockMvc.perform(post(PAGE + "/reglages").param("url", URL).param("utilisateur", "svc-test")
                .param("nouveauMotDePasse", "").with(user(adminServeur())).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(version()).isEqualTo(avant);
    }

    @Test
    void valeur_invalide_reaffiche_la_page_avec_le_message_fixe_sans_le_mot_de_passe_saisi() throws Exception {
        long avant = version();
        String saisi = "mdp-saisi-puis-refuse-9876";
        String corps = mockMvc.perform(post(PAGE + "/reglages").param("url", "ftp://annuaire.example.org")
                .param("utilisateur", "svc-test").param("nouveauMotDePasse", saisi)
                .with(user(adminServeur())).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(corps).contains("L&#39;adresse de l&#39;annuaire doit etre une adresse absolue http ou https avec un hote.")
                .doesNotContain(saisi);
        assertThat(version()).isEqualTo(avant);
        assertThat(logs()).doesNotContain(saisi);
    }

    @Test
    void changement_d_origine_sans_mot_de_passe_affiche_le_message_fixe_tel_quel() throws Exception {
        preparerReglages();
        String corps = mockMvc.perform(post(PAGE + "/reglages").param("url", "https://autre.example.org")
                .param("utilisateur", "svc-test").param("nouveauMotDePasse", "")
                .with(user(adminServeur())).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(corps).contains("Changer l&#39;adresse de l&#39;annuaire demande de saisir de nouveau le mot de passe.");
        assertThat(config.lireReglagesEnBase().url()).isEqualTo(URL);
    }

    // --- Droits et CSRF ---

    @Test
    void sans_jeton_csrf_les_trois_post_sont_refuses_et_rien_ne_change() throws Exception {
        preparerReglages();
        long avant = version();
        CustomUserDetails admin = adminServeur();
        for (String chemin : new String[] { "/reglages", "/effacer-mot-de-passe", "/tester", "/reglages/",
                "/effacer-mot-de-passe/" }) {
            mockMvc.perform(post(PAGE + chemin).param("url", "https://x.example.org").param("nouveauMotDePasse", "x")
                    .with(user(admin))).andExpect(status().isForbidden());
        }
        assertThat(version()).isEqualTo(avant);
        assertThat(config.lireReglagesEnBase().url()).isEqualTo(URL);
        assertThat(config.lireReglagesEnBase().motDePasseDefini()).isTrue();
    }

    @Test
    void le_reaffichage_apres_echec_interdit_le_cache() throws Exception {
        MvcResult res = mockMvc.perform(post(PAGE + "/reglages").param("url", "ftp://x.example.org")
                .param("utilisateur", "svc").param("nouveauMotDePasse", "m").with(user(adminServeur())).with(csrf()))
                .andExpect(status().isOk()).andReturn();
        assertThat(res.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(res.getResponse().getHeader("Pragma")).isEqualTo("no-cache");
    }

    @Test
    void une_saisie_html_est_echappee_au_reaffichage() throws Exception {
        String piege = "\"><script>alert(1)</script>";
        String corps = mockMvc.perform(post(PAGE + "/reglages").param("url", "ftp://" + piege)
                .param("utilisateur", piege).param("nouveauMotDePasse", "m").with(user(adminServeur())).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(corps).doesNotContain("<script>alert(1)").contains("&lt;script&gt;alert(1)");
    }

    @Test
    void l_auteur_est_nettoye_avant_le_journal() throws Exception {
        CustomUserDetails admin = adminServeur();
        mockMvc.perform(post(PAGE + "/effacer-mot-de-passe").with(user(admin)).with(csrf()));
        assertThat(journal.list).filteredOn(e -> e.getFormattedMessage().contains("mot de passe de service efface"))
                .allSatisfy(e -> assertThat(e.getFormattedMessage()).doesNotContain("\n").doesNotContain("\r"));
    }

    @Test
    void hors_role_admin_tout_est_refuse() throws Exception {
        CustomUserDetails simple = compte("USER");
        mockMvc.perform(get(PAGE).with(user(simple))).andExpect(status().isForbidden());
        for (String chemin : new String[] { "/reglages", "/effacer-mot-de-passe", "/tester" }) {
            mockMvc.perform(post(PAGE + chemin).with(user(simple)).with(csrf())).andExpect(status().isForbidden());
        }
    }

    @Test
    void admin_sans_admin_serveur_ne_peut_ni_lire_ni_ecrire() throws Exception {
        preparerReglages();
        long avant = version();
        CustomUserDetails admin = compte("ADMIN");
        mockMvc.perform(get(PAGE).with(user(admin))).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/reglages").param("url", "https://x.example.org").param("nouveauMotDePasse", "x")
                .with(user(admin)).with(csrf())).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/effacer-mot-de-passe").with(user(admin)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/tester").with(user(admin)).with(csrf())).andExpect(status().isForbidden());
        assertThat(version()).isEqualTo(avant);
        assertThat(config.lireReglagesEnBase().motDePasseDefini()).isTrue();
    }

    // --- Effacer le mot de passe, tester ---

    @Test
    void effacer_le_mot_de_passe_n_efface_que_lui() throws Exception {
        preparerReglages();
        mockMvc.perform(post(PAGE + "/effacer-mot-de-passe").with(user(adminServeur())).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE));
        assertThat(config.lireReglagesEnBase().motDePasseDefini()).isFalse();
        assertThat(config.lireReglagesEnBase().url()).isEqualTo(URL);
        assertThat(config.lireReglagesEnBase().utilisateur()).isEqualTo("svc-test");
    }

    @Test
    void tester_donne_un_message_par_resultat_sans_detail_sensible() throws Exception {
        preparerReglages();
        CustomUserDetails admin = adminServeur();
        Set<String> messages = new java.util.HashSet<>();
        for (ResultatTest r : ResultatTest.values()) {
            when(annuaire.tester()).thenReturn(r);
            MvcResult res = mockMvc.perform(post(PAGE + "/tester").with(user(admin)).with(csrf()))
                    .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE)).andReturn();
            String flash = res.getFlashMap().values().toString();
            assertThat(flash).isNotBlank().doesNotContain(MDP).doesNotContain(URL).doesNotContain("svc-test");
            messages.add(flash);
        }
        assertThat(messages).hasSize(ResultatTest.values().length);
    }

    @Test
    void mot_de_passe_en_base_illisible_est_signale_sans_valeur() throws Exception {
        preparerReglages();
        em.flush();
        jdbc.update("UPDATE public.reglages_lldap SET service_password = 'texte-altere-illisible' WHERE id = 1");
        em.clear();
        config.invalider();
        String corps = mockMvc.perform(get(PAGE).with(user(adminServeur()))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(corps).contains("data-mot-de-passe=\"illisible\"").contains("à ressaisir")
                .doesNotContain("texte-altere-illisible").doesNotContain(MDP);
    }

    @Test
    void le_message_d_effacement_dit_que_l_annuaire_n_est_plus_configure_sans_environnement() throws Exception {
        preparerReglages();
        MvcResult res = mockMvc.perform(post(PAGE + "/effacer-mot-de-passe").with(user(adminServeur())).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn();
        assertThat(res.getFlashMap().get("message").toString()).contains("n'est plus configuré")
                .doesNotContain("environnement");
    }

    // --- Journal ---

    @Test
    void le_journal_ne_contient_ni_le_mot_de_passe_ni_l_adresse() throws Exception {
        mockMvc.perform(post(PAGE + "/reglages").param("url", URL).param("utilisateur", "svc-test")
                .param("nouveauMotDePasse", MDP).with(user(adminServeur())).with(csrf()))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(post(PAGE + "/effacer-mot-de-passe").with(user(adminServeur())).with(csrf()));
        String sortie = logs();
        assertThat(sortie).contains("lldap").contains("url").contains("motDePasse")
                .doesNotContain(MDP).doesNotContain(URL).doesNotContain("annuaire.example.org");
    }
}
