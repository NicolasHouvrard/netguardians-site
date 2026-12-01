package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;

/**
 * Application de la liste du Maitre sur un serveur enrole : contrat des comptes simule en memoire, client du Maitre
 * et table locale simules. L'atomicite compte + ligne locale est verifiee sur la vraie base par
 * {@code SynchronisationAdministrateursTransactionTest}.
 */
class SynchronisationAdministrateursTest {

    /** Etat observable d'un compte en memoire. */
    record Etat(boolean actif, boolean administrateur) {}

    static final class Compte {
        final long id;
        volatile String email;
        volatile boolean actif;
        volatile boolean administrateur;
        volatile boolean verifie;

        Compte(long id, String email, boolean actif, boolean administrateur, boolean verifie) {
            this.id = id;
            this.email = email;
            this.actif = actif;
            this.administrateur = administrateur;
            this.verifie = verifie;
        }

        ComptesAdministrateurs.StatutCompte statut() {
            return new ComptesAdministrateurs.StatutCompte(id, email, actif, administrateur, verifie, false);
        }
    }

    /** Comptes locaux en memoire. */
    static class ComptesEnMemoire implements ComptesAdministrateurs {
        final Map<Long, Compte> comptes = new ConcurrentHashMap<>();
        final AtomicLong ids = new AtomicLong(100);
        final AtomicInteger creations = new AtomicInteger();
        final AtomicInteger promotions = new AtomicInteger();
        final Set<String> creationsEnEchec = ConcurrentHashMap.newKeySet();
        volatile long lenteurCreationMs;

        Compte ajouter(String email, boolean actif, boolean administrateur, boolean verifie) {
            Compte c = new Compte(ids.incrementAndGet(), email, actif, administrateur, verifie);
            comptes.put(c.id, c);
            return c;
        }

        Optional<Compte> parEmail(String email) {
            return comptes.values().stream().filter(c -> c.email.equals(email)).findFirst();
        }

        @Override
        public Optional<StatutCompte> trouver(String email) {
            return parEmail(email).map(Compte::statut);
        }

        @Override
        public Optional<StatutCompte> trouverParId(Long userId) {
            return Optional.ofNullable(userId == null ? null : comptes.get(userId)).map(Compte::statut);
        }

        @Override
        public long creerAdministrateurSansMotDePasse(String email) {
            creations.incrementAndGet();
            if (lenteurCreationMs > 0) {
                try {
                    Thread.sleep(lenteurCreationMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (creationsEnEchec.contains(email)) {
                throw new IllegalStateException("echec simule");
            }
            synchronized (this) {
                if (parEmail(email).isPresent()) {
                    throw new IllegalStateException("doublon");
                }
                return ajouter(email, true, true, true).id;
            }
        }

        @Override
        public long accorderAdministrateur(String email) {
            promotions.incrementAndGet();
            Compte c = parEmail(email).orElseThrow();
            c.administrateur = true;
            return c.id;
        }

        @Override
        public void retirerAdministrateur(Long userId) {
            comptes.get(userId).administrateur = false;
        }

        @Override
        public void desactiver(Long userId) {
            comptes.get(userId).actif = false;
        }

        final AtomicInteger reactivations = new AtomicInteger();

        @Override
        public void reactiverAdministrateur(Long userId) {
            reactivations.incrementAndGet();
            Compte c = comptes.get(userId);
            c.actif = true;
            c.administrateur = true;
        }

        @Override
        public long compterAdministrateursActifs() {
            return comptes.values().stream().filter(c -> c.actif && c.administrateur).count();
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
        comptes.ajouter(SECOURS, true, true, true);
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
        synchro = new SynchronisationAdministrateurs(client, comptes, repo, TransactionOperations.withoutTransaction());
    }

    private void maitreRenvoie(String... emails) {
        maitreRenvoie(List.of(emails));
    }

    private void maitreRenvoie(List<String> emails) {
        when(client.lireAdministrateurs())
                .thenReturn(Optional.of(new LicenceClient.AdministrateursLus(7L, emails)));
    }

    private void noter(Compte c, boolean cree, boolean role) {
        noter(c.email, c.id, cree, role);
    }

    private void noter(String email, Long userId, boolean cree, boolean role) {
        AdministrateurFedereLocal l = new AdministrateurFedereLocal();
        l.setEmail(email);
        l.setUserId(userId);
        l.setCompteCreeParSynchro(cree);
        l.setRoleAjouteParSynchro(role);
        locaux.put(email, l);
    }

    private Etat etat(String email) {
        return comptes.parEmail(email).map(c -> new Etat(c.actif, c.administrateur)).orElse(null);
    }

    private Etat etat(Compte c) {
        return new Etat(c.actif, c.administrateur);
    }

    private static final Etat ACTIF_ADMIN = new Etat(true, true);
    private static final Etat ACTIF = new Etat(true, false);
    private static final Etat INACTIF = new Etat(false, false);

    @Test
    void cree_un_compte_manquant_et_note_compte_cree() {
        maitreRenvoie("  Nouveau@Exemple.ORG ");

        synchro.synchroniser();

        assertThat(etat("nouveau@exemple.org")).isEqualTo(ACTIF_ADMIN);
        assertThat(locaux).containsOnlyKeys("nouveau@exemple.org");
        AdministrateurFedereLocal l = locaux.get("nouveau@exemple.org");
        assertThat(l.isCompteCreeParSynchro()).isTrue();
        assertThat(l.getUserId()).isEqualTo(comptes.parEmail("nouveau@exemple.org").orElseThrow().id);
        assertThat(l.getAjouteA()).isNotNull();
    }

    @Test
    void promeut_un_compte_existant_et_note_role_ajoute() {
        Compte membre = comptes.ajouter("membre@exemple.org", true, false, true);
        maitreRenvoie("membre@exemple.org");

        synchro.synchroniser();

        assertThat(etat(membre)).isEqualTo(ACTIF_ADMIN);
        assertThat(comptes.creations.get()).isZero();
        AdministrateurFedereLocal l = locaux.get("membre@exemple.org");
        assertThat(l.isCompteCreeParSynchro()).isFalse();
        assertThat(l.isRoleAjouteParSynchro()).isTrue();
        assertThat(l.getUserId()).isEqualTo(membre.id);
    }

    @Test
    void une_re_promotion_conserve_l_indication_compte_cree() {
        // Compte cree par la synchronisation, puis son role retire a la main : il est re-promu.
        Compte cree = comptes.ajouter("cree@exemple.org", true, false, true);
        noter(cree, true, true);
        maitreRenvoie("cree@exemple.org");

        synchro.synchroniser();

        assertThat(etat(cree)).isEqualTo(ACTIF_ADMIN);
        assertThat(locaux.get("cree@exemple.org").isCompteCreeParSynchro()).isTrue();

        // A sa sortie de la liste, il est donc desactive comme tout compte cree par la synchronisation.
        maitreRenvoie();
        synchro.synchroniser();
        assertThat(etat(cree)).isEqualTo(INACTIF);
    }

    @Test
    void ne_change_rien_pour_un_compte_deja_administrateur() {
        Compte chef = comptes.ajouter("chef@exemple.org", true, true, true);
        maitreRenvoie("chef@exemple.org");

        synchro.synchroniser();

        assertThat(etat(chef)).isEqualTo(ACTIF_ADMIN);
        assertThat(locaux).isEmpty();
        assertThat(comptes.creations.get()).isZero();
        assertThat(comptes.promotions.get()).isZero();
    }

    @Test
    void ne_promeut_pas_un_compte_dont_l_email_n_est_pas_verifie() {
        Compte inscrit = comptes.ajouter("inscrit@exemple.org", true, false, false);
        maitreRenvoie("inscrit@exemple.org");

        synchro.synchroniser();

        assertThat(etat(inscrit)).isEqualTo(ACTIF);
        assertThat(comptes.promotions.get()).isZero();
        assertThat(locaux).isEmpty();
    }

    @Test
    void n_active_pas_un_compte_inactif() {
        Compte dormant = comptes.ajouter("dormant@exemple.org", false, false, true);
        maitreRenvoie("dormant@exemple.org");

        synchro.synchroniser();

        assertThat(etat(dormant)).isEqualTo(INACTIF);
        assertThat(locaux).isEmpty();
    }

    @Test
    void retire_le_role_d_un_compte_promu_absent_de_la_liste() {
        Compte promu = comptes.ajouter("promu@exemple.org", true, true, true);
        noter(promu, false, true);
        maitreRenvoie();

        synchro.synchroniser();

        assertThat(etat(promu)).isEqualTo(ACTIF);
        assertThat(locaux).isEmpty();
        assertThat(etat(SECOURS)).isEqualTo(ACTIF_ADMIN);
    }

    @Test
    void retire_et_desactive_un_compte_cree_absent_de_la_liste() {
        Compte cree = comptes.ajouter("cree@exemple.org", true, true, true);
        noter(cree, true, true);
        maitreRenvoie("autre@exemple.org");

        synchro.synchroniser();

        assertThat(etat(cree)).isEqualTo(INACTIF);
        // La ligne du compte cree est gardee, marquee desactivee par la synchronisation.
        assertThat(locaux).containsOnlyKeys("autre@exemple.org", "cree@exemple.org");
        assertThat(locaux.get("cree@exemple.org").isDesactiveParSynchro()).isTrue();
        assertThat(locaux.get("autre@exemple.org").isDesactiveParSynchro()).isFalse();
    }

    @Test
    void un_compte_cree_retire_puis_remis_dans_la_liste_est_reactive() {
        maitreRenvoie("va-vient@exemple.org");
        synchro.synchroniser();
        Compte c = comptes.parEmail("va-vient@exemple.org").orElseThrow();

        maitreRenvoie();
        synchro.synchroniser();
        assertThat(etat(c)).isEqualTo(INACTIF);

        // Un passage de plus sans l'adresse ne refait rien (ligne deja marquee).
        synchro.synchroniser();
        assertThat(etat(c)).isEqualTo(INACTIF);

        maitreRenvoie("va-vient@exemple.org");
        synchro.synchroniser();

        assertThat(etat(c)).isEqualTo(ACTIF_ADMIN);
        assertThat(comptes.creations.get()).isEqualTo(1);
        assertThat(comptes.reactivations.get()).isEqualTo(1);
        AdministrateurFedereLocal l = locaux.get("va-vient@exemple.org");
        assertThat(l.isDesactiveParSynchro()).isFalse();
        assertThat(l.isCompteCreeParSynchro()).isTrue();
        assertThat(l.getUserId()).isEqualTo(c.id);

        // Et il est de nouveau retire normalement ensuite.
        maitreRenvoie();
        synchro.synchroniser();
        assertThat(etat(c)).isEqualTo(INACTIF);
    }

    @Test
    void un_compte_cree_desactive_par_quelqu_un_d_autre_n_est_pas_reactive() {
        Compte cree = comptes.ajouter("cree@exemple.org", false, true, true); // desactive a la main
        noter(cree, true, true);
        maitreRenvoie();
        synchro.synchroniser();

        assertThat(locaux).doesNotContainKey("cree@exemple.org");

        maitreRenvoie("cree@exemple.org");
        synchro.synchroniser();

        assertThat(etat(cree).actif()).isFalse();
        assertThat(comptes.reactivations.get()).isZero();
    }

    @Test
    void une_ligne_desactivee_dont_le_compte_a_ete_reactive_a_la_main_suit_le_chemin_normal() {
        maitreRenvoie("main@exemple.org");
        synchro.synchroniser();
        Compte c = comptes.parEmail("main@exemple.org").orElseThrow();
        maitreRenvoie();
        synchro.synchroniser();
        c.actif = true; // reactive a la main, sans role

        maitreRenvoie("main@exemple.org");
        synchro.synchroniser();

        assertThat(etat(c)).isEqualTo(ACTIF_ADMIN);
        assertThat(comptes.reactivations.get()).isZero();
        assertThat(comptes.promotions.get()).isEqualTo(1);
        assertThat(locaux.get("main@exemple.org").isDesactiveParSynchro()).isFalse();
        assertThat(locaux.get("main@exemple.org").isCompteCreeParSynchro()).isTrue();
    }

    @Test
    void une_ligne_desactivee_dont_le_compte_a_change_d_adresse_cede_la_place_a_un_nouveau_compte() {
        maitreRenvoie("parti@exemple.org");
        synchro.synchroniser();
        Compte ancien = comptes.parEmail("parti@exemple.org").orElseThrow();
        maitreRenvoie();
        synchro.synchroniser();
        ancien.email = "renomme@exemple.org";

        maitreRenvoie("parti@exemple.org");
        synchro.synchroniser();

        assertThat(etat(ancien)).isEqualTo(INACTIF);
        assertThat(etat("parti@exemple.org")).isEqualTo(ACTIF_ADMIN);
        AdministrateurFedereLocal l = locaux.get("parti@exemple.org");
        assertThat(l.getUserId()).isEqualTo(comptes.parEmail("parti@exemple.org").orElseThrow().id);
        assertThat(l.isDesactiveParSynchro()).isFalse();
        assertThat(comptes.reactivations.get()).isZero();
    }

    @Test
    void une_ligne_desactivee_ne_compte_pas_et_n_empeche_pas_les_retraits() {
        maitreRenvoie("dort@exemple.org", "actif@exemple.org");
        synchro.synchroniser();
        maitreRenvoie("actif@exemple.org");
        synchro.synchroniser();
        Compte dort = comptes.parEmail("dort@exemple.org").orElseThrow();
        assertThat(etat(dort)).isEqualTo(INACTIF);

        maitreRenvoie();
        synchro.synchroniser();

        assertThat(etat("actif@exemple.org")).isEqualTo(INACTIF);
        assertThat(etat(SECOURS)).isEqualTo(ACTIF_ADMIN);
        assertThat(etat(dort)).isEqualTo(INACTIF);
    }

    @Test
    void ne_touche_jamais_un_compte_non_note() {
        Compte admin = comptes.ajouter("local-admin@exemple.org", true, true, true);
        Compte membre = comptes.ajouter("local-user@exemple.org", true, false, true);
        maitreRenvoie();

        synchro.synchroniser();

        assertThat(etat(admin)).isEqualTo(ACTIF_ADMIN);
        assertThat(etat(membre)).isEqualTo(ACTIF);
        assertThat(etat(SECOURS)).isEqualTo(ACTIF_ADMIN);
    }

    @Test
    void liste_vide_ne_retire_pas_le_dernier_administrateur_actif() {
        comptes.parEmail(SECOURS).orElseThrow().actif = false;
        Compte seul = comptes.ajouter("seul@exemple.org", true, true, true);
        Compte inactif = comptes.ajouter("deja-inactif@exemple.org", false, true, true);
        noter(seul, true, true);
        noter(inactif, false, true);
        maitreRenvoie();

        synchro.synchroniser();

        assertThat(etat(seul)).isEqualTo(ACTIF_ADMIN);
        assertThat(etat(inactif)).isEqualTo(new Etat(false, true));
        assertThat(locaux).containsOnlyKeys("seul@exemple.org", "deja-inactif@exemple.org");
        assertThat(comptes.compterAdministrateursActifs()).isEqualTo(1);
    }

    @Test
    void un_ajout_en_echec_ne_compte_pas_pour_autoriser_les_retraits() {
        comptes.parEmail(SECOURS).orElseThrow().actif = false;
        Compte ancien = comptes.ajouter("ancien@exemple.org", true, true, true);
        noter(ancien, true, true);
        comptes.creationsEnEchec.add("nouveau@exemple.org");
        maitreRenvoie("nouveau@exemple.org");

        synchro.synchroniser();

        assertThat(etat("nouveau@exemple.org")).isNull();
        assertThat(etat(ancien)).isEqualTo(ACTIF_ADMIN);
        assertThat(locaux).containsOnlyKeys("ancien@exemple.org");
        assertThat(comptes.compterAdministrateursActifs()).isEqualTo(1);
    }

    @Test
    void un_ajout_reussi_permet_de_remplacer_le_dernier_administrateur() {
        comptes.parEmail(SECOURS).orElseThrow().actif = false;
        Compte ancien = comptes.ajouter("ancien@exemple.org", true, true, true);
        noter(ancien, true, true);
        maitreRenvoie("nouveau@exemple.org");

        synchro.synchroniser();

        assertThat(etat("nouveau@exemple.org")).isEqualTo(ACTIF_ADMIN);
        assertThat(etat(ancien)).isEqualTo(INACTIF);
        assertThat(locaux).containsOnlyKeys("nouveau@exemple.org", "ancien@exemple.org");
        assertThat(locaux.get("ancien@exemple.org").isDesactiveParSynchro()).isTrue();
    }

    @Test
    void le_retrait_suit_le_compte_note_meme_apres_un_changement_d_adresse() {
        Compte promu = comptes.ajouter("federe@exemple.org", true, true, true);
        noter(promu, false, true);
        promu.email = "renomme@exemple.org"; // adresse changee apres la promotion
        maitreRenvoie();

        synchro.synchroniser();

        assertThat(etat(promu)).isEqualTo(ACTIF);
        assertThat(locaux).isEmpty();
    }

    @Test
    void une_ligne_detachee_de_son_adresse_est_retiree_avant_tout_nouvel_ajout() {
        // Le compte note pour federe@ porte maintenant une autre adresse, alors que federe@ est toujours dans la liste.
        Compte promu = comptes.ajouter("federe@exemple.org", true, true, true);
        noter(promu, false, true);
        promu.email = "renomme@exemple.org";
        maitreRenvoie("federe@exemple.org");

        synchro.synchroniser();

        // Le compte renomme perd le role ; l'adresse federee sera creee au passage suivant, ligne neuve.
        assertThat(etat(promu)).isEqualTo(ACTIF);
        assertThat(etat("federe@exemple.org")).isNull();
        assertThat(locaux).isEmpty();

        synchro.synchroniser();

        assertThat(etat("federe@exemple.org")).isEqualTo(ACTIF_ADMIN);
        assertThat(locaux.get("federe@exemple.org").getUserId())
                .isEqualTo(comptes.parEmail("federe@exemple.org").orElseThrow().id);
        assertThat(etat(promu)).isEqualTo(ACTIF);
    }

    @Test
    void une_ligne_dont_le_compte_est_introuvable_est_conservee() {
        noter("disparu@exemple.org", 999_999L, true, true);
        maitreRenvoie();

        synchro.synchroniser();

        assertThat(locaux).containsOnlyKeys("disparu@exemple.org");
    }

    @Test
    void echec_du_maitre_ne_change_rien() {
        Compte promu = comptes.ajouter("promu@exemple.org", true, true, true);
        noter(promu, false, true);
        when(client.lireAdministrateurs()).thenReturn(Optional.empty());

        synchro.synchroniser();

        assertThat(etat(promu)).isEqualTo(ACTIF_ADMIN);
        assertThat(locaux).containsOnlyKeys("promu@exemple.org");
        assertThat(comptes.creations.get()).isZero();

        // Une exception inattendue du client n'en change pas davantage et ne sort pas.
        when(client.lireAdministrateurs()).thenThrow(new IllegalStateException("panne"));
        synchro.synchroniser();
        assertThat(etat(promu)).isEqualTo(ACTIF_ADMIN);
        assertThat(locaux).containsOnlyKeys("promu@exemple.org");
    }

    @Test
    void les_doublons_sont_fusionnes() {
        maitreRenvoie("A@Exemple.org", "a@exemple.org", " a@exemple.org ");

        synchro.synchroniser();

        assertThat(comptes.creations.get()).isEqualTo(1);
        assertThat(locaux).containsOnlyKeys("a@exemple.org");
    }

    @Test
    void une_entree_invalide_ou_plus_de_200_rejettent_la_liste_entiere() {
        Compte promu = comptes.ajouter("promu@exemple.org", true, true, true);
        noter(promu, false, true);
        String tropLong = "a".repeat(250) + "@x.org"; // 256 caracteres
        List<String> invalides = new ArrayList<>(List.of("pas-un-email", "x@y@z", "a b@c.d", "", tropLong,
                "nbsp\u00A0@x.org", "a@x.org\u00A0", "zero\u200Blargeur@x.org", "ligne\u2028@x.org", "nel\u0085@x.org",
                "tab\t@x.org", "ctl\u0007@x.org"));
        invalides.add(null);
        for (String invalide : invalides) {
            List<String> liste = new ArrayList<>(List.of("nouveau@exemple.org"));
            liste.add(invalide);
            maitreRenvoie(liste);

            synchro.synchroniser();

            assertThat(comptes.creations.get()).as("entree %s", invalide).isZero();
            assertThat(etat(promu)).as("entree %s", invalide).isEqualTo(ACTIF_ADMIN);
            assertThat(locaux).as("entree %s", invalide).containsOnlyKeys("promu@exemple.org");
        }

        List<String> enorme = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            enorme.add("admin" + i + "@exemple.org");
        }
        maitreRenvoie(enorme);

        synchro.synchroniser();

        assertThat(comptes.creations.get()).isZero();
        assertThat(etat(promu)).isEqualTo(ACTIF_ADMIN);
        assertThat(locaux).containsOnlyKeys("promu@exemple.org");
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
