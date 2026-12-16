package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

import jakarta.persistence.EntityManager;

/**
 * Trace des acces du PARTENAIRE aux fiches clients (ecrans et contrat SDK) : base reelle, identite simulee. Les lignes
 * du journal sont commitees a part (REQUIRES_NEW) : on les nettoie par utilisateur de test.
 */
@SpringBootTest
@Transactional
class FicheAccesJournalTest {

    private static final AtomicLong COMPTEUR = new AtomicLong();
    private static final AtomicLong USERS = new AtomicLong(970_000_000L);

    @Autowired private SocieteIdentiteRepository registre;
    @Autowired private LienClientRepository liens;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private JournalAccesPartenaire journal;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager tm;
    @Autowired private EntityManager em;

    private IdentiteContrat identite;
    private PartenaireReferentService referent;
    private FicheAcces acces;
    private LecturesFicheSociete lectures;
    private Long user;

    private Long partenaire;
    private Long autrePartenaire;
    private Long client;
    private Long ficheClient;
    private Long clientAutre;
    private Long ficheAutre;

    @BeforeEach
    void preparer() {
        user = USERS.incrementAndGet();
        identite = mock(IdentiteContrat.class);
        referent = mock(PartenaireReferentService.class);
        acces = new FicheAcces(identite, registre, liens, capacites, referent, new TraceAccesFiche(journal));
        lectures = new LecturesFicheSociete(acces, registre, em);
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

    @AfterEach
    void nettoyer() {
        TransactionTemplate tx = new TransactionTemplate(tm);
        tx.setPropagationBehavior(Propagation.REQUIRES_NEW.value());
        tx.executeWithoutResult(s -> jdbc.update("DELETE FROM journal_acces_partenaire WHERE partenaire_user_id = ?", user));
    }

    @Test
    void lectureEtModificationParUnPartenaireSontTracees() {
        acces.exigerLecture(ficheClient);
        acces.exigerModification(ficheClient);
        assertThat(traces()).extracting(t -> t.get("action"), t -> t.get("client_societe_id"))
                .containsExactly(org.assertj.core.api.Assertions.tuple("LECTURE_FICHE_ECRAN", client),
                        org.assertj.core.api.Assertions.tuple("MODIFICATION_FICHE_ECRAN", client));
    }

    @Test
    void refusTraceSansRevelerLaCause() {
        Long orpheline = fiche();
        Throwable autre = catchThrowable(() -> acces.exigerLecture(ficheAutre));
        Throwable inconnue = catchThrowable(() -> acces.exigerLecture(-1L));
        Throwable sansProprietaire = catchThrowable(() -> acces.exigerModification(orpheline));
        assertThat(autre).isInstanceOf(AccesRefuseException.class);
        assertThat(inconnue).isInstanceOf(AccesRefuseException.class);
        assertThat(sansProprietaire).isInstanceOf(AccesRefuseException.class);
        assertThat(inconnue.getMessage()).isEqualTo(autre.getMessage()).isEqualTo(sansProprietaire.getMessage());
        assertThat(autre.getCause()).isNull();
        assertThat(traces()).extracting(t -> t.get("action")).containsExactly("REFUS_LECTURE_FICHE_ECRAN",
                "REFUS_LECTURE_FICHE_ECRAN", "REFUS_MODIFICATION_FICHE_ECRAN");
        // La trace d'un refus ne porte pas la cause : colonnes limitees a l'utilisateur, la societe et l'action.
        assertThat(traces().get(0).keySet()).containsExactlyInAnyOrder("id", "partenaire_user_id", "client_societe_id",
                "action", "cree_a");
    }

    @Test
    void adminLisantUneFicheSansProprietaireNeTracePasDeBruit() {
        Long orpheline = fiche();
        agir(partenaire, "ROLE_ADMIN");
        acces.exigerLecture(orpheline);
        acces.exigerModification(orpheline);
        assertThat(traces()).isEmpty();
    }

    @Test
    void lecturesDuContratSdkSontTraceesAvecLeurProvenance() {
        lectures.ficheDetaillee(client);
        lectures.contacts(client);
        assertThat(traces()).extracting(t -> t.get("action")).containsExactly("LECTURE_FICHE_PLUGIN",
                "LECTURE_FICHE_PLUGIN");
    }

    @Test
    void refusDuContratSdkTousTracesMemeAvantLaRegle() {
        Long sansFiche = societe(false, true);
        lier(sansFiche, partenaire);
        Long inconnue = Long.MAX_VALUE;
        for (Long id : new Long[] { clientAutre, sansFiche, inconnue, null }) {
            Throwable t = catchThrowable(() -> lectures.ficheDetaillee(id));
            assertThat(t).isExactlyInstanceOf(SecurityException.class);
            assertThat(t.getMessage()).isEqualTo("Accès refusé.");
        }
        List<Map<String, Object>> traces = traces();
        assertThat(traces).extracting(t -> t.get("action")).containsOnly("REFUS_LECTURE_FICHE_PLUGIN").hasSize(4);
        // Une seule trace par refus (pas de doublon quand la regle a deja trace).
        assertThat(traces).extracting(t -> t.get("client_societe_id")).containsExactly(clientAutre, sansFiche, inconnue,
                TraceAccesFiche.SOCIETE_NON_RESOLUE);
    }

    @Test
    void echecDuJournalNeTransformeJamaisUnRefus() {
        JournalAccesPartenaire casse = mock(JournalAccesPartenaire.class);
        doThrow(new IllegalStateException("journal indisponible")).when(casse).enregistrer(anyLong(), anyLong(),
                anyString());
        FicheAcces sansJournal = new FicheAcces(identite, registre, liens, capacites, referent,
                new TraceAccesFiche(casse));
        assertThat(catchThrowable(() -> sansJournal.exigerLecture(ficheAutre))).isExactlyInstanceOf(
                AccesRefuseException.class);
        assertThat(catchThrowable(() -> new LecturesFicheSociete(sansJournal, registre, em).ficheDetaillee(clientAutre)))
                .isExactlyInstanceOf(SecurityException.class).hasMessage("Accès refusé.");
    }

    @Test
    void echecDuJournalFermeAussiLAccesAutorise() {
        JournalAccesPartenaire casse = mock(JournalAccesPartenaire.class);
        doThrow(new IllegalStateException("journal indisponible")).when(casse).enregistrer(any(), any(), any());
        FicheAcces sansJournal = new FicheAcces(identite, registre, liens, capacites, referent,
                new TraceAccesFiche(casse));
        // Pas de trace, pas d'acces : le meme refus que les autres, rien d'autre ne fuit.
        assertThat(catchThrowable(() -> sansJournal.exigerModification(ficheClient))).isExactlyInstanceOf(
                AccesRefuseException.class);
    }

    private List<Map<String, Object>> traces() {
        return jdbc.queryForList("SELECT * FROM journal_acces_partenaire WHERE partenaire_user_id = ? ORDER BY id", user);
    }

    private void agir(Long societeId, String role) {
        when(identite.courante()).thenReturn(new IdentiteCourante(user, Set.of(role), societeId, null, "PARTNER"));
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
        return jdbc.queryForObject("INSERT INTO customers (active, companyname) VALUES (true, ?) RETURNING id",
                Long.class, "Fiche " + UUID.randomUUID());
    }

    private void registrer(Long societeId, Long ficheId) {
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", ficheId,
                societeId);
    }
}
