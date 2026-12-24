package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.support.TenantsDeTest;

import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.licence.ReglageServeurRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Regle d'appartenance des fiches clients : base reelle, identite simulee. */
@SpringBootTest
@Transactional
class FicheAccesTest {

    @Autowired private SocieteIdentiteRepository registre;
    @Autowired private LienClientRepository liens;
    @Autowired private ReglageServeurRepository reglages;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TraceAccesFiche trace;

    private static final java.util.concurrent.atomic.AtomicLong COMPTEUR = new java.util.concurrent.atomic.AtomicLong();

    private IdentiteContrat identite;
    private PartenaireReferentService referent;
    private FicheAcces acces;

    private Long partenaire;
    private Long autrePartenaire;
    private Long client;
    private Long ficheClient;
    private Long clientAutre;
    private Long ficheAutre;

    @BeforeEach
    void preparer() {
        identite = mock(IdentiteContrat.class);
        referent = mock(PartenaireReferentService.class);
        acces = new FicheAcces(identite, registre, liens, capacites, referent, trace);
        partenaire = societe(true, false);
        autrePartenaire = societe(true, false);
        client = societe(false, true);
        clientAutre = societe(false, true);
        lier(client, partenaire);
        lier(clientAutre, autrePartenaire);
        ficheClient = fiche();
        ficheAutre = fiche();
        registrer(client, ficheClient);
        registrer(clientAutre, ficheAutre);
        when(referent.partenaireDefaut()).thenReturn(partenaire);
        agir(partenaire, "ROLE_USER");
    }

    @Test
    void partenaireVoitLaFicheDeSonClient() {
        assertThat(acces.peutLire(ficheClient)).isTrue();
        acces.exigerLecture(ficheClient);
        acces.exigerModification(ficheClient);
    }

    @Test
    void partenaireNeVoitPasLaFicheDUnAutrePartenaire() {
        assertThat(acces.peutLire(ficheAutre)).isFalse();
        assertThat(catchThrowable(() -> acces.exigerLecture(ficheAutre))).isInstanceOf(AccesRefuseException.class);
        assertThat(catchThrowable(() -> acces.exigerModification(ficheAutre))).isInstanceOf(AccesRefuseException.class);
    }

    @Test
    void ficheSansLigneDeRegistreRefuseeAuPartenaire() {
        Long orpheline = fiche();
        assertThat(acces.peutLire(orpheline)).isFalse();
        assertThat(catchThrowable(() -> acces.exigerLecture(orpheline))).isInstanceOf(AccesRefuseException.class);
    }

    @Test
    void ficheSansLienRefusee() {
        Long sansLien = societe(false, true);
        Long fiche = fiche();
        registrer(sansLien, fiche);
        assertThat(acces.peutLire(fiche)).isFalse();
    }

    @Test
    void ficheAvecDeuxLignesDeRegistreRefusee() {
        // Deuxieme ligne sur un autre client VALIDE du meme partenaire : le refus ne tient qu'a l'unicite.
        Long autreClient = societe(false, true);
        lier(autreClient, partenaire);
        registrer(autreClient, ficheClient);
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).doesNotContain(ficheClient);
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).doesNotContain(ficheClient);
    }

    @Test
    void societeSansCapacitePartenaireRefusee() {
        jdbc.update("DELETE FROM societe_capacites WHERE societe_id = ? AND capacite = 'PARTENAIRE'", partenaire);
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).isEmpty();
    }

    @Test
    void clientSansCapaciteClientRefuse() {
        jdbc.update("DELETE FROM societe_capacites WHERE societe_id = ? AND capacite = 'CLIENT'", client);
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).doesNotContain(ficheClient);
    }

    @Test
    void sansSocieteActiveNonAdminRefuse() {
        Long orpheline = fiche();
        agir(null, "ROLE_USER");
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.peutLire(orpheline)).isFalse();
        assertThat(acces.fichesVisibles()).isEmpty();
        assertThat(catchThrowable(() -> acces.exigerLecture(orpheline))).isInstanceOf(AccesRefuseException.class);
    }

    @Test
    void adminSansSocieteActiveEstAdminPrincipalPartout() {
        // Societe nulle = partenaire par defaut : fiches sans proprietaire ET clients du partenaire par defaut.
        Long orpheline = fiche();
        Long sansLien = ficheRegistreSansLien();
        agir(null, "ROLE_ADMIN");
        assertThat(acces.peutLire(orpheline)).isTrue();
        assertThat(acces.peutLire(sansLien)).isTrue();
        acces.exigerModification(orpheline);
        assertThat(acces.peutLire(ficheClient)).isTrue();
        assertThat(acces.peutLire(ficheAutre)).isFalse();
        assertThat(acces.fichesVisibles()).contains(orpheline, sansLien, ficheClient).doesNotContain(ficheAutre);
    }

    @Test
    void adminSansSocieteNiPartenaireParDefautNeVoitQueLesFichesSansProprietaire() {
        when(referent.partenaireDefaut()).thenThrow(new PartenaireDefautAbsentException("absent"));
        Long orpheline = fiche();
        agir(null, "ROLE_ADMIN");
        assertThat(acces.peutLire(orpheline)).isTrue();
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).contains(orpheline).doesNotContain(ficheClient, ficheAutre);
    }

    @Test
    void ecransDuPrincipal_lAdminDuPrincipalEtLeGestionnairePrincipalPassent() {
        Long tenantProprietaire = TenantsDeTest.premier(jdbc, new java.util.ArrayList<>());
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenantProprietaire, partenaire);
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutGererEcransPrincipal()).isTrue();
        agir(null, "ROLE_ADMIN");
        assertThat(acces.peutGererEcransPrincipal()).isTrue();
        agirDansTenant(partenaire, tenantProprietaire, "ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
        assertThat(acces.peutGererEcransPrincipal()).isTrue();
    }

    @Test
    void ecransDuPrincipal_leRoleDedieEstRefuseSansTenantProprietaire() {
        // Echec ferme : societe principale sans tenant proprietaire (partenaire n'en a pas dans cette installation).
        agirDansTenant(partenaire, 1L, "ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
        assertThat(acces.peutGererEcransPrincipal()).isFalse();
        // L'ADMIN n'est pas concerne : meme regle qu'avant.
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutGererEcransPrincipal()).isTrue();
    }

    @Test
    void ecransDuPrincipal_leRoleDedieNeSuffitJamaisSeul() {
        agir(autrePartenaire, "ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
        assertThat(acces.peutGererEcransPrincipal()).isFalse();
        agir(null, "ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
        assertThat(acces.peutGererEcransPrincipal()).isFalse();
        agir(partenaire, "ROLE_GESTIONNAIRE");
        assertThat(acces.peutGererEcransPrincipal()).isFalse();
    }

    @Test
    void ecransDuPrincipal_unAdminDUneAutreSocieteEstRefuseMemeAvecLeRoleDedie() {
        agir(autrePartenaire, "ROLE_ADMIN");
        assertThat(acces.peutGererEcransPrincipal()).isFalse();
        agir(autrePartenaire, "ROLE_ADMIN", "ROLE_GESTIONNAIRE_PRINCIPAL");
        assertThat(acces.peutGererEcransPrincipal()).isFalse();
    }

    @Test
    void ecransDuPrincipal_leRoleDedieExigeLaSessionDuTenantProprietaire() {
        Long tenantProprietaire = TenantsDeTest.premier(jdbc, new java.util.ArrayList<>());
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenantProprietaire, partenaire);
        agirDansTenant(partenaire, tenantProprietaire + 1_000_000L, "ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
        assertThat(acces.peutGererEcransPrincipal()).isFalse();
        agirDansTenant(partenaire, tenantProprietaire, "ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
        assertThat(acces.peutGererEcransPrincipal()).isTrue();
    }

    @Test
    void ecransDuPrincipal_principalIntrouvable() {
        when(referent.partenaireDefaut()).thenThrow(new PartenaireDefautAbsentException("absent"));
        agir(partenaire, "ROLE_GESTIONNAIRE", "ROLE_GESTIONNAIRE_PRINCIPAL");
        assertThat(acces.peutGererEcransPrincipal()).isFalse();
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutGererEcransPrincipal()).isFalse();
        // Acces historique : l'ADMIN sans societe active reste admin principal.
        agir(null, "ROLE_ADMIN");
        assertThat(acces.peutGererEcransPrincipal()).isTrue();
    }

    @Test
    void roleSansAccesAuxEcransRefuse() {
        agir(partenaire, "ROLE_COMMERCIAL");
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).isEmpty();
    }

    @Test
    void gestionnaireDuPartenaireVoitSesFichesMaisNEstPasAdmin() {
        agir(partenaire, "ROLE_GESTIONNAIRE");
        assertThat(acces.peutLire(ficheClient)).isTrue();
        acces.exigerModification(ficheClient);
        assertThat(acces.peutLire(ficheAutre)).isFalse();
        assertThat(acces.fichesVisibles()).contains(ficheClient).doesNotContain(ficheAutre);
        assertThat(acces.estAdmin()).isFalse();
        assertThat(acces.estAdminPrincipal()).isFalse();
    }

    @Test
    void identiteNulleOuAbsenteRefuse() {
        assertThat(acces.peutLire(null)).isFalse();
        when(identite.courante()).thenThrow(new IllegalStateException("pas d'identite"));
        assertThat(catchThrowable(() -> acces.peutLire(ficheClient))).isInstanceOf(AccesRefuseException.class);
        assertThat(catchThrowable(() -> acces.exigerLecture(ficheClient))).isInstanceOf(AccesRefuseException.class);
        assertThat(catchThrowable(() -> acces.fichesVisibles())).isInstanceOf(AccesRefuseException.class);
        assertThat(catchThrowable(() -> acces.estAdmin())).isInstanceOf(AccesRefuseException.class);
        assertThat(catchThrowable(() -> acces.exigerLecture(ficheClient)).getMessage())
                .isEqualTo(new AccesRefuseException().getMessage());
    }

    @Test
    void adminVoitFicheSansProprietaire() {
        agir(partenaire, "ROLE_ADMIN");
        Long orpheline = fiche();
        assertThat(acces.estAdmin()).isTrue();
        assertThat(acces.peutLire(orpheline)).isTrue();
        acces.exigerModification(orpheline);
        assertThat(acces.fichesVisibles()).contains(orpheline);
    }

    @Test
    void adminVoitLesFichesDeSesClients() {
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutLire(ficheClient)).isTrue();
        assertThat(acces.peutLire(ficheAutre)).isFalse();
        assertThat(acces.fichesVisibles()).contains(ficheClient).doesNotContain(ficheAutre);
    }

    @Test
    void adminVoitFicheAvecRegistreMaisSansLien() {
        Long sansLien = ficheRegistreSansLien();
        assertThat(acces.peutLire(sansLien)).isFalse();
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutLire(sansLien)).isTrue();
        acces.exigerModification(sansLien);
        assertThat(acces.fichesVisibles()).contains(sansLien);
    }

    @Test
    void ficheDUnPartenaireInvisibleALAdminDUnAutrePartenaire() {
        // Un lien existe : pas une fiche sans proprietaire, l admin d un autre partenaire ne la voit pas.
        agir(autrePartenaire, "ROLE_ADMIN");
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).doesNotContain(ficheClient);
    }

    @Test
    void adminNeVoitPasUneFicheInexistante() {
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutLire(-42L)).isFalse();
    }

    @Test
    void adminDUnPartenaireSecondaireNeVoitPasLesFichesSansProprietaire() {
        Long orpheline = fiche();
        Long sansLien = ficheRegistreSansLien();
        agir(autrePartenaire, "ROLE_ADMIN");
        for (Long f : new Long[] {orpheline, sansLien}) {
            assertThat(acces.peutLire(f)).isFalse();
            assertThat(catchThrowable(() -> acces.exigerLecture(f))).isInstanceOf(AccesRefuseException.class);
            assertThat(catchThrowable(() -> acces.exigerModification(f))).isInstanceOf(AccesRefuseException.class);
        }
        assertThat(acces.fichesVisibles()).doesNotContain(orpheline, sansLien).contains(ficheAutre);
        assertThat(acces.estAdmin()).isTrue();
        assertThat(acces.estAdminPrincipal()).isFalse();
    }

    @Test
    void adminDeLaSocieteParDefautVoitLesFichesSansProprietaire() {
        Long orpheline = fiche();
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.estAdminPrincipal()).isTrue();
        assertThat(acces.peutLire(orpheline)).isTrue();
        acces.exigerModification(orpheline);
        assertThat(acces.fichesVisibles()).contains(orpheline);
    }

    @Test
    void sansReglageParDefautSeulAdminSansSocieteVoitLesFichesSansProprietaire() {
        Long orpheline = fiche();
        when(referent.partenaireDefaut()).thenThrow(new PartenaireDefautAbsentException("absent"));
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutLire(orpheline)).isFalse();
        assertThat(acces.fichesVisibles()).doesNotContain(orpheline).contains(ficheClient);
        assertThat(acces.estAdminPrincipal()).isFalse();
        agir(null, "ROLE_ADMIN");
        assertThat(acces.peutLire(orpheline)).isTrue();
        assertThat(acces.estAdminPrincipal()).isTrue();
    }

    @Test
    void adminDeLaSocieteDesigneeParLeSirenRecuEstAdminPrincipal() {
        // Referent reel, deux partenaires : seul le SIREN recu du Maitre designe le partenaire principal.
        String siren = jdbc.queryForObject("SELECT siren FROM societes_identites WHERE id = ?", String.class, autrePartenaire);
        com.logicielpourtous.site.features.licence.ReglageServeur r = new com.logicielpourtous.site.features.licence.ReglageServeur();
        r.setPartenairePrincipalSiren(siren);
        reglages.saveAndFlush(r);
        acces = new FicheAcces(identite, registre, liens, capacites,
                new PartenaireReferentService(liens, capacites, registre, reglages, ""), trace);
        agir(autrePartenaire, "ROLE_ADMIN");
        assertThat(acces.estAdminPrincipal()).isTrue();
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.estAdminPrincipal()).isFalse();
    }

    @Test
    void sansReglageAdminDeLUniquePartenaireVoitLesFichesSansProprietaire() {
        // Referent reel, reglage absent : le partenaire principal se deduit de l'unique societe PARTENAIRE.
        jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'PARTENAIRE' AND societe_id <> ?", partenaire);
        acces = new FicheAcces(identite, registre, liens, capacites,
                new PartenaireReferentService(liens, capacites, registre, reglages, ""), trace);
        Long orpheline = fiche();
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.estAdminPrincipal()).isTrue();
        assertThat(acces.peutLire(orpheline)).isTrue();
        acces.exigerModification(orpheline);
        assertThat(acces.fichesVisibles()).contains(orpheline, ficheClient);
    }

    @Test
    void partenaireSimpleNEstPasAdmin() {
        assertThat(acces.estAdmin()).isFalse();
    }

    @Test
    void fichesVisiblesNeContientQueLePerimetre() {
        Long orpheline = fiche();
        assertThat(acces.fichesVisibles()).contains(ficheClient).doesNotContain(ficheAutre, orpheline);
    }

    @Test
    void refusIdentiquePourInconnueEtAutrePartenaire() {
        Throwable inconnue = catchThrowable(() -> acces.exigerLecture(-1L));
        Throwable autre = catchThrowable(() -> acces.exigerLecture(ficheAutre));
        assertThat(inconnue).isInstanceOf(AccesRefuseException.class);
        assertThat(autre).isInstanceOf(AccesRefuseException.class);
        assertThat(inconnue.getClass()).isEqualTo(autre.getClass());
        assertThat(inconnue.getMessage()).isEqualTo(autre.getMessage());
    }

    /** Fiche dont la ligne de registre existe (capacite CLIENT) mais qui n'a aucun lien partenaire. */
    private Long ficheRegistreSansLien() {
        Long societeSansLien = societe(false, true);
        Long fiche = fiche();
        registrer(societeSansLien, fiche);
        return fiche;
    }

    private void agirDansTenant(Long societeId, Long tenantId, String... roles) {
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of(roles), societeId, tenantId, "PARTNER"));
    }

    private void agir(Long societeId, String... roles) {
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of(roles), societeId, null, "PARTNER"));
    }

    private Long societe(boolean estPartenaire, boolean estClient) {
        String siren = String.format("9%08d", (System.nanoTime() / 1000 + COMPTEUR.incrementAndGet()) % 100_000_000L);
        Long id = jdbc.queryForObject(
                "INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id", Long.class,
                siren, "FR" + siren);
        if (estPartenaire) {
            jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", id);
        }
        if (estClient) {
            jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'CLIENT')", id);
        }
        return id;
    }

    private void lier(Long clientId, Long partenaireId) {
        jdbc.update("INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine) VALUES (?, ?, 'PARTENAIRE')",
                clientId, partenaireId);
    }

    private Long fiche() {
        return jdbc.queryForObject(
                "INSERT INTO customers (active, companyname) VALUES (true, ?) RETURNING id", Long.class,
                "Fiche " + UUID.randomUUID());
    }

    /** Ajoute une ligne de registre pour la fiche (une deuxieme ligne est volontairement possible). */
    private void registrer(Long societeId, Long ficheId) {
        if (jdbc.queryForObject("SELECT fiche_id FROM societes_identites WHERE id = ?", Long.class, societeId) == null) {
            jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", ficheId,
                    societeId);
        } else {
            Long autre = societe(false, false);
            jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", ficheId,
                    autre);
        }
    }

    @Test
    void societeActiveExpliciteExigeUneSessionDansLeTenantProprietaire() {
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = 777001 WHERE id = ?", partenaire);

        // Session dans le tenant propriétaire : périmètre partenaire.
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of("ROLE_USER"), partenaire, 777001L, "PARTNER"));
        assertThat(acces.peutLire(ficheClient)).isTrue();
        assertThat(acces.fichesVisibles()).contains(ficheClient);

        // Même société, session dans un autre tenant (membre resté chez le principal) : aucun périmètre.
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of("ROLE_USER"), partenaire, 777002L, "PARTNER"));
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).doesNotContain(ficheClient);
        assertThat(catchThrowable(() -> acces.exigerLecture(ficheClient))).isInstanceOf(AccesRefuseException.class);
        assertThat(catchThrowable(() -> acces.exigerModification(ficheClient))).isInstanceOf(AccesRefuseException.class);

        // Sans tenant de session : refus aussi (échec fermé).
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of("ROLE_USER"), partenaire, null, "PARTNER"));
        assertThat(acces.peutLire(ficheClient)).isFalse();
    }
}
