package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.clients.DemandePartenariatService.IssueAcceptation;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/** Acceptation d'une demande de partenariat (création ou conversion). Transactions annulées en fin de test, schémas compris. */
@SpringBootTest
@Transactional
class DemandePartenariatAcceptationTest {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(0);

    @Autowired private DemandePartenariatService service;
    @Autowired private DemandePartenariatRepository demandes;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private LienClientRepository liens;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private jakarta.persistence.EntityManager em;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private CustomUserDetailsService detailsService;
    @Autowired private IdentiteContrat identite;
    @Autowired private FicheAcces ficheAcces;
    @Autowired private DroitsService droitsService;
    @Autowired private ModeleDroitsPartenaireService modele;
    @Autowired private AppartenanceRepository appartenances;
    @MockitoSpyBean private PartenaireReferentService referent;
    @MockitoBean private ValidationDemandePartenariat garde;

    private Long principal;
    private Tenant tenantPrincipal;
    private Long client;
    private String sirenClient;

    @BeforeEach
    void preparer() {
        tenantPrincipal = TenantsDeTest.nouveau(tenants);
        principal = societe(siren());
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenantPrincipal.getId(), principal);
        capacite(principal, TypeCapacite.PARTENAIRE);
        // Un partenaire réel a toujours un plafond (modèle de départ) : le fils n'a jamais plus que son parent.
        droitsService.fixerPlafond(principal, Set.of("clients.lire", "clients.creer", "clients.entrer", "demandes.lire",
                "demandes.creer", "demandes.traiter"));
        sirenClient = siren();
        client = societe(sirenClient);
        capacite(client, TypeCapacite.CLIENT);
        lier(client, principal);
        doReturn(principal).when(referent).partenaireDefaut();
        doReturn(true).when(referent).principalEstDesigne();
        when(garde.verifier(any())).thenReturn(new ValidationDemandePartenariat.Validation(true, "ok"));
    }

    private String siren() {
        for (int n = 830000000 + COMPTEUR.incrementAndGet() * 7919 + (int) (Math.random() * 100000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0
                    && jdbc.queryForObject("SELECT count(*) FROM demandes_partenariat WHERE siren = ?", Long.class, s) == 0) {
                return s;
            }
        }
    }

    private String email() {
        return "acceptation-" + UUID.randomUUID() + "@example.test";
    }

    private Long societe(String siren) {
        return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type, proprietaire_tenant_id) "
                + "VALUES (?, ?, 'CLIENT', ?) RETURNING id", Long.class, siren, "FRT" + siren, tenantPrincipal.getId());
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

    private User compte(String email, Long societeId) {
        User u = new User();
        u.setEmail(email);
        u.setFullName("Contact Existant");
        u.setPassword("$2a$10$hashquelconquepourletest");
        u.setTenant(tenantPrincipal);
        u.setActive(true);
        u = users.saveAndFlush(u);
        if (societeId != null) {
            jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?)", u.getId(),
                    tenantPrincipal.getId(), societeId);
        }
        return u;
    }

    /** Accepte puis vide le contexte JPA : les lectures JDBC qui suivent voient les mises à jour de la transaction. */
    private IssueAcceptation accepter(Long id, String auteur) {
        IssueAcceptation issue = service.accepter(id, auteur);
        em.flush();
        return issue;
    }

    private long compter(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private long schemas() {
        return compter("information_schema.schemata WHERE schema_name LIKE 'p\\_%'");
    }

    private boolean estManager(Long userId, Long societeId) {
        return jdbc.queryForObject("SELECT count(*) FROM appartenances a JOIN appartenances_roles ar "
                + "ON ar.appartenance_id = a.id JOIN roles r ON r.id = ar.role_id WHERE a.user_id = ? AND a.societe_id = ? "
                + "AND r.name = 'ROLE_GESTIONNAIRE'", Long.class, userId, societeId) > 0;
    }

    private String statut(Long demandeId) {
        return jdbc.queryForObject("SELECT statut FROM demandes_partenariat WHERE id = ?", String.class, demandeId);
    }

    @Test
    void accepterUneDemandeClientConvertitSaSocieteEtCreeLeTenant() {
        String email = email();
        User contact = compte(email, client);
        long societes = compter("societes_identites");
        long schemas = schemas();
        DemandePartenariat d = service.deposerParClient(client, email, "Alice");

        IssueAcceptation issue = accepter(d.getId(), "admin@principal");

        assertThat(issue).isEqualTo(IssueAcceptation.CONVERTI);
        // La même société, pas une seconde.
        assertThat(compter("societes_identites")).isEqualTo(societes);
        assertThat(compter("societes_identites WHERE siren = '" + sirenClient + "'")).isEqualTo(1L);
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.PARTENAIRE)).isTrue();
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.CLIENT)).isTrue();
        Long tenant = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                Long.class, client);
        assertThat(tenant).isNotNull().isNotEqualTo(tenantPrincipal.getId());
        String schema = jdbc.queryForObject("SELECT schema_name FROM tenants WHERE id = ?", String.class, tenant);
        assertThat(compter("information_schema.schemata WHERE schema_name = '" + schema + "'")).isEqualTo(1L);
        assertThat(schemas()).isEqualTo(schemas + 1);
        // Le contact existant garde son espace client ET reçoit une seconde appartenance au tenant du partenaire.
        assertThat(compter("users WHERE email = '" + email + "'")).isEqualTo(1L);
        assertThat(compter("appartenances WHERE user_id = " + contact.getId() + " AND societe_id = " + client))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances WHERE user_id = ? AND societe_id = ? "
                + "AND tenant_id = ?", Long.class, contact.getId(), client, tenantPrincipal.getId())).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appartenances a JOIN appartenances_roles ar ON "
                + "ar.appartenance_id = a.id JOIN roles r ON r.id = ar.role_id WHERE a.user_id = ? AND a.societe_id = ? "
                + "AND a.tenant_id = ? AND r.name IN ('ROLE_GESTIONNAIRE', 'ROLE_GESTIONNAIRE_PARTENAIRE')", Long.class,
                contact.getId(), client, tenant)).isEqualTo(2L);
        // Droits de départ et état.
        assertThat(compter("plafonds_client WHERE client_societe_id = " + client)).isGreaterThan(0L);
        assertThat(jdbc.queryForObject("SELECT etat FROM partenaires_etat WHERE societe_id = ?", String.class, client))
                .isEqualTo("ACTIF");
        // Demande tranchée.
        assertThat(statut(d.getId())).isEqualTo("ACCEPTEE");
        assertThat(jdbc.queryForObject("SELECT tranche_par FROM demandes_partenariat WHERE id = ?", String.class,
                d.getId())).isEqualTo("admin@principal");
    }

    @Test
    void uneAdresseInconnueCreeLeCompteDuPremierManagerPourUneConversion() {
        String email = email();
        DemandePartenariat d = service.deposerParClient(client, email, "Alice");

        assertThat(accepter(d.getId(), "admin")).isEqualTo(IssueAcceptation.CONVERTI);

        User cree = users.findAllByEmailIgnoreCase(email).get(0);
        assertThat(estManager(cree.getId(), client)).isTrue();
        assertThat(cree.isMustChangePassword()).isTrue();
    }

    @Test
    void accepterUneDemandePrincipalCreeSocieteTenantEtManager() {
        String siren = siren();
        String email = email();
        DemandePartenariat d = service.saisirParPrincipal(siren, "Maison Nouvelle SARL", email, "Bob");
        long societes = compter("societes_identites");

        IssueAcceptation issue = accepter(d.getId(), "admin");

        assertThat(issue).isEqualTo(IssueAcceptation.CREE);
        assertThat(compter("societes_identites")).isEqualTo(societes + 1);
        Long id = jdbc.queryForObject("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren);
        assertThat(capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.PARTENAIRE)).isTrue();
        assertThat(jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?", Long.class,
                id)).isNotNull();
        User manager = users.findAllByEmailIgnoreCase(email).get(0);
        assertThat(estManager(manager.getId(), id)).isTrue();
        assertThat(statut(d.getId())).isEqualTo("ACCEPTEE");
    }

    @Test
    void lePartenaireAccepteEstRattacheAuPrincipal() {
        // Source PRINCIPAL : tenant rattaché au tenant du principal ET lien de client vers le principal.
        String siren = siren();
        DemandePartenariat d = service.saisirParPrincipal(siren, "Maison Rattachee", email(), "Bob");
        accepter(d.getId(), "admin");
        Long id = jdbc.queryForObject("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren);
        Long tenant = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?", Long.class, id);
        assertThat(jdbc.queryForObject("SELECT tenant_partenaire_id FROM tenants WHERE id = ?", Long.class, tenant))
                .isEqualTo(tenantPrincipal.getId());
        assertThat(liens.findByClientSocieteId(id)).get().extracting(LienClient::getPartenaireSocieteId)
                .isEqualTo(principal);

        // Source CLIENT : tenant rattaché ; le lien de client d'origine est conservé tel quel.
        DemandePartenariat c = service.deposerParClient(client, email(), "Alice");
        accepter(c.getId(), "admin");
        Long tenantClient = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                Long.class, client);
        assertThat(jdbc.queryForObject("SELECT tenant_partenaire_id FROM tenants WHERE id = ?", Long.class, tenantClient))
                .isEqualTo(tenantPrincipal.getId());
        assertThat(liens.findByClientSocieteId(client)).get().extracting(LienClient::getPartenaireSocieteId)
                .isEqualTo(principal);
    }

    @Test
    void lePartenaireEstRattacheAuPrincipalDeCeServeurPasAUneSocieteAutre() {
        // Le principal vient de partenaireDefaut() : une autre société PARTENAIRE n'est jamais choisie.
        Long autre = societe(siren());
        capacite(autre, TypeCapacite.PARTENAIRE);
        String siren = siren();
        DemandePartenariat d = service.saisirParPrincipal(siren, "Maison X", email(), "Bob");
        accepter(d.getId(), "admin");
        Long id = jdbc.queryForObject("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren);
        assertThat(liens.findByClientSocieteId(id).orElseThrow().getPartenaireSocieteId()).isEqualTo(principal);
    }

    @Test
    void uneGardeQuiRefuseNEcritRien() {
        DemandePartenariat p = service.saisirParPrincipal(siren(), "Maison Garde", email(), "Bob");
        DemandePartenariat c = service.deposerParClient(client, email(), "Alice");
        when(garde.verifier(any())).thenReturn(new ValidationDemandePartenariat.Validation(false, "paiement attendu"));
        long tenantsAvant = compter("tenants");
        long societes = compter("societes_identites");
        long caps = compter("societe_capacites");
        long liensAvant = compter("liens_clients");
        long usersAvant = compter("users");
        long appart = compter("appartenances");
        long schemas = schemas();

        assertThat(accepter(p.getId(), "admin")).isEqualTo(IssueAcceptation.REFUSEE_PAR_LA_GARDE);
        assertThat(accepter(c.getId(), "admin")).isEqualTo(IssueAcceptation.REFUSEE_PAR_LA_GARDE);

        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(compter("societes_identites")).isEqualTo(societes);
        assertThat(compter("societe_capacites")).isEqualTo(caps);
        assertThat(compter("liens_clients")).isEqualTo(liensAvant);
        assertThat(compter("users")).isEqualTo(usersAvant);
        assertThat(compter("appartenances")).isEqualTo(appart);
        assertThat(schemas()).isEqualTo(schemas);
        assertThat(statut(p.getId())).isEqualTo("EN_ATTENTE");
        assertThat(statut(c.getId())).isEqualTo("EN_ATTENTE");
    }

    @Test
    void uneDemandeDejaTraiteeNEstPasAcceptee() {
        DemandePartenariat d = service.saisirParPrincipal(siren(), "Maison Deux Fois", email(), "Bob");
        accepter(d.getId(), "admin");
        long tenantsAvant = compter("tenants");

        assertThatThrownBy(() -> accepter(d.getId(), "admin")).isInstanceOf(IllegalStateException.class);
        assertThat(compter("tenants")).isEqualTo(tenantsAvant);

        DemandePartenariat refusee = service.saisirParPrincipal(siren(), "Maison Refusee", email(), "Bob");
        service.refuser(refusee.getId(), "non", "admin");
        assertThatThrownBy(() -> accepter(refusee.getId(), "admin")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void l_auteur_et_la_demande_sont_obligatoires() {
        DemandePartenariat d = service.saisirParPrincipal(siren(), "Maison Auteur", email(), "Bob");
        assertThatThrownBy(() -> accepter(d.getId(), " ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accepter(d.getId(), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accepter(d.getId(), "x".repeat(256))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accepter(null, "admin")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accepter(-1L, "admin")).isInstanceOf(IllegalArgumentException.class);
        assertThat(statut(d.getId())).isEqualTo("EN_ATTENTE");
    }

    @Test
    void lesConditionsSontReverifieesALAcceptationPourUneSaisieDuPrincipal() {
        // SIREN devenu connu entre le dépôt et l'acceptation.
        String siren = siren();
        DemandePartenariat d = service.saisirParPrincipal(siren, "Maison Course", email(), "Bob");
        societe(siren);
        long tenantsAvant = compter("tenants");
        assertThatThrownBy(() -> accepter(d.getId(), "admin")).isInstanceOf(IllegalStateException.class);
        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(statut(d.getId())).isEqualTo("EN_ATTENTE");

        // Adresse e-mail devenue utilisée.
        String email = email();
        DemandePartenariat e = service.saisirParPrincipal(siren(), "Maison Mail", email, "Bob");
        compte(email, null);
        assertThatThrownBy(() -> accepter(e.getId(), "admin")).isInstanceOf(IllegalStateException.class);
        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(statut(e.getId())).isEqualTo("EN_ATTENTE");
    }

    @Test
    void lesConditionsSontReverifieesALAcceptationPourUneDemandeClient() {
        long tenantsAvant = compter("tenants");
        long caps = compter("societe_capacites");

        // La société n'est plus cliente du principal.
        DemandePartenariat d = service.deposerParClient(client, email(), "Alice");
        jdbc.update("DELETE FROM liens_clients WHERE client_societe_id = ?", client);
        assertThatThrownBy(() -> accepter(d.getId(), "admin")).isInstanceOf(IllegalStateException.class);
        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(statut(d.getId())).isEqualTo("EN_ATTENTE");

        // La société est devenue partenaire entre-temps (autre voie).
        lier(client, principal);
        capacite(client, TypeCapacite.PARTENAIRE);
        assertThatThrownBy(() -> accepter(d.getId(), "admin")).isInstanceOf(IllegalStateException.class);
        assertThat(compter("societe_capacites")).isEqualTo(caps + 1);
        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(statut(d.getId())).isEqualTo("EN_ATTENTE");
    }

    @Test
    void uneAdresseDUnCompteEtrangerALaSocieteNeDonneJamaisAccesAuNouveauPartenaire() {
        String email = email();
        User etranger = compte(email, null);
        Long autreSociete = societe(siren());
        jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?)", etranger.getId(),
                tenantPrincipal.getId(), autreSociete);
        DemandePartenariat d = service.deposerParClient(client, email, "Alice");
        long tenantsAvant = compter("tenants");
        long schemas = schemas();

        assertThatThrownBy(() -> accepter(d.getId(), "admin")).isInstanceOf(IllegalStateException.class);

        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(schemas()).isEqualTo(schemas);
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.PARTENAIRE)).isFalse();
        assertThat(estManager(etranger.getId(), autreSociete)).isFalse();
        assertThat(statut(d.getId())).isEqualTo("EN_ATTENTE");
    }

    @Test
    void sansPrincipalConfigureLAcceptationEstRefuseSansEcriture() {
        DemandePartenariat d = service.saisirParPrincipal(siren(), "Maison Sans Principal", email(), "Bob");
        org.mockito.Mockito.doThrow(new PartenaireDefautAbsentException("absent")).when(referent).partenaireDefaut();
        long tenantsAvant = compter("tenants");

        assertThatThrownBy(() -> accepter(d.getId(), "admin")).isInstanceOf(IllegalStateException.class);

        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(statut(d.getId())).isEqualTo("EN_ATTENTE");
    }

    @AfterEach
    void fermerLaSession() {
        SecurityContextHolder.clearContext();
    }

    /** Ouvre une vraie session (comme à la connexion) pour l'appartenance choisie ; {@code null} : aucune choisie. */
    private void ouvrirSession(String email, Long appartenanceId) {
        CustomUserDetails d = (CustomUserDetails) detailsService.charger(email, appartenanceId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(d, null, d.getAuthorities()));
    }

    /** Membre client de la société : appartenance au tenant du principal, rôle gestionnaire sur l'appartenance ET le compte. */
    private User membreClient(String email, Long societeId) {
        User u = compte(email, societeId);
        roles.findByName(ManagersService.ROLE_MANAGER).ifPresent(r -> u.getRoles().add(r));
        users.saveAndFlush(u);
        jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) SELECT a.id, r.id FROM appartenances a, "
                + "roles r WHERE a.user_id = ? AND a.societe_id = ? AND r.name = ?", u.getId(), societeId,
                ManagersService.ROLE_MANAGER);
        return u;
    }

    @Test
    void leContactDesigneAUneSecondeAppartenanceEtPeutChoisirLeTenantPartenaire() {
        String email = email();
        User contact = membreClient(email, client);
        Long appartenanceClient = appartenances.findByUserIdAndSocieteId(contact.getId(), client).get(0).getId();
        DemandePartenariat d = service.deposerParClient(client, email, "Alice");

        accepter(d.getId(), "admin");

        List<Appartenance> siennes = appartenances.findByUserIdAndSocieteId(contact.getId(), client);
        assertThat(siennes).hasSize(2);
        Long tenantPartenaire = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                Long.class, client);
        Appartenance partenaire = siennes.stream().filter(a -> a.getTenant().getId().equals(tenantPartenaire)).findFirst()
                .orElseThrow();
        // Espace client intact : la première appartenance garde le tenant du principal.
        assertThat(appartenances.findById(appartenanceClient).orElseThrow().getTenant().getId())
                .isEqualTo(tenantPrincipal.getId());

        // Choix du tenant partenaire : société convertie et tenant du partenaire, jamais null.
        ouvrirSession(email, partenaire.getId());
        IdentiteContrat.IdentiteCourante moi = identite.courante();
        assertThat(moi.societeId()).isEqualTo(client);
        assertThat(moi.tenantId()).isEqualTo(tenantPartenaire);
        assertThat(moi.roles()).contains(ManagersService.ROLE_MANAGER);

        // Choix de l'espace client : toujours chez le principal.
        ouvrirSession(email, appartenanceClient);
        moi = identite.courante();
        assertThat(moi.societeId()).isEqualTo(client);
        assertThat(moi.tenantId()).isEqualTo(tenantPrincipal.getId());
    }

    @Test
    void lesAutresMembresNeGagnentPasLePerimetrePartenaire() {
        String emailDesigne = email();
        String emailAutre = email();
        membreClient(emailDesigne, client);
        User autre = membreClient(emailAutre, client);
        DemandePartenariat d = service.deposerParClient(client, emailDesigne, "Alice");
        accepter(d.getId(), "admin");
        // Un client du nouveau partenaire, avec sa fiche.
        Long ficheId = jdbc.queryForObject("INSERT INTO customers (active, companyname) VALUES (true, 'Client du partenaire') "
                + "RETURNING id", Long.class);
        Long sousClient = societe(siren());
        jdbc.update("UPDATE societes_identites SET fiche_type = ?, fiche_id = ? WHERE id = ?", FicheAcces.FICHE_TYPE, ficheId,
                sousClient);
        capacite(sousClient, TypeCapacite.CLIENT);
        lier(sousClient, client);
        Long tenantPartenaire = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                Long.class, client);
        Long appartenancePartenaire = appartenances.findByUserIdAndSocieteId(
                users.findAllByEmailIgnoreCase(emailDesigne).get(0).getId(), client).stream()
                .filter(a -> a.getTenant().getId().equals(tenantPartenaire)).findFirst().orElseThrow().getId();

        // Le désigné, dans le tenant du partenaire, voit la fiche de son client.
        ouvrirSession(emailDesigne, appartenancePartenaire);
        assertThat(ficheAcces.fichesVisibles()).contains(ficheId);
        assertThat(ficheAcces.peutLire(ficheId)).isTrue();

        // Un autre membre, resté client du principal (une seule appartenance), ne voit rien du périmètre partenaire.
        ouvrirSession(emailAutre, null);
        assertThat(identite.courante().tenantId()).isEqualTo(tenantPrincipal.getId());
        assertThat(ficheAcces.fichesVisibles()).doesNotContain(ficheId);
        assertThat(ficheAcces.peutLire(ficheId)).isFalse();
        assertThat(autre.getId()).isNotNull();
    }

    @Test
    void lePlafondDuPrincipalEstConserveEtLesDroitsPartenaireNeVontQuAuDesigne() {
        modele.remplacer(Set.of("clients.lire", "clients.creer", "clients.entrer"));
        droitsService.fixerPlafond(client, Set.of("clients.lire", "commandes.voir"));
        droitsService.accorderAuRole(client, ManagersService.ROLE_MANAGER, Set.of("commandes.voir"));
        String emailDesigne = email();
        String emailAutre = email();
        User designe = membreClient(emailDesigne, client);
        User autre = membreClient(emailAutre, client);
        assertThat(droitsService.autorise(autre.getId(), client, "commandes.voir")).isTrue();
        DemandePartenariat d = service.deposerParClient(client, emailDesigne, "Alice");

        accepter(d.getId(), "admin");

        // Plafond du principal : conservé (jamais remplacé).
        assertThat(jdbc.queryForList("SELECT droit FROM plafonds_client WHERE client_societe_id = ?", String.class, client))
                .contains("clients.lire", "commandes.voir");
        // L'autre membre garde exactement ses droits de client et ne reçoit aucun droit de partenaire.
        assertThat(droitsService.autorise(autre.getId(), client, "commandes.voir")).isTrue();
        assertThat(droitsService.autorise(autre.getId(), client, "clients.entrer")).isFalse();
        assertThat(droitsService.autorise(autre.getId(), client, "clients.lire")).isFalse();
        // Le désigné a ses droits de client et les droits de départ du partenaire.
        assertThat(droitsService.autorise(designe.getId(), client, "commandes.voir")).isTrue();
        assertThat(droitsService.autorise(designe.getId(), client, "clients.entrer")).isTrue();
        assertThat(droitsService.autorise(designe.getId(), client, "clients.creer")).isTrue();
    }

    @Test
    void sansPrincipalDesigneLAcceptationEstRefuseeSansEcriture() {
        DemandePartenariat d = service.saisirParPrincipal(siren(), "Maison Repli", email(), "Bob");
        doReturn(false).when(referent).principalEstDesigne();
        long tenantsAvant = compter("tenants");
        long societes = compter("societes_identites");

        assertThatThrownBy(() -> service.accepter(d.getId(), "admin")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("désignez d'abord le partenaire principal");

        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(compter("societes_identites")).isEqualTo(societes);
        assertThat(statut(d.getId())).isEqualTo("EN_ATTENTE");
    }
}
