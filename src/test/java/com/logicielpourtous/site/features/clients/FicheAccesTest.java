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

import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/** Regle d'appartenance des fiches clients : base reelle, identite simulee. */
@SpringBootTest
@Transactional
class FicheAccesTest {

    @Autowired private SocieteIdentiteRepository registre;
    @Autowired private LienClientRepository liens;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private JdbcTemplate jdbc;

    private IdentiteContrat identite;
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
        acces = new FicheAcces(identite, registre, liens, capacites);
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
        registrer(clientAutre, ficheClient);
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).doesNotContain(ficheClient);
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutLire(ficheClient)).isFalse();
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
    }

    @Test
    void sansSocieteActiveRefuse() {
        agir(null, "ROLE_ADMIN");
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).isEmpty();
        assertThat(catchThrowable(() -> acces.exigerLecture(ficheClient))).isInstanceOf(AccesRefuseException.class);
    }

    @Test
    void roleSansAccesAuxEcransRefuse() {
        agir(partenaire, "ROLE_COMMERCIAL");
        assertThat(acces.peutLire(ficheClient)).isFalse();
        assertThat(acces.fichesVisibles()).isEmpty();
    }

    @Test
    void identiteAbsenteRefuse() {
        assertThat(acces.peutLire(null)).isFalse();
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
    }

    @Test
    void adminNeVoitPasUneFicheInexistante() {
        agir(partenaire, "ROLE_ADMIN");
        assertThat(acces.peutLire(-42L)).isFalse();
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

    private void agir(Long societeId, String role) {
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of(role), societeId, null, "PARTNER"));
    }

    private Long societe(boolean estPartenaire, boolean estClient) {
        String n = UUID.randomUUID().toString().replaceAll("[^0-9]", "0");
        String siren = n.substring(0, 9);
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
}
