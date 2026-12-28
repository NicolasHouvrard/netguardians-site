package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.sdk.GestionPartenairesContrat;
import com.logicielpourtous.site.sdk.GestionPartenairesContrat.PartenaireResume;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Interrupteur {@code partenaires.creer} accordé par le Maître. Chaque test s'exécute dans une transaction annulée ;
 * seul le journal (écrit dans sa propre transaction) est nettoyé à la main. Aucun tenant n'est supposé en base.
 */
@SpringBootTest
@Transactional
class AutorisationCreationPartenairesTest {

    private static final long ADMIN = 987_654_330L;
    private static final String DROIT = ActivationRacineService.DROIT_CREER_PARTENAIRES;
    private static final String NATIF = ManagersService.ROLE_MANAGER;
    private static final String CONVERTI = ManagersService.ROLE_MANAGER_PARTENAIRE;

    @Autowired GestionPartenairesContrat contrat;
    @Autowired CreationPartenaireService creation;
    @Autowired ModeleDroitsPartenaireService modele;
    @Autowired DroitsService droits;
    @Autowired CapaciteSocieteRepository capacites;
    @Autowired ManagersService managers;
    @Autowired com.logicielpourtous.site.features.user.UserRepository users;
    @Autowired com.logicielpourtous.site.features.commun.TenantRepository tenants;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean IdentiteContrat identite;

    @BeforeEach
    void preparer() {
        jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'GLOBALE'");
        identite("ROLE_ADMIN", "MASTER", ADMIN);
    }

    @AfterEach
    void nettoyerJournal() {
        jdbc.update("DELETE FROM journal_actions_maitre WHERE admin_user_id = ?", ADMIN);
    }

    private void identite(String role, String roleServeur, Long userId) {
        when(identite.courante()).thenReturn(new IdentiteCourante(userId, Set.of(role), null, null, roleServeur));
    }

    private String siren() {
        for (int n = 700000000 + (int) (Math.random() * 90000000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0) {
                return s;
            }
        }
    }

    private Long societe(TypeCapacite... types) {
        String siren = siren();
        Long id = jdbc.queryForObject(
                "INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'PARTENAIRE') RETURNING id", Long.class,
                siren, NumerosSociete.tvaFrancaise(siren));
        for (TypeCapacite t : types) {
            CapaciteSociete c = new CapaciteSociete();
            c.setSocieteId(id);
            c.setCapacite(t);
            capacites.saveAndFlush(c);
        }
        return id;
    }

    /** Partenaire avec un droit de départ « a.b » au plafond et accordé aux rôles demandés. */
    private Long partenaire(String... roles) {
        Long id = societe(TypeCapacite.PARTENAIRE);
        droits.fixerPlafond(id, Set.of("a.b"));
        for (String r : roles) {
            droits.ajouterAuPlafondEtAuRole(id, r, Set.of("a.b"));
        }
        return id;
    }

    private Long racineAvecDroit() {
        Long id = societe(TypeCapacite.GLOBALE, TypeCapacite.PARTENAIRE);
        droits.fixerPlafond(id, Set.of("a.b", DROIT));
        droits.ajouterAuPlafondEtAuRole(id, CONVERTI, Set.of("a.b", DROIT));
        return id;
    }

    private void lien(Long client, Long parent) {
        jdbc.update("INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine, depuis) "
                + "VALUES (?, ?, 'PARTENAIRE', now())", client, parent);
    }

    private Set<String> plafond(Long id) {
        return jdbc.queryForList("SELECT droit FROM plafonds_client WHERE client_societe_id = ?", String.class, id)
            .stream().collect(Collectors.toSet());
    }

    private Set<String> reglage(Long id, String role) {
        return jdbc.queryForList("SELECT droit FROM reglages_manager WHERE client_societe_id = ? AND role_nom = ?",
                String.class, id, role).stream().collect(Collectors.toSet());
    }

    private PartenaireResume resume(Long id) {
        return contrat.listerPartenaires().stream().filter(p -> id.equals(p.societeId())).findFirst().orElseThrow();
    }

    private List<Long> empreinte() {
        return List.of(jdbc.queryForObject("SELECT count(*) FROM plafonds_client", Long.class),
                jdbc.queryForObject("SELECT count(*) FROM reglages_manager", Long.class),
                jdbc.queryForObject("SELECT count(*) FROM societes_identites", Long.class));
    }

    @Test
    void leResumeIndiqueLaRacineEtSeulementElle() {
        Long r = racineAvecDroit();
        Long p = partenaire(NATIF);

        assertThat(resume(r).racine()).isTrue();
        assertThat(resume(p).racine()).isFalse();
    }

    @Test
    void accorderAUnPartenaireNatifPoseLeDroitAuPlafondEtAuRoleGestionnaire() {
        racineAvecDroit();
        Long p = partenaire(NATIF);
        assertThat(resume(p).peutCreerPartenaires()).isFalse();

        contrat.autoriserCreationPartenaires(p, true);

        assertThat(plafond(p)).containsExactlyInAnyOrder("a.b", DROIT);
        assertThat(reglage(p, NATIF)).containsExactlyInAnyOrder("a.b", DROIT);
        assertThat(reglage(p, CONVERTI)).isEmpty();
        assertThat(resume(p).peutCreerPartenaires()).isTrue();
    }

    @Test
    void accorderAUnPartenaireConvertiPoseLeDroitAuRoleGestionnairePartenaireSeulement() {
        racineAvecDroit();
        Long p = partenaire(NATIF, CONVERTI);

        contrat.autoriserCreationPartenaires(p, true);

        assertThat(reglage(p, CONVERTI)).containsExactlyInAnyOrder("a.b", DROIT);
        assertThat(reglage(p, NATIF)).containsExactly("a.b");
        assertThat(plafond(p)).contains(DROIT);
        assertThat(resume(p).peutCreerPartenaires()).isTrue();
    }

    @Test
    void origineIndecidablePoseLePlafondSeulementEtLeResumeResteFaux() {
        racineAvecDroit();
        Long p = partenaire();

        contrat.autoriserCreationPartenaires(p, true);

        assertThat(plafond(p)).contains(DROIT);
        assertThat(reglage(p, NATIF)).isEmpty();
        assertThat(reglage(p, CONVERTI)).isEmpty();
        assertThat(resume(p).peutCreerPartenaires()).isFalse();
    }

    @Test
    void reglageDemandesClientSurRoleGestionnaireNeFaitPasClasserNatif() {
        racineAvecDroit();
        // Société convertie dont les marqueurs de conversion ont disparu : seul demandes.client (ancien client) reste.
        Long p = societe(TypeCapacite.PARTENAIRE);
        droits.fixerPlafond(p, Set.of("demandes.client"));
        droits.ajouterAuPlafondEtAuRole(p, NATIF, Set.of("demandes.client"));

        contrat.autoriserCreationPartenaires(p, true);

        assertThat(plafond(p)).contains(DROIT);
        assertThat(reglage(p, NATIF)).containsExactly("demandes.client");
        assertThat(reglage(p, CONVERTI)).isEmpty();
        assertThat(resume(p).peutCreerPartenaires()).isFalse();
    }

    @Test
    void peutCreerPartenairesNAccepteLeRoleGestionnaireQuePourUneSocieteNative() {
        racineAvecDroit();
        Long p = partenaire(NATIF, CONVERTI);
        // Droit posé à la main sur le seul rôle client d'une société convertie : sans effet.
        droits.ajouterAuPlafondEtAuRole(p, NATIF, Set.of(DROIT));
        assertThat(resume(p).peutCreerPartenaires()).isFalse();
    }

    @Test
    void marqueurDeConversionAccepteDemandesSurRoleGestionnairePartenaire() {
        racineAvecDroit();
        Long p = societe(TypeCapacite.PARTENAIRE);
        droits.fixerPlafond(p, Set.of("a.b", "demandes.lire"));
        droits.ajouterAuPlafondEtAuRole(p, CONVERTI, Set.of("demandes.lire"));
        droits.ajouterAuPlafondEtAuRole(p, NATIF, Set.of("a.b"));

        contrat.autoriserCreationPartenaires(p, true);

        assertThat(reglage(p, NATIF)).containsExactly("a.b");
        assertThat(reglage(p, CONVERTI)).containsExactlyInAnyOrder("demandes.lire", DROIT);
    }

    @Test
    void accorderRetireLeDroitDeLAutreRoleEtAfficheCommeAppliqueLe() {
        racineAvecDroit();
        Long p = partenaire(NATIF, CONVERTI);
        // Le droit traînait sur le rôle gestionnaire (ancien rôle client) d'une société convertie.
        droits.ajouterAuPlafondEtAuRole(p, NATIF, Set.of(DROIT));
        com.logicielpourtous.site.features.user.User u = new com.logicielpourtous.site.features.user.User();
        u.setEmail("m-" + java.util.UUID.randomUUID() + "@example.test");
        u.setFullName("Membre Test");
        u.setPassword("x");
        u.setActive(true);
        u.setTenant(tenants.findBySchemaName("public").orElseGet(() -> {
            com.logicielpourtous.site.features.commun.Tenant t = new com.logicielpourtous.site.features.commun.Tenant();
            t.setName("Public de test " + java.util.UUID.randomUUID());
            t.setSchemaName("public");
            return tenants.saveAndFlush(t);
        }));
        u = users.saveAndFlush(u);
        managers.ajouterUtilisateur(u.getId(), p, Set.of(NATIF));
        assertThat(droits.autorise(u.getId(), p, DROIT)).isTrue();

        contrat.autoriserCreationPartenaires(p, true);

        assertThat(reglage(p, NATIF)).containsExactly("a.b");
        assertThat(reglage(p, CONVERTI)).contains(DROIT);
        assertThat(droits.autorise(u.getId(), p, DROIT)).isFalse();
        assertThat(resume(p).peutCreerPartenaires()).isTrue();
    }

    @Test
    void retirerNEnleveQueCeDroitEtNeSupprimeAucunPartenaire() {
        racineAvecDroit();
        Long p = partenaire(NATIF);
        Long fils = partenaire(NATIF);
        lien(fils, p);
        contrat.autoriserCreationPartenaires(p, true);
        long societesAvant = jdbc.queryForObject("SELECT count(*) FROM societes_identites", Long.class);

        contrat.autoriserCreationPartenaires(p, false);

        assertThat(plafond(p)).containsExactly("a.b");
        assertThat(reglage(p, NATIF)).containsExactly("a.b");
        assertThat(resume(p).peutCreerPartenaires()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM societes_identites", Long.class)).isEqualTo(societesAvant);
        assertThat(plafond(fils)).containsExactly("a.b");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM liens_clients WHERE client_societe_id = ? "
                + "AND partenaire_societe_id = ?", Long.class, fils, p)).isEqualTo(1);
        assertThat(resume(fils)).isNotNull();
    }

    @Test
    void accorderEtRetirerSontIdempotents() {
        racineAvecDroit();
        Long p = partenaire(NATIF);

        contrat.autoriserCreationPartenaires(p, true);
        List<Long> apresAccord = empreinte();
        contrat.autoriserCreationPartenaires(p, true);
        assertThat(empreinte()).isEqualTo(apresAccord);

        contrat.autoriserCreationPartenaires(p, false);
        List<Long> apresRetrait = empreinte();
        contrat.autoriserCreationPartenaires(p, false);
        assertThat(empreinte()).isEqualTo(apresRetrait);
    }

    @Test
    void refuseToutAppelantQuiNEstPasAdminDuMaitre() {
        racineAvecDroit();
        Long p = partenaire(NATIF);
        List<Long> avant = empreinte();
        for (Runnable preparation : List.<Runnable>of(() -> identite("ROLE_GESTIONNAIRE", "MASTER", ADMIN),
                () -> identite("ROLE_ADMIN", "PARTNER", ADMIN), () -> identite("ROLE_ADMIN", null, ADMIN),
                () -> identite("ROLE_ADMIN", "MASTER", null))) {
            preparation.run();
            assertThatThrownBy(() -> contrat.autoriserCreationPartenaires(p, true))
                .isInstanceOf(SecurityException.class);
            assertThatThrownBy(() -> contrat.autoriserCreationPartenaires(p, false))
                .isInstanceOf(SecurityException.class);
        }
        assertThat(empreinte()).isEqualTo(avant);
    }

    @Test
    void societeNonPartenaireOuInconnueEstUneErreur() {
        racineAvecDroit();
        Long client = societe(TypeCapacite.CLIENT);
        List<Long> avant = empreinte();
        assertThatThrownBy(() -> contrat.autoriserCreationPartenaires(client, true))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> contrat.autoriserCreationPartenaires(null, true))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> contrat.autoriserCreationPartenaires(-5L, true))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(empreinte()).isEqualTo(avant);
    }

    @Test
    void laRacineNePeutJamaisEtreBloqueeNiLimitee() {
        Long racine = racineAvecDroit();
        List<Long> avant = empreinte();

        assertThatThrownBy(() -> contrat.autoriserCreationPartenaires(racine, false))
            .isInstanceOf(IllegalStateException.class);

        assertThat(empreinte()).isEqualTo(avant);
        assertThat(plafond(racine)).contains(DROIT);
        assertThat(reglage(racine, CONVERTI)).contains(DROIT);
        // Accorder à la racine reste un no-op sans danger.
        contrat.autoriserCreationPartenaires(racine, true);
        assertThat(empreinte()).isEqualTo(avant);
    }

    @Test
    void refuseSiLeParentRacineNAPasLeDroit() {
        Long racine = societe(TypeCapacite.GLOBALE, TypeCapacite.PARTENAIRE);
        droits.fixerPlafond(racine, Set.of("a.b"));
        Long p = partenaire(NATIF);
        List<Long> avant = empreinte();

        assertThatThrownBy(() -> contrat.autoriserCreationPartenaires(p, true))
            .isInstanceOf(IllegalStateException.class);

        assertThat(empreinte()).isEqualTo(avant);
    }

    @Test
    void refuseSansParentIdentifiable() {
        Long p = partenaire(NATIF);
        List<Long> avant = empreinte();
        assertThatThrownBy(() -> contrat.autoriserCreationPartenaires(p, true))
            .isInstanceOf(IllegalStateException.class);
        assertThat(empreinte()).isEqualTo(avant);
    }

    @Test
    void leParentEstLePartenaireReferentDuLienEtNonLaRacine() {
        racineAvecDroit();
        Long parent = partenaire(NATIF);
        Long fils = partenaire(NATIF);
        lien(fils, parent);

        // Le parent n'a pas le droit : refus, même si la racine l'a.
        assertThatThrownBy(() -> contrat.autoriserCreationPartenaires(fils, true))
            .isInstanceOf(IllegalStateException.class);
        assertThat(plafond(fils)).doesNotContain(DROIT);

        contrat.autoriserCreationPartenaires(parent, true);
        contrat.autoriserCreationPartenaires(fils, true);
        assertThat(plafond(fils)).contains(DROIT);
    }

    @Test
    void retirerAuParentLaisseLesPartenairesDuFilsIntacts() {
        racineAvecDroit();
        Long parent = partenaire(NATIF);
        Long fils = partenaire(NATIF);
        lien(fils, parent);
        contrat.autoriserCreationPartenaires(parent, true);
        contrat.autoriserCreationPartenaires(fils, true);

        contrat.autoriserCreationPartenaires(parent, false);

        assertThat(plafond(fils)).contains(DROIT);
        assertThat(resume(fils)).isNotNull();
    }

    @Test
    void laCreationNatifNeDonneJamaisLeDroitMemeSiLeModeleLeContenait() {
        modele.remplacer(Set.of("a.b", DROIT));
        Long id = societe(TypeCapacite.PARTENAIRE);

        creation.initialiserDroitsEtEtat(id);

        assertThat(plafond(id)).containsExactly("a.b");
        assertThat(reglage(id, NATIF)).containsExactly("a.b");
    }

}
