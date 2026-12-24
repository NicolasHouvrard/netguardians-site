package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.identite.NumerosSociete;

/**
 * Approbation d'une demande de nouveau serveur par l'ADMIN Serveur : fiche serveur + licence + partenaire principal
 * crees en UNE transaction. Classe VOLONTAIREMENT non transactionnelle : les ecritures sont reellement validees (ou
 * annulees), ce qui seul permet de tester la concurrence et le retour arriere ; les lignes sont nettoyees apres chaque test.
 */
@SpringBootTest
class DemandeServeurApprobationTest {

    @Autowired private DemandeServeurService service;
    @Autowired private DemandeServeurRepository demandes;
    @Autowired private LicenceServeurRepository serveurs;
    @Autowired private CompteLicenceRepository comptes;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PartenairePrincipalMaitreService principal;

    private final List<Long> demandesCreees = new ArrayList<>();
    private final List<Long> serveursCrees = new ArrayList<>();
    private final List<Long> comptesCrees = new ArrayList<>();

    @AfterEach
    void nettoyer() {
        // Les serveurs et comptes crees PAR l'approbation sont retrouves par le SIREN / le login deduits des demandes.
        for (Long id : demandesCreees) {
            demandes.findById(id).ifPresent(d -> {
                serveurs.findAll().stream()
                        .filter(s -> d.getSiren().equals(s.getPartenairePrincipalSiren()))
                        .forEach(s -> {
                            serveursCrees.add(s.getId());
                            comptesCrees.add(s.getCompteId());
                        });
            });
        }
        demandes.deleteAllById(demandesCreees);
        serveurs.deleteAllById(serveursCrees);
        comptes.deleteAllById(comptesCrees);
    }

    @Test
    void approuverCreeLeServeurLaLicenceEtDesigneLeDemandeurCommePrincipal() {
        DemandeServeur d = demande(sirenValide(), "Societe Approuvee");

        DemandeServeurService.Approbation res = service.approuver(d.getId(), "admin-serveur@exemple.test");

        DemandeServeur apres = demandes.findById(d.getId()).orElseThrow();
        assertThat(apres.getStatut()).isEqualTo(DemandeServeur.TRAITEE);
        assertThat(apres.getTraiteePar()).isEqualTo("admin-serveur@exemple.test");
        assertThat(apres.getTraiteeA()).isNotNull();

        LicenceServeur cree = serveurs.findAll().stream()
                .filter(s -> d.getSiren().equals(s.getPartenairePrincipalSiren())).findFirst().orElseThrow();
        assertThat(cree.getRole()).isEqualTo(ServerRole.PARTNER);
        assertThat(cree.getStatut()).isEqualTo(LicenceServeur.LicenceServeurStatut.ACTIF);
        assertThat(cree.getPartenairePrincipalRaisonSociale()).isEqualTo("Societe Approuvee");
        assertThat(cree.getPartenairePrincipalEmail()).isEqualTo("contact@exemple.test");
        // Aucune cle API n'est generee ici : elle ne naitra qu'a l'enrolement reel de la machine.
        assertThat(cree.getCleApiHash()).isNull();
        // Le serveur est une reservation : l'identifiant d'installation n'existe pas encore.
        assertThat(cree.getIdentifiantInstallationStable()).isNull();

        CompteLicence compte = comptes.findById(cree.getCompteId()).orElseThrow();
        assertThat(compte.isActif()).isTrue();
        assertThat(compte.getNombreServeursAutorises()).isEqualTo(1);
        // Le siege du principal est gratuit : le siege unique reste disponible pour un serveur client.
        assertThat(compte.isSiegePrincipalGratuit()).isTrue();
        assertThat(compte.getLogin()).isEqualTo(res.login());
        assertThat(passwordEncoder.matches(res.motDePasse(), compte.getMotDePasseHash())).isTrue();
        assertThat(compte.getMotDePasseHash()).isNotEqualTo(res.motDePasse());
    }

    @Test
    void uneDoubleApprobationConcurrenteNeCreeQuUnSeulServeur() throws Exception {
        DemandeServeur d = demande(sirenValide(), "Societe Concurrente");
        int fils = 4;
        ExecutorService pool = Executors.newFixedThreadPool(fils);
        CountDownLatch depart = new CountDownLatch(1);
        List<Future<Boolean>> resultats = new ArrayList<>();
        for (int i = 0; i < fils; i++) {
            Callable<Boolean> tache = () -> {
                depart.await();
                try {
                    service.approuver(d.getId(), "admin");
                    return true;
                } catch (RuntimeException e) {
                    return false;
                }
            };
            resultats.add(pool.submit(tache));
        }
        depart.countDown();
        int reussites = 0;
        for (Future<Boolean> f : resultats) {
            if (f.get()) {
                reussites++;
            }
        }
        pool.shutdown();

        assertThat(reussites).isEqualTo(1);
        long crees = serveurs.findAll().stream()
                .filter(s -> d.getSiren().equals(s.getPartenairePrincipalSiren())).count();
        assertThat(crees).isEqualTo(1);
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo(DemandeServeur.TRAITEE);
    }

    @Test
    void uneDemandeDejaTranchee_NEstPasApprouvee() {
        DemandeServeur d = demande(sirenValide(), "Deja Refusee");
        service.refuser(d.getId(), "admin");
        long avant = serveurs.count();

        assertThatThrownBy(() -> service.approuver(d.getId(), "admin")).isInstanceOf(IllegalStateException.class);

        assertThat(serveurs.count()).isEqualTo(avant);
    }

    @Test
    void unSirenDejaPrincipalAilleursEstRefuseProprement() {
        String siren = sirenValide();
        DemandeServeur premiere = demande(siren, "Premiere");
        DemandeServeur seconde = demande(siren, "Seconde");
        service.approuver(premiere.getId(), "admin");
        long serveursAvant = serveurs.count();
        long comptesAvant = comptes.count();

        assertThatThrownBy(() -> service.approuver(seconde.getId(), "admin"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("déjà partenaire principal");

        assertThat(serveurs.count()).isEqualTo(serveursAvant);
        assertThat(comptes.count()).isEqualTo(comptesAvant);
        assertThat(demandes.findById(seconde.getId()).orElseThrow().getStatut()).isEqualTo(DemandeServeur.RECUE);
    }

    @Test
    void deuxDemandesDifferentesDuMemeSirenApprouveesEnParalleleNeCreentQuUnServeur() throws Exception {
        String siren = sirenValide();
        DemandeServeur a = demande(siren, "Societe A");
        DemandeServeur b = demande(siren, "Societe B");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch depart = new CountDownLatch(1);
        List<Future<Boolean>> resultats = new ArrayList<>();
        for (DemandeServeur d : List.of(a, b)) {
            resultats.add(pool.submit(() -> {
                depart.await();
                try {
                    service.approuver(d.getId(), "admin");
                    return true;
                } catch (RuntimeException e) {
                    return false;
                }
            }));
        }
        depart.countDown();
        int reussites = 0;
        for (Future<Boolean> f : resultats) {
            if (f.get()) {
                reussites++;
            }
        }
        pool.shutdown();

        assertThat(reussites).isEqualTo(1);
        assertThat(serveurs.findAll().stream().filter(s -> siren.equals(s.getPartenairePrincipalSiren())).count())
                .isEqualTo(1);
    }

    @Test
    void approuverPuisDesignerALaMainLeMemeSirenAilleursEstRefuse() {
        String siren = sirenValide();
        DemandeServeur d = demande(siren, "Societe Approuvee");
        service.approuver(d.getId(), "admin");
        LicenceServeur autre = serveurs.findById(d.getLicenceServeurId()).orElseThrow();

        assertThatThrownBy(() -> principal.definir(autre.getId(), siren, "Autre", "x@y.fr", "admin"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("déjà partenaire principal");
        assertThat(serveurs.findById(autre.getId()).orElseThrow().getPartenairePrincipalSiren()).isNull();
    }

    @Test
    void uneDemandeInconnueEstRefusee() {
        assertThatThrownBy(() -> service.approuver(Long.MAX_VALUE, "admin")).isInstanceOf(IllegalArgumentException.class);
    }

    // ── utilitaires ──────────────────────────────────────────────────────────

    private DemandeServeur demande(String siren, String raison) {
        CompteLicence c = new CompteLicence();
        c.setLogin("compte-licence-" + UUID.randomUUID());
        c.setMotDePasseHash("x");
        c.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        c.setFrequence(CompteLicence.Frequence.MENSUEL);
        c.setNombreServeursAutorises(5);
        c.setActif(true);
        c = comptes.save(c);
        comptesCrees.add(c.getId());
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(c.getId());
        s.setRole(ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        s = serveurs.save(s);
        serveursCrees.add(s.getId());
        DemandeServeur d = new DemandeServeur();
        d.setLicenceServeurId(s.getId());
        d.setSiren(siren);
        d.setRaisonSociale(raison);
        d.setEmail("contact@exemple.test");
        d.setMotif("motif");
        d = demandes.saveAndFlush(d);
        demandesCreees.add(d.getId());
        return d;
    }

    /** SIREN valide (Luhn) aleatoire, pour ne jamais heurter une ligne laissee par un autre test. */
    static String sirenValide() {
        while (true) {
            long base = 100_000_000L + (long) (Math.random() * 899_999_990L);
            String s = String.valueOf(base);
            if (NumerosSociete.sirenValide(s)) {
                return s;
            }
        }
    }
}
