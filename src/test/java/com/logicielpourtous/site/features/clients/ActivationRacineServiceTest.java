package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.clients.ActivationRacineService.DeclarationRacine;
import com.logicielpourtous.site.features.clients.ActivationRacineService.Issue;
import com.logicielpourtous.site.features.clients.ActivationRacineService.ResultatRacine;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.role.AdminServeur;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Activation de la société globale comme racine des partenaires. Chaque test s'exécute dans une transaction annulée
 * ensuite ; aucun tenant n'est supposé en base (le tenant public est créé au besoin) et aucun schéma n'est créé.
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = "app.role=MASTER")
class ActivationRacineServiceTest {

    @Autowired ActivationRacineService service;
    @Autowired SocieteGlobaleService globale;
    @Autowired CapaciteSocieteRepository capacites;
    @Autowired AppartenanceRepository appartenances;
    @Autowired DroitsService droits;
    @Autowired ManagersService managers;
    @Autowired ModeleDroitsPartenaireService modele;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean IdentiteContrat identite;
    @MockitoSpyBean ServerRoleProperties role;

    private Tenant tenantPublic;
    private User admin;

    @BeforeEach
    void preparer() {
        jdbc.update("DELETE FROM reglages_serveur");
        jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'GLOBALE'");
        tenantPublic = tenants.findBySchemaName("public").orElseGet(() -> {
            Tenant t = new Tenant();
            t.setName("Public de test " + UUID.randomUUID());
            t.setSchemaName("public");
            return tenants.saveAndFlush(t);
        });
        admin = utilisateur(tenantPublic);
        connecteEn(admin, tenantPublic, Set.of(AdminServeur.ROLE, "ROLE_ADMIN"));
    }

    private User utilisateur(Tenant tenant) {
        User u = new User();
        u.setEmail("admin-" + UUID.randomUUID() + "@example.test");
        u.setFullName("Admin Test");
        u.setPassword("x");
        u.setTenant(tenant);
        u.setActive(true);
        return users.saveAndFlush(u);
    }

    private void connecteEn(User u, Tenant tenant, Set<String> roles) {
        when(identite.courante()).thenReturn(new IdentiteCourante(u.getId(), roles, null, tenant.getId(), "MASTER"));
    }

    private String siren() {
        for (int n = 700000000 + (int) (Math.random() * 90000000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0) {
                return s;
            }
        }
    }

    private Long societe() {
        String siren = siren();
        return jdbc.queryForObject(
                "INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id", Long.class,
                siren, NumerosSociete.tvaFrancaise(siren));
    }

    private void capacite(Long societeId, TypeCapacite type) {
        CapaciteSociete c = new CapaciteSociete();
        c.setSocieteId(societeId);
        c.setCapacite(type);
        capacites.saveAndFlush(c);
    }

    private DeclarationRacine declaration() {
        return new DeclarationRacine(siren(), null, "Racine SAS");
    }

    private long compter(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    /** Photo de tout ce qu'une activation écrit : comparée avant/après un refus ou un second appel. */
    private List<Long> empreinte() {
        return List.of(compter("societes_identites"), compter("societe_capacites"), compter("appartenances"),
                compter("appartenances_roles"), compter("plafonds_client"), compter("reglages_manager"),
                compter("partenaires_etat"), compter("tenants"),
                compter("information_schema.schemata"));
    }

    private void assertRefuseSansEcriture(ResultatRacine r, List<Long> avant) {
        assertThat(r.issue()).isEqualTo(Issue.REFUSEE);
        assertThat(r.societeId()).isNull();
        assertThat(empreinte()).isEqualTo(avant);
    }

    @Test
    void declarerSurUnRegistreVideCreeSocieteCapacitesTenantPublicManagerEtDroits() {
        long schemas = compter("information_schema.schemata");
        long nbTenants = compter("tenants");
        DeclarationRacine d = declaration();

        ResultatRacine r = service.declarerEtActiver(d);

        assertThat(r.issue()).isEqualTo(Issue.ACTIVEE);
        Long id = r.societeId();
        assertThat(id).isNotNull();
        assertThat(jdbc.queryForObject("SELECT siren FROM societes_identites WHERE id = ?", String.class, id))
                .isEqualTo(d.siren());
        assertThat(globale.estGlobaleEtPartenaire(id)).isTrue();
        assertThat(globale.societeGlobaleId()).contains(id);
        assertThat(jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                Long.class, id)).isEqualTo(tenantPublic.getId());
        assertThat(capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.CLIENT)).isFalse();

        List<Appartenance> siennes = appartenances.findByUserIdAndSocieteId(admin.getId(), id);
        assertThat(siennes).hasSize(1);
        assertThat(siennes.get(0).getTenant().getId()).isEqualTo(tenantPublic.getId());
        assertThat(siennes.get(0).getRoles()).extracting(ro -> ro.getName())
                .contains(ManagersService.ROLE_MANAGER, ManagersService.ROLE_MANAGER_PARTENAIRE);

        assertThat(droits.autorise(admin.getId(), id, ActivationRacineService.DROIT_CREER_PARTENAIRES)).isTrue();
        for (String droit : modele.droits()) {
            assertThat(droits.autorise(admin.getId(), id, droit)).as(droit).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT etat FROM partenaires_etat WHERE societe_id = ?", String.class, id))
                .isEqualTo("ACTIF");

        // Aucun tenant ni schéma créé : la racine utilise le tenant public.
        assertThat(compter("tenants")).isEqualTo(nbTenants);
        assertThat(compter("information_schema.schemata")).isEqualTo(schemas);
    }

    @Test
    void activerUneGlobaleExistanteSansCapacitePartenaireLaCompleteSansRienRetirer() {
        Long g = societe();
        globale.designer(g);

        ResultatRacine r = service.activerRacineExistante();

        assertThat(r).isEqualTo(new ResultatRacine(Issue.ACTIVEE, g));
        assertThat(capacites.existsBySocieteIdAndCapacite(g, TypeCapacite.GLOBALE)).isTrue();
        assertThat(capacites.existsBySocieteIdAndCapacite(g, TypeCapacite.PARTENAIRE)).isTrue();
        assertThat(jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                Long.class, g)).isEqualTo(tenantPublic.getId());
        assertThat(droits.autorise(admin.getId(), g, ActivationRacineService.DROIT_CREER_PARTENAIRES)).isTrue();
    }

    @Test
    void declarerUneSocieteDejaAuRegistreEtVierge() {
        Long g = societe();
        String siren = jdbc.queryForObject("SELECT siren FROM societes_identites WHERE id = ?", String.class, g);

        ResultatRacine r = service.declarerEtActiver(new DeclarationRacine(siren, null, "Racine SAS"));

        assertThat(r).isEqualTo(new ResultatRacine(Issue.ACTIVEE, g));
        assertThat(globale.estGlobaleEtPartenaire(g)).isTrue();
    }

    @Test
    void deuxAppelsNeFontQuUnSeulEffet() {
        ResultatRacine premier = service.declarerEtActiver(declaration());
        List<Long> apres = empreinte();

        ResultatRacine second = service.activerRacineExistante();
        ResultatRacine troisieme = service.declarerEtActiver(new DeclarationRacine(
                jdbc.queryForObject("SELECT siren FROM societes_identites WHERE id = ?", String.class,
                        premier.societeId()), null, "Racine SAS"));

        assertThat(second).isEqualTo(new ResultatRacine(Issue.DEJA_ACTIVE, premier.societeId()));
        assertThat(troisieme).isEqualTo(new ResultatRacine(Issue.DEJA_ACTIVE, premier.societeId()));
        assertThat(empreinte()).isEqualTo(apres);
    }

    @Test
    void unServeurQuiNEstPasLeMaitreRefuse() {
        doReturn(ServerRole.PARTNER).when(role).getRole();
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.declarerEtActiver(declaration()), avant);
        assertRefuseSansEcriture(service.activerRacineExistante(), avant);
    }

    @Test
    void unAppelantSansLeRoleAdminServeurRefuse() {
        connecteEn(admin, tenantPublic, Set.of("ROLE_ADMIN"));
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.declarerEtActiver(declaration()), avant);
    }

    @Test
    void unAppelantSansSessionRefuse() {
        when(identite.courante()).thenThrow(new IllegalStateException("pas de session"));
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.declarerEtActiver(declaration()), avant);
    }

    @Test
    void unTenantDAdministrateurNonPublicRefuse() {
        Tenant autre = TenantsDeTest.nouveau(tenants);
        User u = utilisateur(autre);
        connecteEn(u, autre, Set.of(AdminServeur.ROLE));
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.declarerEtActiver(declaration()), avant);
    }

    @Test
    void uneSocieteAvecUnAutreTenantProprietaireRefuse() {
        Long g = societe();
        Tenant autre = TenantsDeTest.nouveau(tenants);
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", autre.getId(), g);
        capacite(g, TypeCapacite.GLOBALE);
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.activerRacineExistante(), avant);
    }

    @Test
    void uneSocieteClienteRefuse() {
        Long c = societe();
        capacite(c, TypeCapacite.CLIENT);
        String siren = jdbc.queryForObject("SELECT siren FROM societes_identites WHERE id = ?", String.class, c);
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.declarerEtActiver(new DeclarationRacine(siren, null, "Racine SAS")), avant);
        assertThat(capacites.existsBySocieteIdAndCapacite(c, TypeCapacite.GLOBALE)).isFalse();
    }

    @Test
    void uneAutreSocieteDejaGlobaleRefuse() {
        Long g = societe();
        globale.designer(g);
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.declarerEtActiver(declaration()), avant);
    }

    @Test
    void uneIdentiteInvalideRefuse() {
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.declarerEtActiver(new DeclarationRacine("123456789", null, "Racine SAS")),
                avant);
        assertRefuseSansEcriture(service.declarerEtActiver(new DeclarationRacine(null, null, "Racine SAS")), avant);
        assertRefuseSansEcriture(service.declarerEtActiver(new DeclarationRacine(siren(), null, "  ")), avant);
        assertRefuseSansEcriture(service.declarerEtActiver(null), avant);
    }

    @Test
    void sansSocieteGlobaleActiverLExistanteRefuse() {
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.activerRacineExistante(), avant);
    }

    @Test
    void unUtilisateurSansRoleNAPasLeDroitEtLeModeleDesNouveauxPartenairesNeLeContientPas() {
        Long id = service.declarerEtActiver(declaration()).societeId();
        User autre = utilisateur(tenantPublic);

        assertThat(droits.autorise(autre.getId(), id, ActivationRacineService.DROIT_CREER_PARTENAIRES)).isFalse();
        assertThat(modele.droits()).doesNotContain(ActivationRacineService.DROIT_CREER_PARTENAIRES);
    }

    @Test
    void unAdminDejaMembreSimpleDeLaGlobaleRecoitLeRoleEtLeDroitSansDoublon() {
        Long g = societe();
        globale.designer(g);
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenantPublic.getId(), g);
        User premier = utilisateur(tenantPublic);
        managers.ajouterUtilisateur(premier.getId(), g, Set.of());
        managers.ajouterUtilisateur(admin.getId(), g, Set.of());
        capacite(g, TypeCapacite.PARTENAIRE);
        assertThat(droits.autorise(admin.getId(), g, ActivationRacineService.DROIT_CREER_PARTENAIRES)).isFalse();

        ResultatRacine r = service.activerRacineExistante();

        assertThat(r).isEqualTo(new ResultatRacine(Issue.ACTIVEE, g));
        List<Appartenance> siennes = appartenances.findByUserIdAndSocieteId(admin.getId(), g);
        assertThat(siennes).hasSize(1);
        assertThat(siennes.get(0).getRoles()).extracting(ro -> ro.getName())
                .contains(ManagersService.ROLE_MANAGER_PARTENAIRE);
        assertThat(droits.autorise(admin.getId(), g, ActivationRacineService.DROIT_CREER_PARTENAIRES)).isTrue();
        List<Long> apres = empreinte();
        assertThat(service.activerRacineExistante()).isEqualTo(new ResultatRacine(Issue.DEJA_ACTIVE, g));
        assertThat(empreinte()).isEqualTo(apres);
    }

    @Test
    void unPartenaireOrdinaireRefuse() {
        Long p = societe();
        capacite(p, TypeCapacite.PARTENAIRE);
        String siren = jdbc.queryForObject("SELECT siren FROM societes_identites WHERE id = ?", String.class, p);
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.declarerEtActiver(new DeclarationRacine(siren, null, "Racine SAS")), avant);
        assertThat(capacites.existsBySocieteIdAndCapacite(p, TypeCapacite.GLOBALE)).isFalse();
    }

    @Test
    void uneSocieteAvecUnLienClientSansCapaciteClientRefuse() {
        Long c = societe();
        Long p = societe();
        capacite(p, TypeCapacite.PARTENAIRE);
        jdbc.update("INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine) VALUES (?, ?, 'PARTENAIRE')",
                c, p);
        String siren = jdbc.queryForObject("SELECT siren FROM societes_identites WHERE id = ?", String.class, c);
        List<Long> avant = empreinte();

        assertRefuseSansEcriture(service.declarerEtActiver(new DeclarationRacine(siren, null, "Racine SAS")), avant);
        assertThat(capacites.existsBySocieteIdAndCapacite(c, TypeCapacite.GLOBALE)).isFalse();
    }

    @Test
    void leFormatDuDroitEstValide() {
        assertThat(ManifestePlugin.DROIT_VALIDE.matcher(ActivationRacineService.DROIT_CREER_PARTENAIRES).matches())
                .isTrue();
    }
}
