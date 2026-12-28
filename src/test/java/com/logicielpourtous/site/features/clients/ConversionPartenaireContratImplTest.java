package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat.Issue;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat.ResultatConversion;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Contrat de conversion : l'identité vient du seul {@link IdentiteContrat}, le droit est évalué sur la société de
 * session, et tout refus est le même REFUSE sans écriture. Le test tourne dans une transaction annulée à la fin ; les
 * refus sont donc vérifiés par des lectures JDBC dans cette transaction. Aucun tenant n'est supposé en base.
 */
@SpringBootTest
@org.springframework.transaction.annotation.Transactional
@TestPropertySource(properties = "app.role=MASTER")
class ConversionPartenaireContratImplTest {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(0);

    private static final ResultatConversion REFUSE = new ResultatConversion(Issue.REFUSE);

    @Autowired ConversionPartenaireContrat contrat;
    @Autowired JdbcTemplate jdbc;
    @Autowired CapaciteSocieteRepository capacites;
    @Autowired LienClientRepository liens;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired DroitsService droitsService;
    @Autowired ModeleDroitsPartenaireService modele;
    @Autowired com.logicielpourtous.site.sdk.AnnuaireClientsContrat annuaire;
    @MockitoBean IdentiteContrat identite;

    private Tenant tenant;
    private Long parent;
    private Long client;
    private User utilisateur;

    @BeforeEach
    void preparer() {
        tenant = TenantsDeTest.nouveau(tenants);
        modele.remplacer(Set.of("clients.lire", "demandes.lire", "partenaires.creer"));
        parent = societe();
        capacite(parent, TypeCapacite.PARTENAIRE);
        droitsService.fixerPlafond(parent, Set.of("clients.lire", "partenaires.creer"));
        droitsService.accorderAuRole(parent, ManagersService.ROLE_MANAGER_PARTENAIRE, Set.of("partenaires.creer"));
        utilisateur = compte(email(), parent, true);
        client = clientDe(parent);
        sessionSur(parent);
    }

    private void sessionSur(Long societeId) {
        when(identite.courante()).thenReturn(new IdentiteCourante(utilisateur.getId(), Set.of(), societeId,
                tenant.getId(), "MASTER"));
    }

    private String siren() {
        for (int n = 850000000 + COMPTEUR.incrementAndGet() * 7919 + (int) (Math.random() * 100000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0) {
                return s;
            }
        }
    }

    private Long societe() {
        String s = siren();
        return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type, proprietaire_tenant_id) "
                + "VALUES (?, ?, 'CLIENT', ?) RETURNING id", Long.class, s, "FRT" + s, tenant.getId());
    }

    private void capacite(Long societeId, TypeCapacite c) {
        CapaciteSociete ligne = new CapaciteSociete();
        ligne.setSocieteId(societeId);
        ligne.setCapacite(c);
        capacites.saveAndFlush(ligne);
    }

    private Long clientDe(Long partenaireId) {
        Long id = societe();
        capacite(id, TypeCapacite.CLIENT);
        LienClient lien = new LienClient();
        lien.setClientSocieteId(id);
        lien.setPartenaireSocieteId(partenaireId);
        lien.setOrigine("PARTENAIRE");
        liens.saveAndFlush(lien);
        return id;
    }

    private User compte(String email, Long societeId, boolean managerPartenaire) {
        User u = new User();
        u.setEmail(email);
        u.setFullName("Contact");
        u.setPassword("$2a$10$hashquelconquepourletest");
        u.setTenant(tenant);
        u.setActive(true);
        u = users.saveAndFlush(u);
        jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?)", u.getId(),
                tenant.getId(), societeId);
        if (managerPartenaire) {
            jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) SELECT a.id, r.id FROM appartenances a, "
                    + "roles r WHERE a.user_id = ? AND a.societe_id = ? AND r.name = ?", u.getId(), societeId,
                    ManagersService.ROLE_MANAGER_PARTENAIRE);
        }
        return u;
    }

    /** Adresse d'un membre existant et actif de la société donnée (jamais de création de compte sur ce chemin). */
    private String membreDe(Long societeId) {
        String mail = email();
        compte(mail, societeId, false);
        return mail;
    }

    /** Passe par le dépôt : le contexte de persistance de la transaction de test garde sinon l'entité active. */
    private void desactiver(String mail) {
        User u = users.findAllByEmailIgnoreCase(mail).get(0);
        u.setActive(false);
        users.saveAndFlush(u);
    }

    private static String email() {
        return "contrat-" + UUID.randomUUID() + "@example.test";
    }

    private long compter(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private boolean partenaire(Long id) {
        return capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.PARTENAIRE);
    }

    private void assertRienEcrit(long tenantsAvant, long societesAvant) {
        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(compter("societes_identites")).isEqualTo(societesAvant);
    }

    @Test
    void unPartenaireAutoriseConvertitSonClientDirect() {
        String mail = membreDe(client);
        long comptes = compter("users");

        ResultatConversion r = contrat.convertir(client, mail, "Alice", "Fils SARL");

        assertThat(r).isEqualTo(new ResultatConversion(Issue.CONVERTI));
        assertThat(partenaire(client)).isTrue();
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.CLIENT)).isTrue();
        Long fils = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?", Long.class,
                client);
        assertThat(fils).isNotNull().isNotEqualTo(tenant.getId());
        User manager = users.findAllByEmailIgnoreCase(mail).get(0);
        assertThat(compter("appartenances a JOIN appartenances_roles ar ON ar.appartenance_id = a.id JOIN roles r ON "
                + "r.id = ar.role_id WHERE a.user_id = " + manager.getId() + " AND a.societe_id = " + client
                + " AND r.name = 'ROLE_GESTIONNAIRE_PARTENAIRE'")).isEqualTo(1L);
        // Aucun compte créé ; deux appartenances seulement (client existante + partenaire dans le tenant du fils), sans doublon.
        assertThat(compter("users")).isEqualTo(comptes);
        assertThat(compter("appartenances WHERE user_id = " + manager.getId() + " AND societe_id = " + client))
                .isEqualTo(2L);
        assertThat(compter("appartenances WHERE user_id = " + manager.getId() + " AND societe_id = " + client
                + " AND tenant_id = " + fils)).isEqualTo(1L);
        // Droits : modèle ∩ plafond du parent, jamais partenaires.creer.
        assertThat(jdbc.queryForList("SELECT droit FROM plafonds_client WHERE client_societe_id = ?", String.class,
                client)).containsExactly("clients.lire");
        assertThat(jdbc.queryForList("SELECT droit FROM reglages_manager WHERE client_societe_id = ? AND role_nom = ?",
                String.class, client, ManagersService.ROLE_MANAGER_PARTENAIRE)).containsExactly("clients.lire");
    }

    @Test
    void unClientDUnAutrePartenaireEstRefuseSansEcriture() {
        Long autre = societe();
        capacite(autre, TypeCapacite.PARTENAIRE);
        Long clientDAutre = clientDe(autre);
        long t = compter("tenants"), s = compter("societes_identites");

        assertThat(contrat.convertir(clientDAutre, membreDe(clientDAutre), "Alice", "X SARL")).isEqualTo(REFUSE);

        assertThat(partenaire(clientDAutre)).isFalse();
        assertRienEcrit(t, s);
    }

    @Test
    void sansLeDroitLeRefusEstIdentique() {
        droitsService.accorderAuRole(parent, ManagersService.ROLE_MANAGER_PARTENAIRE, Set.of());
        long t = compter("tenants"), s = compter("societes_identites");

        assertThat(contrat.convertir(client, membreDe(client), "Alice", "X SARL")).isEqualTo(REFUSE);

        assertThat(partenaire(client)).isFalse();
        assertRienEcrit(t, s);
    }

    @Test
    void unUtilisateurSansLeRoleEstRefuse() {
        User simple = compte(email(), parent, false);
        when(identite.courante()).thenReturn(new IdentiteCourante(simple.getId(), Set.of(), parent, tenant.getId(),
                "MASTER"));

        assertThat(contrat.convertir(client, membreDe(client), "Alice", "X SARL")).isEqualTo(REFUSE);
        assertThat(partenaire(client)).isFalse();
    }

    @Test
    void uneSocieteDeSessionSansCapacitePartenaireEstRefusee() {
        jdbc.update("DELETE FROM societe_capacites WHERE societe_id = ? AND capacite = 'PARTENAIRE'", parent);

        assertThat(contrat.convertir(client, membreDe(client), "Alice", "X SARL")).isEqualTo(REFUSE);
        assertThat(jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?", Long.class,
                client)).isEqualTo(tenant.getId());
    }

    @Test
    void laSocieteDeSessionDoitEtreLeReferentDirect() {
        // Utilisateur autorisé sur parent mais dont la session est une autre société partenaire autorisée : le client
        // de parent n'est pas son client direct.
        Long autre = societe();
        capacite(autre, TypeCapacite.PARTENAIRE);
        droitsService.fixerPlafond(autre, Set.of("clients.lire", "partenaires.creer"));
        droitsService.accorderAuRole(autre, ManagersService.ROLE_MANAGER_PARTENAIRE, Set.of("partenaires.creer"));
        User u = compte(email(), autre, true);
        when(identite.courante()).thenReturn(new IdentiteCourante(u.getId(), Set.of(), autre, tenant.getId(), "MASTER"));

        assertThat(contrat.convertir(client, membreDe(client), "Alice", "X SARL")).isEqualTo(REFUSE);
        assertThat(partenaire(client)).isFalse();
    }

    @Test
    void uneCibleDejaPartenaireEstRefusee() {
        capacite(client, TypeCapacite.PARTENAIRE);
        assertThat(contrat.convertir(client, membreDe(client), "Alice", "X SARL")).isEqualTo(REFUSE);
    }

    @Test
    void uneCibleInconnueEstRefusee() {
        assertThat(contrat.convertir(987654321012L, email(), "Alice", "X SARL")).isEqualTo(REFUSE);
    }

    @Test
    void uneAdresseDUnCompteEtrangerEstRefuseeSansEcriture() {
        String mail = email();
        compte(mail, societe(), false);
        long t = compter("tenants"), s = compter("societes_identites");

        assertThat(contrat.convertir(client, mail, "Alice", "X SARL")).isEqualTo(REFUSE);

        assertThat(partenaire(client)).isFalse();
        assertRienEcrit(t, s);
    }

    @Test
    void uneSessionDansUnAutreTenantQueLeProprietaireEstRefuseeSansEcriture() {
        // Membre doté du rôle et du droit, mais dont la session est dans un autre tenant que celui de la société :
        // même règle que la fiche et l'entrée dans l'espace client.
        Tenant autre = TenantsDeTest.nouveau(tenants);
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", autre.getId(), parent);
        long t = compter("tenants"), s = compter("societes_identites");

        assertThat(contrat.convertir(client, membreDe(client), "Alice", "X SARL")).isEqualTo(REFUSE);

        assertThat(partenaire(client)).isFalse();
        assertRienEcrit(t, s);
        // Le contrôle du bouton et de la page (droit sur la société de session) donne la même réponse.
        assertThat(annuaire.autorise(utilisateur.getId(), parent, "partenaires.creer")).isFalse();
    }

    @Test
    void laSessionDansLeTenantProprietaireGardeLeDroit() {
        assertThat(annuaire.autorise(utilisateur.getId(), parent, "partenaires.creer")).isTrue();
    }

    @Test
    void sansIdentiteLeRefusEstIdentique() {
        doThrow(new IllegalStateException("aucune identité")).when(identite).courante();
        assertThat(contrat.convertir(client, membreDe(client), "Alice", "X SARL")).isEqualTo(REFUSE);

        doReturn(null).when(identite).courante();
        assertThat(contrat.convertir(client, membreDe(client), "Alice", "X SARL")).isEqualTo(REFUSE);

        doReturn(new IdentiteCourante(utilisateur.getId(), Set.of(), null, null, "MASTER")).when(identite).courante();
        assertThat(contrat.convertir(client, membreDe(client), "Alice", "X SARL")).isEqualTo(REFUSE);
        assertThat(partenaire(client)).isFalse();
    }

    @Test
    void uneAdresseInconnueEstRefuseeSansCreerDeCompte() {
        long t = compter("tenants"), s = compter("societes_identites"), u = compter("users"),
                a = compter("appartenances");

        assertThat(contrat.convertir(client, email(), "Alice", "X SARL")).isEqualTo(REFUSE);

        assertThat(partenaire(client)).isFalse();
        assertRienEcrit(t, s);
        assertThat(compter("users")).isEqualTo(u);
        assertThat(compter("appartenances")).isEqualTo(a);
    }

    @Test
    void unCompteMembreDUneAutreSocieteEstRefuseSansEcriture() {
        String mail = membreDe(societe());
        long t = compter("tenants"), s = compter("societes_identites"), u = compter("users"),
                a = compter("appartenances");

        assertThat(contrat.convertir(client, mail, "Alice", "X SARL")).isEqualTo(REFUSE);

        assertThat(partenaire(client)).isFalse();
        assertRienEcrit(t, s);
        assertThat(compter("users")).isEqualTo(u);
        assertThat(compter("appartenances")).isEqualTo(a);
    }

    @Test
    void unMembreInactifEstRefuseSansEcriture() {
        String mail = membreDe(client);
        desactiver(mail);
        long t = compter("tenants"), s = compter("societes_identites"), u = compter("users"),
                a = compter("appartenances");

        assertThat(contrat.convertir(client, mail, "Alice", "X SARL")).isEqualTo(REFUSE);

        assertThat(partenaire(client)).isFalse();
        assertRienEcrit(t, s);
        assertThat(compter("users")).isEqualTo(u);
        assertThat(compter("appartenances")).isEqualTo(a);
    }

    @Test
    void lesTroisRefusSontIndiscernables() {
        String inactif = membreDe(client);
        desactiver(inactif);

        ResultatConversion inconnu = contrat.convertir(client, email(), "Alice", "X SARL");
        ResultatConversion autre = contrat.convertir(client, membreDe(societe()), "Alice", "X SARL");
        ResultatConversion off = contrat.convertir(client, inactif, "Alice", "X SARL");

        assertThat(inconnu).isEqualTo(REFUSE).isEqualTo(autre).isEqualTo(off);
    }

}
