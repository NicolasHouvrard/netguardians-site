package com.logicielpourtous.site.features.theme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Migration V38 : colonne users.mode_affichage (clair, sombre, auto ou nulle). */
@SpringBootTest
@Transactional
class MigrationV38Test {

    @Autowired private JdbcTemplate jdbc;

    private long nouvelUtilisateur() {
        // queryForObject lève une exception sur zéro ligne (base neuve, comme en CI) : on lit une liste.
        java.util.List<Long> tenants = jdbc.queryForList("SELECT id FROM tenants ORDER BY id LIMIT 1", Long.class);
        if (tenants.isEmpty()) {
            jdbc.update("INSERT INTO tenants (name, schema_name) VALUES ('t', ?)", "t_" + UUID.randomUUID());
            tenants = jdbc.queryForList("SELECT id FROM tenants ORDER BY id LIMIT 1", Long.class);
        }
        Long tenant = tenants.get(0);
        return jdbc.queryForObject("INSERT INTO users (email, password, tenant_id, active) VALUES (?, 'x', ?, true) RETURNING id",
                Long.class, "v38-" + UUID.randomUUID() + "@x.org", tenant);
    }

    @Test
    void laColonneExisteEtAccepteLesTroisValeursEtNull() {
        long id = nouvelUtilisateur();
        assertThat(jdbc.queryForObject("SELECT mode_affichage FROM users WHERE id = ?", String.class, id)).isNull();
        for (String v : new String[] { "clair", "sombre", "auto" }) {
            jdbc.update("UPDATE users SET mode_affichage = ? WHERE id = ?", v, id);
            assertThat(jdbc.queryForObject("SELECT mode_affichage FROM users WHERE id = ?", String.class, id)).isEqualTo(v);
        }
        jdbc.update("UPDATE users SET mode_affichage = NULL WHERE id = ?", id);
    }

    @Test
    void refuseUneValeurInconnue() {
        long id = nouvelUtilisateur();
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET mode_affichage = 'bleu' WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejouerLaMigrationNeCassePas() throws Exception {
        String sql = new String(getClass().getResourceAsStream("/db/migration/V38__user_mode_affichage.sql").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        jdbc.execute(sql);
        jdbc.execute(sql);
    }
}
