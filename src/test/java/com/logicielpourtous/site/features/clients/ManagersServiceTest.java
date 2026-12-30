package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/** Regles des managers : une societe a toujours au moins un manager ; le premier utilisateur en est un. */
@SpringBootTest
@Transactional
class ManagersServiceTest {

    private static final String MANAGER = ManagersService.ROLE_MANAGER;

    @Autowired private ManagersService managers;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private PartenaireReferentService referent;

    private Long societe;
    private Tenant tenant;
    private User u1;
    private User u2;
    private User u3;

    @BeforeEach
    void preparer() {
        societe = societe("MG1", "FRMG1", null);
        tenant = tenant();
        proprietaire(societe, tenant);
        u1 = user("u1");
        u2 = user("u2");
        u3 = user("u3");
    }

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        return tenants.save(t);
    }

    private Long societe(String siren, String tva, Long proprietaireTenant) {
        return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type, proprietaire_tenant_id) "
                + "VALUES (?, ?, 'CLIENT', ?) RETURNING id", Long.class, siren, tva, proprietaireTenant);
    }

    private User user(String prefixe) {
        User u = new User();
        u.setEmail(prefixe + "-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Test");
        u.setActive(true);
        u.setTenant(tenant);
        return users.saveAndFlush(u);
    }

    private Role role(String nom) {
        return roles.findByName(nom).orElseGet(() -> roles.save(new Role(nom, nom, "CLIENT")));
    }

    private boolean estManager(User u) {
        return appartenances.findByUserIdAndSocieteId(u.getId(), societe).stream()
                .anyMatch(a -> a.getRoles().stream().anyMatch(r -> MANAGER.equals(r.getName())));
    }

    @Test
    void leRoleManagerEstGestionnaire() {
        assertThat(MANAGER).isEqualTo("ROLE_GESTIONNAIRE");
        assertThat(roles.findByName(MANAGER)).isPresent();
    }

    @Test
    void lePremierUtilisateurEstManagerMemeSansRoleDemande() {
        Appartenance a = managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        assertThat(a.getSocieteId()).isEqualTo(societe);
        assertThat(estManager(u1)).isTrue();
    }

    @Test
    void leDeuxiemeUtilisateurNEstPasManager() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of());
        assertThat(estManager(u2)).isFalse();
    }

    @Test
    void lesRolesDemandesSontConserves() {
        role("ROLE_LECTEUR_MANAGERS_TEST");
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of("ROLE_LECTEUR_MANAGERS_TEST"));
        assertThat(appartenances.findByUserIdAndSocieteId(u2.getId(), societe).get(0).getRoles())
                .extracting(Role::getName).containsExactly("ROLE_LECTEUR_MANAGERS_TEST");
    }

    @Test
    void retirerLeRoleDuSeulManagerEstRefuse() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of());

        assertThatThrownBy(() -> managers.retirerRoleManager(u1.getId(), societe))
                .isInstanceOf(DernierManagerException.class);
        assertThat(estManager(u1)).isTrue();
    }

    @Test
    void avecDeuxManagersOnPeutEnRetirerUn() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));

        managers.retirerRoleManager(u1.getId(), societe);

        assertThat(estManager(u1)).isFalse();
        assertThat(estManager(u2)).isTrue();
    }

    @Test
    void societeAUnSeulUtilisateurSonStatutDeManagerNePeutEtreRetire() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());

        assertThatThrownBy(() -> managers.retirerRoleManager(u1.getId(), societe))
                .isInstanceOf(DernierManagerException.class);
        assertThat(estManager(u1)).isTrue();
    }

    @Test
    void supprimerLeSeulManagerParSuppressionDeLUtilisateurEstRefuse() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of());

        assertThatThrownBy(() -> managers.retirerUtilisateur(u1.getId(), societe))
                .isInstanceOf(DernierManagerException.class);
        assertThat(appartenances.findByUserIdAndSocieteId(u1.getId(), societe)).hasSize(1);
    }

    @Test
    void supprimerLeSeulUtilisateurManagerEstRefuse() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());

        assertThatThrownBy(() -> managers.retirerUtilisateur(u1.getId(), societe))
                .isInstanceOf(DernierManagerException.class);
    }

    @Test
    void supprimerUnNonManagerOuUnManagerParmiDeuxPasse() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u3.getId(), societe, Set.of(MANAGER));

        managers.retirerUtilisateur(u2.getId(), societe);
        managers.retirerUtilisateur(u1.getId(), societe);

        assertThat(appartenances.findByUserIdAndSocieteId(u2.getId(), societe)).isEmpty();
        assertThat(appartenances.findByUserIdAndSocieteId(u1.getId(), societe)).isEmpty();
        assertThat(estManager(u3)).isTrue();
    }

    @Test
    void lesAppartenancesDUneAutreSocieteNeCompterntPas() {
        Long autre = societe("MG2", "FRMG2", null);
        managers.ajouterUtilisateur(u1.getId(), autre, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of());

        assertThat(estManager(u2)).isTrue();
    }

    @Test
    void entreesInvalidesSontRefuseesSansRienEcrire() {
        long avant = appartenances.count();
        assertThatThrownBy(() -> managers.ajouterUtilisateur(null, societe, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> managers.ajouterUtilisateur(u1.getId(), null, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> managers.ajouterUtilisateur(u1.getId(), -1L, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> managers.ajouterUtilisateur(-1L, societe, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> managers.ajouterUtilisateur(u1.getId(), societe, Set.of("ROLE_INCONNU_XYZ")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> managers.retirerRoleManager(null, societe))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> managers.retirerUtilisateur(u1.getId(), -1L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(appartenances.count()).isEqualTo(avant);
    }

    @Test
    void unUtilisateurDejaMembreNEstPasAjouteDeuxFois() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        assertThatThrownBy(() -> managers.ajouterUtilisateur(u1.getId(), societe, Set.of()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void retirerLeRoleManagerDUnNonManagerEstRefuse() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of());
        assertThatThrownBy(() -> managers.retirerRoleManager(u2.getId(), societe))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void leTenantEstCeluiDeLaSocieteQuandIlEstConnu() {
        Tenant proprio = tenant();
        Long s = societe("MG3", "FRMG3", proprio.getId());
        Appartenance a = managers.ajouterUtilisateur(u1.getId(), s, Set.of());
        assertThat(a.getTenant().getId()).isEqualTo(proprio.getId());
    }

    @Test
    void sansTenantDeSocieteOnRetombeSurLeTenantDeLUtilisateur() {
        proprietaire(societe, null);
        Appartenance a = managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        assertThat(a.getTenant().getId()).isEqualTo(tenant.getId());
    }

    @Test
    void unRoleQuiNEstPasUnRoleClientEstRefuseSansRienEcrire() {
        roles.findByName("ROLE_ADMIN_MANAGERS_TEST").orElseGet(() -> roles.save(new Role("ROLE_ADMIN_MANAGERS_TEST", "A", "ESN")));
        roles.findByName("ROLE_SANS_TYPE_MANAGERS_TEST").orElseGet(() -> roles.save(new Role("ROLE_SANS_TYPE_MANAGERS_TEST", "S", null)));

        assertThatThrownBy(() -> managers.ajouterUtilisateur(u1.getId(), societe, Set.of("ROLE_ADMIN_MANAGERS_TEST")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> managers.ajouterUtilisateur(u1.getId(), societe, Set.of("ROLE_SANS_TYPE_MANAGERS_TEST")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> managers.ajouterUtilisateur(u1.getId(), societe, Set.of("ROLE_ADMIN")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(appartenances.findByUserIdAndSocieteId(u1.getId(), societe)).isEmpty();
    }

    /** Société convertie en partenaire : PARTENAIRE, tenant propriétaire propre, membre resté dans l'autre tenant. */
    private Long societeConvertie(Tenant proprietaire) {
        String suffixe = UUID.randomUUID().toString().substring(0, 8);
        Long s = societe("MG" + suffixe, "FRMG" + suffixe, proprietaire.getId());
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", s);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'CLIENT')", s);
        // Membre historique : appartenance dans le tenant du principal (différent du tenant propriétaire).
        jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?)", u1.getId(),
                tenant.getId(), s);
        return s;
    }

    @Test
    void ajouterUnUtilisateurAUneSocieteConvertieEnPartenaireEstRefuseSansRienEcrire() {
        Long s = societeConvertie(tenant());

        assertThatThrownBy(() -> managers.ajouterUtilisateur(u2.getId(), s, Set.of()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(appartenances.findByUserIdAndSocieteId(u2.getId(), s)).isEmpty();
    }

    @Test
    void ajouterUnUtilisateurAUnPartenaireDontTousLesMembresSontDansSonTenantResteAutorise() {
        Tenant proprio = tenant();
        String suffixe = UUID.randomUUID().toString().substring(0, 8);
        Long s = societe("MG" + suffixe, "FRMG" + suffixe, proprio.getId());
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", s);
        managers.ajouterUtilisateur(u1.getId(), s, Set.of());

        Appartenance a = managers.ajouterUtilisateur(u2.getId(), s, Set.of());

        assertThat(a.getTenant().getId()).isEqualTo(proprio.getId());
    }

    private static final String ROLE_PRINCIPAL = "ROLE_GESTIONNAIRE_PRINCIPAL";

    private boolean aLeRole(User u, Long societeId, String nomRole) {
        return appartenances.findByUserIdAndSocieteId(u.getId(), societeId).stream()
                .anyMatch(a -> a.getRoles().stream().anyMatch(r -> nomRole.equals(r.getName())));
    }

    @Test
    void leRoleGestionnairePrincipalExisteEtEstDeTypePartenaire() {
        assertThat(ManagersService.ROLE_MANAGER_PRINCIPAL).isEqualTo(ROLE_PRINCIPAL);
        assertThat(roles.findByName(ROLE_PRINCIPAL)).get().extracting(Role::getType).isEqualTo("PARTENAIRE");
    }

    @Test
    void laMigrationDuRoleNeToucheAucuneAutreDonneeEtEstRejouable() throws Exception {
        long rolesAvant = jdbc.queryForObject("SELECT count(*) FROM roles", Long.class);
        long liensAvant = jdbc.queryForObject("SELECT count(*) FROM appartenances_roles", Long.class);
        long utilisateursAvant = jdbc.queryForObject("SELECT count(*) FROM users", Long.class);
        String sql = new String(new org.springframework.core.io.ClassPathResource(
                "db/migration/V35__role_gestionnaire_principal.sql").getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(sql.toUpperCase()).doesNotContain("UPDATE ").doesNotContain("DELETE ").doesNotContain("ALTER ");
        jdbc.execute(sql);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM roles", Long.class)).isEqualTo(rolesAvant);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances_roles", Long.class)).isEqualTo(liensAvant);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Long.class)).isEqualTo(utilisateursAvant);
    }

    @Test
    void lePremierGestionnaireDuPrincipalRecoitLeRoleDedie() {
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of());
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();
        assertThat(estManager(u1)).isTrue();
        assertThat(aLeRole(u2, societe, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void lePremierGestionnaireDUneAutreSocieteNeRecoitPasLeRole() {
        Long autre = societe("MG2", "FRMG2", null);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), autre, Set.of());
        assertThat(aLeRole(u1, autre, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void sansPartenairePrincipalDesigneLePremierGestionnaireNeRecoitPasLeRole() {
        org.mockito.Mockito.doThrow(new PartenaireDefautAbsentException("absent")).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
        assertThat(estManager(u1)).isTrue();
    }

    @Test
    void unManagerClientNePeutPasAttribuerLeRoleDuPrincipal() {
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        assertThatThrownBy(() -> managers.ajouterUtilisateur(u2.getId(), societe, Set.of(ROLE_PRINCIPAL)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(aLeRole(u2, societe, ROLE_PRINCIPAL)).isFalse();
    }


    private void proprietaire(Long societeId, Tenant t) {
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?",
                t == null ? null : t.getId(), societeId);
    }

    private User gestionnaireDeFiche(User u) {
        User charge = users.findById(u.getId()).orElseThrow();
        charge.getRoles().add(role(MANAGER));
        return users.saveAndFlush(charge);
    }

    private boolean aLeRoleSurLaFiche(User u, String nomRole) {
        return users.findByEmailWithRoles(users.findById(u.getId()).orElseThrow().getEmail()).orElseThrow()
                .getRoles().stream().anyMatch(r -> nomRole.equals(r.getName()));
    }

    @Test
    void leRoleDuPrincipalEstAussiPoseSurLaFicheQuandCEstLaSeuleAppartenance() {
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isTrue();
    }

    @Test
    void leRoleDuPrincipalNEstPasPoseSurLaFicheSiLaPersonneAUneAutreAppartenance() {
        Long autre = societe("MG3", "FRMG3", null);
        managers.ajouterUtilisateur(u1.getId(), autre, Set.of());
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void retraitDUneAutreSocieteGardeLeRoleDuPrincipalSurLaFiche() {
        Long autre = societe("MG4", "FRMG4", null);
        managers.ajouterUtilisateur(u2.getId(), autre, Set.of());
        managers.ajouterUtilisateur(u1.getId(), autre, Set.of(MANAGER));
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isFalse();

        managers.retirerUtilisateur(u1.getId(), autre);

        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isTrue();
    }

    @Test
    void retraitDeLaSocieteDuPrincipalRetireLeRoleDeLaFicheQuandUneAutreAppartenanceRestePourSeule() {
        Long autre = societe("MG5", "FRMG5", null);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isTrue();
        managers.ajouterUtilisateur(u1.getId(), autre, Set.of());

        managers.retirerUtilisateur(u1.getId(), societe);

        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isFalse();
        assertThat(aLeRoleSurLaFiche(u1, "ROLE_GESTIONNAIRE_PARTENAIRE")).isFalse();
    }

    @Test
    void rattrapage_unPrincipalExistantSansRoleLeDonneAuxGestionnaires() {
        proprietaire(societe, tenant);
        gestionnaireDeFiche(u1);
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of());
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();

        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);

        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isTrue();
        assertThat(aLeRole(u2, societe, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void rattrapage_estIdempotent() {
        proprietaire(societe, tenant);
        gestionnaireDeFiche(u1);
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);
        assertThat(managers.rattraperRolePrincipal()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances_roles ar JOIN roles r ON r.id = ar.role_id "
                + "JOIN appartenances a ON a.id = ar.appartenance_id WHERE r.name = ? AND a.societe_id = ?",
                Long.class, ROLE_PRINCIPAL, societe)).isEqualTo(1L);
    }

    @Test
    void rattrapage_principalIntrouvableNeFaitRien() {
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        org.mockito.Mockito.doThrow(new PartenaireDefautAbsentException("absent")).when(referent).partenaireDefaut();
        assertThat(managers.rattraperRolePrincipal()).isZero();
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void rattrapage_apresDepartDuPremierGestionnaire() {
        proprietaire(societe, tenant);
        gestionnaireDeFiche(u2);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        managers.retirerUtilisateur(u1.getId(), societe);
        assertThat(aLeRole(u2, societe, ROLE_PRINCIPAL)).isFalse();

        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);

        assertThat(aLeRole(u2, societe, ROLE_PRINCIPAL)).isTrue();
        assertThat(aLeRoleSurLaFiche(u2, ROLE_PRINCIPAL)).isTrue();
    }

    @Test
    void rattrapage_unMembreDUnAutreTenantNeRecoitPasLeRole() {
        Tenant autreTenant = new Tenant();
        autreTenant.setName("Autre Tenant");
        autreTenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        autreTenant = tenants.save(autreTenant);
        proprietaire(societe, null);
        User etranger = user("etranger");
        etranger.setTenant(autreTenant);
        etranger = users.saveAndFlush(etranger);
        gestionnaireDeFiche(etranger);
        gestionnaireDeFiche(u1);
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(etranger.getId(), societe, Set.of(MANAGER));
        proprietaire(societe, tenant);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();

        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);

        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();
        assertThat(aLeRole(etranger, societe, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void rattrapage_unDetenteurDUnAutreTenantNeCompteJamaisCommeDetenteur() {
        Tenant autreTenant = new Tenant();
        autreTenant.setName("Autre Tenant 2");
        autreTenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        autreTenant = tenants.save(autreTenant);
        proprietaire(societe, null);
        User etranger = user("etranger2");
        etranger.setTenant(autreTenant);
        etranger = users.saveAndFlush(etranger);
        managers.ajouterUtilisateur(etranger.getId(), societe, Set.of());
        // Le premier membre (autre tenant) a recu le role par la voie d'office ; il ne compte pas : on rattrape u1.
        Appartenance a = appartenances.findByUserIdAndSocieteId(etranger.getId(), societe).get(0);
        a.getRoles().add(role(ROLE_PRINCIPAL));
        appartenances.saveAndFlush(a);
        gestionnaireDeFiche(u1);
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of(MANAGER));
        proprietaire(societe, tenant);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();

        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();
    }

    @Test
    void rattrapage_sansTenantProprietaireNeFaitRien() {
        proprietaire(societe, null);
        gestionnaireDeFiche(u1);
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        proprietaire(societe, null);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        assertThat(managers.rattraperRolePrincipal()).isZero();
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void rattrapage_ignoreLesComptesInactifs() {
        gestionnaireDeFiche(u1);
        gestionnaireDeFiche(u2);
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        User inactif = users.findById(u1.getId()).orElseThrow();
        inactif.setActive(false);
        users.saveAndFlush(inactif);
        proprietaire(societe, tenant);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();

        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);

        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
        assertThat(aLeRole(u2, societe, ROLE_PRINCIPAL)).isTrue();
    }

    @Test
    void rattrapage_unDetenteurInactifNeCompteJamaisCommeDetenteur() {
        gestionnaireDeFiche(u1);
        gestionnaireDeFiche(u2);
        proprietaire(societe, tenant);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        User inactif = users.findById(u1.getId()).orElseThrow();
        inactif.setActive(false);
        users.saveAndFlush(inactif);

        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);
        assertThat(aLeRole(u2, societe, ROLE_PRINCIPAL)).isTrue();
    }

    @Test
    void rattrapage_uneSeuleAppartenanceExigeAussiLeRoleGestionnaireSurLaFiche() {
        // u1 : manager sur l'appartenance mais sans ROLE_GESTIONNAIRE sur sa fiche (session sans ce role).
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        proprietaire(societe, tenant);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        assertThat(managers.rattraperRolePrincipal()).isZero();
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void retirerLeRoleManagerRetireAussiLeRoleDuPrincipalDeLAppartenanceEtDeLaFiche() {
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isTrue();

        managers.retirerRoleManager(u1.getId(), societe);

        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void retirerUnUtilisateurRetireLeRoleDuPrincipalDeSaFiche() {
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isTrue();

        managers.retirerUtilisateur(u1.getId(), societe);

        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void retirerLeRoleDUnePersonneAvecPlusieursAppartenancesNeToucheQuALAppartenance() {
        Long autre = societe("MG4", "FRMG4", null);
        managers.ajouterUtilisateur(u1.getId(), autre, Set.of());
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        managers.retirerRoleManager(u1.getId(), societe);
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void estGestionnaireDuPrincipal() {
        gestionnaireDeFiche(u1);
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        proprietaire(societe, tenant);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        assertThat(managers.estManagerDuPrincipal(u1.getId())).isTrue();
        assertThat(managers.estManagerDuPrincipal(u2.getId())).isFalse();
        org.mockito.Mockito.doThrow(new PartenaireDefautAbsentException("absent")).when(referent).partenaireDefaut();
        assertThat(managers.estManagerDuPrincipal(u1.getId())).isFalse();
    }

    @Test
    void lePremierGestionnaireDuPrincipalSansTenantProprietaireNeRecoitPasLeRole() {
        proprietaire(societe, null);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isFalse();
        assertThat(estManager(u1)).isTrue();
    }

    @Test
    void rattrapage_neRedonnePasUneRevocationExplicite() {
        gestionnaireDeFiche(u1);
        gestionnaireDeFiche(u2);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();

        managers.retirerRolePrincipal(u1.getId(), true);
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
        // Personne ne l'a plus : le rattrapage le donne au manager non revoque, jamais a celui qui l'a perdu.
        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
        assertThat(aLeRole(u2, societe, ROLE_PRINCIPAL)).isTrue();
    }

    @Test
    void rattrapage_uneRevocationExpliciteDuSeulManagerEstRespecteeSansEnfermerLaSociete() {
        gestionnaireDeFiche(u1);
        gestionnaireDeFiche(u2);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.retirerRolePrincipal(u1.getId(), true);

        assertThat(managers.rattraperRolePrincipal()).isZero();
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
        assertThat(aLeRoleSurLaFiche(u1, ROLE_PRINCIPAL)).isFalse();

        // Pas d'impasse : un nouveau manager (nouvelle appartenance, sans marque) recoit le role au rattrapage suivant.
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);
        assertThat(aLeRole(u2, societe, ROLE_PRINCIPAL)).isTrue();
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();
    }

    @Test
    void retirerLeRoleManagerOuLUtilisateurNePoseAucuneMarqueDeRevocation() {
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.ajouterUtilisateur(u2.getId(), societe, Set.of(MANAGER));
        managers.ajouterUtilisateur(u3.getId(), societe, Set.of(MANAGER));
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();

        managers.retirerRoleManager(u1.getId(), societe);
        assertThat(appartenances.findByUserIdAndSocieteId(u1.getId(), societe))
                .allSatisfy(a -> assertThat(a.isRolePrincipalRevoque()).isFalse());
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isFalse();

        // u1 est de nouveau manager (reintegre) : le rattrapage peut lui rendre le role, rien ne le bloque.
        Appartenance a = appartenances.findByUserIdAndSocieteId(u1.getId(), societe).get(0);
        a.getRoles().add(role(MANAGER));
        appartenances.saveAndFlush(a);
        gestionnaireDeFiche(u1);
        gestionnaireDeFiche(u2);
        gestionnaireDeFiche(u3);
        assertThat(managers.rattraperRolePrincipal()).isGreaterThanOrEqualTo(1);
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();

        managers.retirerUtilisateur(u2.getId(), societe);
        assertThat(appartenances.findByUserIdAndSocieteId(u2.getId(), societe)).isEmpty();
    }

    @Test
    void unePerteImpliciteNeMarquePasEtLeRattrapageLaRepare() {
        gestionnaireDeFiche(u1);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        managers.retirerRolePrincipal(u1.getId(), false);
        assertThat(appartenances.findByUserIdAndSocieteId(u1.getId(), societe))
                .allSatisfy(a -> assertThat(a.isRolePrincipalRevoque()).isFalse());
        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();
    }

    @Test
    void uneRevocationExpliciteNeMarquePasLesPersonnesQuiNAvaientPasLeRole() {
        gestionnaireDeFiche(u1);
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        // Sans le role et sans demande explicite : aucune trace de revocation.
        managers.retirerRolePrincipal(u1.getId(), false);
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        assertThat(managers.rattraperRolePrincipal()).isEqualTo(1);
        assertThat(aLeRole(u1, societe, ROLE_PRINCIPAL)).isTrue();
    }

    @Test
    void lEligibiliteSeCalculeSurLesRolesDeFicheAVenir() {
        gestionnaireDeFiche(u1);
        managers.ajouterUtilisateur(u1.getId(), societe, Set.of());
        org.mockito.Mockito.doReturn(societe).when(referent).partenaireDefaut();
        Role gestionnaire = role(MANAGER);
        assertThat(managers.estManagerDuPrincipal(u1.getId(), Set.of(gestionnaire))).isTrue();
        assertThat(managers.estManagerDuPrincipal(u1.getId(), Set.of())).isFalse();
    }
}
