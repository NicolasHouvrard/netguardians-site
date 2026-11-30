package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;

/**
 * Application de la liste du Maitre sur un serveur enrole : contrat des comptes simule en memoire, client du Maitre
 * et table locale simules.
 */
class SynchronisationAdministrateursTest {

    /** Comptes locaux en memoire : e-mail -> (actif, administrateur). */
    static class ComptesEnMemoire implements ComptesAdministrateurs {
        final Map<String, StatutCompte> comptes = new ConcurrentHashMap<>();
        final AtomicInteger creations = new AtomicInteger();
        final AtomicInteger promotions = new AtomicInteger();
        volatile long lenteurCreationMs;

        @Override
        public Optional<StatutCompte> trouver(String email) {
            return Optional.ofNullable(comptes.get(email));
        }

        @Override
        public void creerAdministrateurSansMotDePasse(String email) {
            creations.incrementAndGet();
            if (lenteurCreationMs > 0) {
                try {
                    Thread.sleep(lenteurCreationMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (comptes.putIfAbsent(email, new StatutCompte(true, true, true)) != null) {
                throw new IllegalStateException("doublon : " + email);
            }
        }

        @Override
        public void accorderAdministrateur(String email) {
            promotions.incrementAndGet();
            comptes.computeIfPresent(email, (e, s) -> new StatutCompte(s.actif(), true, s.emailVerifie()));
        }

        @Override
        public void retirerAdministrateur(String email) {
            comptes.computeIfPresent(email, (e, s) -> new StatutCompte(s.actif(), false, s.emailVerifie()));
        }

        @Override
        public void desactiver(String email) {
            comptes.computeIfPresent(email, (e, s) -> new StatutCompte(false, s.administrateur(), s.emailVerifie()));
        }

        @Override
        public long compterAdministrateursActifs() {
            return comptes.values().stream().filter(s -> s.actif() && s.administrateur()).count();
        }
    }

    private static final String SECOURS = "secours@local.test";

    private ComptesEnMemoire comptes;
    private LicenceClient client;
    private final Map<String, AdministrateurFedereLocal> locaux = new ConcurrentHashMap<>();
    private SynchronisationAdministrateurs synchro;

    @BeforeEach
    void preparer() {
        comptes = new ComptesEnMemoire();
        comptes.comptes.put(SECOURS, new ComptesAdministrateurs.StatutCompte(true, true, true));
        client = mock(LicenceClient.class);
        AdministrateurFedereLocalRepository repo = mock(AdministrateurFedereLocalRepository.class);
        when(repo.findAll()).thenAnswer(i -> new ArrayList<>(locaux.values()));
        when(repo.findById(any())).thenAnswer(i -> Optional.ofNullable(locaux.get((String) i.getArgument(0))));
        when(repo.save(any())).thenAnswer(i -> {
            AdministrateurFedereLocal l = i.getArgument(0);
            locaux.put(l.getEmail(), l);
            return l;
        });
        org.mockito.Mockito.doAnswer(i -> {
            locaux.remove(((AdministrateurFedereLocal) i.getArgument(0)).getEmail());
            return null;
        }).when(repo).delete(any());
        synchro = new SynchronisationAdministrateurs(client, comptes, repo);
    }

    private void maitreRenvoie(String... emails) {
        when(client.lireAdministrateurs())
                .thenReturn(Optional.of(new LicenceClient.AdministrateursLus(7L, List.of(emails))));
    }

    private void maitreRenvoie(List<String> emails) {
        when(client.lireAdministrateurs())
                .thenReturn(Optional.of(new LicenceClient.AdministrateursLus(7L, emails)));
    }

    private void noter(String email, boolean cree, boolean role) {
        AdministrateurFedereLocal l = new AdministrateurFedereLocal();
        l.setEmail(email);
        l.setCompteCreeParSynchro(cree);
        l.setRoleAjouteParSynchro(role);
        locaux.put(email, l);
    }

    private ComptesAdministrateurs.StatutCompte statut(String email) {
        return comptes.comptes.get(email);
    }

    @Test
    void cree_un_compte_manquant_et_note_compte_cree() {
        maitreRenvoie("  Nouveau@Exemple.ORG ");

        synchro.synchroniser();

        assertThat(statut("nouveau@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
        assertThat(locaux).containsOnlyKeys("nouveau@exemple.org");
        assertThat(locaux.get("nouveau@exemple.org").isCompteCreeParSynchro()).isTrue();
        assertThat(locaux.get("nouveau@exemple.org").getAjouteA()).isNotNull();
    }

    @Test
    void promeut_un_compte_existant_et_note_role_ajoute() {
        comptes.comptes.put("membre@exemple.org", new ComptesAdministrateurs.StatutCompte(true, false, true));
        maitreRenvoie("membre@exemple.org");

        synchro.synchroniser();

        assertThat(statut("membre@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
        assertThat(comptes.creations.get()).isZero();
        AdministrateurFedereLocal l = locaux.get("membre@exemple.org");
        assertThat(l.isCompteCreeParSynchro()).isFalse();
        assertThat(l.isRoleAjouteParSynchro()).isTrue();
    }

    @Test
    void ne_change_rien_pour_un_compte_deja_administrateur() {
        comptes.comptes.put("chef@exemple.org", new ComptesAdministrateurs.StatutCompte(true, true, true));
        maitreRenvoie("chef@exemple.org");

        synchro.synchroniser();

        assertThat(statut("chef@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
        assertThat(locaux).isEmpty();
        assertThat(comptes.creations.get()).isZero();
        assertThat(comptes.promotions.get()).isZero();
    }

    @Test
    void ne_promeut_pas_un_compte_dont_l_email_n_est_pas_verifie() {
        comptes.comptes.put("inscrit@exemple.org", new ComptesAdministrateurs.StatutCompte(true, false, false));
        maitreRenvoie("inscrit@exemple.org");

        synchro.synchroniser();

        assertThat(statut("inscrit@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, false, false));
        assertThat(comptes.promotions.get()).isZero();
        assertThat(locaux).isEmpty();
    }

    @Test
    void n_active_pas_un_compte_inactif() {
        comptes.comptes.put("dormant@exemple.org", new ComptesAdministrateurs.StatutCompte(false, false, true));
        maitreRenvoie("dormant@exemple.org");

        synchro.synchroniser();

        assertThat(statut("dormant@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(false, false, true));
        assertThat(locaux).isEmpty();
    }

    @Test
    void retire_le_role_d_un_compte_promu_absent_de_la_liste() {
        comptes.comptes.put("promu@exemple.org", new ComptesAdministrateurs.StatutCompte(true, true, true));
        noter("promu@exemple.org", false, true);
        maitreRenvoie();

        synchro.synchroniser();

        assertThat(statut("promu@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, false, true));
        assertThat(locaux).isEmpty();
        assertThat(statut(SECOURS)).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
    }

    @Test
    void retire_et_desactive_un_compte_cree_absent_de_la_liste() {
        comptes.comptes.put("cree@exemple.org", new ComptesAdministrateurs.StatutCompte(true, true, true));
        noter("cree@exemple.org", true, true);
        maitreRenvoie("autre@exemple.org");

        synchro.synchroniser();

        assertThat(statut("cree@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(false, false, true));
        assertThat(locaux).containsOnlyKeys("autre@exemple.org");
    }

    @Test
    void ne_touche_jamais_un_compte_non_note() {
        comptes.comptes.put("local-admin@exemple.org", new ComptesAdministrateurs.StatutCompte(true, true, true));
        comptes.comptes.put("local-user@exemple.org", new ComptesAdministrateurs.StatutCompte(true, false, true));
        maitreRenvoie();

        synchro.synchroniser();

        assertThat(statut("local-admin@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
        assertThat(statut("local-user@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, false, true));
        assertThat(statut(SECOURS)).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
    }

    @Test
    void liste_vide_ne_retire_pas_le_dernier_administrateur_actif() {
        comptes.comptes.remove(SECOURS);
        comptes.comptes.put("seul@exemple.org", new ComptesAdministrateurs.StatutCompte(true, true, true));
        comptes.comptes.put("deja-inactif@exemple.org", new ComptesAdministrateurs.StatutCompte(false, true, true));
        noter("seul@exemple.org", true, true);
        noter("deja-inactif@exemple.org", false, true);
        maitreRenvoie();

        synchro.synchroniser();

        assertThat(statut("seul@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
        assertThat(statut("deja-inactif@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(false, true, true));
        assertThat(locaux).containsOnlyKeys("seul@exemple.org", "deja-inactif@exemple.org");
        assertThat(comptes.compterAdministrateursActifs()).isEqualTo(1);
    }

    @Test
    void echec_du_maitre_ne_change_rien() {
        comptes.comptes.put("promu@exemple.org", new ComptesAdministrateurs.StatutCompte(true, true, true));
        noter("promu@exemple.org", false, true);
        when(client.lireAdministrateurs()).thenReturn(Optional.empty());

        synchro.synchroniser();

        assertThat(statut("promu@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
        assertThat(locaux).containsOnlyKeys("promu@exemple.org");
        assertThat(comptes.creations.get()).isZero();

        // Une exception inattendue du client n'en change pas davantage et ne sort pas.
        when(client.lireAdministrateurs()).thenThrow(new IllegalStateException("panne"));
        synchro.synchroniser();
        assertThat(statut("promu@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
        assertThat(locaux).containsOnlyKeys("promu@exemple.org");
    }

    @Test
    void emails_invalides_ou_doublons_ou_trop_nombreux_sont_ecartes_ou_la_liste_rejetee() {
        String tropLong = "a".repeat(250) + "@x.org"; // 256 caracteres
        java.util.ArrayList<String> brute = new java.util.ArrayList<>(
                List.of("A@Exemple.org", "a@exemple.org", " a@exemple.org ", "pas-un-email", "x@y@z", "a b@c.d", "", tropLong));
        brute.add(null);
        maitreRenvoie(brute);

        synchro.synchroniser();

        assertThat(comptes.creations.get()).isEqualTo(1);
        assertThat(locaux).containsOnlyKeys("a@exemple.org");
        assertThat(comptes.comptes).containsOnlyKeys(SECOURS, "a@exemple.org");

        // Plus de 200 e-mails : la liste est rejetee en entier, rien ne change (meme pas le retrait de a@).
        List<String> enorme = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            enorme.add("admin" + i + "@exemple.org");
        }
        maitreRenvoie(enorme);

        synchro.synchroniser();

        assertThat(comptes.creations.get()).isEqualTo(1);
        assertThat(locaux).containsOnlyKeys("a@exemple.org");
        assertThat(statut("a@exemple.org")).isEqualTo(new ComptesAdministrateurs.StatutCompte(true, true, true));
    }

    @Test
    void deux_passages_concurrents_ne_creent_pas_de_doublon() throws Exception {
        comptes.lenteurCreationMs = 300;
        maitreRenvoie("concurrent@exemple.org");
        CountDownLatch depart = new CountDownLatch(1);
        List<Throwable> erreurs = java.util.Collections.synchronizedList(new ArrayList<>());
        Runnable passage = () -> {
            try {
                depart.await();
                synchro.synchroniser();
            } catch (Throwable t) {
                erreurs.add(t);
            }
        };
        Thread t1 = new Thread(passage);
        Thread t2 = new Thread(passage);
        t1.start();
        t2.start();
        depart.countDown();
        t1.join(TimeUnit.SECONDS.toMillis(10));
        t2.join(TimeUnit.SECONDS.toMillis(10));

        assertThat(erreurs).isEmpty();
        assertThat(comptes.creations.get()).isEqualTo(1);
        assertThat(locaux).containsOnlyKeys("concurrent@exemple.org");
    }
}
