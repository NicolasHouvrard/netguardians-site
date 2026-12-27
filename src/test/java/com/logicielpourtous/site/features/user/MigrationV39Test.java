package com.logicielpourtous.site.features.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Migration V39 : colonne users.page_accueil (adresse choisie comme page d'accueil, ou nulle). */
@SpringBootTest
@Transactional
class MigrationV39Test {

    @Autowired private JdbcTemplate jdbc;

    private long nouvelUtilisateur() {
        // Base neuve (CI) : aucun tenant n'existe forcément, on lit une liste et on le crée au besoin.
        java.util.List<Long> tenants = jdbc.queryForList("SELECT id FROM tenants ORDER BY id LIMIT 1", Long.class);
        if (tenants.isEmpty()) {
            jdbc.update("INSERT INTO tenants (name, schema_name) VALUES ('t', ?)", "t_" + UUID.randomUUID());
            tenants = jdbc.queryForList("SELECT id FROM tenants ORDER BY id LIMIT 1", Long.class);
        }
        return jdbc.queryForObject("INSERT INTO users (email, password, tenant_id, active) VALUES (?, 'x', ?, true) RETURNING id",
                Long.class, "v39-" + UUID.randomUUID() + "@x.org", tenants.get(0));
    }

    @Test
    void laColonneExisteNulleParDefautEtAccepteUneAdresse() {
        long id = nouvelUtilisateur();
        assertThat(jdbc.queryForObject("SELECT page_accueil FROM users WHERE id = ?", String.class, id)).isNull();
        jdbc.update("UPDATE users SET page_accueil = ? WHERE id = ?", "/p/x/y", id);
        assertThat(jdbc.queryForObject("SELECT page_accueil FROM users WHERE id = ?", String.class, id)).isEqualTo("/p/x/y");
    }

    @Test
    void rejouerLaMigrationNeCassePas() throws Exception {
        String sql = new String(getClass().getResourceAsStream("/db/migration/V39__user_page_accueil.sql").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        jdbc.execute(sql);
        jdbc.execute(sql);
    }
}
