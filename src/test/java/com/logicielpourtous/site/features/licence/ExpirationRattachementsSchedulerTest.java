package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.ServerRole;

/** Expiration des demandes d'acceptation : balayage horaire sur le Maitre seulement. Vraie base, transaction annulee. */
@SpringBootTest
@Transactional
class ExpirationRattachementsSchedulerTest {

    @Autowired private ExpirationRattachementsScheduler planificateur;
    @Autowired private CompteLicenceRepository compteLicenceRepository;
    @Autowired private LicenceServeurRepository licenceServeurRepository;
    @Autowired private IdentiteCompteRepository identiteCompteRepository;
    @Autowired private RattachementCompteRepository rattachementCompteRepository;

    @Test
    void le_planificateur_expire_les_demandes_de_plus_de_7_jours() {
        Instant maintenant = Instant.now();
        LicenceServeur serveur = serveur();
        RattachementCompte depassee = rattachement(serveur, RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION,
                maintenant.minus(Duration.ofMinutes(5)));
        RattachementCompte valable = rattachement(serveur, RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION,
                maintenant.plus(Duration.ofDays(6)));
        RattachementCompte acceptee = rattachement(serveur, RattachementCompte.Etat.EN_ATTENTE_ACTIVATION,
                maintenant.minus(Duration.ofDays(1)));
        RattachementCompte refusee = rattachement(serveur, RattachementCompte.Etat.REFUSE,
                maintenant.minus(Duration.ofDays(1)));

        assertThat(planificateur.expirerAvant(maintenant)).isGreaterThanOrEqualTo(1);

        RattachementCompte apres = relire(depassee);
        assertThat(apres.getEtat()).isEqualTo(RattachementCompte.Etat.EXPIRE);
        assertThat(apres.getJetonHash()).isNull();
        assertThat(apres.getDecideA()).isNull();
        assertThat(relire(valable).getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        assertThat(relire(valable).getJetonHash()).isNotNull();
        assertThat(relire(acceptee).getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACTIVATION);
        assertThat(relire(refusee).getEtat()).isEqualTo(RattachementCompte.Etat.REFUSE);

        // Idempotent : un second passage (ou une seconde instance en bleu-vert) ne change plus rien.
        planificateur.expirerAvant(maintenant);
        assertThat(relire(depassee).getEtat()).isEqualTo(RattachementCompte.Etat.EXPIRE);
        assertThat(relire(valable).getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
    }

    @Test
    void le_planificateur_n_est_pas_cree_hors_du_Maitre() {
        // Pas de classe @Configuration imbriquee : elle remplacerait la configuration de @SpringBootTest.
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(RattachementCompteRepository.class, () -> mock(RattachementCompteRepository.class))
                .withUserConfiguration(ExpirationRattachementsScheduler.class);
        runner.withPropertyValues("app.role=CLIENT")
                .run(c -> assertThat(c).doesNotHaveBean(ExpirationRattachementsScheduler.class));
        runner.withPropertyValues("app.role=partner")
                .run(c -> assertThat(c).doesNotHaveBean(ExpirationRattachementsScheduler.class));
        runner.withPropertyValues("app.role=MASTER")
                .run(c -> assertThat(c).hasSingleBean(ExpirationRattachementsScheduler.class));
    }

    @Test
    void s_execute_toutes_les_heures_et_une_erreur_n_arrete_pas_la_planification() throws Exception {
        Scheduled s = ExpirationRattachementsScheduler.class.getMethod("expirer").getAnnotation(Scheduled.class);
        assertThat(s).isNotNull();
        assertThat(s.fixedDelay()).isEqualTo(Duration.ofHours(1).toMillis());

        RattachementCompteRepository enPanne = mock(RattachementCompteRepository.class);
        when(enPanne.expirerAvant(any(), any(), any())).thenThrow(new IllegalStateException("base"));
        assertThatCode(() -> new ExpirationRattachementsScheduler(enPanne).expirer()).doesNotThrowAnyException();
    }

    // ── utilitaires ──────────────────────────────────────────────────────────

    private RattachementCompte relire(RattachementCompte r) {
        return rattachementCompteRepository.findById(r.getId()).orElseThrow();
    }

    private RattachementCompte rattachement(LicenceServeur serveur, RattachementCompte.Etat etat, Instant expireA) {
        IdentiteCompte i = new IdentiteCompte();
        i.setEmail(UUID.randomUUID() + "@exemple.test");
        i = identiteCompteRepository.saveAndFlush(i);
        RattachementCompte r = new RattachementCompte();
        r.setIdentiteId(i.getId());
        r.setLicenceServeurId(serveur.getId());
        r.setSocieteIdServeur(42L);
        r.setRole("COLLABORATEUR");
        r.setEtat(etat);
        r.setJetonHash(LicenceCles.hash(LicenceCles.generate()));
        r.setExpireA(expireA);
        return rattachementCompteRepository.saveAndFlush(r);
    }

    private LicenceServeur serveur() {
        CompteLicence c = new CompteLicence();
        c.setLogin("compte-licence-" + UUID.randomUUID());
        c.setMotDePasseHash("x");
        c.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        c.setFrequence(CompteLicence.Frequence.MENSUEL);
        c.setNombreServeursAutorises(5);
        c.setActif(true);
        c = compteLicenceRepository.save(c);
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(c.getId());
        s.setRole(ServerRole.CLIENT);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        return licenceServeurRepository.save(s);
    }
}
