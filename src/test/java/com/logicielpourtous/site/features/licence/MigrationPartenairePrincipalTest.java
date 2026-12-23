package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Migration V25 : partenaire principal par serveur et role ADMIN Serveur. */
@SpringBootTest
@Transactional
class MigrationPartenairePrincipalTest {

    private static final String MIGRATION = "db/migration/V25__partenaire_principal_et_admin_serveur.sql";

    @Autowired private JdbcTemplate jdbc;

    /** Rejoue le texte exact de la migration (idempotente) : meme SQL que celui execute par Flyway. */
    private void rejouerMigration() throws Exception {
        String sql = new String(new ClassPathResource(MIGRATION).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        jdbc.execute(sql);
    }

    private long creerTenant() {
        return jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES (?, ?) RETURNING id",
                Long.class, "T " + UUID.randomUUID(), "t_" + UUID.randomUUID().toString().replace('-', '_'));
    }

    private long creerAdmin(boolean ssoSeulement, long tenantId) {
        long id = jdbc.queryForObject(
                "INSERT INTO users (email, password, active, sso_seulement, tenant_id) VALUES (?, 'x', TRUE, ?, ?) RETURNING id",
                Long.class, "a-" + UUID.randomUUID() + "@exemple.fr", ssoSeulement, tenantId);
        long roleAdmin = jdbc.queryForObject("SELECT id FROM roles WHERE name = 'ROLE_ADMIN'", Long.class);
        jdbc.update("INSERT INTO users_roles (user_id, role_id) VALUES (?, ?)", id, roleAdmin);
        long app = jdbc.queryForObject(
                "INSERT INTO appartenances (user_id, tenant_id) VALUES (?, ?) RETURNING id", Long.class, id, tenantId);
        jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) VALUES (?, ?)", app, roleAdmin);
        return id;
    }

    /** Compte quelconque (actif ou non, role au choix) avec une appartenance portant le meme role. */
    private long creerCompte(boolean actif, String role, long tenantId) {
        long id = jdbc.queryForObject(
                "INSERT INTO users (email, password, active, sso_seulement, tenant_id) VALUES (?, 'x', ?, FALSE, ?) RETURNING id",
                Long.class, "c-" + UUID.randomUUID() + "@exemple.fr", actif, tenantId);
        long roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", Long.class, role);
        jdbc.update("INSERT INTO users_roles (user_id, role_id) VALUES (?, ?)", id, roleId);
        long app = jdbc.queryForObject(
                "INSERT INTO appartenances (user_id, tenant_id) VALUES (?, ?) RETURNING id", Long.class, id, tenantId);
        jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) VALUES (?, ?)", app, roleId);
        return id;
    }

    private int rolesUser(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM users_roles ur JOIN roles r ON r.id = ur.role_id "
                + "WHERE ur.user_id = ? AND r.name = 'ROLE_ADMIN_SERVEUR'", Integer.class, userId);
    }

    private int rolesAppartenance(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM appartenances_roles ar "
                + "JOIN appartenances a ON a.id = ar.appartenance_id JOIN roles r ON r.id = ar.role_id "
                + "WHERE a.user_id = ? AND r.name = 'ROLE_ADMIN_SERVEUR'", Integer.class, userId);
    }

    @Test
    void leRoleAdminServeurExisteDeTypeEsn() {
        assertThat(jdbc.queryForList("SELECT type FROM roles WHERE name = 'ROLE_ADMIN_SERVEUR'", String.class))
                .containsExactly("ESN");
    }

    @Test
    void lesAdminsActifsNonSsoRecoiventLeRole() throws Exception {
        long tenant = creerTenant();
        long local = creerAdmin(false, tenant);
        long sso = creerAdmin(true, tenant);

        rejouerMigration();
        assertThat(rolesUser(local)).isEqualTo(1);
        assertThat(rolesAppartenance(local)).isEqualTo(1);
        assertThat(rolesUser(sso)).isZero();
        assertThat(rolesAppartenance(sso)).isZero();

        rejouerMigration(); // idempotente
        assertThat(rolesUser(local)).isEqualTo(1);
        assertThat(rolesAppartenance(local)).isEqualTo(1);
        assertThat(rolesUser(sso)).isZero();
    }

    @Test
    void aucunAutreCompteNEstTouche() throws Exception {
        long tenant = creerTenant();
        long inactif = creerCompte(false, "ROLE_ADMIN", tenant);
        long simpleUtilisateur = creerCompte(true, "ROLE_USER", tenant);

        // Admin eligible avec une seconde appartenance (autre tenant) qui ne porte PAS ROLE_ADMIN.
        long eligible = creerAdmin(false, tenant);
        long autreTenant = creerTenant();
        long roleUser = jdbc.queryForObject("SELECT id FROM roles WHERE name = 'ROLE_USER'", Long.class);
        long appSansAdmin = jdbc.queryForObject(
                "INSERT INTO appartenances (user_id, tenant_id) VALUES (?, ?) RETURNING id", Long.class, eligible, autreTenant);
        jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) VALUES (?, ?)", appSansAdmin, roleUser);

        rejouerMigration();

        assertThat(rolesUser(inactif)).isZero();
        assertThat(rolesAppartenance(inactif)).isZero();
        assertThat(rolesUser(simpleUtilisateur)).isZero();
        assertThat(rolesAppartenance(simpleUtilisateur)).isZero();

        assertThat(rolesUser(eligible)).isEqualTo(1);
        assertThat(rolesAppartenance(eligible)).isEqualTo(1); // seulement l'appartenance qui portait ROLE_ADMIN
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances_roles ar JOIN roles r ON r.id = ar.role_id "
                + "WHERE ar.appartenance_id = ? AND r.name = 'ROLE_ADMIN_SERVEUR'", Integer.class, appSansAdmin)).isZero();
    }

    @Test
    void laTableReglagesServeurRefuseUneSecondeLigne() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO reglages_serveur (id) VALUES (2)"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void uneLigneExistanteAvantV31ADoitCreationAutoriseeFaux() throws Exception {
        jdbc.update("DELETE FROM reglages_serveur");
        jdbc.update("INSERT INTO reglages_serveur (id, partenaire_principal_siren) VALUES (1, '123456789')");
        jdbc.execute("ALTER TABLE reglages_serveur DROP COLUMN creation_autorisee");
        jdbc.update("UPDATE reglages_serveur SET recu_a = recu_a");

        String sql = new String(new ClassPathResource("db/migration/V31__reglages_serveur_creation_autorisee.sql")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        jdbc.execute(sql);
        jdbc.execute(sql); // idempotente

        assertThat(jdbc.queryForObject("SELECT creation_autorisee FROM reglages_serveur WHERE id = 1", Boolean.class))
                .isFalse();
    }
}
