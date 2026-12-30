package com.logicielpourtous.site.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Perimetre de {@link SecurityConfig#csrfCible()} sur les ecrans de gestion : chaque chemin modifiant des
 * controleurs concernes (inventaire tire du code) exige le jeton ; les lectures et l'administration ne l'exigent
 * pas. Les chemins des anciens modules retires (demandes, abonnements, materiel) tombent sous les prefixes du
 * socle et exigent donc le jeton : aucune exclusion ne subsiste.
 */
class CsrfCibleCheminsTest {

    private final RequestMatcher cible = SecurityConfig.csrfCible();

    /** Inventaire des POST/DELETE des controleurs des ecrans de gestion (identifiants remplaces par 1). */
    private static final List<String> MODIFIANTS = List.of(
            // IntraUserController
            "POST /intra/users", "POST /intra/users/1/link-customer", "POST /intra/users/1/unlink-customer",
            "POST /intra/users/1/roles", "POST /intra/users/1/toggle-active", "POST /intra/users/1/reset-password",
            "POST /intra/users/1/delete",
            // IntraRoleController
            "POST /intra/roles", "POST /intra/roles/1/delete",
            // AdminRoleController
            "POST /admin/settings/roles/add", "POST /admin/settings/roles/save", "POST /admin/settings/roles/delete/1",
            // TeamController
            "POST /intra/teams", "POST /intra/teams/1/update", "POST /intra/teams/1/delete",
            // CustomerController
            "POST /intra/customers", "POST /intra/customers/1", "POST /intra/customers/1/contacts",
            "POST /intra/customers/1/contacts/2/create-access", "POST /intra/customers/1/contacts/2/revoke-access",
            "POST /intra/customers/1/contacts/2/reset-password", "POST /intra/customers/1/contacts/2/promote",
            "POST /intra/customers/1/contacts/2/demote", "POST /intra/customers/1/contacts/2/delete",
            "POST /intra/customers/1/team/add", "POST /intra/customers/1/team/2/promote",
            "POST /intra/customers/1/team/2/demote", "POST /intra/customers/1/team/2/edit",
            "POST /intra/customers/1/team/2/delete", "POST /intra/customers/1/sites",
            "POST /intra/customers/1/sites/2/delete",
            // PublicCustomerController, ContactController, SiteController (gabarits feature/customers et feature/contacts)
            "POST /intra/customers/save", "POST /intra/customers/1/contacts/save",
            "POST /intra/customers/1/contacts/2/update", "POST /intra/customers/1/contacts/quick-save",
            "POST /intra/customers/1/sites/2/contacts/save", "POST /intra/customers/1/sites/quick-save",
            "POST /intra/customers/1/sites/save", "DELETE /intra/customers/1/sites/delete/2",
            // Suppressions passees de GET a POST
            "POST /intra/customers/delete/1", "POST /intra/customers/1/contacts/delete/2",
            "POST /intra/customers/1/sites/2/contacts/delete/3",
            // MailAccountController, MailTemplateController
            "POST /intra/mail/accounts", "POST /intra/mail/accounts/1/update", "POST /intra/mail/accounts/1/toggle",
            "POST /intra/mail/accounts/1/delete", "POST /intra/mail/templates/1/update",
            "POST /intra/mail/templates/1/reset",
            // PageEditorController, MenuEditorController, ImageManagerController
            "POST /intra/pages/new", "POST /intra/pages/1/save", "POST /intra/pages/1/set-home",
            "POST /intra/pages/1/delete", "POST /intra/menu/items", "POST /intra/menu/items/1/delete",
            "POST /intra/menu/items/1/update", "POST /intra/menu/save-order", "POST /intra/images/upload-ajax",
            "POST /intra/images/upload", "POST /intra/images/delete",
            // SiteSettingsController (IntraCompanyController deja couvert)
            "POST /intra/settings/site", "POST /intra/settings/company",
            // EspaceController, EspaceCompanyController, EspaceProfileController, EspaceTeamController
            "POST /espace/switch-client", "POST /espace/exit-client", "POST /espace/company",
            "POST /espace/company/contacts", "POST /espace/company/contacts/1/update",
            "POST /espace/company/contacts/1/delete", "POST /espace/company/sites",
            "POST /espace/company/sites/1/delete", "POST /espace/profile", "POST /espace/team/add",
            "POST /espace/team/contacts/1/update", "POST /espace/team/contacts/1/create-access",
            "POST /espace/team/contacts/1/revoke-access", "POST /espace/team/contacts/1/delete",
            "POST /espace/team/contacts/1/promote", "POST /espace/team/contacts/1/demote",
            "POST /espace/membres/1/elever", "POST /espace/membres/1/retrograder", "POST /espace/membres/1/retirer",
            // AccountController, PasswordChangeController
            "POST /mon-compte/profile", "POST /mon-compte/password", "POST /change-password",
            // Autres verbes modifiants sur les memes prefixes
            "PUT /intra/users/1", "PATCH /espace/profile", "DELETE /intra/pages/1",
            // Anciens modules retires (vague 3) : plus aucune exclusion, les prefixes du socle s'appliquent
            "POST /intra/customers/1/requests/save", "POST /intra/customers/1/requests2/add-comment",
            "POST /intra/customers/1/requests2/add-time-entry", "POST /intra/customers/1/subscriptions/save",
            "DELETE /intra/customers/1/subscriptions/delete/2",
            "POST /espace/devices");

    /** Lectures (dont retours OAuth de la messagerie) et administration. */
    private static final List<String> NON_EXIGES = List.of(
            "GET /intra/users", "GET /intra/customers/1", "GET /espace/profile", "GET /mon-compte",
            "GET /change-password", "GET /intra/mail/oauth/google/callback", "GET /intra/mail/oauth/microsoft/callback",
            "GET /intra/mail/accounts/1/auth/google", "GET /intra/mail/personal/auth/google",
            "HEAD /intra/pages", "OPTIONS /espace/team",
            "POST /admin/users", "POST /admin/menu");

    @Test
    void cheminsModifiantsDesEcransDeGestionExigentLeJeton() {
        for (String requete : MODIFIANTS) {
            assertThat(cible.matches(requete(requete))).as(requete).isTrue();
        }
    }

    @Test
    void lecturesEtAdministrationNExigentPasLeJeton() {
        for (String requete : NON_EXIGES) {
            assertThat(cible.matches(requete(requete))).as(requete).isFalse();
        }
    }

    private static MockHttpServletRequest requete(String ligne) {
        String[] parties = ligne.split(" ", 2);
        MockHttpServletRequest requete = new MockHttpServletRequest(parties[0], parties[1]);
        requete.setServletPath(parties[1]);
        return requete;
    }
}
