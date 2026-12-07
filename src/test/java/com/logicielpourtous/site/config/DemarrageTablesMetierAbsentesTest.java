package com.logicielpourtous.site.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StreamUtils;
import org.springframework.transaction.annotation.Transactional;

/**
 * Les scripts de demarrage ne doivent pas planter quand les tables des modules metier
 * (candidats a la suppression) sont absentes. Les renommages sont annules avec la transaction.
 */
@SpringBootTest
@Transactional
class DemarrageTablesMetierAbsentesTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired @Qualifier("initDatabase") private CommandLineRunner initDatabase;

    private void masquer(String table) {
        jdbc.execute("ALTER TABLE public." + table + " RENAME TO " + table + "_test_absente");
    }

    @Test
    void beforeEachMigrate_sans_table_requests_ne_plante_pas() throws Exception {
        masquer("requests");
        String script = StreamUtils.copyToString(
                new ClassPathResource("db/migration/beforeEachMigrate.sql").getInputStream(),
                StandardCharsets.UTF_8);

        assertThatCode(() -> jdbc.execute(script)).doesNotThrowAnyException();

        assertThat(jdbc.queryForObject("SELECT to_regclass('public.requests')::text", String.class)).isNull();
    }

    @Test
    void initialisation_sans_tables_candidates_ne_plante_pas() {
        for (String table : new String[] {"interventions", "shop_orders", "social_network_configs",
                "social_post_targets", "payment_configs", "vat_rates"}) {
            masquer(table);
        }

        assertThatCode(() -> initDatabase.run()).doesNotThrowAnyException();
    }

    @Test
    void taux_de_tva_toujours_semes() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM vat_rates WHERE name = 'Taux normal'", Integer.class);
        assertThat(n).isEqualTo(1);
    }
}
