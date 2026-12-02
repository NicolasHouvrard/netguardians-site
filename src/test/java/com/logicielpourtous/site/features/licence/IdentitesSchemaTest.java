package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

/** Schema V22 : unicite des identites par adresse, unicite des rattachements, migration rejouable. */
@SpringBootTest
@Transactional
class IdentitesSchemaTest {

    @Autowired private IdentiteCompteRepository identites;
    @Autowired private RattachementCompteRepository rattachements;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CompteLicenceRepository comptes;
    @Autowired private LicenceServeurRepository serveurs;
    @Autowired private PasswordEncoder passwordEncoder;

    private IdentiteCompte identite(String email) {
        IdentiteCompte i = new IdentiteCompte();
        i.setEmail(email);
        return i;
    }

    @Test
    void deux_identites_de_meme_adresse_sont_refusees() {
        identites.saveAndFlush(identite("a@x.fr"));
        assertThatThrownBy(() -> identites.saveAndFlush(identite("a@x.fr")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void un_rattachement_unique_par_identite_serveur_societe() {
        IdentiteCompte i = identites.saveAndFlush(identite("b@x.fr"));
        Long serveur = creerServeur();
        rattachements.saveAndFlush(rattachement(i.getId(), serveur, 7L));
        Long s = serveur;
        assertThatThrownBy(() -> rattachements.saveAndFlush(rattachement(i.getId(), s, 7L)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void les_recherches_du_depot_retrouvent_les_lignes() {
        IdentiteCompte i = identites.saveAndFlush(identite("c@x.fr"));
        assertThat(identites.findByEmail("c@x.fr")).isPresent();
        assertThat(i.getEtat()).isEqualTo(IdentiteCompte.Etat.ACTIVE);
        assertThat(i.getCreeA()).isNotNull();
    }

    @Test
    void la_migration_est_rejouable() throws Exception {
        String script = new String(new ClassPathResource("db/migration/V22__identites_rattachements.sql")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThatCode(() -> jdbc.execute(script)).doesNotThrowAnyException();
        assertThatCode(() -> jdbc.execute(script)).doesNotThrowAnyException();
    }

    private RattachementCompte rattachement(Long identiteId, Long serveurId, Long societe) {
        RattachementCompte r = new RattachementCompte();
        r.setIdentiteId(identiteId);
        r.setLicenceServeurId(serveurId);
        r.setSocieteIdServeur(societe);
        r.setRole("USER");
        return r;
    }

    private Long creerServeur() {
        CompteLicence compte = new CompteLicence();
        compte.setLogin("compte-ident-" + UUID.randomUUID());
        compte.setMotDePasseHash(passwordEncoder.encode("x"));
        compte.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        compte.setFrequence(CompteLicence.Frequence.MENSUEL);
        compte.setNombreServeursAutorises(1);
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(comptes.save(compte).getId());
        s.setRole(com.logicielpourtous.site.features.commun.ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        return serveurs.save(s).getId();
    }
}
