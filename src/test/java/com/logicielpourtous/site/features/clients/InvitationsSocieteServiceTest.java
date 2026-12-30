package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.clients.InvitationsSocieteService.InvitationEnAttente;
import com.logicielpourtous.site.features.clients.InvitationsSocieteService.ResultatInvitation;
import com.logicielpourtous.site.features.clients.InvitationsSocieteService.RoleInvite;
import com.logicielpourtous.site.features.commun.CreationIdentiteInvitee;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.licence.LicenceCles;
import com.logicielpourtous.site.features.mail.EnvoiMailSysteme;
import com.logicielpourtous.site.features.mail.MailTemplateService;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Invitation d'un membre : reponse toujours neutre, plafonds en base, aucune ligne utilisateur creee par l'invitation. */
@SpringBootTest
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class InvitationsSocieteServiceTest {

    private static final String GESTIONNAIRE = ManagersService.ROLE_MANAGER;
    private static final String CLIENT = ManagersService.ROLE_CLIENT;

    @Autowired private InvitationsSocieteService service;
    @Autowired private InvitationSocieteRepository invitations;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private IdentiteContrat identite;
    @MockitoBean private EnvoiMailSysteme envoi;
    @MockitoBean private CreationIdentiteInvitee creationIdentite;

    private Tenant tenant;
    private Long societe;
    private User gestionnaire;
    private User collaborateur;

    @BeforeEach
    void preparer() {
        tenant = tenant();
        societe = societe();
        gestionnaire = user("g");
        collaborateur = user("c");
        appartenance(gestionnaire, tenant, societe, GESTIONNAIRE);
        appartenance(collaborateur, tenant, societe, CLIENT);
        session(gestionnaire, tenant, societe);
        when(envoi.envoyer(anyString(), any(MailTemplateService.RenderedMail.class))).thenReturn(true);
        when(creationIdentite.assurer(anyString(), any())).thenReturn(true);
        when(creationIdentite.eligible(anyString())).thenReturn(true);
    }

    private String adresse() {
        return "invite-" + UUID.randomUUID() + "@exemple.test";
    }

    private List<InvitationSociete> enAttente() {
        return invitations.findBySocieteIdAndTenantIdAndEtatOrderByCreeADesc(societe, tenant.getId(),
                InvitationSociete.Etat.EN_ATTENTE);
    }

    // ---- cas nominal ----

    @Test
    void unGestionnaireInviteEtLeCourrielPartAvecUnJetonDontSeuleLEmpreinteEstStockee() {
        String mail = adresse();

        ResultatInvitation r = service.inviter(mail.toUpperCase(), "Alice", RoleInvite.GESTIONNAIRE);

        assertThat(r).isEqualTo(ResultatInvitation.NEUTRE);
        List<InvitationSociete> liste = enAttente();
        assertThat(liste).hasSize(1);
        InvitationSociete i = liste.get(0);
        assertThat(i.getEmail()).isEqualTo(mail);
        assertThat(i.getRole()).isEqualTo("ROLE_GESTIONNAIRE");
        assertThat(i.getTenantId()).isEqualTo(tenant.getId());
        assertThat(i.getInviteParUserId()).isEqualTo(gestionnaire.getId());
        assertThat(i.getExpireA()).isBetween(Instant.now().plus(6, ChronoUnit.DAYS), Instant.now().plus(8, ChronoUnit.DAYS));
        ArgumentCaptor<MailTemplateService.RenderedMail> corps = ArgumentCaptor.forClass(MailTemplateService.RenderedMail.class);
        verify(envoi).envoyer(eq(mail), corps.capture());
        String html = corps.getValue().html();
        String jeton = html.substring(html.indexOf("/compte/invitation/") + "/compte/invitation/".length());
        jeton = jeton.substring(0, jeton.indexOf('"'));
        assertThat(LicenceCles.hash(jeton)).isEqualTo(i.getJetonHash());
        assertThat(i.getJetonHash()).isNotEqualTo(jeton);
    }

    @Test
    void lesRolesInvitablesCorrespondentALaListeFermee() {
        service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        assertThat(enAttente()).extracting(InvitationSociete::getRole).containsExactly("ROLE_CLIENT");
        assertThat(RoleInvite.values()).hasSize(2);
    }

    @Test
    void inviterNeCreeNiUtilisateurNiAppartenance() {
        long u = jdbc.queryForObject("SELECT count(*) FROM users", Long.class);
        long a = jdbc.queryForObject("SELECT count(*) FROM appartenances", Long.class);
        service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Long.class)).isEqualTo(u);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances", Long.class)).isEqualTo(a);
    }

    // ---- reponse identique ----

    @Test
    void laReponseEstIdentiqueDansTousLesCas() {
        // adresse inconnue
        ResultatInvitation inconnue = service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        // compte existant
        User existant = user("e");
        ResultatInvitation compte = service.inviter(existant.getEmail(), "E", RoleInvite.COLLABORATEUR);
        // deja membre
        ResultatInvitation membre = service.inviter(collaborateur.getEmail(), "C", RoleInvite.GESTIONNAIRE);
        // identite refusee (administrateur federe, compte reserve, bloquee, annuaire indisponible)
        when(creationIdentite.assurer(anyString(), any())).thenReturn(false);
        ResultatInvitation refusee = service.inviter(adresse(), "R", RoleInvite.COLLABORATEUR);
        // echec d'envoi
        when(creationIdentite.assurer(anyString(), any())).thenReturn(true);
        when(envoi.envoyer(anyString(), any(MailTemplateService.RenderedMail.class))).thenReturn(false);
        ResultatInvitation echec = service.inviter(adresse(), "F", RoleInvite.COLLABORATEUR);
        // adresse invalide
        ResultatInvitation invalide = service.inviter("pas une adresse", "X", RoleInvite.COLLABORATEUR);

        assertThat(List.of(compte, membre, refusee, echec, invalide)).containsOnly(inconnue);
        assertThat(inconnue).isEqualTo(ResultatInvitation.NEUTRE);
    }

    @Test
    void uneAdresseDejaMembreNeCreeAucuneInvitationNiCourriel() {
        service.inviter(collaborateur.getEmail().toUpperCase(), "C", RoleInvite.GESTIONNAIRE);
        assertThat(enAttente()).isEmpty();
        verify(envoi, never()).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void unMembreDunAutreTenantDeLaMemeSocieteEstIgnoreEnSilence() {
        Tenant autre = tenant();
        User partenaire = user("p");
        appartenance(partenaire, autre, societe, GESTIONNAIRE);
        ResultatInvitation r = service.inviter(partenaire.getEmail(), "P", RoleInvite.COLLABORATEUR);
        assertThat(r).isEqualTo(ResultatInvitation.NEUTRE);
        assertThat(enAttente()).isEmpty();
        verify(envoi, never()).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void uneAdresseRefuseeParLIdentiteResteEnAttenteSansCourrielEtSansChangerLaListe() {
        String ok = adresse();
        service.inviter(ok, "Ok", RoleInvite.COLLABORATEUR);
        String refusee = adresse();
        when(creationIdentite.eligible(refusee)).thenReturn(false);
        service.inviter(refusee, "Refusee", RoleInvite.COLLABORATEUR);

        assertThat(enAttente()).hasSize(2);
        assertThat(service.enAttente()).extracting(InvitationEnAttente::etat).containsOnly("EN_ATTENTE");
        verify(envoi, times(1)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
        verify(envoi, never()).envoyer(eq(refusee), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void unAdministrateurInviteCommeGestionnaireNeRecoitAucunCourrielEtLaReponseEstNeutre() {
        User admin = user("admin");
        when(creationIdentite.eligible(admin.getEmail())).thenReturn(false);

        ResultatInvitation r = service.inviter(admin.getEmail(), "Admin", RoleInvite.GESTIONNAIRE);

        assertThat(r).isEqualTo(ResultatInvitation.NEUTRE);
        verify(envoi, never()).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
        // Meme vue pour l'inviteur qu'une adresse eligible.
        assertThat(service.enAttente()).extracting(InvitationEnAttente::etat).containsExactly("EN_ATTENTE");
        service.inviter(adresse(), "Autre", RoleInvite.GESTIONNAIRE);
        assertThat(service.enAttente()).extracting(InvitationEnAttente::etat).containsOnly("EN_ATTENTE").hasSize(2);
    }

    @Test
    void unCompteInactifOuBloqueNeRecoitAucunCourriel() {
        User inactif = user("inactif");
        inactif.setActive(false);
        users.saveAndFlush(inactif);
        when(creationIdentite.eligible(inactif.getEmail())).thenReturn(false);

        service.inviter(inactif.getEmail(), "I", RoleInvite.COLLABORATEUR);

        verify(envoi, never()).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
        verify(creationIdentite, never()).assurer(eq(inactif.getEmail()), any());
    }

    @Test
    void unCompteOrdinaireExistantRecoitLeCourrielApresControleDEligibilite() {
        User ordinaire = user("ordinaire");
        service.inviter(ordinaire.getEmail(), "O", RoleInvite.COLLABORATEUR);
        verify(creationIdentite).eligible(ordinaire.getEmail());
        verify(envoi).envoyer(eq(ordinaire.getEmail()), any(MailTemplateService.RenderedMail.class));
    }

    // ---- reinvitation avec un autre role ----

    @Test
    void reinviterAvecUnAutreRoleAnnuleLAncienneEtCreeLaNouvelleDansLeDelaiDeRenvoi() {
        String mail = adresse();
        service.inviter(mail, "A", RoleInvite.GESTIONNAIRE);
        InvitationSociete ancienne = enAttente().get(0);
        String ancienHash = ancienne.getJetonHash();

        service.inviter(mail, "A", RoleInvite.COLLABORATEUR);

        assertThat(invitations.findById(ancienne.getId()).orElseThrow().getEtat()).isEqualTo(InvitationSociete.Etat.ANNULEE);
        assertThat(invitations.decider(ancienne.getId(), ancienHash, InvitationSociete.Etat.EN_ATTENTE,
                InvitationSociete.Etat.ACCEPTEE, Instant.now())).isZero();
        List<InvitationSociete> liste = enAttente();
        assertThat(liste).hasSize(1);
        assertThat(liste.get(0).getRole()).isEqualTo("ROLE_CLIENT");
        verify(envoi, times(2)).envoyer(eq(mail), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void reinviterAvecUnAutreRoleEstComptePourLeQuotaHoraireEtNeChangeRienSiLeQuotaEstAtteint() {
        String mail = adresse();
        service.inviter(mail, "A", RoleInvite.GESTIONNAIRE);
        for (int i = 0; i < 9; i++) {
            service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        }
        // 10 invitations dans l'heure : le quota est atteint.
        service.inviter(mail, "A", RoleInvite.COLLABORATEUR);
        assertThat(enAttente()).filteredOn(i -> i.getEmail().equals(mail))
                .extracting(InvitationSociete::getRole).containsExactly("ROLE_GESTIONNAIRE");
    }

    @Test
    void reinviterAvecLeMemeRoleRenouvelleSeulementApresLeDelai() {
        String mail = adresse();
        service.inviter(mail, "A", RoleInvite.GESTIONNAIRE);
        String hash = enAttente().get(0).getJetonHash();
        service.inviter(mail, "A", RoleInvite.GESTIONNAIRE);
        assertThat(enAttente().get(0).getJetonHash()).isEqualTo(hash);
    }

    // ---- renvois dans le quota horaire ----

    @Test
    void unRenvoiEstRefuseQuandLeQuotaHoraireEstAtteint() {
        for (int i = 0; i < 10; i++) {
            service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        }
        InvitationSociete i = enAttente().get(0);
        String hash = i.getJetonHash();
        jdbc.update("UPDATE invitation_societe SET dernier_envoi_a = now() - interval '20 minutes' WHERE id = ?", i.getId());

        service.renvoyer(i.getId());

        assertThat(invitations.findById(i.getId()).orElseThrow().getJetonHash()).isEqualTo(hash);
        verify(envoi, times(10)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void unRenvoiDUneVieilleInvitationCompteDansLeQuota() {
        for (int k = 0; k < 10; k++) {
            service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        }
        List<InvitationSociete> toutes = enAttente();
        InvitationSociete vieille = toutes.get(0);
        jdbc.update("UPDATE invitation_societe SET cree_a = now() - interval '3 hours', "
                + "dernier_envoi_a = now() - interval '3 hours' WHERE id = ?", vieille.getId());
        // 9 envois recents : le renvoi est permis puis compte pour le dixieme.
        service.renvoyer(vieille.getId());
        verify(envoi, times(11)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
        service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        verify(envoi, times(11)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    // ---- renvoi et annuaire ----

    @Test
    void leRenvoiNAppelleJamaisLAnnuairePourUnCompteExistant() {
        User existant = user("e");
        service.inviter(existant.getEmail(), "E", RoleInvite.COLLABORATEUR);
        InvitationSociete i = enAttente().get(0);
        jdbc.update("UPDATE invitation_societe SET dernier_envoi_a = now() - interval '20 minutes' WHERE id = ?", i.getId());
        org.mockito.Mockito.clearInvocations(creationIdentite);

        service.renvoyer(i.getId());

        verify(envoi, times(2)).envoyer(eq(existant.getEmail()), any(MailTemplateService.RenderedMail.class));
        verify(creationIdentite).eligible(existant.getEmail());
        org.mockito.Mockito.verifyNoMoreInteractions(creationIdentite);
    }

    // ---- renvoi par un autre gestionnaire ----

    @Test
    void unAutreGestionnaireRenvoieDansSonPropreQuotaSansTouchaLeQuotaDeLInviteur() {
        User b = user("b");
        appartenance(b, tenant, societe, GESTIONNAIRE);
        List<InvitationSociete> deA = new java.util.ArrayList<>();
        for (int k = 0; k < 12; k++) {
            InvitationSociete inv = brute(adresse(), gestionnaire.getId());
            inv.setCreeA(Instant.now().minus(3, ChronoUnit.HOURS));
            inv.setDernierEnvoiA(Instant.now().minus(3, ChronoUnit.HOURS));
            deA.add(invitations.saveAndFlush(inv));
        }
        session(b, tenant, societe);
        for (InvitationSociete inv : deA) {
            service.renvoyer(inv.getId());
        }
        verify(envoi, times(10)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
        // Le quota de A n'a pas bouge : ses 12 invitations sont anciennes, elles ne comptent plus pour lui.
        assertThat(invitations.compterEnvoisRecents(gestionnaire.getId(), Instant.now().minus(1, ChronoUnit.HOURS))).isZero();
        assertThat(invitations.compterEnvoisRecents(b.getId(), Instant.now().minus(1, ChronoUnit.HOURS))).isEqualTo(10);
    }

    // ---- echec technique ----

    @Test
    void uneExceptionPendantLEnvoiLaisseLInvitationEnAttenteSansCourriel() {
        when(creationIdentite.eligible(anyString())).thenThrow(new IllegalStateException("panne"));
        service.inviter(adresse(), "F", RoleInvite.COLLABORATEUR);
        assertThat(enAttente()).hasSize(1);
        assertThat(invitations.findAll()).hasSize(1);
        verify(envoi, never()).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void laCarteEstIdentiquePourUneAdresseAvecOuSansCompteQuandLAnnuaireEstEnPanne() {
        when(creationIdentite.assurer(anyString(), any())).thenThrow(new IllegalStateException("panne"));
        User existant = user("e");
        String sansCompte = adresse();

        service.inviter(existant.getEmail(), "Avec", RoleInvite.COLLABORATEUR);
        service.inviter(sansCompte, "Sans", RoleInvite.COLLABORATEUR);

        assertThat(service.enAttente()).extracting(InvitationsSocieteService.InvitationEnAttente::email)
                .containsExactlyInAnyOrder(existant.getEmail(), sansCompte);
        assertThat(service.enAttente()).extracting(InvitationsSocieteService.InvitationEnAttente::etat)
                .containsOnly("EN_ATTENTE");
    }

    @Test
    void uneInvitationLaisseeEnAttenteParUnEchecSeLiberePuisSeRenouvelle() {
        when(envoi.envoyer(anyString(), any(MailTemplateService.RenderedMail.class))).thenReturn(false);
        String mail = adresse();
        service.inviter(mail, "F", RoleInvite.COLLABORATEUR);
        InvitationSociete i = enAttente().get(0);
        // Annulation manuelle : libere la place (plafond, index unique) ; une nouvelle invitation est alors possible.
        service.annuler(i.getId());
        assertThat(enAttente()).isEmpty();
        service.inviter(mail, "F", RoleInvite.COLLABORATEUR);
        assertThat(enAttente()).hasSize(1);
    }

    @Test
    void uneAdresseAvecCompteNAppellePasLaCreationDIdentite() {
        User existant = user("e");
        service.inviter(existant.getEmail(), "E", RoleInvite.COLLABORATEUR);
        verify(creationIdentite, never()).assurer(anyString(), any());
        assertThat(enAttente()).hasSize(1);
    }

    @Test
    void unEchecDEnvoiLaisseLInvitationEnAttente() {
        when(envoi.envoyer(anyString(), any(MailTemplateService.RenderedMail.class))).thenReturn(false);
        service.inviter(adresse(), "F", RoleInvite.COLLABORATEUR);
        List<InvitationSociete> toutes = invitations.findAll();
        assertThat(toutes).hasSize(1);
        assertThat(toutes.get(0).getEtat()).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
        assertThat(enAttente()).hasSize(1);
    }

    // ---- droits ----

    @Test
    void unCollaborateurSimpleEstRefuse() {
        session(collaborateur, tenant, societe);
        assertThatThrownBy(() -> service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR))
                .isInstanceOf(AccesMembresRefuseException.class);
        assertThatThrownBy(() -> service.enAttente()).isInstanceOf(AccesMembresRefuseException.class);
        assertThatThrownBy(() -> service.annuler(1L)).isInstanceOf(AccesMembresRefuseException.class);
        assertThatThrownBy(() -> service.renvoyer(1L)).isInstanceOf(AccesMembresRefuseException.class);
    }

    @Test
    void uneSessionSansSocieteActiveEstRefusee() {
        when(identite.courante()).thenReturn(new IdentiteCourante(gestionnaire.getId(), Set.of(), null, tenant.getId(), "MASTER"));
        assertThatThrownBy(() -> service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR))
                .isInstanceOf(AccesMembresRefuseException.class);
    }

    @Test
    void unGestionnaireDUneAutreSocieteNePeutPasInviterDansCelleCi() {
        Long autre = societe();
        User etranger = user("x");
        appartenance(etranger, tenant, autre, GESTIONNAIRE);
        // session pretendant la societe 'societe' : il n'y est pas gestionnaire
        session(etranger, tenant, societe);
        assertThatThrownBy(() -> service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR))
                .isInstanceOf(AccesMembresRefuseException.class);
        assertThat(enAttente()).isEmpty();
    }

    // ---- plafonds ----

    @Test
    void auPlusVingtInvitationsEnAttenteParSociete() {
        for (int i = 0; i < 20; i++) {
            InvitationSociete inv = brute(adresse(), null);
            invitations.saveAndFlush(inv);
        }
        service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        assertThat(enAttente()).hasSize(20);
        verify(envoi, never()).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void auPlusDixInvitationsParHeureEtParInviteur() {
        for (int i = 0; i < 12; i++) {
            assertThat(service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR)).isEqualTo(ResultatInvitation.NEUTRE);
        }
        assertThat(enAttente()).hasSize(10);
        verify(envoi, times(10)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void lePlafondHoraireNeCompteQueLesInvitationsRecentes() {
        for (int i = 0; i < 10; i++) {
            service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        }
        jdbc.update("UPDATE invitation_societe SET cree_a = now() - interval '2 hours', "
                + "dernier_envoi_a = now() - interval '2 hours' WHERE societe_id = ?", societe);
        service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        assertThat(enAttente()).hasSize(11);
    }

    // ---- doublons, renvoi ----

    @Test
    void uneSecondeInvitationVersLaMemeAdresseNeRenvoieRienAvantLeDelai() {
        String mail = adresse();
        service.inviter(mail, "A", RoleInvite.COLLABORATEUR);
        String hash = enAttente().get(0).getJetonHash();

        service.inviter(mail.toUpperCase(), "A", RoleInvite.COLLABORATEUR);

        assertThat(enAttente()).hasSize(1);
        assertThat(enAttente().get(0).getJetonHash()).isEqualTo(hash);
        verify(envoi, times(1)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void apresLeDelaiUneNouvelleInvitationRenvoieAvecUnNouveauJeton() {
        String mail = adresse();
        service.inviter(mail, "A", RoleInvite.COLLABORATEUR);
        String ancien = enAttente().get(0).getJetonHash();
        jdbc.update("UPDATE invitation_societe SET dernier_envoi_a = now() - interval '20 minutes' WHERE societe_id = ?",
                societe);

        service.inviter(mail, "A", RoleInvite.COLLABORATEUR);

        assertThat(enAttente()).hasSize(1);
        assertThat(enAttente().get(0).getJetonHash()).isNotEqualTo(ancien);
        verify(envoi, times(2)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void uneInvitationEnAttenteDepasseeNonBalayeeNeBloquePasUneNouvelle() {
        String mail = adresse();
        InvitationSociete vieille = brute(mail, gestionnaire.getId());
        vieille.setExpireA(Instant.now().minus(1, ChronoUnit.HOURS));
        invitations.saveAndFlush(vieille);

        service.inviter(mail, "A", RoleInvite.COLLABORATEUR);

        assertThat(invitations.findById(vieille.getId()).orElseThrow().getEtat()).isEqualTo(InvitationSociete.Etat.EXPIREE);
        assertThat(enAttente()).hasSize(1);
        verify(envoi, times(1)).envoyer(eq(mail), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void renvoyerRemplaceLeJetonApresLeDelaiEtInvalideLAncien() {
        String mail = adresse();
        service.inviter(mail, "A", RoleInvite.COLLABORATEUR);
        InvitationSociete i = enAttente().get(0);
        String ancien = i.getJetonHash();
        jdbc.update("UPDATE invitation_societe SET dernier_envoi_a = now() - interval '16 minutes' WHERE id = ?", i.getId());

        assertThat(service.renvoyer(i.getId())).isEqualTo(ResultatInvitation.NEUTRE);

        InvitationSociete apres = invitations.findById(i.getId()).orElseThrow();
        assertThat(apres.getJetonHash()).isNotEqualTo(ancien).isNotNull();
        assertThat(invitations.decider(i.getId(), ancien, InvitationSociete.Etat.EN_ATTENTE,
                InvitationSociete.Etat.ACCEPTEE, Instant.now())).isZero();
        verify(envoi, times(2)).envoyer(eq(mail), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void renvoyerAvantLeDelaiNeFaitRien() {
        service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        InvitationSociete i = enAttente().get(0);
        String hash = i.getJetonHash();

        assertThat(service.renvoyer(i.getId())).isEqualTo(ResultatInvitation.NEUTRE);

        assertThat(invitations.findById(i.getId()).orElseThrow().getJetonHash()).isEqualTo(hash);
        verify(envoi, times(1)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void renvoyerUneInvitationDUneAutreSocieteEstRefuse() {
        Long autre = societe();
        InvitationSociete etrangere = brute(adresse(), null);
        etrangere.setSocieteId(autre);
        invitations.saveAndFlush(etrangere);
        assertThatThrownBy(() -> service.renvoyer(etrangere.getId())).isInstanceOf(AccesMembresRefuseException.class);
        assertThatThrownBy(() -> service.renvoyer(-5L)).isInstanceOf(AccesMembresRefuseException.class);
    }

    // ---- identite creee a l'ouverture du lien, plus a l'envoi ----

    @Test
    void inviterUneAdresseInconnueNeCreeAucunCompteNiIdentiteMaisEnvoieLeLien() {
        String mail = adresse();

        service.inviter(mail, "Nadia", RoleInvite.COLLABORATEUR);

        assertThat(users.findAllByEmailIgnoreCase(mail)).isEmpty();
        verify(creationIdentite, never()).assurer(anyString(), any());
        verify(creationIdentite).eligible(mail);
        verify(envoi, times(1)).envoyer(eq(mail), any(MailTemplateService.RenderedMail.class));
        assertThat(enAttente()).hasSize(1);
    }

    @Test
    void inviterUneAdresseNonEligibleNEnvoieRien() {
        String mail = adresse();
        when(creationIdentite.eligible(mail)).thenReturn(false);

        service.inviter(mail, "Nadia", RoleInvite.COLLABORATEUR);

        verify(envoi, never()).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
        verify(creationIdentite, never()).assurer(anyString(), any());
    }

    @Test
    void ouvrirSansCompteCreeLIdentiteUneFoisEtRefuseUnJetonInvalide() {
        String mail = adresse();
        service.inviter(mail, "Nadia", RoleInvite.COLLABORATEUR);
        String jeton = jetonDuCourriel(mail);

        assertThat(service.ouvrirSansCompte(LicenceCles.generate())).isFalse();
        assertThat(service.ouvrirSansCompte("court")).isFalse();
        assertThat(service.ouvrirSansCompte(null)).isFalse();
        verify(creationIdentite, never()).assurer(anyString(), any());

        assertThat(service.ouvrirSansCompte(jeton)).isTrue();
        assertThat(service.ouvrirSansCompte(jeton)).isTrue();
        verify(creationIdentite, times(1)).assurer(eq(mail), eq("Nadia"));
    }

    @Test
    void ouvrirSansCompteRepondUniformementSiLaCreationEchoueOuSiLInviteurEstRetrograde() {
        String mail = adresse();
        service.inviter(mail, "Nadia", RoleInvite.COLLABORATEUR);
        String jeton = jetonDuCourriel(mail);
        when(creationIdentite.assurer(anyString(), any())).thenThrow(new IllegalStateException("panne"));

        assertThat(service.ouvrirSansCompte(jeton)).isTrue();

        String autre = adresse();
        service.inviter(autre, "Bob", RoleInvite.COLLABORATEUR);
        String jeton2 = jetonDuCourriel(autre);
        appartenances.findByUserIdAndSocieteId(gestionnaire.getId(), societe).forEach(appartenances::delete);
        appartenances.flush();
        assertThat(service.ouvrirSansCompte(jeton2)).isFalse();
    }

    @Test
    void lAnnuaireEstRappeleApresLaFinDeLaFenetreMaisPasAvant() {
        String mail = adresse();
        service.inviter(mail, "Nadia", RoleInvite.COLLABORATEUR);
        String jeton = jetonDuCourriel(mail);
        Instant t0 = Instant.now();

        assertThat(service.ouvrirSansCompte(jeton, t0)).isTrue();
        assertThat(service.ouvrirSansCompte(jeton, t0.plus(InvitationsSocieteService.FENETRE_OUVERTURE).minusSeconds(5)))
                .isTrue();
        verify(creationIdentite, times(1)).assurer(eq(mail), any());

        assertThat(service.ouvrirSansCompte(jeton, t0.plus(InvitationsSocieteService.FENETRE_OUVERTURE).plusSeconds(5)))
                .isTrue();
        verify(creationIdentite, times(2)).assurer(eq(mail), any());
    }

    @Test
    void uneCreationEnEchecLiberelaFenetreEtPeutEtreReessayee() {
        String mail = adresse();
        service.inviter(mail, "Nadia", RoleInvite.COLLABORATEUR);
        String jeton = jetonDuCourriel(mail);
        Instant t0 = Instant.now();
        when(creationIdentite.assurer(anyString(), any())).thenReturn(false);
        assertThat(service.ouvrirSansCompte(jeton, t0)).isTrue();
        org.mockito.Mockito.doThrow(new IllegalStateException("panne")).when(creationIdentite).assurer(anyString(), any());
        assertThat(service.ouvrirSansCompte(jeton, t0.plusSeconds(1))).isTrue();
        org.mockito.Mockito.doReturn(true).when(creationIdentite).assurer(anyString(), any());
        assertThat(service.ouvrirSansCompte(jeton, t0.plusSeconds(2))).isTrue();
        // Succes : la fenetre est posee, plus d'appel.
        assertThat(service.ouvrirSansCompte(jeton, t0.plusSeconds(3))).isTrue();

        verify(creationIdentite, times(3)).assurer(eq(mail), any());
    }

    @Test
    void unAncienNomHorsFormatNEstTransmisNiALAnnuaireNiALaFicheLocale() {
        String mail = adresse();
        service.inviter(mail, "Nadia", RoleInvite.COLLABORATEUR);
        String jeton = jetonDuCourriel(mail);
        InvitationSociete i = enAttente().get(0);
        i.setNom("Cliquez http://pirate.example/x");
        invitations.saveAndFlush(i);

        service.ouvrirSansCompte(jeton);

        verify(creationIdentite).assurer(mail, null);
    }

    private String jetonDuCourriel(String mail) {
        ArgumentCaptor<MailTemplateService.RenderedMail> corps = ArgumentCaptor.forClass(MailTemplateService.RenderedMail.class);
        verify(envoi, org.mockito.Mockito.atLeastOnce()).envoyer(eq(mail), corps.capture());
        String html = corps.getValue().html();
        String jeton = html.substring(html.indexOf("/compte/invitation/") + "/compte/invitation/".length());
        return jeton.substring(0, jeton.indexOf('"'));
    }

    // ---- durcissement : tenant et nom ----

    @Test
    void uneInvitationEnAttenteDUnAutreTenantNEstNiAnnuleeNiRenouveleeNiRemplacee() {
        String mail = adresse();
        Tenant autre = tenant();
        InvitationSociete etrangere = brute(mail, null);
        etrangere.setTenantId(autre.getId());
        etrangere.setRole("ROLE_GESTIONNAIRE");
        etrangere.setDernierEnvoiA(Instant.now().minus(1, ChronoUnit.DAYS));
        invitations.saveAndFlush(etrangere);
        String hash = etrangere.getJetonHash();

        // autre role (annulation) puis meme role (renouvellement) : aucun effet, reponse neutre
        assertThat(service.inviter(mail, "A", RoleInvite.COLLABORATEUR)).isEqualTo(ResultatInvitation.NEUTRE);
        assertThat(service.inviter(mail, "A", RoleInvite.GESTIONNAIRE)).isEqualTo(ResultatInvitation.NEUTRE);

        InvitationSociete apres = invitations.findById(etrangere.getId()).orElseThrow();
        assertThat(apres.getEtat()).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
        assertThat(apres.getJetonHash()).isEqualTo(hash);
        assertThat(enAttente()).isEmpty();
        verify(envoi, never()).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void uneSocieteDUnAutreTenantProprietaireNAcceptePasDInvitation() {
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenant().getId(), societe);

        assertThat(service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR)).isEqualTo(ResultatInvitation.NEUTRE);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM invitation_societe WHERE societe_id = ?", Long.class, societe))
                .isZero();
        verify(envoi, never()).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void uneSocieteSansProprietaireAccepteToujoursUneInvitation() {
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = NULL WHERE id = ?", societe);

        service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);

        assertThat(enAttente()).hasSize(1);
        verify(envoi, times(1)).envoyer(anyString(), any(MailTemplateService.RenderedMail.class));
    }

    @Test
    void unNomHorsFormatDePersonneEstRemplaceParLaSalutationNeutreSansChangerLaReponse() {
        List<String> noms = List.of("http://exemple.test/x", "Jean / Paul", "Jean: promo", "jean@exemple.test",
                "A".repeat(61), "www.pirate.com", "pirate.example", "<b>Jean</b>", "Jean\nBcc", "{{acceptUrl}}");
        for (String nom : noms) {
            assertThat(service.inviter(adresse(), nom, RoleInvite.COLLABORATEUR)).isEqualTo(ResultatInvitation.NEUTRE);
        }
        assertThat(enAttente()).hasSize(noms.size()).allSatisfy(i -> assertThat(i.getNom()).isNull());
    }

    @Test
    void unNomDePersonneValideEstConserve() {
        service.inviter(adresse(), "  Jean-Pierre O'Neil  ", RoleInvite.COLLABORATEUR);
        service.inviter(adresse(), "Zoë Müller-Łukasiewicz Jr.", RoleInvite.COLLABORATEUR);
        service.inviter(adresse(), "J. Dupont", RoleInvite.COLLABORATEUR);
        assertThat(enAttente()).extracting(InvitationSociete::getNom)
                .containsExactlyInAnyOrder("Jean-Pierre O'Neil", "Zoë Müller-Łukasiewicz Jr.", "J. Dupont");
    }

    // ---- annuler, lister ----

    @Test
    void annulerPasseLInvitationAAnnuleeEtRetireLeJeton() {
        service.inviter(adresse(), "A", RoleInvite.COLLABORATEUR);
        InvitationSociete i = enAttente().get(0);

        service.annuler(i.getId());

        InvitationSociete apres = invitations.findById(i.getId()).orElseThrow();
        assertThat(apres.getEtat()).isEqualTo(InvitationSociete.Etat.ANNULEE);
        assertThat(apres.getJetonHash()).isNull();
        service.annuler(i.getId());
        assertThat(invitations.findById(i.getId()).orElseThrow().getEtat()).isEqualTo(InvitationSociete.Etat.ANNULEE);
    }

    @Test
    void annulerUneInvitationDUneAutreSocieteOuTenantEstRefuseSansEffet() {
        Long autre = societe();
        InvitationSociete etrangere = brute(adresse(), null);
        etrangere.setSocieteId(autre);
        invitations.saveAndFlush(etrangere);
        InvitationSociete autreTenant = brute(adresse(), null);
        autreTenant.setTenantId(tenant().getId());
        invitations.saveAndFlush(autreTenant);

        assertThatThrownBy(() -> service.annuler(etrangere.getId())).isInstanceOf(AccesMembresRefuseException.class);
        assertThatThrownBy(() -> service.annuler(autreTenant.getId())).isInstanceOf(AccesMembresRefuseException.class);
        assertThatThrownBy(() -> service.annuler(null)).isInstanceOf(AccesMembresRefuseException.class);

        assertThat(invitations.findById(etrangere.getId()).orElseThrow().getEtat()).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
        assertThat(invitations.findById(autreTenant.getId()).orElseThrow().getEtat()).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
    }

    @Test
    void enAttenteListeLesInvitationsDeLaSocieteEtDuTenantSansJeton() {
        String mail = adresse();
        service.inviter(mail, "Alice", RoleInvite.GESTIONNAIRE);
        InvitationSociete etrangere = brute(adresse(), null);
        etrangere.setSocieteId(societe());
        invitations.saveAndFlush(etrangere);

        List<InvitationEnAttente> liste = service.enAttente();

        assertThat(liste).hasSize(1);
        InvitationEnAttente e = liste.get(0);
        assertThat(e.email()).isEqualTo(mail);
        assertThat(e.nom()).isEqualTo("Alice");
        assertThat(e.role()).isEqualTo("GESTIONNAIRE");
        assertThat(e.etat()).isEqualTo("EN_ATTENTE");
        assertThat(e.expireA()).isAfter(Instant.now());
        assertThat(e.id()).isNotNull();
    }

    // ---- journaux ----

    @Test
    void ni_jeton_ni_adresse_complete_dans_les_journaux(CapturedOutput sortie) {
        String mail = adresse();
        when(envoi.envoyer(anyString(), any(MailTemplateService.RenderedMail.class))).thenReturn(false);
        when(creationIdentite.assurer(anyString(), any())).thenReturn(false);
        service.inviter(mail, "Alice", RoleInvite.COLLABORATEUR);
        service.inviter(adresse(), "Bob", RoleInvite.COLLABORATEUR);
        assertThat(sortie.getAll()).doesNotContain(mail).doesNotContain("/compte/invitation/");
    }

    // ---- aides ----

    private InvitationSociete brute(String mail, Long inviteur) {
        InvitationSociete i = new InvitationSociete();
        i.setSocieteId(societe);
        i.setTenantId(tenant.getId());
        i.setEmail(mail);
        i.setNom("Brute");
        i.setRole("ROLE_CLIENT");
        i.setInviteParUserId(inviteur);
        i.setJetonHash("h-" + UUID.randomUUID());
        i.setEtat(InvitationSociete.Etat.EN_ATTENTE);
        i.setExpireA(Instant.now().plus(7, ChronoUnit.DAYS));
        return i;
    }

    private void session(User u, Tenant t, Long societeId) {
        when(identite.courante()).thenReturn(new IdentiteCourante(u.getId(), Set.of(), societeId, t.getId(), "MASTER"));
    }

    private Appartenance appartenance(User u, Tenant t, Long societeId, String... noms) {
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(t);
        a.setSocieteId(societeId);
        Set<Role> rs = new HashSet<>();
        for (String n : noms) {
            rs.add(roles.findByName(n).orElseGet(() -> roles.save(new Role(n, n, "CLIENT"))));
        }
        a.setRoles(rs);
        return appartenances.saveAndFlush(a);
    }

    private Tenant tenant() {
        Tenant t = new Tenant();
        t.setName("Test Tenant");
        t.setSchemaName("test_tenant_" + UUID.randomUUID());
        return tenants.save(t);
    }

    private Long societe() {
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
