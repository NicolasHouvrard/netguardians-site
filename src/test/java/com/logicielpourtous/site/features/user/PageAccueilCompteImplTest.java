package com.logicielpourtous.site.features.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.PageAccueilCompte;

/** Contrat PageAccueilCompte porté par la colonne users.page_accueil. */
@SpringBootTest
@Transactional
class PageAccueilCompteImplTest {

    @Autowired private PageAccueilCompte page;
    @Autowired private UserRepository users;
    @Autowired private JdbcTemplate jdbc;

    @AfterEach
    void nettoyer() {
        SecurityContextHolder.clearContext();
    }

    private long nouvelUtilisateur() {
        List<Long> tenants = jdbc.queryForList("SELECT id FROM tenants ORDER BY id LIMIT 1", Long.class);
        if (tenants.isEmpty()) {
            jdbc.update("INSERT INTO tenants (name, schema_name) VALUES ('t', ?)", "t_" + UUID.randomUUID());
            tenants = jdbc.queryForList("SELECT id FROM tenants ORDER BY id LIMIT 1", Long.class);
        }
        return jdbc.queryForObject("INSERT INTO users (email, password, tenant_id, active) VALUES (?, 'x', ?, true) RETURNING id",
                Long.class, "pa-" + UUID.randomUUID() + "@x.org", tenants.get(0));
    }

    private void connecter(long id) {
        User u = users.findById(id).orElseThrow();
        CustomUserDetails d = new CustomUserDetails(u);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(d, null, d.getAuthorities()));
    }

    private String colonne(long id) {
        return jdbc.queryForObject("SELECT page_accueil FROM users WHERE id = ?", String.class, id);
    }

    @Test
    void nulSansAuthentification() {
        SecurityContextHolder.clearContext();
        assertThat(page.pageDuCompteCourant()).isNull();
    }

    @Test
    void nulSansChoixPuisValeurDuCompteCourantSeulement() {
        long moi = nouvelUtilisateur();
        long autre = nouvelUtilisateur();
        connecter(moi);
        assertThat(page.pageDuCompteCourant()).isNull();
        page.enregistrer(autre, "/p/autre/z");
        assertThat(page.pageDuCompteCourant()).isNull();
        page.enregistrer(moi, "/p/x/y");
        assertThat(page.pageDuCompteCourant()).isEqualTo("/p/x/y");
        assertThat(colonne(autre)).isEqualTo("/p/autre/z");
    }

    @Test
    void enregistrerNulRetireLeChoix() {
        long moi = nouvelUtilisateur();
        page.enregistrer(moi, "/p/x/y");
        assertThat(colonne(moi)).isEqualTo("/p/x/y");
        page.enregistrer(moi, null);
        assertThat(colonne(moi)).isNull();
    }

    @Test
    void accepte255RefuseLongueursEtIdNul() {
        long moi = nouvelUtilisateur();
        page.enregistrer(moi, "/" + "a".repeat(254));
        assertThat(colonne(moi)).hasSize(255);
        assertThatThrownBy(() -> page.enregistrer(moi, "/" + "a".repeat(255)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> page.enregistrer(null, "/p/x/y")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> page.enregistrer(null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void neTouchePasLeResteDuCompte() {
        long moi = nouvelUtilisateur();
        jdbc.update("UPDATE users SET mode_affichage = 'sombre' WHERE id = ?", moi);
        String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, moi);
        page.enregistrer(moi, "/p/x/y");
        assertThat(jdbc.queryForObject("SELECT mode_affichage FROM users WHERE id = ?", String.class, moi)).isEqualTo("sombre");
        assertThat(jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, moi)).isEqualTo(email);
        assertThat(jdbc.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, moi)).isTrue();
    }
}
