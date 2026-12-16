package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ContactFiche;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheDetaillee;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.SiteFiche;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

import jakarta.persistence.EntityManager;

/** Lectures de la fiche offertes aux plugins : base reelle, identite simulee. */
@SpringBootTest
@Transactional
class AnnuaireClientsFicheContratTest {

    private static final String REFUS = "Accès refusé.";
    private static final AtomicLong COMPTEUR = new AtomicLong();

    @Autowired private SocieteIdentiteRepository registre;
    @Autowired private LienClientRepository liens;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private UserRepository users;
    @Autowired private AppartenanceRepository appartenances;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TraceAccesFiche trace;
    @Autowired private EntityManager em;

    private IdentiteContrat identite;
    private AnnuaireClientsContrat contrat;

    private Long partenaire;
    private Long autrePartenaire;
    private Long client;
    private Long ficheClient;
    private Long clientAutre;
    private Long ficheAutre;

    @BeforeEach
    void preparer() {
        identite = mock(IdentiteContrat.class);
        PartenaireReferentService referent = mock(PartenaireReferentService.class);
        FicheAcces acces = new FicheAcces(identite, registre, liens, capacites, referent, trace);
        LecturesFicheSociete lectures = new LecturesFicheSociete(acces, registre, em);
        contrat = new AnnuaireClientsContratImpl(liens, capacites, registre, null, null, null, null, users, null, null,
                null, null, identite, null, appartenances, lectures, null);
        partenaire = societe(true, false);
        autrePartenaire = societe(true, false);
        client = societe(false, true);
        clientAutre = societe(false, true);
        lier(client, partenaire);
        lier(clientAutre, autrePartenaire);
        ficheClient = fiche("Entreprise A");
        ficheAutre = fiche("Entreprise B");
        registrer(client, ficheClient);
        registrer(clientAutre, ficheAutre);
        when(referent.partenaireDefaut()).thenReturn(partenaire);
        agir(partenaire);
    }

    @Test
    void ficheDetailleeDuClientDuPartenaire() {
        FicheDetaillee f = contrat.ficheDetaillee(client).orElseThrow();
        assertThat(f.clientSocieteId()).isEqualTo(client);
        assertThat(f.identite().nom()).isEqualTo("Entreprise A");
        assertThat(f.identite().contactPrincipal()).isEqualTo("Alice Martin");
        assertThat(f.identite().email()).isEqualTo("a@exemple.test");
        assertThat(f.identite().telephone()).isEqualTo("0102030405");
        assertThat(f.identite().siteWeb()).isEqualTo("https://a.exemple.test");
        assertThat(f.identite().adresse()).isEqualTo("1 rue de la Paix");
        assertThat(f.fiscalite().siren()).isEqualTo("123456789");
        assertThat(f.fiscalite().siret()).isEqualTo("12345678900011");
        assertThat(f.fiscalite().naf()).isEqualTo("6202A");
        assertThat(f.fiscalite().formeJuridique()).isEqualTo("SAS");
        assertThat(f.fiscalite().villeRcs()).isEqualTo("Paris");
        assertThat(f.fiscalite().zoneFiscale()).isEqualTo("FRANCE");
        assertThat(f.fiscalite().tva()).isEqualTo("FR12123456789");
    }

    @Test
    void refusPourClientDUnAutrePartenaire() {
        assertRefus(() -> contrat.ficheDetaillee(clientAutre));
        assertRefus(() -> contrat.contacts(clientAutre));
        assertRefus(() -> contrat.sites(clientAutre));
    }

    @Test
    void refusNonDistinguableSelonLaCause() {
        Long sansFiche = societe(false, true);
        lier(sansFiche, partenaire);
        Long inconnue = Long.MAX_VALUE;
        Long ficheOrpheline = fiche("Orpheline");
        Long clientSansLien = societe(false, true);
        registrer(clientSansLien, ficheOrpheline);
        List<String> messages = new ArrayList<>();
        for (Long id : new Long[] { clientAutre, sansFiche, inconnue, clientSansLien, null }) {
            Throwable t = catchThrowable(() -> contrat.ficheDetaillee(id));
            assertThat(t).isExactlyInstanceOf(SecurityException.class);
            assertThat(t.getCause()).isNull();
            messages.add(t.getMessage());
        }
        assertThat(messages).containsOnly(REFUS);
    }

    @Test
    void refusSansIdentite() {
        when(identite.courante()).thenThrow(new IllegalStateException("hors requete"));
        assertRefus(() -> contrat.ficheDetaillee(client));
        assertRefus(() -> contrat.contacts(client));
        assertRefus(() -> contrat.sites(client));
    }

    @Test
    void refusSansSocieteActive() {
        agir(null);
        assertRefus(() -> contrat.ficheDetaillee(client));
        assertRefus(() -> contrat.contacts(client));
        assertRefus(() -> contrat.sites(client));
    }

    @Test
    void contactsEtSitesLimitesALaFiche() {
        Long contactA = contact(ficheClient, "Alice", "Martin");
        contact(ficheAutre, "Bob", "Autre");
        Long siteA = site(ficheClient, "Siège");
        site(ficheAutre, "Entrepôt autre");

        List<ContactFiche> contacts = contrat.contacts(client);
        assertThat(contacts).hasSize(1);
        assertThat(contacts.get(0).id()).isEqualTo(contactA);
        assertThat(contacts.get(0).nom()).isEqualTo("Alice Martin");
        assertThat(contacts.get(0).email()).isEqualTo("alice@exemple.test");
        assertThat(contacts.get(0).telephone()).isEqualTo("0600000000");
        assertThat(contacts.get(0).fonction()).isEqualTo("Directrice");

        List<SiteFiche> sites = contrat.sites(client);
        assertThat(sites).hasSize(1);
        assertThat(sites.get(0).id()).isEqualTo(siteA);
        assertThat(sites.get(0).nom()).isEqualTo("Siège");
        assertThat(sites.get(0).adresse()).contains("2 avenue du Test").contains("75001").contains("Paris");
    }

    @Test
    void aucunChampSensibleDansLesEnregistrements() {
        List<String> noms = new ArrayList<>();
        for (Class<?> type : List.of(FicheDetaillee.class, ContactFiche.class, SiteFiche.class)) {
            collecter(type, noms);
        }
        assertThat(noms).isNotEmpty();
        for (String nom : noms) {
            String bas = nom.toLowerCase(Locale.ROOT);
            assertThat(bas).doesNotContain("password", "token", "jeton", "motdepasse", "userid");
        }
    }

    @Test
    void enregistrementsImmuables() {
        Long contact = contact(ficheClient, "Alice", "Martin");
        assertThat(contact).isNotNull();
        for (Class<?> type : List.of(FicheDetaillee.class, ContactFiche.class, SiteFiche.class)) {
            assertThat(type.isRecord()).isTrue();
        }
        List<ContactFiche> contacts = contrat.contacts(client);
        Throwable t = catchThrowable(() -> contacts.add(contacts.get(0)));
        assertThat(t).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void ancienneMethodeFicheInchangee() {
        var fiche = contrat.fiche(client).orElseThrow();
        assertThat(fiche.partenaireSocieteId()).isEqualTo(partenaire);
        assertThat(fiche.capacites()).containsExactly("CLIENT");
        assertThat(contrat.fiche(clientAutre)).isPresent();
        assertThat(contrat.clientsDuPartenaire(partenaire)).extracting(c -> c.societeId()).containsExactly(client);
    }

    private static void collecter(Class<?> type, List<String> noms) {
        for (RecordComponent c : type.getRecordComponents()) {
            noms.add(c.getName());
            if (c.getType().isRecord()) {
                collecter(c.getType(), noms);
            }
        }
    }

    private void assertRefus(org.assertj.core.api.ThrowableAssert.ThrowingCallable appel) {
        Throwable t = catchThrowable(appel);
        assertThat(t).isExactlyInstanceOf(SecurityException.class);
        assertThat(t.getMessage()).isEqualTo(REFUS);
        assertThat(t.getCause()).isNull();
    }

    private void agir(Long societeId) {
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of("ROLE_USER"), societeId, null, "PARTNER"));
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

    private Long fiche(String nom) {
        return jdbc.queryForObject("""
                INSERT INTO customers (active, companyname, contactname, email, phone, website, address, siren, siret,
                                       naf_code, legal_form, rcs_city, fiscal_zone, vat_number)
                VALUES (true, ?, 'Alice Martin', 'a@exemple.test', '0102030405', 'https://a.exemple.test',
                        '1 rue de la Paix', '123456789', '12345678900011', '6202A', 'SAS', 'Paris', 'FRANCE',
                        'FR12123456789') RETURNING id
                """, Long.class, nom);
    }

    private void registrer(Long societeId, Long ficheId) {
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", ficheId, societeId);
    }

    private Long contact(Long ficheId, String prenom, String nom) {
        return jdbc.queryForObject("""
                INSERT INTO contacts (firstname, lastname, email, phone, "position", customer_id, userid)
                VALUES (?, ?, ?, '0600000000', 'Directrice', ?, 987654) RETURNING id
                """, Long.class, prenom, nom, prenom.toLowerCase(Locale.ROOT) + "@exemple.test", ficheId);
    }

    private Long site(Long ficheId, String nom) {
        return jdbc.queryForObject("""
                INSERT INTO sites (name, address, city, zip_code, country, active, customer_id)
                VALUES (?, '2 avenue du Test', 'Paris', '75001', 'France', true, ?) RETURNING id
                """, Long.class, nom, ficheId);
    }
}
