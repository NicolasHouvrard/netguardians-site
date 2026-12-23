package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.EmailsUtilises;
import com.logicielpourtous.site.features.identite.NumerosSociete;

/** Demandes de partenariat : dépôt par un client, saisie par le principal, refus. Transactions annulées en fin de test. */
@SpringBootTest
@Transactional
class DemandePartenariatServiceTest {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(0);

    @Autowired private DemandePartenariatService service;
    @Autowired private DemandePartenariatRepository demandes;
    @MockitoSpyBean private DemandePartenariatRepository demandesSpy;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private LienClientRepository liens;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ValidationDemandePartenariat garde;
    @MockitoSpyBean private PartenaireReferentService referent;
    @MockitoBean private EmailsUtilises emailsUtilises;

    private Long principal;
    private Long client;
    private String sirenClient;

    @BeforeEach
    void preparer() {
        principal = societe(siren());
        capacite(principal, TypeCapacite.PARTENAIRE);
        sirenClient = siren();
        client = societe(sirenClient);
        capacite(client, TypeCapacite.CLIENT);
        lier(client, principal);
        doReturn(principal).when(referent).partenaireDefaut();
        when(emailsUtilises.estUtilise(org.mockito.ArgumentMatchers.anyString())).thenReturn(false);
    }

    /** SIREN valide (Luhn) inexistant en base, dans une plage peu utilisée. */
    private String siren() {
        for (int n = 850000000 + COMPTEUR.incrementAndGet() * 7919 + (int) (Math.random() * 100000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0
                    && jdbc.queryForObject("SELECT count(*) FROM demandes_partenariat WHERE siren = ?", Long.class, s) == 0) {
                return s;
            }
        }
    }

    private Long societe(String siren) {
        return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id",
                Long.class, siren, "FRT" + siren);
    }

    private void capacite(Long societeId, TypeCapacite c) {
        CapaciteSociete ligne = new CapaciteSociete();
        ligne.setSocieteId(societeId);
        ligne.setCapacite(c);
        capacites.save(ligne);
    }

    private void lier(Long clientId, Long partenaireId) {
        LienClient lien = new LienClient();
        lien.setClientSocieteId(clientId);
        lien.setPartenaireSocieteId(partenaireId);
        lien.setOrigine("PARTENAIRE");
        liens.save(lien);
    }

    @Test
    void deposerParClientCreeUneDemandeEnAttente() {
        DemandePartenariat d = service.deposerParClient(client, "Contact@Example.test ", " Alice ");

        assertThat(d.getId()).isNotNull();
        assertThat(d.getSource()).isEqualTo("CLIENT");
        assertThat(d.getStatut()).isEqualTo("EN_ATTENTE");
        assertThat(d.getSocieteDemandeuseId()).isEqualTo(client);
        assertThat(d.getSiren()).isEqualTo(sirenClient);
        assertThat(d.getEmail()).isEqualTo("contact@example.test");
        assertThat(d.getNomContact()).isEqualTo("Alice");
        assertThat(d.getCreeA()).isNotNull();
        assertThat(service.enAttente()).extracting(DemandePartenariat::getId).contains(d.getId());
        assertThat(service.deLaSociete(client)).hasSize(1);
    }

    @Test
    void lasocieteVientDeLaSessionPasDuFormulaire() throws Exception {
        // L'API de dépôt client ne prend aucun SIREN ni raison sociale : seulement la société de la session, l'e-mail et le nom.
        Method m = DemandePartenariatService.class.getMethod("deposerParClient", Long.class, String.class, String.class);
        assertThat(m.getParameterCount()).isEqualTo(3);
        jdbc.update("INSERT INTO customers (companyname, active) VALUES ('Raison lue sur la fiche', true)");
        Long ficheId = jdbc.queryForObject("SELECT max(id) FROM customers", Long.class);
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", ficheId, client);

        DemandePartenariat d = service.deposerParClient(client, "a@example.test", "Alice");

        assertThat(d.getSiren()).isEqualTo(sirenClient);
        assertThat(d.getRaisonSociale()).isEqualTo("Raison lue sur la fiche");
    }

    @Test
    void unSecondDepotOuvertSurLeMemeSirenEstRefuse() {
        service.deposerParClient(client, "a@example.test", "Alice");

        assertThatThrownBy(() -> service.deposerParClient(client, "b@example.test", "Bob"))
                .isInstanceOf(IllegalStateException.class);
        // Même SIREN par la saisie du principal : refusé aussi (la demande ouverte existe).
        assertThatThrownBy(() -> service.saisirParPrincipal(sirenClient, "Autre", "c@example.test", "Carl"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(demandes.findAll().stream().filter(d -> sirenClient.equals(d.getSiren()))).hasSize(1);
    }

    @Test
    void sirenInvalideRefuse() {
        assertThatThrownBy(() -> service.saisirParPrincipal("123456789", "X", "a@example.test", "A"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("SIREN");
        assertThatThrownBy(() -> service.saisirParPrincipal("12", "X", "a@example.test", "A"))
                .isInstanceOf(IllegalArgumentException.class);
        // Société cliente dont le SIREN stocké n'est pas valide.
        Long mauvaise = societe("123456789");
        capacite(mauvaise, TypeCapacite.CLIENT);
        lier(mauvaise, principal);
        assertThatThrownBy(() -> service.deposerParClient(mauvaise, "a@example.test", "A"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("SIREN");
        assertThat(demandes.count()).isZero();
    }

    @Test
    void societeDejaPartenaireRefusee() {
        capacite(client, TypeCapacite.PARTENAIRE);

        assertThatThrownBy(() -> service.deposerParClient(client, "a@example.test", "Alice"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("déjà partenaire");
    }

    @Test
    void uneSocieteQuiNEstPasClientDuPrincipalEstRefusee() {
        Long autre = societe(siren());
        capacite(autre, TypeCapacite.CLIENT);
        Long autrePartenaire = societe(siren());
        capacite(autrePartenaire, TypeCapacite.PARTENAIRE);
        lier(autre, autrePartenaire);
        Long sansLien = societe(siren());

        assertThatThrownBy(() -> service.deposerParClient(autre, "a@example.test", "A"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.deposerParClient(sansLien, "a@example.test", "A"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.deposerParClient(null, "a@example.test", "A"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(demandes.count()).isZero();
    }

    @Test
    void saisieParPrincipalRefuseSirenOuEmailDejaConnus() {
        String neuf = siren();
        DemandePartenariat d = service.saisirParPrincipal(neuf, " Nouvelle SARL ", "Nouveau@Example.test", "Nina");
        assertThat(d.getSource()).isEqualTo("PRINCIPAL");
        assertThat(d.getSocieteDemandeuseId()).isNull();
        assertThat(d.getRaisonSociale()).isEqualTo("Nouvelle SARL");
        assertThat(d.getStatut()).isEqualTo("EN_ATTENTE");

        // SIREN déjà connu du registre.
        assertThatThrownBy(() -> service.saisirParPrincipal(sirenClient, "X", "x@example.test", "X"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("connu");
        // E-mail déjà utilisé.
        when(emailsUtilises.estUtilise("pris@example.test")).thenReturn(true);
        assertThatThrownBy(() -> service.saisirParPrincipal(siren(), "Y", "Pris@example.test", "Y"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("e-mail");
        assertThat(demandes.count()).isEqualTo(1);
    }

    @Test
    void refuserEnregistreMotifAuteurEtDate() {
        DemandePartenariat d = service.deposerParClient(client, "a@example.test", "Alice");

        service.refuser(d.getId(), "Dossier incomplet", "admin@principal");

        DemandePartenariat relue = demandes.findById(d.getId()).orElseThrow();
        assertThat(relue.getStatut()).isEqualTo("REFUSEE");
        assertThat(relue.getMotifRefus()).isEqualTo("Dossier incomplet");
        assertThat(relue.getTranchePar()).isEqualTo("admin@principal");
        assertThat(relue.getTrancheA()).isNotNull();
        assertThat(service.enAttente()).extracting(DemandePartenariat::getId).doesNotContain(d.getId());
        // Une demande déjà traitée ne se refuse pas deux fois ; une nouvelle demande redevient possible.
        assertThatThrownBy(() -> service.refuser(d.getId(), "Encore", "admin"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(service.deposerParClient(client, "a@example.test", "Alice").getId()).isNotEqualTo(d.getId());
    }

    @Test
    void aucuneDroitNiCreationAvantAcceptation() {
        long capacitesAvant = capacites.count();
        long tenantsAvant = jdbc.queryForObject("SELECT count(*) FROM tenants", Long.class);
        long societesAvant = jdbc.queryForObject("SELECT count(*) FROM societes_identites", Long.class);
        long liensAvant = liens.count();

        service.deposerParClient(client, "a@example.test", "Alice");
        service.saisirParPrincipal(siren(), "Nouvelle SARL", "n@example.test", "Nina");
        DemandePartenariat refusee = service.saisirParPrincipal(siren(), "Refusée SARL", "r@example.test", "Rémi");
        service.refuser(refusee.getId(), "Non", "admin");

        assertThat(capacites.count()).isEqualTo(capacitesAvant);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tenants", Long.class)).isEqualTo(tenantsAvant);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM societes_identites", Long.class)).isEqualTo(societesAvant);
        assertThat(liens.count()).isEqualTo(liensAvant);
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.PARTENAIRE)).isFalse();
    }

    @Test
    void laGardeParDefautEstLaValidationManuelle() {
        assertThat(garde).isInstanceOf(ValidationManuelle.class);
        ValidationDemandePartenariat.Validation v = garde.verifier(new DemandePartenariat());
        assertThat(v.acceptable()).isTrue();
        assertThat(v.raison()).isEqualTo("validation manuelle");
    }

    @Test
    void unMotifLongEstConserveEnEntier() {
        DemandePartenariat d = service.deposerParClient(client, "a@example.test", "Alice");
        String motif = "m".repeat(600);

        service.refuser(d.getId(), motif, "admin");

        assertThat(demandes.findById(d.getId()).orElseThrow().getMotifRefus()).hasSize(600).isEqualTo(motif);
    }

    @Test
    void unMotifDeMilleCaracteresPasseEtAuDelaEstRefuse() {
        DemandePartenariat d = service.deposerParClient(client, "a@example.test", "Alice");

        assertThatThrownBy(() -> service.refuser(d.getId(), "m".repeat(1001), "admin"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("trop long");
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo("EN_ATTENTE");
        service.refuser(d.getId(), "m".repeat(1000), "admin");
        assertThat(demandes.findById(d.getId()).orElseThrow().getMotifRefus()).hasSize(1000);
    }

    @Test
    void motifEtAuteurSontObligatoires() {
        DemandePartenariat d = service.deposerParClient(client, "a@example.test", "Alice");

        for (String vide : new String[] {null, "", "   "}) {
            assertThatThrownBy(() -> service.refuser(d.getId(), vide, "admin"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("motif");
            assertThatThrownBy(() -> service.refuser(d.getId(), "Non", vide))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("auteur");
        }
        assertThatThrownBy(() -> service.refuser(d.getId(), "Non", "a".repeat(256)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("auteur");
        assertThatThrownBy(() -> service.refuser(999999999L, "Non", "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(demandes.findById(d.getId()).orElseThrow().getStatut()).isEqualTo("EN_ATTENTE");
    }

    @Test
    void unPrincipalIntrouvableDonneUnMessageDeConfiguration() {
        doThrow(new PartenaireDefautAbsentException("absent")).when(referent).partenaireDefaut();

        assertThatThrownBy(() -> service.deposerParClient(client, "a@example.test", "Alice"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("n'est pas configuré")
                .hasMessageNotContaining("Seul un client");
    }

    @Test
    void leFiletDesIndexUniquesDonneUnMessageProprePuisLesAutresViolationsRemontent() {
        doThrow(new DataIntegrityViolationException("x",
                new RuntimeException("violates unique constraint \"ux_demandes_partenariat_siren_ouverte\"")))
                .when(demandesSpy).saveAndFlush(any());
        assertThatThrownBy(() -> service.saisirParPrincipal(siren(), "Z", "z@example.test", "Zoe"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("déjà en attente");

        doThrow(new DataIntegrityViolationException("x", new RuntimeException("violates not-null constraint")))
                .when(demandesSpy).saveAndFlush(any());
        assertThatThrownBy(() -> service.saisirParPrincipal(siren(), "Z", "z@example.test", "Zoe"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void seulesLesSixOperationsPubliquesExistentEtAucuneNeChoisitLaSource() {
        java.util.Set<String> noms = new java.util.TreeSet<>();
        for (Method m : DemandePartenariatService.class.getDeclaredMethods()) {
            if (java.lang.reflect.Modifier.isPublic(m.getModifiers())) {
                noms.add(m.getName());
                for (Class<?> p : m.getParameterTypes()) {
                    assertThat(p.isEnum()).isFalse();
                }
            }
        }
        // Toute nouvelle méthode publique (donc tout nouveau moyen de créer une demande) doit être relue ici.
        // « accepter » ne crée aucune demande : elle tranche une demande existante.
        assertThat(noms).containsExactlyInAnyOrder("deposerParClient", "saisirParPrincipal", "refuser", "accepter",
                "enAttente", "deLaSociete");
        for (Method m : DemandePartenariatRepository.class.getDeclaredMethods()) {
            assertThat(m.getName()).doesNotContainIgnoringCase("source");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM demandes_partenariat WHERE source = 'PUBLIC'", Long.class))
                .isZero();
    }
}
