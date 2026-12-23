package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.licence.ReglageServeurRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/** Premier enrôlement : création du partenaire principal. Sans transaction de test (écritures réelles, nettoyées ensuite). */
@SpringBootTest
@AutoConfigureMockMvc
class CreationPartenairePrincipalServiceTest {

    @Autowired private CreationPartenaireService creation;
    @Autowired private SocieteIdentiteRepository registre;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private LienClientRepository liens;
    @Autowired private ReglageServeurRepository reglages;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mockMvc;
    @Autowired private com.logicielpourtous.site.features.auth.CustomUserDetailsService chargeur;
    @MockitoSpyBean private PremierManagerService premierManager;

    private CreationPartenairePrincipalService service;
    private final List<String> sirens = new ArrayList<>();
    private final List<String> emails = new ArrayList<>();
    private final List<Long> tenantsCrees = new ArrayList<>();

    @BeforeEach
    void preparer() {
        ServerRoleProperties role = new ServerRoleProperties();
        role.setRole("PARTNER");
        service = new CreationPartenairePrincipalService(creation, registre, capacites, role);
        jdbc.update("DELETE FROM reglages_serveur");
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("DELETE FROM reglages_serveur");
        for (String email : emails) {
            jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN "
                    + "(SELECT a.id FROM appartenances a JOIN users u ON u.id = a.user_id WHERE u.email = ?)", email);
            jdbc.update("DELETE FROM appartenances WHERE user_id IN (SELECT id FROM users WHERE email = ?)", email);
            jdbc.update("DELETE FROM users_roles WHERE user_id IN (SELECT id FROM users WHERE email = ?)", email);
            jdbc.update("DELETE FROM users WHERE email = ?", email);
        }
        TenantsDeTest.supprimer(jdbc, tenantsCrees);
        for (String siren : sirens) {
            for (Long id : jdbc.queryForList("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren)) {
                Long tenant = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                        Long.class, id);
                jdbc.update("DELETE FROM reglages_manager WHERE client_societe_id = ?", id);
                jdbc.update("DELETE FROM plafonds_client WHERE client_societe_id = ?", id);
                jdbc.update("DELETE FROM partenaires_etat WHERE societe_id = ?", id);
                jdbc.update("DELETE FROM societe_capacites WHERE societe_id = ?", id);
                jdbc.update("DELETE FROM appartenances WHERE societe_id = ?", id);
                jdbc.update("DELETE FROM societes_identites WHERE id = ?", id);
                if (tenant != null) {
                    String schema = jdbc.queryForObject("SELECT schema_name FROM tenants WHERE id = ?", String.class,
                            tenant);
                    jdbc.update("DELETE FROM tenants WHERE id = ?", tenant);
                    jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
                }
            }
        }
    }

    private String siren() {
        for (int n = 730000000 + (int) (Math.random() * 60000000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0) {
                sirens.add(s);
                return s;
            }
        }
    }

    private String email() {
        String e = "principal-" + UUID.randomUUID() + "@example.test";
        emails.add(e);
        return e;
    }

    private long compter(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private long schemas() {
        return jdbc.queryForObject("SELECT count(*) FROM information_schema.schemata WHERE schema_name LIKE 'p\\_%'",
                Long.class);
    }

    private long societesDeSiren(String siren) {
        return jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, siren);
    }

    @Test
    void creeSocieteTenantEtPremierManagerEnUneTransaction() {
        String siren = siren();
        String email = email();

        CreationPartenairePrincipalService.Resultat r = service.creerSiAbsent(siren, "Maison Principale SARL", email);

        assertThat(r).isEqualTo(CreationPartenairePrincipalService.Resultat.CREE);
        Long id = jdbc.queryForObject("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren);
        assertThat(jdbc.queryForObject("SELECT type FROM societes_identites WHERE id = ?", String.class, id))
                .isEqualTo("PARTENAIRE");
        assertThat(capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.PARTENAIRE)).isTrue();
        Long tenant = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                Long.class, id);
        assertThat(tenant).isNotNull();
        String schema = jdbc.queryForObject("SELECT schema_name FROM tenants WHERE id = ?", String.class, tenant);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.schemata WHERE schema_name = ?",
                Long.class, schema)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ? AND active = true", Long.class,
                email)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances a JOIN users u ON u.id = a.user_id "
                + "WHERE u.email = ? AND a.societe_id = ?", Long.class, email, id)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT full_name FROM users WHERE email = ?", String.class, email))
                .isEqualTo(email.substring(0, email.indexOf('@')));
    }

    @Test
    void rejoueNeCreeRien() {
        String siren = siren();
        String email = email();
        assertThat(service.creerSiAbsent(siren, "Maison Rejeu SARL", email))
                .isEqualTo(CreationPartenairePrincipalService.Resultat.CREE);
        long tenants = compter("tenants");
        long societes = compter("societes_identites");
        long utilisateurs = compter("users");
        long schemas = schemas();

        assertThat(service.creerSiAbsent(siren, "Maison Rejeu SARL", email))
                .isEqualTo(CreationPartenairePrincipalService.Resultat.DEJA_PRESENT);

        assertThat(compter("tenants")).isEqualTo(tenants);
        assertThat(compter("societes_identites")).isEqualTo(societes);
        assertThat(compter("users")).isEqualTo(utilisateurs);
        assertThat(schemas()).isEqualTo(schemas);
    }

    @Test
    void deuxAppelsSimultanesNeCreentQuUnPartenaire() throws Exception {
        String siren = siren();
        String email = email();
        long tenants = compter("tenants");
        long schemas = schemas();
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<CreationPartenairePrincipalService.Resultat> tache = () -> {
                depart.await();
                return service.creerSiAbsent(siren, "Maison Course SARL", email);
            };
            Future<CreationPartenairePrincipalService.Resultat> a = pool.submit(tache);
            Future<CreationPartenairePrincipalService.Resultat> b = pool.submit(tache);
            depart.countDown();
            List<CreationPartenairePrincipalService.Resultat> resultats = List.of(a.get(), b.get());

            assertThat(resultats).containsExactlyInAnyOrder(CreationPartenairePrincipalService.Resultat.CREE,
                    CreationPartenairePrincipalService.Resultat.DEJA_PRESENT);
        }
        finally {
            pool.shutdownNow();
        }
        assertThat(societesDeSiren(siren)).isEqualTo(1L);
        assertThat(compter("tenants")).isEqualTo(tenants + 1);
        assertThat(schemas()).isEqualTo(schemas + 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Long.class, email)).isEqualTo(1L);
    }

    @Test
    void societeClienteSansCapacitePartenaireNEstPasTouchee() {
        String siren = siren();
        String email = email();
        Long client = jdbc.queryForObject(
                "INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id", Long.class,
                siren, "FR" + siren);
        long tenants = compter("tenants");
        long capacitesAvant = compter("societe_capacites");
        long schemas = schemas();

        assertThat(service.creerSiAbsent(siren, "Maison Cliente SARL", email))
                .isEqualTo(CreationPartenairePrincipalService.Resultat.SOCIETE_SANS_CAPACITE_PARTENAIRE);

        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.PARTENAIRE)).isFalse();
        assertThat(societesDeSiren(siren)).isEqualTo(1L);
        assertThat(compter("tenants")).isEqualTo(tenants);
        assertThat(compter("societe_capacites")).isEqualTo(capacitesAvant);
        assertThat(schemas()).isEqualTo(schemas);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Long.class, email)).isZero();
    }

    @Test
    void donneesIncompletesNeCreentRien() {
        String siren = siren();
        String email = email();
        long tenants = compter("tenants");
        long societes = compter("societes_identites");
        long schemas = schemas();

        assertThat(service.creerSiAbsent(null, "Maison SARL", email)).isEqualTo(CreationPartenairePrincipalService.Resultat.DONNEES_INCOMPLETES);
        assertThat(service.creerSiAbsent(siren, null, email)).isEqualTo(CreationPartenairePrincipalService.Resultat.DONNEES_INCOMPLETES);
        assertThat(service.creerSiAbsent(siren, "   ", email)).isEqualTo(CreationPartenairePrincipalService.Resultat.DONNEES_INCOMPLETES);
        assertThat(service.creerSiAbsent(siren, "Maison SARL", null)).isEqualTo(CreationPartenairePrincipalService.Resultat.DONNEES_INCOMPLETES);
        assertThat(service.creerSiAbsent(siren, "Maison SARL", "pas-un-email")).isEqualTo(CreationPartenairePrincipalService.Resultat.DONNEES_INCOMPLETES);
        assertThat(service.creerSiAbsent("123456788", "Maison SARL", email)).isEqualTo(CreationPartenairePrincipalService.Resultat.DONNEES_INCOMPLETES);

        assertThat(compter("tenants")).isEqualTo(tenants);
        assertThat(compter("societes_identites")).isEqualTo(societes);
        assertThat(schemas()).isEqualTo(schemas);
    }

    @Test
    void jamaisSurLeMaitre() {
        String siren = siren();
        ServerRoleProperties maitre = new ServerRoleProperties();
        maitre.setRole("MASTER");
        CreationPartenairePrincipalService surMaitre = new CreationPartenairePrincipalService(creation, registre, capacites,
                maitre);
        long societes = compter("societes_identites");

        assertThat(surMaitre.creerSiAbsent(siren, "Maison Maitre SARL", email()))
                .isEqualTo(CreationPartenairePrincipalService.Resultat.SERVEUR_MAITRE);

        assertThat(compter("societes_identites")).isEqualTo(societes);
    }

    @Test
    void uneErreurEnCoursDeCreationAnnuleToutLeSchemaCompris() {
        String siren = siren();
        String email = email();
        long tenants = compter("tenants");
        long societes = compter("societes_identites");
        long capacitesAvant = compter("societe_capacites");
        long schemas = schemas();
        doThrow(new DataIntegrityViolationException("simule")).when(premierManager).creer(any(), any(), any());

        assertThatThrownBy(() -> service.creerSiAbsent(siren, "Maison Echec SARL", email))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(compter("tenants")).isEqualTo(tenants);
        assertThat(compter("societes_identites")).isEqualTo(societes);
        assertThat(compter("societe_capacites")).isEqualTo(capacitesAvant);
        assertThat(schemas()).isEqualTo(schemas);
    }

    @Test
    void lePartenairePrincipalCreeResolveSurLeSirenRecu() {
        String siren = siren();
        String email = email();
        jdbc.update("INSERT INTO reglages_serveur (id, partenaire_principal_siren, recu_a) VALUES (1, ?, now())", siren);
        PartenaireReferentService referent = new PartenaireReferentService(liens, capacites, registre, reglages, "",
                new SocieteGlobaleService(capacites, liens, registre, new ServerRoleProperties()));
        assertThat(referent.sirenAttenduNonResolu()).contains(siren);

        service.creerSiAbsent(siren, "Maison Resolue SARL", email);

        Long id = jdbc.queryForObject("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren);
        assertThat(referent.partenaireDefaut()).isEqualTo(id);
        assertThat(referent.sirenAttenduNonResolu()).isEmpty();
    }

    @Test
    void lePremierManagerDuPrincipalRecoitLeRoleGestionnairePrincipal() {
        String siren = siren();
        String email = email();
        jdbc.update("INSERT INTO reglages_serveur (id, partenaire_principal_siren, recu_a) VALUES (1, ?, now())", siren);

        service.creerSiAbsent(siren, "Maison Principale Roles SARL", email);

        Long id = jdbc.queryForObject("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren);
        assertThat(jdbc.queryForList("SELECT r.name FROM appartenances a JOIN users u ON u.id = a.user_id "
                + "JOIN appartenances_roles ar ON ar.appartenance_id = a.id JOIN roles r ON r.id = ar.role_id "
                + "WHERE u.email = ? AND a.societe_id = ?", String.class, email, id))
                .containsExactlyInAnyOrder("ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
    }

    @Test
    void lePremierManagerDuPrincipalOuvreLesEcransDuPrincipalApresUneVraieConnexion() throws Exception {
        String siren = siren();
        String email = email();
        jdbc.update("INSERT INTO reglages_serveur (id, partenaire_principal_siren, recu_a) VALUES (1, ?, now())", siren);

        service.creerSiAbsent(siren, "Maison Principale Session SARL", email);

        // Compte charge comme a la connexion (fiche + appartenance), sans aide de test qui poserait les roles.
        org.springframework.security.core.userdetails.UserDetails compte = chargeur.charger(email, null);
        assertThat(compte.getAuthorities()).extracting(a -> a.getAuthority())
                .contains("ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/intra/demandes-partenariat")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(compte)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    private Long compteExistant(String email, boolean actif, boolean avecAppartenance) {
        Long tenant = TenantsDeTest.premier(jdbc, tenantsCrees);
        Long user = jdbc.queryForObject("INSERT INTO users (email, full_name, password, active, must_change_password, tenant_id) "
                + "VALUES (?, 'Compte Existant', 'x', ?, false, ?) RETURNING id", Long.class, email, actif, tenant);
        if (avecAppartenance) {
            jdbc.update("INSERT INTO appartenances (user_id, tenant_id) VALUES (?, ?)", user, tenant);
        }
        return user;
    }

    @Test
    void unCompteActifExistantAvecAppartenanceEstRattacheSansEtreCree() {
        String siren = siren();
        String email = email();
        Long user = compteExistant(email, true, true);
        long utilisateurs = compter("users");

        assertThat(service.creerSiAbsent(siren, "Maison Rattachee SARL", email))
                .isEqualTo(CreationPartenairePrincipalService.Resultat.CREE);

        assertThat(compter("users")).isEqualTo(utilisateurs);
        Long id = jdbc.queryForObject("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances WHERE user_id = ? AND societe_id = ?",
                Long.class, user, id)).isEqualTo(1L);
    }

    @Test
    void unCompteInactifOuSansAppartenanceDonneCreationRefuseeSansRienEcrire() {
        for (boolean[] cas : new boolean[][] { { false, true }, { true, false } }) {
            String siren = siren();
            String email = email();
            compteExistant(email, cas[0], cas[1]);
            long tenants = compter("tenants");
            long societes = compter("societes_identites");
            long schemas = schemas();

            assertThat(service.creerSiAbsent(siren, "Maison Refusee SARL", email))
                    .isEqualTo(CreationPartenairePrincipalService.Resultat.CREATION_REFUSEE);

            assertThat(compter("tenants")).isEqualTo(tenants);
            assertThat(compter("societes_identites")).isEqualTo(societes);
            assertThat(schemas()).isEqualTo(schemas);
            assertThat(societesDeSiren(siren)).isZero();
        }
    }
}
