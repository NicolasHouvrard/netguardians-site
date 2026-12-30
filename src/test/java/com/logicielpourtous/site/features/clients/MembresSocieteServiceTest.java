package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.clients.MembresSocieteService.Membre;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Gestion des membres de la societe de la session par son gestionnaire : liste, elevation, retrogradation, retrait. */
@SpringBootTest
@Transactional
class MembresSocieteServiceTest {

    private static final String GESTIONNAIRE = ManagersService.ROLE_MANAGER;
    private static final String CLIENT = ManagersService.ROLE_CLIENT;

    @Autowired private MembresSocieteService service;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomUserDetailsService detailsService;
    @Autowired private ManagersService managers;
    @Autowired private DroitsService droitsService;
    @Autowired private AutorisationCreationPartenairesService autorisationCreation;
    @MockitoBean private IdentiteContrat identite;

    private Tenant tenant;
    private Long societe;
    private User gestionnaire;
    private User collaborateur;
    private Appartenance aGestionnaire;
    private Appartenance aCollaborateur;

    @BeforeEach
    void preparer() {
        tenant = tenant();
        societe = societe("MS1");
        gestionnaire = user("g");
        collaborateur = user("c");
        gestionnaire.getRoles().add(role(GESTIONNAIRE));
        users.saveAndFlush(gestionnaire);
        collaborateur.getRoles().add(role(CLIENT));
        users.saveAndFlush(collaborateur);
        aGestionnaire = appartenance(gestionnaire, tenant, societe, GESTIONNAIRE);
        aCollaborateur = appartenance(collaborateur, tenant, societe, CLIENT);
        session(gestionnaire, tenant, societe);
    }

    // ---- lister ----

    @Test
    void listeLesMembresDeLaSocieteEtDuTenantDeLaSession() {
        // Meme societe, autre tenant : jamais listee. Autre societe, meme tenant : jamais listee.
        Tenant autreTenant = tenant();
        User partenaire = user("p");
        appartenance(partenaire, autreTenant, societe, GESTIONNAIRE);
        Long autreSociete = societe("MS2");
        User etranger = user("e");
        appartenance(etranger, tenant, autreSociete, CLIENT);

        List<Membre> liste = service.lister();

        assertThat(liste).extracting(Membre::appartenanceId)
                .containsExactly(aGestionnaire.getId(), aCollaborateur.getId());
        Membre g = liste.get(0);
        assertThat(g.role()).isEqualTo("GESTIONNAIRE");
        assertThat(g.moi()).isTrue();
        assertThat(g.userId()).isEqualTo(gestionnaire.getId());
        assertThat(g.email()).isEqualTo(gestionnaire.getEmail());
        assertThat(g.nom()).isEqualTo(gestionnaire.getFullName());
        assertThat(g.actif()).isTrue();
        Membre c = liste.get(1);
        assertThat(c.role()).isEqualTo("COLLABORATEUR");
        assertThat(c.moi()).isFalse();
    }

    @Test
    void listeMarqueUnCompteInactif() {
        collaborateur.setActive(false);
        users.saveAndFlush(collaborateur);
        assertThat(service.lister()).filteredOn(m -> !m.moi()).extracting(Membre::actif).containsExactly(false);
    }

    @Test
    void unCollaborateurSimpleNeVoitPasLaListe() {
        session(collaborateur, tenant, societe);
        assertThatThrownBy(() -> service.lister()).isInstanceOf(AccesMembresRefuseException.class);
    }

    @Test
    void unGestionnaireDunAutreTenantSurLaMemeSocieteNEstPasGestionnaireIci() {
        Tenant autreTenant = tenant();
        User partenaire = user("p");
        appartenance(partenaire, autreTenant, societe, GESTIONNAIRE);
        session(partenaire, tenant, societe);
        assertThatThrownBy(() -> service.lister()).isInstanceOf(AccesMembresRefuseException.class);
    }

    @Test
    void identiteIllisibleEstRefusee() {
        when(identite.courante()).thenThrow(new IllegalStateException("pas de session"));
        assertThatThrownBy(() -> service.lister()).isInstanceOf(AccesMembresRefuseException.class);
        doReturn(new IdentiteCourante(gestionnaire.getId(), Set.of(), null, tenant.getId(), "MASTER")).when(identite).courante();
        assertThatThrownBy(() -> service.lister()).isInstanceOf(AccesMembresRefuseException.class);
        doReturn(new IdentiteCourante(gestionnaire.getId(), Set.of(), societe, null, "MASTER")).when(identite).courante();
        assertThatThrownBy(() -> service.lister()).isInstanceOf(AccesMembresRefuseException.class);
    }

    // ---- elever / retrograder ----

    @Test
    void eleverDonneGestionnaireEtRetireClient() {
        service.elever(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(GESTIONNAIRE);
    }

    @Test
    void eleverUnGestionnaireNeChangeRien() {
        service.elever(aGestionnaire.getId());
        assertThat(rolesDe(aGestionnaire)).containsExactly(GESTIONNAIRE);
    }

    @Test
    void retrograderDonneClientEtRetireGestionnaire() {
        service.elever(aCollaborateur.getId());
        service.retrograder(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
    }

    @Test
    void retrograderEtRetirerDisentSiLaCibleEtaitLAppelant() {
        service.elever(aCollaborateur.getId());
        assertThat(service.retrograder(aCollaborateur.getId())).isFalse();
        assertThat(service.retirer(aCollaborateur.getId())).isFalse();
    }

    @Test
    void retrograderSoiMemeRenvoieVrai() {
        service.elever(aCollaborateur.getId());
        assertThat(service.retrograder(aGestionnaire.getId())).isTrue();
    }

    @Test
    void retirerSoiMemeRenvoieVrai() {
        service.elever(aCollaborateur.getId());
        assertThat(service.retirer(aGestionnaire.getId())).isTrue();
    }

    @Test
    void retrograderUnCollaborateurNeChangeRien() {
        service.retrograder(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
    }

    @Test
    void retrograderLeDernierGestionnaireEstRefuseEtNEcritRien() {
        assertThatThrownBy(() -> service.retrograder(aGestionnaire.getId())).isInstanceOf(DernierManagerException.class);
        assertThat(rolesDe(aGestionnaire)).containsExactly(GESTIONNAIRE);
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
    }

    @Test
    void unGestionnaireDuTenantNEstPasProtegeParUnGestionnaireDunAutreTenant() {
        // Le gestionnaire d'un autre tenant ne compte pas : retrograder le seul gestionnaire d'ici reste refuse.
        Tenant autreTenant = tenant();
        appartenance(user("p"), autreTenant, societe, GESTIONNAIRE);
        assertThatThrownBy(() -> service.retrograder(aGestionnaire.getId())).isInstanceOf(DernierManagerException.class);
    }

    @Test
    void retrograderLUnDeDeuxGestionnairesEstPermis() {
        service.elever(aCollaborateur.getId());
        service.retrograder(aGestionnaire.getId());
        assertThat(rolesDe(aGestionnaire)).containsExactly(CLIENT);
        assertThat(rolesDe(aCollaborateur)).containsExactly(GESTIONNAIRE);
    }

    private static final String PARTENAIRE = "ROLE_GESTIONNAIRE_PARTENAIRE";
    private static final String DROIT_PARTENAIRE = "clients.lire";

    /** La societe devient partenaire dans son tenant proprietaire : capacite + droits accordes au role partenaire. */
    private void rendrePartenaire() {
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", societe);
        droitsService.ajouterAuPlafondEtAuRole(societe, PARTENAIRE,
                Set.of(DROIT_PARTENAIRE, ActivationRacineService.DROIT_CREER_PARTENAIRES));
    }

    /** Societe partenaire NATIVE : les droits partenaire sont portes par ROLE_GESTIONNAIRE (pas par le role partenaire). */
    private void rendrePartenaireNatif() {
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", societe);
        droitsService.ajouterAuPlafondEtAuRole(societe, GESTIONNAIRE,
                Set.of(DROIT_PARTENAIRE, ActivationRacineService.DROIT_CREER_PARTENAIRES));
    }

    @Test
    void eleverDansUneSocietePartenaireNativeNePosePasLeRolePartenaireEtLaisseLeDroitDeCreationIntact() {
        rendrePartenaireNatif();
        assertThat(autorisationCreation.creationAutorisee(societe)).isTrue();

        service.elever(aCollaborateur.getId());

        assertThat(rolesDe(aCollaborateur)).containsExactly(GESTIONNAIRE);
        assertThat(autorisationCreation.creationAutorisee(societe)).isTrue();
        assertThat(droitsService.autorise(collaborateur.getId(), societe, DROIT_PARTENAIRE)).isTrue();
    }

    @Test
    void eleverDansUneSocieteConvertieAvecUnMembreDansUnAutreTenantPoseLeRoleSeulementIci() {
        rendrePartenaire();
        Appartenance ailleurs = appartenance(collaborateur, tenant(), societe, CLIENT);
        service.elever(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactlyInAnyOrder(GESTIONNAIRE, PARTENAIRE);
        assertThat(rolesDe(ailleurs)).containsExactly(CLIENT);
    }

    @Test
    void eleverDansUneSocieteClienteAvecUnMembreAilleursNePosePasLeRolePartenaire() {
        Appartenance ailleurs = appartenance(user("p"), tenant(), societe, CLIENT);
        service.elever(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(GESTIONNAIRE);
        assertThat(rolesDe(ailleurs)).containsExactly(CLIENT);
        assertThat(autorites(collaborateur)).doesNotContain(PARTENAIRE);
    }

    @Test
    void eleverDansUneSocieteConvertieGardeLeDroitDeCreationAutorise() {
        rendrePartenaire();
        assertThat(autorisationCreation.creationAutorisee(societe)).isTrue();
        service.elever(aCollaborateur.getId());
        assertThat(autorisationCreation.creationAutorisee(societe)).isTrue();
    }

    @Test
    void eleverPoseLeRolePartenaireDansUneSocietePartenaireEtRetrograderLeRetire() {
        rendrePartenaire();
        assertThat(droitsService.autorise(collaborateur.getId(), societe, DROIT_PARTENAIRE)).isFalse();

        service.elever(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactlyInAnyOrder(GESTIONNAIRE, PARTENAIRE);
        assertThat(droitsService.autorise(collaborateur.getId(), societe, DROIT_PARTENAIRE)).isTrue();
        assertThat(autorites(collaborateur)).contains(GESTIONNAIRE, PARTENAIRE);

        service.retrograder(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
        assertThat(droitsService.autorise(collaborateur.getId(), societe, DROIT_PARTENAIRE)).isFalse();
        assertThat(autorites(collaborateur)).contains(CLIENT).doesNotContain(PARTENAIRE, GESTIONNAIRE);
    }

    @Test
    void eleverNePosePasLeRolePartenaireDansUneSocieteSimplementCliente() {
        service.elever(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(GESTIONNAIRE);
        assertThat(autorites(collaborateur)).doesNotContain(PARTENAIRE);
    }

    @Test
    void retrograderRetireLeRolePartenaireDeLAppartenanceMemeSansCapacite() {
        service.elever(aCollaborateur.getId());
        aCollaborateur.getRoles().add(role(PARTENAIRE));
        appartenances.saveAndFlush(aCollaborateur);
        service.retrograder(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
    }

    @Test
    void retirerLeRolePartenaireNeToucheQueLeTenantDeLaSession() {
        rendrePartenaire();
        service.elever(aCollaborateur.getId());
        Appartenance ailleurs = appartenance(collaborateur, tenant(), societe, CLIENT, PARTENAIRE);
        service.retrograder(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
        assertThat(rolesDe(ailleurs)).containsExactlyInAnyOrder(CLIENT, PARTENAIRE);
        // DroitsService.autorise lit les appartenances de TOUS les tenants de la societe : tant que l'appartenance
        // d'un autre tenant porte le role partenaire, le droit reste accorde par elle (et par elle seule).
        assertThat(droitsService.autorise(collaborateur.getId(), societe, DROIT_PARTENAIRE)).isTrue();
        appartenances.delete(ailleurs);
        appartenances.flush();
        assertThat(droitsService.autorise(collaborateur.getId(), societe, DROIT_PARTENAIRE)).isFalse();
    }

    @Test
    void eleverNeToucheQueLAppartenanceDuTenantDeLaSession() {
        Tenant autreTenant = tenant();
        Appartenance ailleurs = appartenance(collaborateur, autreTenant, societe, CLIENT);
        service.elever(aCollaborateur.getId());
        // Societe simplement cliente (sans capacite partenaire) : jamais de role partenaire, meme avec un membre ailleurs.
        assertThat(rolesDe(aCollaborateur)).containsExactly(GESTIONNAIRE);
        assertThat(rolesDe(ailleurs)).containsExactly(CLIENT);
    }

    // ---- retirer ----

    @Test
    void retirerSupprimeLAppartenanceMaisPasLeCompte() {
        Long userId = collaborateur.getId();
        service.retirer(aCollaborateur.getId());
        appartenances.flush();
        assertThat(appartenances.findById(aCollaborateur.getId())).isEmpty();
        assertThat(users.findById(userId)).isPresent();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id = ?", Long.class, userId)).isEqualTo(1);
    }

    @Test
    void retirerLeDernierGestionnaireEstRefuseEtNEcritRien() {
        assertThatThrownBy(() -> service.retirer(aGestionnaire.getId())).isInstanceOf(DernierManagerException.class);
        assertThat(appartenances.findById(aGestionnaire.getId())).isPresent();
        assertThat(rolesDe(aGestionnaire)).containsExactly(GESTIONNAIRE);
    }

    @Test
    void retirerNeSupprimePasLAppartenanceDunAutreTenant() {
        Tenant autreTenant = tenant();
        Appartenance ailleurs = appartenance(collaborateur, autreTenant, societe, CLIENT);
        service.retirer(aCollaborateur.getId());
        appartenances.flush();
        assertThat(appartenances.findById(aCollaborateur.getId())).isEmpty();
        assertThat(appartenances.findById(ailleurs.getId())).isPresent();
    }

    @Test
    void unGestionnairePeutSeRetirerSiUnAutreRestePourLeRelayer() {
        service.elever(aCollaborateur.getId());
        service.retirer(aGestionnaire.getId());
        appartenances.flush();
        assertThat(appartenances.findById(aGestionnaire.getId())).isEmpty();
    }

    // ---- isolation et refus uniformes ----

    @Test
    void uneAppartenanceDuneAutreSocieteDuMemeTenantEstRefuseeSansRienEcrire() {
        Long autreSociete = societe("MS3");
        User etranger = user("e");
        Appartenance a = appartenance(etranger, tenant, autreSociete, CLIENT);
        verifierRefusPartout(a.getId());
        assertThat(rolesDe(a)).containsExactly(CLIENT);
        assertThat(appartenances.findById(a.getId())).isPresent();
    }

    @Test
    void uneAppartenanceDuMemeSocieteDunAutreTenantEstRefusee() {
        Tenant autreTenant = tenant();
        Appartenance a = appartenance(user("p"), autreTenant, societe, CLIENT);
        verifierRefusPartout(a.getId());
        assertThat(rolesDe(a)).containsExactly(CLIENT);
        assertThat(appartenances.findById(a.getId())).isPresent();
    }

    @Test
    void uneAppartenanceInexistanteOuNulleEstRefuseeDeLaMemeFacon() {
        verifierRefusPartout(999_999_999L);
        verifierRefusPartout(null);
    }

    @Test
    void unCollaborateurSimpleNePeutRienModifier() {
        session(collaborateur, tenant, societe);
        verifierRefusPartout(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
        assertThat(rolesDe(aGestionnaire)).containsExactly(GESTIONNAIRE);
    }

    @Test
    void lExceptionDeRefusEstIdentiqueQuelleQueSoitLaCause() {
        Long autreSociete = societe("MS4");
        Appartenance autre = appartenance(user("e"), tenant, autreSociete, CLIENT);
        Throwable inexistante = catchThrowable(() -> service.elever(999_999_999L));
        Throwable etrangere = catchThrowable(() -> service.elever(autre.getId()));
        assertThat(inexistante).isInstanceOf(AccesMembresRefuseException.class);
        assertThat(etrangere).isInstanceOf(AccesMembresRefuseException.class);
        assertThat(inexistante.getMessage()).isEqualTo(etrangere.getMessage());
    }

    // ---- fiche du compte (autorites de session d'un membre a une seule appartenance) ----

    @Test
    void eleverPuisRetrograderAlignentLesAutoritesDeLaFiche() {
        service.elever(aCollaborateur.getId());
        assertThat(autorites(collaborateur)).contains(GESTIONNAIRE).doesNotContain(CLIENT);
        service.retrograder(aCollaborateur.getId());
        assertThat(autorites(collaborateur)).contains(CLIENT).doesNotContain(GESTIONNAIRE);
    }

    @Test
    void laRetrogradationRetireAussiLesAnciensRolesSansPrefixeDeLaFiche() {
        service.elever(aCollaborateur.getId());
        collaborateur.getRoles().clear();
        collaborateur.getRoles().add(roles.findByName("GESTIONNAIRE").orElseGet(() -> roles.save(new Role("GESTIONNAIRE", "Gestionnaire", "CLIENT"))));
        users.saveAndFlush(collaborateur);
        service.retrograder(aCollaborateur.getId());
        assertThat(autorites(collaborateur)).contains(CLIENT).doesNotContain(GESTIONNAIRE, "GESTIONNAIRE");
    }

    @Test
    void retirerDetacheLaFicheDeLaSociete() {
        Long fiche = 987_654_321L;
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", fiche, societe);
        collaborateur.setCustomerId(fiche);
        users.saveAndFlush(collaborateur);

        service.retirer(aCollaborateur.getId());

        var charge = (com.logicielpourtous.site.features.auth.CustomUserDetails) detailsService.charger(collaborateur.getEmail(), null);
        assertThat(charge.getCustomerId()).isNull();
        assertThat(autorites(collaborateur)).doesNotContain(CLIENT, GESTIONNAIRE);
    }

    @Test
    void retirerAlignelaFicheSurLAppartenanceRestante() {
        Tenant autreTenant = tenant();
        Long autreSociete = societe("MS5");
        Appartenance restante = appartenance(collaborateur, autreTenant, autreSociete, GESTIONNAIRE);
        restante.setCustomerId(555L);
        appartenances.saveAndFlush(restante);
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 444 WHERE id = ?", societe);
        aCollaborateur.setCustomerId(444L);
        appartenances.saveAndFlush(aCollaborateur);
        collaborateur.setCustomerId(444L);
        users.saveAndFlush(collaborateur);

        service.retirer(aCollaborateur.getId());

        var charge = (com.logicielpourtous.site.features.auth.CustomUserDetails) detailsService.charger(collaborateur.getEmail(), null);
        assertThat(charge.getCustomerId()).isEqualTo(555L);
        assertThat(autorites(collaborateur)).contains(GESTIONNAIRE).doesNotContain(CLIENT);
    }

    @Test
    void retirerUnMembreSansFicheClientRetireQuandMemeSesRolesDeSocieteDeLaFiche() {
        // customer_id nul : la fiche garde pourtant ni ROLE_CLIENT ni ROLE_GESTIONNAIRE une fois sans appartenance.
        service.elever(aCollaborateur.getId());
        service.retirer(aCollaborateur.getId());
        assertThat(autorites(collaborateur)).doesNotContain(CLIENT, GESTIONNAIRE);
        assertThat(users.findById(collaborateur.getId()).orElseThrow().getCustomerId()).isNull();
    }

    @Test
    void retirerAvecUneAppartenanceRestanteSansFicheClientDetacheLaFicheDeLaSocieteRetiree() {
        Tenant autreTenant = tenant();
        Long autreSociete = societe("MS6");
        appartenance(collaborateur, autreTenant, autreSociete, GESTIONNAIRE);
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 444 WHERE id = ?", societe);
        collaborateur.setCustomerId(444L);
        users.saveAndFlush(collaborateur);

        service.retirer(aCollaborateur.getId());

        var charge = (com.logicielpourtous.site.features.auth.CustomUserDetails) detailsService.charger(collaborateur.getEmail(), null);
        assertThat(charge.getCustomerId()).isNull();
        assertThat(charge.getTenant().getId()).isEqualTo(autreTenant.getId());
    }

    @Test
    void lesAppartenancesDunCompteDeLaFicheDUneAutreSocieteSontGereesSansToucherLaFiche() {
        Long autreSociete = societe("MS7");
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 777 WHERE id = ?", autreSociete);
        collaborateur.setCustomerId(777L);
        users.saveAndFlush(collaborateur);

        service.elever(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(GESTIONNAIRE);
        service.retrograder(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
        service.retirer(aCollaborateur.getId());
        appartenances.flush();
        assertThat(appartenances.findById(aCollaborateur.getId())).isEmpty();

        var fiche = users.findById(collaborateur.getId()).orElseThrow();
        assertThat(fiche.getCustomerId()).isEqualTo(777L);
        assertThat(fiche.getRoles()).extracting(Role::getName).containsExactly(CLIENT);
    }

    @Test
    void retirerAvecUneAppartenanceRestanteAlignelaFicheSansFicheClientSurLeTenantRestant() {
        Tenant autreTenant = tenant();
        appartenance(collaborateur, autreTenant, societe("MS10"), GESTIONNAIRE);
        service.retirer(aCollaborateur.getId());
        var fiche = users.findById(collaborateur.getId()).orElseThrow();
        assertThat(fiche.getCustomerId()).isNull();
        assertThat(fiche.getTenant().getId()).isEqualTo(autreTenant.getId());
        assertThat(fiche.getRoles()).extracting(Role::getName).containsExactly(GESTIONNAIRE);
    }

    @Test
    void retraitParLAncienneSignatureLaisseIntacteLaFicheDUneAutreSocieteSansAppartenanceRestante() {
        Long autreSociete = societe("MS8");
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 888 WHERE id = ?", autreSociete);
        collaborateur.setCustomerId(888L);
        users.saveAndFlush(collaborateur);

        managers.retirerUtilisateur(collaborateur.getId(), societe);

        var fiche = users.findById(collaborateur.getId()).orElseThrow();
        assertThat(fiche.getCustomerId()).isEqualTo(888L);
        assertThat(fiche.getRoles()).extracting(Role::getName).containsExactly(CLIENT);
    }

    @Test
    void retraitParLAncienneSignatureLaisseIntacteLaFicheDUneAutreSocieteAvecUneAppartenanceRestante() {
        Long autreSociete = societe("MS9");
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 888 WHERE id = ?", autreSociete);
        appartenance(collaborateur, tenant(), societe("MS15"), GESTIONNAIRE); // restante : ni S ni la societe de la fiche
        collaborateur.setCustomerId(888L);
        users.saveAndFlush(collaborateur);

        managers.retirerUtilisateur(collaborateur.getId(), societe);

        var fiche = users.findById(collaborateur.getId()).orElseThrow();
        assertThat(fiche.getCustomerId()).isEqualTo(888L);
        assertThat(fiche.getRoles()).extracting(Role::getName).containsExactly(CLIENT);
    }

    @Test
    void unCompteAvecFicheClientQuiNeDesignePasLaSocieteResteRetirableSansToucherLaFiche() {
        // La societe n'a aucun pont fiche_id : la fiche renseignee n'est ni lue comme la sienne ni ecrite.
        collaborateur.setCustomerId(999L);
        users.saveAndFlush(collaborateur);
        service.retirer(aCollaborateur.getId());
        appartenances.flush();
        assertThat(appartenances.findById(aCollaborateur.getId())).isEmpty();
        var fiche = users.findById(collaborateur.getId()).orElseThrow();
        assertThat(fiche.getCustomerId()).isEqualTo(999L);
        assertThat(fiche.getRoles()).extracting(Role::getName).containsExactly(CLIENT);
    }

    // ---- societe sans pont fiche_id : la fiche designee par l'appartenance de la societe est la sienne ----

    private User gestionnaireSansPont(Long ficheClient) {
        User g2 = user("g2");
        g2.getRoles().add(role(GESTIONNAIRE));
        g2.setCustomerId(ficheClient);
        users.saveAndFlush(g2);
        Appartenance a = appartenance(g2, tenant, societe, GESTIONNAIRE);
        a.setCustomerId(ficheClient);
        appartenances.saveAndFlush(a);
        return g2;
    }

    @Test
    void retirerUnGestionnaireDUneSocieteSansPontLuiRetireLesRolesDeLaFiche() {
        User g2 = gestionnaireSansPont(321L);
        Long appartenanceId = appartenances.findByUserIdAndSocieteId(g2.getId(), societe).get(0).getId();
        service.retirer(appartenanceId);
        var fiche = users.findById(g2.getId()).orElseThrow();
        assertThat(fiche.getRoles()).extracting(Role::getName).doesNotContain(GESTIONNAIRE, CLIENT);
        assertThat(fiche.getCustomerId()).isNull();
    }

    @Test
    void retrograderUnGestionnaireDUneSocieteSansPontLuiRetireLeRoleGestionnaireDeLaFiche() {
        User g2 = gestionnaireSansPont(322L);
        Long appartenanceId = appartenances.findByUserIdAndSocieteId(g2.getId(), societe).get(0).getId();
        service.retrograder(appartenanceId);
        assertThat(autorites(g2)).contains(CLIENT).doesNotContain(GESTIONNAIRE);
    }

    @Test
    void laFicheDUneVraieAutreSocieteResteIntacteMemeSiLaSocieteGereeEstSansPont() {
        Long autreSociete = societe("MS11");
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 323 WHERE id = ?", autreSociete);
        User g2 = user("g3");
        g2.getRoles().add(role(GESTIONNAIRE));
        g2.setCustomerId(323L);
        users.saveAndFlush(g2);
        Appartenance a = appartenance(g2, tenant, societe, GESTIONNAIRE); // sans customer_id
        service.retirer(a.getId());
        var fiche = users.findById(g2.getId()).orElseThrow();
        assertThat(fiche.getCustomerId()).isEqualTo(323L);
        assertThat(fiche.getRoles()).extracting(Role::getName).containsExactly(GESTIONNAIRE);
    }

    @Test
    void retirerAvecPlusieursAppartenancesRestantesEfface_laReferenceDeLaSocieteQuittee() {
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 444 WHERE id = ?", societe);
        collaborateur.setCustomerId(444L);
        users.saveAndFlush(collaborateur);
        appartenance(collaborateur, tenant(), societe("MS12"), CLIENT);
        appartenance(collaborateur, tenant(), societe("MS13"), CLIENT);
        service.retirer(aCollaborateur.getId());
        assertThat(users.findById(collaborateur.getId()).orElseThrow().getCustomerId()).isNull();
    }

    @Test
    void retirerDeLaSocieteGereeAligneLesAutoritesSurLaSocieteRestanteDontLaFicheEstCelle() {
        Long societeA = societe("MS14");
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = 555 WHERE id = ?", societeA);
        collaborateur.getRoles().clear();
        collaborateur.getRoles().add(role(GESTIONNAIRE)); // role herite, perime
        collaborateur.setCustomerId(555L);
        users.saveAndFlush(collaborateur);
        appartenance(collaborateur, tenant, societeA, CLIENT); // retrograde dans A

        service.retirer(aCollaborateur.getId());

        assertThat(autorites(collaborateur)).contains(CLIENT).doesNotContain(GESTIONNAIRE);
        assertThat(users.findById(collaborateur.getId()).orElseThrow().getCustomerId()).isEqualTo(555L);
    }

    // ---- comptes reserves ----

    @Test
    void unAdministrateurDuServeurNEstPasModifiableSurLeMaitre() {
        Role admin = roles.findByName("ROLE_ADMIN_SERVEUR").orElseGet(() -> roles.save(new Role("ROLE_ADMIN_SERVEUR", "Admin serveur", "ADMIN")));
        collaborateur.getRoles().add(admin);
        users.saveAndFlush(collaborateur);
        verifierRefusPartout(aCollaborateur.getId());
        assertThat(appartenances.findById(aCollaborateur.getId())).isPresent();
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
    }

    @Test
    void unCompteAdministrateurNEstPasModifiable() {
        Role admin = roles.findByName("ROLE_ADMIN").orElseGet(() -> roles.save(new Role("ROLE_ADMIN", "Admin", "ADMIN")));
        collaborateur.getRoles().add(admin);
        users.saveAndFlush(collaborateur);
        verifierRefusPartout(aCollaborateur.getId());
        assertThat(rolesDe(aCollaborateur)).containsExactly(CLIENT);
    }

    // ---- gestionnaires actifs, role principal ----

    @Test
    void unGestionnaireInactifNeProtegePasLeDernierGestionnaireActif() {
        service.elever(aCollaborateur.getId());
        collaborateur.setActive(false);
        users.saveAndFlush(collaborateur);
        assertThatThrownBy(() -> service.retrograder(aGestionnaire.getId())).isInstanceOf(DernierManagerException.class);
        assertThatThrownBy(() -> service.retirer(aGestionnaire.getId())).isInstanceOf(DernierManagerException.class);
        assertThat(rolesDe(aGestionnaire)).containsExactly(GESTIONNAIRE);
    }

    @Test
    void laRetrogradationRetireLesRolesPrincipalEtPartenaire() {
        service.elever(aCollaborateur.getId());
        aGestionnaire.getRoles().add(role("ROLE_GESTIONNAIRE_PRINCIPAL"));
        aGestionnaire.getRoles().add(role("ROLE_GESTIONNAIRE_PARTENAIRE"));
        appartenances.saveAndFlush(aGestionnaire);
        service.retrograder(aGestionnaire.getId());
        assertThat(rolesDe(aGestionnaire)).containsExactly(CLIENT);
    }

    // ---- aides ----

    private Set<String> autorites(User u) {
        return detailsService.charger(u.getEmail(), null).getAuthorities().stream()
                .map(a -> a.getAuthority()).collect(java.util.stream.Collectors.toSet());
    }

    private void verifierRefusPartout(Long appartenanceId) {
        assertThatThrownBy(() -> service.elever(appartenanceId)).isInstanceOf(AccesMembresRefuseException.class);
        assertThatThrownBy(() -> service.retrograder(appartenanceId)).isInstanceOf(AccesMembresRefuseException.class);
        assertThatThrownBy(() -> service.retirer(appartenanceId)).isInstanceOf(AccesMembresRefuseException.class);
    }

    private static Throwable catchThrowable(Runnable r) {
        try {
            r.run();
            return null;
        }
        catch (RuntimeException e) {
            return e;
        }
    }

    private void session(User u, Tenant t, Long societeId) {
        when(identite.courante()).thenReturn(new IdentiteCourante(u.getId(), Set.of(), societeId, t.getId(), "MASTER"));
    }

    private Set<String> rolesDe(Appartenance a) {
        appartenances.flush();
        return appartenances.findById(a.getId()).orElseThrow().getRoles().stream().map(Role::getName)
                .collect(java.util.stream.Collectors.toSet());
    }

    private Appartenance appartenance(User u, Tenant t, Long societeId, String... noms) {
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(t);
        a.setSocieteId(societeId);
        Set<Role> rs = new HashSet<>();
        for (String n : noms) {
            rs.add(role(n));
        }
        a.setRoles(rs);
        return appartenances.saveAndFlush(a);
    }

    private Role role(String nom) {
        return roles.findByName(nom).orElseGet(() -> roles.save(new Role(nom, nom, "CLIENT")));
    }

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        return tenants.save(t);
    }

    private Long societe(String siren) {
        String tva = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
        return jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class, tva, tenant.getId());
    }

    private User user(String prefixe) {
        User u = new User();
        u.setEmail(prefixe + "-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Nom " + prefixe);
        u.setActive(true);
        u.setTenant(tenant);
        return users.saveAndFlush(u);
    }
}
