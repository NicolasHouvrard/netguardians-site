package com.logicielpourtous.site.features.espace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.clients.DroitsService;
import com.logicielpourtous.site.features.clients.ManagersService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Parcours de bout en bout de la gestion des membres, SANS identite simulee : chaque requete recharge le compte comme a
 * la connexion (session -> CustomUserDetails -> IdentiteContratImpl reels). Aucun tenant n'est suppose en base : tous
 * sont crees ici, dans la transaction du test (annulee ensuite).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MembresSocieteBoutEnBoutTest {

    private static final String GESTIONNAIRE = ManagersService.ROLE_MANAGER;
    private static final String CLIENT = ManagersService.ROLE_CLIENT;
    private static final String DROIT = "membres.test.droit";

    @Autowired private MockMvc mockMvc;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomUserDetailsService detailsService;
    @Autowired private DroitsService droits;

    private Tenant tenant;

    @BeforeEach
    void preparer() {
        tenant = tenant();
    }

    @Test
    void parcoursDUneSocieteEtIsolationDUneAutre() throws Exception {
        Long societeA = societe(tenant);
        Long societeB = societe(tenant);
        droits.fixerPlafond(societeA, Set.of(DROIT));
        droits.accorderAuRole(societeA, GESTIONNAIRE, Set.of(DROIT));

        User g = creerUser("g", "Gaspard", tenant, GESTIONNAIRE);
        Appartenance ag = appartenance(g, tenant, societeA, GESTIONNAIRE);
        User c = creerUser("c", "Colette", tenant, CLIENT);
        Appartenance ac = appartenance(c, tenant, societeA, CLIENT);
        User gb = creerUser("b", "Berthe", tenant, GESTIONNAIRE);
        Appartenance agb = appartenance(gb, tenant, societeB, GESTIONNAIRE);

        // Depart : seul le gestionnaire a le droit accorde au role gestionnaire.
        assertThat(droits.autorise(g.getId(), societeA, DROIT)).isTrue();
        assertThat(droits.autorise(c.getId(), societeA, DROIT)).isFalse();

        // Le collaborateur ne voit ni ne modifie rien.
        assertThat(statut(c).getStatus()).isEqualTo(403);
        assertThat(mockMvc.perform(post("/espace/membres/" + ac.getId() + "/elever").with(csrf())
                .with(user(charge(c)))).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(estGestionnaire(ac)).isFalse();

        // B ne voit rien de A et ne peut rien y faire.
        String pageB = page(gb);
        assertThat(pageB).contains("Berthe").doesNotContain("Gaspard").doesNotContain("Colette");
        assertThat(agir(gb, ac, "elever").getFlashMap().get("errorMessage")).isNotNull();
        assertThat(agir(gb, ag, "retirer").getFlashMap().get("errorMessage")).isNotNull();
        assertThat(estGestionnaire(ac)).isFalse();
        assertThat(appartenances.findById(ag.getId())).isPresent();
        assertThat(estGestionnaire(agb)).isTrue();

        // Le gestionnaire de A voit ses deux membres, pas ceux de B.
        assertThat(page(g)).contains("Gaspard").contains("Colette").doesNotContain("Berthe");

        // Elevation : le droit suit le role.
        assertThat(agir(g, ac, "elever").getFlashMap().get("successMessage")).isNotNull();
        assertThat(estGestionnaire(ac)).isTrue();
        assertThat(droits.autorise(c.getId(), societeA, DROIT)).isTrue();
        assertThat(statut(c).getStatus()).isEqualTo(200);

        // Retrogradation du premier gestionnaire (il en reste un) : il perd le droit et la page.
        assertThat(agir(c, ag, "retrograder").getFlashMap().get("successMessage")).isNotNull();
        assertThat(estGestionnaire(ag)).isFalse();
        assertThat(droits.autorise(g.getId(), societeA, DROIT)).isFalse();
        assertThat(statut(g).getStatus()).isEqualTo(403);

        // Le dernier gestionnaire ne peut ni se retrograder ni se retirer.
        assertThat(agir(c, ac, "retrograder").getFlashMap().get("errorMessage")).isNotNull();
        assertThat(agir(c, ac, "retirer").getFlashMap().get("errorMessage")).isNotNull();
        assertThat(estGestionnaire(ac)).isTrue();
        assertThat(droits.autorise(c.getId(), societeA, DROIT)).isTrue();

        // Retrait d'un collaborateur : l'appartenance disparait, le compte reste en base.
        assertThat(agir(c, ag, "retirer").getFlashMap().get("successMessage")).isNotNull();
        assertThat(appartenances.findById(ag.getId())).isEmpty();
        assertThat(users.findById(g.getId())).isPresent();
        assertThat(droits.autorise(g.getId(), societeA, DROIT)).isFalse();
        assertThat(page(c)).doesNotContain("Gaspard");
    }

    @Test
    void racineDeuxAppartenancesDistinguees() throws Exception {
        Tenant partenaire = tenant();
        Long racine = societe(tenant);
        droits.fixerPlafond(racine, Set.of(DROIT));
        droits.accorderAuRole(racine, GESTIONNAIRE, Set.of(DROIT));

        User g = creerUser("g", "Gaspard", tenant, GESTIONNAIRE);
        Appartenance gGlobale = appartenance(g, tenant, racine, GESTIONNAIRE);
        Appartenance gPartenaire = appartenance(g, partenaire, racine, GESTIONNAIRE);
        User c = creerUser("c", "Colette", tenant, CLIENT);
        Appartenance cGlobale = appartenance(c, tenant, racine, CLIENT);
        Appartenance cPartenaire = appartenance(c, partenaire, racine, CLIENT);
        User v = creerUser("v", "VoisinPartenaire", partenaire, CLIENT);
        Appartenance vPartenaire = appartenance(v, partenaire, racine, CLIENT);

        // Session sur l'appartenance globale : on ne voit que les membres du tenant global.
        assertThat(page(g, gGlobale)).contains("Colette").doesNotContain("VoisinPartenaire");
        // L'appartenance partenaire d'un autre tenant n'est pas atteignable depuis ce tenant.
        assertThat(agir(g, gGlobale, vPartenaire, "elever").getFlashMap().get("errorMessage")).isNotNull();
        assertThat(estGestionnaire(vPartenaire)).isFalse();

        // Elever dans le tenant global ne change pas l'appartenance partenaire de la meme personne.
        assertThat(agir(g, gGlobale, cGlobale, "elever").getFlashMap().get("successMessage")).isNotNull();
        assertThat(estGestionnaire(cGlobale)).isTrue();
        assertThat(estGestionnaire(cPartenaire)).isFalse();

        // Session sur l'appartenance partenaire : seuls les membres de ce tenant sont visibles.
        assertThat(page(g, gPartenaire)).contains("VoisinPartenaire").contains("Colette");
        assertThat(agir(g, gPartenaire, vPartenaire, "elever").getFlashMap().get("successMessage")).isNotNull();
        assertThat(estGestionnaire(vPartenaire)).isTrue();
        assertThat(estGestionnaire(cPartenaire)).isFalse();

        // Retrait cote partenaire : seule l'appartenance partenaire disparait, la globale et le compte restent.
        assertThat(agir(g, gPartenaire, cPartenaire, "retirer").getFlashMap().get("successMessage")).isNotNull();
        assertThat(appartenances.findById(cPartenaire.getId())).isEmpty();
        assertThat(appartenances.findById(cGlobale.getId())).isPresent();
        assertThat(users.findById(c.getId())).isPresent();
        assertThat(droits.autorise(c.getId(), racine, DROIT)).isTrue();
    }

    // ---- aides ----

    private MockHttpServletResponse statut(User u) throws Exception {
        return mockMvc.perform(get("/espace/membres").with(user(charge(u)))).andReturn().getResponse();
    }

    private String page(User u) throws Exception {
        MockHttpServletResponse r = statut(u);
        assertThat(r.getStatus()).isEqualTo(200);
        return r.getContentAsString();
    }

    private String page(User u, Appartenance active) throws Exception {
        MockHttpServletResponse r = mockMvc.perform(get("/espace/membres").with(user(charge(u, active)))).andReturn()
                .getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return r.getContentAsString();
    }

    private Resultat agir(User auteur, Appartenance cible, String action) throws Exception {
        return resultat(post("/espace/membres/" + cible.getId() + "/" + action).with(csrf()).with(user(charge(auteur))));
    }

    private Resultat agir(User auteur, Appartenance active, Appartenance cible, String action) throws Exception {
        return resultat(post("/espace/membres/" + cible.getId() + "/" + action).with(csrf())
                .with(user(charge(auteur, active))));
    }

    private Resultat resultat(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req)
            throws Exception {
        var r = mockMvc.perform(req).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(302);
        return new Resultat(r.getFlashMap());
    }

    private record Resultat(org.springframework.web.servlet.FlashMap flashMap) {
        org.springframework.web.servlet.FlashMap getFlashMap() {
            return flashMap;
        }
    }

    private boolean estGestionnaire(Appartenance a) {
        return appartenances.findById(a.getId()).orElseThrow().getRoles().stream()
                .anyMatch(r -> GESTIONNAIRE.equals(r.getName()));
    }

    private UserDetails charge(User u) {
        return detailsService.charger(u.getEmail(), null);
    }

    private UserDetails charge(User u, Appartenance active) {
        return detailsService.charger(u.getEmail(), active.getId());
    }

    private Appartenance appartenance(User u, Tenant t, Long societeId, String... noms) {
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(t);
        a.setSocieteId(societeId);
        Set<Role> rs = new HashSet<>();
        for (String n : noms) {
            rs.add(role(n));
        }
        a.setRoles(rs);
        return appartenances.saveAndFlush(a);
    }

    private Role role(String nom) {
        return roles.findByName(nom).orElseGet(() -> roles.save(new Role(nom, nom, "CLIENT")));
    }

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        return tenants.save(t);
    }

    private Long societe(Tenant proprietaire) {
        String tva = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
        return jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class, tva, proprietaire.getId());
    }

    private User creerUser(String prefixe, String nom, Tenant t, String... rolesFiche) {
        User u = new User();
        u.setEmail(prefixe + "-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName(nom);
        u.setActive(true);
        u.setTenant(t);
        for (String r : rolesFiche) {
            u.getRoles().add(role(r));
        }
        return users.saveAndFlush(u);
    }
}
