package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.clients.ActivationRacineService.DeclarationRacine;
import com.logicielpourtous.site.features.clients.ActivationRacineService.ResultatRacine;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.role.AdminServeur;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.CreationClient;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat.ResultatConversion;
import com.logicielpourtous.site.sdk.GestionPartenairesContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import com.logicielpourtous.site.sdk.PartenairePrincipalContrat;

/**
 * Parcours de bout en bout sur le cœur, sans plugin : racine déclarée, client, conversion, droit accordé par le Maître,
 * sous-partenaire. Tout s'exécute dans une transaction annulée (le journal du Maître, écrit à part, est nettoyé à la
 * main). Aucun tenant n'est supposé en base : le tenant public est créé au besoin.
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = "app.role=MASTER")
class ParcoursPartenairesBoutEnBoutTest {

    private static final long MAITRE = 987_654_361L;
    private static final String CREER = ActivationRacineService.DROIT_CREER_PARTENAIRES;
    private static final ResultatConversion REFUSE = new ResultatConversion(ConversionPartenaireContrat.Issue.REFUSE);
    private static final ResultatConversion CONVERTI = new ResultatConversion(ConversionPartenaireContrat.Issue.CONVERTI);

    @Autowired ActivationRacineService activation;
    @Autowired ConversionPartenaireContrat conversion;
    @Autowired GestionPartenairesContrat gestion;
    @Autowired PartenairePrincipalContrat principal;
    @Autowired ModeleDroitsPartenaireService modele;
    @Autowired DroitsService droits;
    @Autowired CapaciteSocieteRepository capacites;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean IdentiteContrat identite;

    private Tenant tenantPublic;
    private User admin;

    @BeforeEach
    void preparer() {
        jdbc.update("DELETE FROM reglages_serveur");
        jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'GLOBALE'");
        tenantPublic = tenants.findBySchemaName("public").orElseGet(() -> {
            Tenant t = new Tenant();
            t.setName("Public de test " + UUID.randomUUID());
            t.setSchemaName("public");
            return tenants.saveAndFlush(t);
        });
        modele.remplacer(Set.of("clients.lire", "demandes.lire"));
        admin = new User();
        admin.setEmail("admin-" + UUID.randomUUID() + "@example.test");
        admin.setFullName("Admin Test");
        admin.setPassword("x");
        admin.setTenant(tenantPublic);
        admin.setActive(true);
        admin = users.saveAndFlush(admin);
    }

    @AfterEach
    void nettoyerJournal() {
        jdbc.update("DELETE FROM journal_actions_maitre WHERE admin_user_id = ?", MAITRE);
    }

    private void commeAdministrateurDuTenantPublic() {
        when(identite.courante()).thenReturn(new IdentiteCourante(admin.getId(),
                Set.of(AdminServeur.ROLE, "ROLE_ADMIN"), null, tenantPublic.getId(), "MASTER"));
    }

    private void commeMaitre() {
        when(identite.courante()).thenReturn(new IdentiteCourante(MAITRE, Set.of("ROLE_ADMIN"), null, null, "MASTER"));
    }

    private void enSessionSur(User u, Long societeId, Long tenantId) {
        when(identite.courante()).thenReturn(new IdentiteCourante(u.getId(), Set.of(), societeId, tenantId, "MASTER"));
    }

    private String siren() {
        for (int n = 600000000 + (int) (Math.random() * 90000000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0) {
                return s;
            }
        }
    }

    private static String email() {
        return "parcours-" + UUID.randomUUID() + "@example.test";
    }

    /** Client créé par le Maître pour un partenaire (en identité Maître), puis l'identité précédente est perdue. */
    private Long clientDe(Long partenaireId) {
        commeMaitre();
        String contact = email();
        var r = gestion.creerClientPourPartenaire(new CreationClient(partenaireId, false, siren(), null, false, contact,
                "Contact"));
        assertThat(r.issue()).isEqualTo("CREE");
        contactsDeClients.put(r.societeId(), contact);
        return r.societeId();
    }

    /** Adresses des contacts créés avec chaque client : membres existants, seuls désignables à la conversion. */
    private final java.util.Map<Long, String> contactsDeClients = new java.util.HashMap<>();

    private String contactDe(Long client) {
        return contactsDeClients.get(client);
    }

    private boolean partenaire(Long id) {
        return capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.PARTENAIRE);
    }

    private Set<String> plafond(Long id) {
        return jdbc.queryForList("SELECT droit FROM plafonds_client WHERE client_societe_id = ?", String.class, id)
            .stream().collect(Collectors.toSet());
    }

    private Set<String> capacitesDe(Long id) {
        return jdbc.queryForList("SELECT capacite FROM societe_capacites WHERE societe_id = ?", String.class, id)
            .stream().collect(Collectors.toSet());
    }

    private Long tenantDe(Long societeId) {
        return jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?", Long.class,
                societeId);
    }

    private User gestionnaireDe(String mail) {
        return users.findAllByEmailIgnoreCase(mail).get(0);
    }

    @Test
    void parcoursCompletDeLaRacineAuxSousPartenaires() {
        // 1. La racine est déclarée par l'administrateur du tenant public ; aucun tenant n'est créé.
        long tenantsAvant = jdbc.queryForObject("SELECT count(*) FROM tenants", Long.class);
        commeAdministrateurDuTenantPublic();
        ResultatRacine racine = activation.declarerEtActiver(new DeclarationRacine(siren(), null));
        assertThat(racine.issue()).isEqualTo(ActivationRacineService.Issue.ACTIVEE);
        Long r = racine.societeId();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tenants", Long.class)).isEqualTo(tenantsAvant);
        assertThat(capacites.existsBySocieteIdAndCapacite(r, TypeCapacite.PARTENAIRE)).isTrue();
        assertThat(droits.autorise(admin.getId(), r, CREER)).isTrue();
        // Formulaire public « demandes » : le partenaire principal est la racine.
        assertThat(principal.societeId()).contains(r);
        Set<String> capacitesRacine = capacitesDe(r);
        Set<String> plafondRacine = plafond(r);

        // 2. Un client est créé pour la racine, puis converti par elle.
        Long client = clientDe(r);
        String mailFils = contactDe(client);
        enSessionSur(admin, r, tenantPublic.getId());
        assertThat(conversion.convertir(client, mailFils, "Alice", "Fils SARL")).isEqualTo(CONVERTI);
        assertThat(partenaire(client)).isTrue();
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.CLIENT)).isTrue();
        assertThat(tenantDe(client)).isNotNull().isNotEqualTo(tenantPublic.getId());
        // Droits de départ = modèle ∩ plafond de la racine, jamais le droit de créer des partenaires.
        assertThat(plafond(client)).contains("clients.lire", "demandes.lire");
        assertThat(plafond(client)).doesNotContain(CREER);

        // 3. Le nouveau partenaire ne peut PAS convertir son propre client tant que le Maître n'a rien accordé.
        User fils = gestionnaireDe(mailFils);
        Long petitClient = clientDe(client);
        enSessionSur(fils, client, tenantDe(client));
        assertThat(conversion.convertir(petitClient, contactDe(petitClient), "Bob", "Petit SARL")).isEqualTo(REFUSE);
        assertThat(partenaire(petitClient)).isFalse();

        // 4. Un partenaire ne convertit pas le client d'un autre (même muni du droit).
        commeMaitre();
        gestion.autoriserCreationPartenaires(client, true);
        enSessionSur(fils, client, tenantDe(client));
        Long clientDeLaRacine = clientDe(r);
        enSessionSur(fils, client, tenantDe(client));
        assertThat(conversion.convertir(clientDeLaRacine, contactDe(clientDeLaRacine), "Eve", "Autre SARL")).isEqualTo(REFUSE);
        assertThat(partenaire(clientDeLaRacine)).isFalse();

        // 5. Le droit accordé, le partenaire convertit son client : sous-partenaire dont les droits sont inclus dans les siens.
        assertThat(droits.autorise(fils.getId(), client, CREER)).isTrue();
        enSessionSur(fils, client, tenantDe(client));
        String mailPetit = contactDe(petitClient);
        assertThat(conversion.convertir(petitClient, mailPetit, "Bob", "Petit SARL")).isEqualTo(CONVERTI);
        assertThat(partenaire(petitClient)).isTrue();
        Set<String> plafondFils = plafond(client);
        assertThat(plafond(petitClient)).isNotEmpty().isSubsetOf(plafondFils);
        assertThat(plafond(petitClient)).doesNotContain(CREER);

        // 6. Le sous-partenaire n'a pas hérité du droit de créer des partenaires.
        User petit = gestionnaireDe(mailPetit);
        assertThat(droits.autorise(petit.getId(), petitClient, CREER)).isFalse();
        Long clientDuPetit = clientDe(petitClient); // contact membre : seul le droit manquant peut expliquer le refus
        enSessionSur(petit, petitClient, tenantDe(petitClient));
        assertThat(conversion.convertir(clientDuPetit, contactDe(clientDuPetit), "Zoe", "Z SARL")).isEqualTo(REFUSE);

        // 7. Retirer le droit au partenaire ne touche pas à ses sous-partenaires (comportement actuel : pas de
        // cascade vers les fils ; la décision est laissée au propriétaire du produit).
        Set<String> plafondPetit = plafond(petitClient);
        Set<String> capacitesPetit = capacitesDe(petitClient);
        commeMaitre();
        gestion.autoriserCreationPartenaires(client, false);
        assertThat(droits.autorise(fils.getId(), client, CREER)).isFalse();
        assertThat(partenaire(client)).isTrue();
        assertThat(partenaire(petitClient)).isTrue();
        assertThat(capacitesDe(petitClient)).isEqualTo(capacitesPetit);
        assertThat(plafond(petitClient)).isEqualTo(plafondPetit);
        assertThat(tenantDe(petitClient)).isNotNull();
        Long clientDuFils = clientDe(client); // contact membre : seul le retrait du droit peut expliquer le refus
        enSessionSur(fils, client, tenantDe(client));
        assertThat(conversion.convertir(clientDuFils, contactDe(clientDuFils), "Max", "M SARL")).isEqualTo(REFUSE);

        // 8. Rien n'a été retiré à la racine tout au long du parcours.
        assertThat(capacitesDe(r)).containsAll(capacitesRacine);
        assertThat(plafond(r)).containsAll(plafondRacine);
        assertThat(droits.autorise(admin.getId(), r, CREER)).isTrue();
        assertThat(principal.societeId()).contains(r);
        // Et la racine n'a jamais reçu la capacité CLIENT.
        assertThat(new HashSet<>(capacitesDe(r))).doesNotContain("CLIENT");
    }

}
