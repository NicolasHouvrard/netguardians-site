package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Le compte et sa ligne locale sont ecrits dans une seule transaction, sur la vraie base (sans transaction de test :
 * les ecritures sont reellement validees ou annulees, puis nettoyees).
 */
@SpringBootTest
class SynchronisationAdministrateursTransactionTest {

    @Autowired private ComptesAdministrateurs comptes;
    @Autowired private AdministrateurFedereLocalRepository locaux;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbc;

    private final List<String> adresses = new ArrayList<>();
    /** Tenants crees par le test (base sans tenant), supprimes apres les comptes. */
    private final List<Long> tenantsCrees = new ArrayList<>();
    private long tenantId;

    /** Les comptes crees par la synchronisation sont rattaches au tenant du serveur : il en faut un. */
    @BeforeEach
    void tenantDuServeur() {
        tenantId = TenantsDeTest.premier(jdbc, tenantsCrees);
    }

    private String adresse() {
        String a = "synchro-tx-" + UUID.randomUUID() + "@exemple.org";
        adresses.add(a);
        return a;
    }

    @AfterEach
    void nettoyer() {
        for (String a : adresses) {
            jdbc.update("DELETE FROM administrateur_federe_local WHERE email = ?", a);
            jdbc.update("DELETE FROM users_roles WHERE user_id IN (SELECT id FROM users WHERE lower(email) = ?)", a);
            jdbc.update("DELETE FROM appartenances WHERE user_id IN (SELECT id FROM users WHERE lower(email) = ?)", a);
            jdbc.update("DELETE FROM users WHERE lower(email) = ?", a);
        }
        TenantsDeTest.supprimer(jdbc, tenantsCrees);
    }

    private SynchronisationAdministrateurs synchro(List<String> liste, AdministrateurFedereLocalRepository repo) {
        LicenceClient client = mock(LicenceClient.class);
        when(client.lireAdministrateurs()).thenReturn(Optional.of(new LicenceClient.AdministrateursLus(1L, liste)));
        return new SynchronisationAdministrateurs(client, comptes, repo, new TransactionTemplate(transactionManager));
    }

    /** Table locale dont l'ecriture echoue (panne entre l'operation sur le compte et la ligne locale). */
    private AdministrateurFedereLocalRepository tableEnPanne() {
        AdministrateurFedereLocalRepository repo = mock(AdministrateurFedereLocalRepository.class);
        when(repo.findAll()).thenAnswer(i -> locaux.findAll());
        when(repo.save(any())).thenThrow(new IllegalStateException("panne simulee"));
        return repo;
    }

    private Long compteActifVerifie(String email, String motDePasse) {
        Long id = jdbc.queryForObject("INSERT INTO users (email, password, full_name, tenant_id, active, "
                + "must_change_password, email_verified_at, created_at) VALUES (?, ?, 'P', ?, true, false, now(), now()) "
                + "RETURNING id", Long.class, email, passwordEncoder.encode(motDePasse), tenantId);
        jdbc.update("INSERT INTO users_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = 'ROLE_USER'", id);
        return id;
    }

    @Test
    void une_creation_sans_ligne_locale_est_annulee() {
        String email = adresse();

        synchro(List.of(email), tableEnPanne()).synchroniser();

        assertThat(comptes.trouver(email)).isEmpty();
        assertThat(locaux.findById(email)).isEmpty();
    }

    @Test
    void une_promotion_sans_ligne_locale_est_annulee() {
        String email = adresse();
        Long id = compteActifVerifie(email, "mot-de-passe-local");

        synchro(List.of(email), tableEnPanne()).synchroniser();

        assertThat(comptes.trouverParId(id)).hasValueSatisfying(s -> assertThat(s.administrateur()).isFalse());
        String empreinte = jdbc.queryForObject("SELECT password FROM users WHERE id = ?", String.class, id);
        assertThat(passwordEncoder.matches("mot-de-passe-local", empreinte)).isTrue();
        assertThat(jdbc.queryForObject("SELECT sso_seulement FROM users WHERE id = ?", Boolean.class, id)).isFalse();
        assertThat(locaux.findById(email)).isEmpty();
    }

    @Test
    void sans_panne_le_compte_et_la_ligne_sont_valides_ensemble() {
        String cree = adresse();
        String promu = adresse();
        Long idPromu = compteActifVerifie(promu, "mot-de-passe-local");

        synchro(List.of(cree, promu), locaux).synchroniser();

        assertThat(comptes.trouver(cree)).hasValueSatisfying(s -> assertThat(s.administrateur()).isTrue());
        assertThat(locaux.findById(cree)).hasValueSatisfying(l -> {
            assertThat(l.isCompteCreeParSynchro()).isTrue();
            assertThat(l.getUserId()).isEqualTo(comptes.trouver(cree).orElseThrow().userId());
        });
        assertThat(comptes.trouverParId(idPromu)).hasValueSatisfying(s -> assertThat(s.administrateur()).isTrue());
        assertThat(locaux.findById(promu)).hasValueSatisfying(l -> assertThat(l.getUserId()).isEqualTo(idPromu));
    }
}
