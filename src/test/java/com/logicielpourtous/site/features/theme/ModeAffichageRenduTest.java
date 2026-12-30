package com.logicielpourtous.site.features.theme;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

import jakarta.servlet.http.Cookie;

/** Controle du mode d'affichage (automatique, clair, sombre) dans la barre, et son script. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ModeAffichageRenduTest {

    @DynamicPropertySource
    static void proprietes(DynamicPropertyRegistry registre) {
        registre.add("app.plateforme.actif", () -> "true");
        registre.add("app.plateforme.signature-obligatoire", () -> "false");
    }

    @Autowired private MockMvc mvc;
    @Autowired private TenantRepository tenantRepository;

    private static final Pattern BOUTON = Pattern.compile("<button[^>]*data-mode-choix=\"([a-z]+)\"[^>]*>", Pattern.DOTALL);

    private static String bouton(String html, String valeur) {
        Matcher m = BOUTON.matcher(html);
        while (m.find()) {
            if (m.group(1).equals(valeur)) {
                return m.group();
            }
        }
        throw new AssertionError("bouton " + valeur + " absent");
    }

    @Test
    void connecte_voitLeChoixDeModeDansLeMenuDeCompte() throws Exception {
        String html = mvc.perform(get("/accueil").with(user(compte())).cookie(new Cookie("mode-affichage", "sombre")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(bouton(html, "auto")).contains("type=\"button\"").doesNotContain("aria-pressed=\"true\"");
        assertThat(bouton(html, "clair")).doesNotContain("aria-pressed=\"true\"");
        assertThat(bouton(html, "sombre")).contains("aria-pressed=\"true\"");
        assertThat(html).contains("Automatique").contains("Clair").contains("Sombre");
        // Le contrôle est dans le menu de compte, avant la déconnexion.
        assertThat(html.indexOf("data-mode-choix")).isLessThan(html.indexOf("Déconnexion"));
        assertThat(html).contains("/js/mode-choix.js");
    }

    @Test
    void visiteur_voitLeChoixDeModeDansLaBarrePublique() throws Exception {
        String html = mvc.perform(get("/").cookie(new Cookie("mode-affichage", "auto"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(bouton(html, "auto")).contains("aria-pressed=\"true\"");
        assertThat(bouton(html, "clair")).doesNotContain("aria-pressed=\"true\"");
        assertThat(bouton(html, "sombre")).doesNotContain("aria-pressed=\"true\"");
        assertThat(html).contains("/js/mode-choix.js");
    }

    @Test
    void sansCookie_leModeCourantVientDuServeur() throws Exception {
        String html = mvc.perform(get("/")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Matcher m = BOUTON.matcher(html);
        int presses = 0;
        while (m.find()) {
            if (m.group().contains("aria-pressed=\"true\"")) {
                presses++;
            }
        }
        assertThat(presses).isEqualTo(1);
    }

    @Test
    void lesBoutonsOntUnNomAccessible() throws Exception {
        String html = mvc.perform(get("/")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(bouton(html, "auto")).contains("aria-label=\"Mode d'affichage automatique\"")
                .containsPattern("aria-pressed=\"(true|false)\"");
        assertThat(bouton(html, "clair")).contains("aria-label=\"Mode d'affichage clair\"");
        assertThat(bouton(html, "sombre")).contains("aria-label=\"Mode d'affichage sombre\"");
    }

    @Test
    void scriptDeChoix_ecritLeCookie_neContacteLeServeurQueConnecte() throws Exception {
        String js = Files.readString(Path.of("src/main/resources/static/js/mode-choix.js"), StandardCharsets.UTF_8);
        assertThat(js).contains("mode-affichage=").contains("SameSite=Lax").contains("Max-Age=31536000")
                .contains("/mon-compte/mode").contains("socleEntetesJeton").contains("location.reload")
                .contains("meta[name=\"_csrf\"]");
        // La requête est conditionnée par la présence de la balise CSRF.
        assertThat(js.indexOf("meta[name=\"_csrf\"]")).isLessThan(js.indexOf("fetch("));
    }

    private CustomUserDetails compte() {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);
        User u = new User();
        u.setEmail("mode-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Test Mode");
        u.setActive(true);
        u.setTenant(tenant);
        u.setRoles(Set.of(new Role("USER", "USER", "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }
}
