package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.support.ComptesDeTest;

/**
 * Les anciens ecrans « equipe » et « comptes » de l'espace, fondes sur les fiches clients, n'existent plus : le seul
 * chemin de gestion des personnes est « Membres ». Verifie aussi que plus aucun controleur de l'espace ne cree de
 * compte avec un mot de passe temporaire.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AnciensEcransEspaceRetiresTest {

    private static final List<String> ROLES = List.of("ADMIN", "CLIENT", "GESTIONNAIRE");

    @Autowired private MockMvc mockMvc;

    private static CustomUserDetails compte(String role) {
        User u = new User();
        u.setEmail("retire-" + role.toLowerCase() + "-" + System.nanoTime() + "@exemple.org");
        u.setPassword("x");
        u.setFullName("Compte");
        u.setActive(true);
        u.setRoles(Set.of(new Role(role)));
        return ComptesDeTest.persister(new CustomUserDetails(u));
    }

    private int statut(MockHttpServletRequestBuilder requete, String role) throws Exception {
        return mockMvc.perform(requete.with(user(compte(role))).with(csrf())).andReturn().getResponse().getStatus();
    }

    @Test
    void les_anciens_chemins_repondent_404_pour_tout_role_autorise_dans_l_espace() throws Exception {
        for (String role : ROLES) {
            assertThat(statut(get("/espace/team"), role)).as("GET /espace/team " + role).isEqualTo(404);
            assertThat(statut(post("/espace/team/add"), role)).as("POST /espace/team/add " + role).isEqualTo(404);
            assertThat(statut(post("/espace/team/contacts/1/promote"), role)).as("promote " + role).isEqualTo(404);
            assertThat(statut(get("/espace/accounts"), role)).as("GET /espace/accounts " + role).isEqualTo(404);
        }
    }

    @Test
    void les_routes_de_contacts_de_la_fiche_societe_repondent_404() throws Exception {
        for (String role : List.of("ADMIN", "GESTIONNAIRE")) {
            assertThat(statut(post("/espace/company/contacts/1/update").param("firstName", "A")
                    .param("lastName", "B"), role)).as("update " + role).isEqualTo(404);
            assertThat(statut(post("/espace/company/contacts/1/delete"), role)).as("delete " + role).isEqualTo(404);
        }
    }

    @Test
    void aucune_classe_de_l_espace_ne_depend_du_service_de_creation_de_comptes_de_portail() {
        JavaClasses classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("com.logicielpourtous.site.features.espace");
        assertThat(classes.size()).isGreaterThan(5);
        noClasses().should().dependOnClassesThat()
                .haveFullyQualifiedName("com.logicielpourtous.site.features.portal.PortalUserService")
                .check(classes);
    }

    @Test
    void la_creation_de_contact_de_la_fiche_societe_n_existe_plus() throws Exception {
        for (String role : List.of("ADMIN", "GESTIONNAIRE")) {
            int s = statut(post("/espace/company/contacts").param("firstName", "A").param("lastName", "B")
                    .param("email", "x@exemple.org"), role);
            assertThat(s).as(role).isIn(404, 405);
        }
    }

    @Test
    void le_menu_de_l_espace_ne_pointe_plus_vers_les_anciennes_pages() throws IOException {
        String nav = Files.readString(Path.of("src/main/resources/templates/espace/nav.html"));
        assertThat(nav).doesNotContain("/espace/accounts").doesNotContain("/espace/team").contains("/espace/membres");
        // Le lien Membres est aussi offert a un administrateur (connecte comme racine).
        assertThat(nav).contains("hasAnyRole('GESTIONNAIRE', 'ADMIN')");
    }
}
