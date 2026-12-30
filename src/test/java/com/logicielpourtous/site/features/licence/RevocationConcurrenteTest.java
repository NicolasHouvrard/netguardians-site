package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.ArrayList;
import java.util.List;
import com.logicielpourtous.site.features.user.User;

/**
 * Une revocation validee pendant qu'un autre chemin lit la meme fiche n'est jamais annulee ni ignoree : la lecture de la
 * fiche reservee (enrolement) et la designation du principal attendent la revocation (verrou de ligne) puis la voient.
 * Non transactionnel : les deux fils utilisent de vraies transactions, les lignes sont nettoyees ensuite.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RevocationConcurrenteTest {

    private static final String MOT_DE_PASSE = "mdp-" + UUID.randomUUID();

    @Autowired private MockMvc mockMvc;
    @Autowired private LicenceServeurRepository serveurs;
    @Autowired private CompteLicenceRepository comptes;
    @Autowired private PartenairePrincipalMaitreService principal;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PlatformTransactionManager tm;

    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private JdbcTemplate jdbc;

    private Long compteId;
    private Long serveurId;
    private final List<Long> adminsCrees = new ArrayList<>();
    private final List<Long> tenantsCrees = new ArrayList<>();

    @AfterEach
    void nettoyer() {
        adminsCrees.forEach(userRepository::deleteById);
        adminsCrees.clear();
        TenantsDeTest.supprimer(jdbc, tenantsCrees);
        if (serveurId != null) {
            serveurs.deleteById(serveurId);
        }
        if (compteId != null) {
            comptes.deleteById(compteId);
        }
        // Un enrolement qui aurait cree une fiche neuve la laisserait orpheline : on la retire aussi.
        if (compteId != null) {
            serveurs.deleteAll(serveurs.findByCompteId(compteId));
        }
    }

    @Test
    void uneRevocationEnCoursEstVueParLEnrolementDeLaFicheReservee() throws Exception {
        CompteLicence c = compte();
        LicenceServeur reserve = reserve(c);
        CountDownLatch verrouPris = new CountDownLatch(1);
        CompletableFuture<Void> revocation = revoquerApresUnDelai(reserve.getId(), verrouPris);
        assertThat(verrouPris.await(30, TimeUnit.SECONDS)).isTrue();

        int statut = mockMvc.perform(post("/api/licence/enregistrer").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\":\"" + c.getLogin() + "\",\"motDePasse\":\"" + MOT_DE_PASSE
                                + "\",\"roleVoulu\":\"PARTNER\",\"identifiantInstallationStable\":\""
                                + UUID.randomUUID() + "\",\"adresseDeclaree\":\"192.168.1.10\"}"))
                .andReturn().getResponse().getStatus();
        revocation.get(30, TimeUnit.SECONDS);

        assertThat(statut).isEqualTo(401);
        LicenceServeur apres = serveurs.findById(reserve.getId()).orElseThrow();
        assertThat(apres.getStatut()).isEqualTo(LicenceServeur.LicenceServeurStatut.REVOQUE);
        assertThat(apres.getIdentifiantInstallationStable()).isNull();
    }

    @Test
    void uneRevocationEnCoursEstVueParLaDesignationDuPrincipal() throws Exception {
        CompteLicence c = compte();
        LicenceServeur reserve = reserve(c);
        CountDownLatch verrouPris = new CountDownLatch(1);
        CompletableFuture<Void> revocation = revoquerApresUnDelai(reserve.getId(), verrouPris);
        assertThat(verrouPris.await(30, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> principal.definir(reserve.getId(), DemandeServeurApprobationTest.sirenValide(),
                "Societe", "contact@exemple.test", "admin")).isInstanceOf(IllegalStateException.class);
        revocation.get(30, TimeUnit.SECONDS);

        LicenceServeur apres = serveurs.findById(reserve.getId()).orElseThrow();
        assertThat(apres.getStatut()).isEqualTo(LicenceServeur.LicenceServeurStatut.REVOQUE);
        assertThat(apres.getPartenairePrincipalSiren()).isNull();
    }

    @Test
    void laRevocationParL_ecranNAnnulePasUneEcritureValideeEnParallele() throws Exception {
        CompteLicence c = compte();
        LicenceServeur serveur = reserve(c);
        CountDownLatch verrouPris = new CountDownLatch(1);
        // Un autre chemin valide l'identifiant d'installation pendant que la revocation attend le verrou.
        CompletableFuture<Void> ecriture = ecrireApresUnDelai(serveur.getId(), verrouPris,
                s -> s.setIdentifiantInstallationStable("machine-adoptee"));
        assertThat(verrouPris.await(30, TimeUnit.SECONDS)).isTrue();

        mockMvc.perform(post("/intra/licence/comptes/" + c.getId() + "/serveurs/" + serveur.getId() + "/revoquer")
                .with(user(admin())).with(csrf())).andReturn();
        ecriture.get(30, TimeUnit.SECONDS);

        LicenceServeur apres = serveurs.findById(serveur.getId()).orElseThrow();
        assertThat(apres.getStatut()).isEqualTo(LicenceServeur.LicenceServeurStatut.REVOQUE);
        assertThat(apres.isNotifiePartenaire()).isFalse();
        assertThat(apres.getIdentifiantInstallationStable()).isEqualTo("machine-adoptee");
    }

    @Test
    void unReenrolementDeLaMemeMachineNAnnulePasUneRevocationValideeEnParallele() throws Exception {
        CompteLicence c = compte();
        LicenceServeur serveur = reserve(c);
        serveur.setIdentifiantInstallationStable("machine-connue");
        serveurs.saveAndFlush(serveur);
        CountDownLatch verrouPris = new CountDownLatch(1);
        CompletableFuture<Void> revocation = revoquerApresUnDelai(serveur.getId(), verrouPris);
        assertThat(verrouPris.await(30, TimeUnit.SECONDS)).isTrue();

        int statut = mockMvc.perform(post("/api/licence/enregistrer").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\":\"" + c.getLogin() + "\",\"motDePasse\":\"" + MOT_DE_PASSE
                                + "\",\"roleVoulu\":\"PARTNER\",\"identifiantInstallationStable\":\"machine-connue\","
                                + "\"adresseDeclaree\":\"192.168.1.10\"}"))
                .andReturn().getResponse().getStatus();
        revocation.get(30, TimeUnit.SECONDS);

        assertThat(statut).isEqualTo(401);
        LicenceServeur apres = serveurs.findById(serveur.getId()).orElseThrow();
        assertThat(apres.getStatut()).isEqualTo(LicenceServeur.LicenceServeurStatut.REVOQUE);
        assertThat(apres.getCodeEnrolement()).isNull();
    }

    @Test
    void definirRefuseUnServeurRevoque() {
        CompteLicence c = compte();
        LicenceServeur reserve = reserve(c);
        reserve.setStatut(LicenceServeur.LicenceServeurStatut.REVOQUE);
        serveurs.saveAndFlush(reserve);

        assertThatThrownBy(() -> principal.definir(reserve.getId(), DemandeServeurApprobationTest.sirenValide(),
                "Societe", "contact@exemple.test", "admin")).isInstanceOf(IllegalStateException.class);
    }

    /** Fil qui verrouille la fiche, signale, attend 1,5 s puis la revoque et valide : la lecture concurrente doit patienter. */
    private CompletableFuture<Void> revoquerApresUnDelai(Long id, CountDownLatch verrouPris) {
        return CompletableFuture.runAsync(() -> new TransactionTemplate(tm).executeWithoutResult(t -> {
            LicenceServeur s = serveurs.findWithLockById(id).orElseThrow();
            verrouPris.countDown();
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            s.setStatut(LicenceServeur.LicenceServeurStatut.REVOQUE);
            serveurs.saveAndFlush(s);
        }));
    }

    private CompletableFuture<Void> ecrireApresUnDelai(Long id, CountDownLatch verrouPris, Consumer<LicenceServeur> ecriture) {
        return CompletableFuture.runAsync(() -> new TransactionTemplate(tm).executeWithoutResult(t -> {
            LicenceServeur s = serveurs.findWithLockById(id).orElseThrow();
            verrouPris.countDown();
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            ecriture.accept(s);
            serveurs.saveAndFlush(s);
        }));
    }

    /**
     * Administrateur de session : son compte est relu en base a chaque requete, il est donc enregistre (compte et
     * tenant eventuel retires par {@link #nettoyer}).
     */
    private CustomUserDetails admin() {
        User user = new User();
        user.setEmail("rc-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        user.setPassword("test");
        user.setFullName("Test");
        user.setActive(true);
        user.setTenant(tenantRepository.findById(TenantsDeTest.premier(jdbc, tenantsCrees)).orElseThrow());
        user.setRoles(new HashSet<>(Set.of(roleRepository.findByName("ROLE_ADMIN").orElseThrow())));
        user = userRepository.saveAndFlush(user);
        adminsCrees.add(user.getId());
        return new CustomUserDetails(user);
    }

    private CompteLicence compte() {
        CompteLicence c = new CompteLicence();
        c.setLogin("compte-licence-" + UUID.randomUUID());
        c.setMotDePasseHash(passwordEncoder.encode(MOT_DE_PASSE));
        c.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        c.setFrequence(CompteLicence.Frequence.MENSUEL);
        c.setNombreServeursAutorises(1);
        c.setActif(true);
        c = comptes.save(c);
        compteId = c.getId();
        return c;
    }

    private LicenceServeur reserve(CompteLicence c) {
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(c.getId());
        s.setRole(ServerRole.PARTNER);
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        s = serveurs.saveAndFlush(s);
        serveurId = s.getId();
        return s;
    }
}
