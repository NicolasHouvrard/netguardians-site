package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Conversion d'un client en partenaire par n'importe quel partenaire référent (et plus seulement le principal) : le
 * référent attendu est le partenaire appelant, et le fils n'a jamais plus de droits que son parent. Aucun tenant n'est
 * supposé en base.
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = "app.role=MASTER")
class ConversionClientEnPartenaireGeneraliseeTest {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(0);

    @Autowired ConversionClientEnPartenaireService conversion;
    @Autowired JdbcTemplate jdbc;
    @Autowired CapaciteSocieteRepository capacites;
    @Autowired LienClientRepository liens;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired DroitsService droitsService;
    @Autowired ModeleDroitsPartenaireService modele;
    @Autowired SocieteGlobaleService globale;

    private Tenant tenant;
    private Long parent;
    private Long client;

    @BeforeEach
    void preparer() {
        jdbc.update("DELETE FROM reglages_serveur");
        jdbc.update("DELETE FROM societe_capacites WHERE capacite = 'GLOBALE'");
        tenant = TenantsDeTest.nouveau(tenants);
        modele.remplacer(Set.of("clients.lire", "demandes.lire", "partenaires.creer"));
        parent = partenaire();
        droitsService.fixerPlafond(parent, Set.of("clients.lire", "partenaires.creer"));
        client = clientDe(parent);
    }

    String siren() {
        for (int n = 840000000 + COMPTEUR.incrementAndGet() * 7919 + (int) (Math.random() * 100000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0) {
                return s;
            }
        }
    }

    Long societe() {
        String s = siren();
        return jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type, proprietaire_tenant_id) "
                + "VALUES (?, ?, 'CLIENT', ?) RETURNING id", Long.class, s, "FRT" + s, tenant.getId());
    }

    void capacite(Long societeId, TypeCapacite c) {
        CapaciteSociete ligne = new CapaciteSociete();
        ligne.setSocieteId(societeId);
        ligne.setCapacite(c);
        capacites.saveAndFlush(ligne);
    }

    Long partenaire() {
        Long id = societe();
        capacite(id, TypeCapacite.PARTENAIRE);
        return id;
    }

    Long clientDe(Long partenaireId) {
        Long id = societe();
        capacite(id, TypeCapacite.CLIENT);
        LienClient lien = new LienClient();
        lien.setClientSocieteId(id);
        lien.setPartenaireSocieteId(partenaireId);
        lien.setOrigine("PARTENAIRE");
        liens.saveAndFlush(lien);
        return id;
    }

    User compte(String email, Long societeId) {
        User u = new User();
        u.setEmail(email);
        u.setFullName("Contact");
        u.setPassword("$2a$10$hashquelconquepourletest");
        u.setTenant(tenant);
        u.setActive(true);
        u = users.saveAndFlush(u);
        if (societeId != null) {
            jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?)", u.getId(),
                    tenant.getId(), societeId);
        }
        return u;
    }

    String email() {
        return "conv-" + UUID.randomUUID() + "@example.test";
    }

    Set<String> plafondDe(Long societeId) {
        return Set.copyOf(jdbc.queryForList("SELECT droit FROM plafonds_client WHERE client_societe_id = ?", String.class,
                societeId));
    }

    Set<String> reglageDe(Long societeId, String role) {
        return Set.copyOf(jdbc.queryForList("SELECT droit FROM reglages_manager WHERE client_societe_id = ? AND role_nom = ?",
                String.class, societeId, role));
    }

    long compter(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    @Test
    void lePartenaireAppelantQuelconqueConvertitSonClientDirect() {
        String mail = email();

        Long id = conversion.convertirSurDemandeDuClient(client, parent, mail, "Alice", "Fils SARL");

        assertThat(id).isEqualTo(client);
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.PARTENAIRE)).isTrue();
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.CLIENT)).isTrue();
        assertThat(jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?", Long.class,
                client)).isNotNull().isNotEqualTo(tenant.getId());
        User manager = users.findAllByEmailIgnoreCase(mail).get(0);
        assertThat(compter("appartenances a JOIN appartenances_roles ar ON ar.appartenance_id = a.id JOIN roles r ON "
                + "r.id = ar.role_id WHERE a.user_id = " + manager.getId() + " AND a.societe_id = " + client
                + " AND r.name = 'ROLE_GESTIONNAIRE_PARTENAIRE'")).isEqualTo(1L);
        assertThat(liens.findByClientSocieteId(client)).get().extracting(LienClient::getPartenaireSocieteId)
                .isEqualTo(parent);
    }

    @Test
    void lesDroitsDeDepartSontLeModeleLimiteAuPlafondDuParentSansPartenairesCreer() {
        conversion.convertirSurDemandeDuClient(client, parent, email(), "Alice", "Fils SARL");

        // Le parent n'a pas demandes.lire : le fils ne l'a pas. partenaires.creer n'est jamais donné.
        assertThat(plafondDe(client)).contains("clients.lire").doesNotContain("demandes.lire", "partenaires.creer");
        assertThat(reglageDe(client, ManagersService.ROLE_MANAGER_PARTENAIRE)).containsExactly("clients.lire");
    }

    @Test
    void unDroitDuModeleQueLeParentPossedeEstTransmis() {
        droitsService.fixerPlafond(parent, Set.of("clients.lire", "demandes.lire", "partenaires.creer"));

        conversion.convertirSurDemandeDuClient(client, parent, email(), "Alice", "Fils SARL");

        assertThat(plafondDe(client)).contains("clients.lire", "demandes.lire").doesNotContain("partenaires.creer");
        assertThat(reglageDe(client, ManagersService.ROLE_MANAGER_PARTENAIRE)).containsExactlyInAnyOrder("clients.lire",
                "demandes.lire");
    }

    @Test
    void unClientDUnAutrePartenaireEstRefuseSansEcriture() {
        Long autre = partenaire();
        Long clientDAutre = clientDe(autre);
        long tenantsAvant = compter("tenants");

        assertThatThrownBy(() -> conversion.convertirSurDemandeDuClient(clientDAutre, parent, email(), "Alice", "Fils SARL"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(capacites.existsBySocieteIdAndCapacite(clientDAutre, TypeCapacite.PARTENAIRE)).isFalse();
    }

    @Test
    void uneSocieteSansLienOuSansCapaciteClientEstRefusee() {
        Long sansLien = societe();
        capacite(sansLien, TypeCapacite.CLIENT);
        assertThatThrownBy(() -> conversion.convertirSurDemandeDuClient(sansLien, parent, email(), "Alice", "X SARL"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void lAppelantQuiNEstPasPartenaireEstRefuse() {
        Long simpleClient = societe();
        capacite(simpleClient, TypeCapacite.CLIENT);
        Long sousClient = clientDe(parent);
        jdbc.update("UPDATE liens_clients SET partenaire_societe_id = ? WHERE client_societe_id = ?", simpleClient,
                sousClient);

        assertThatThrownBy(() -> conversion.convertirSurDemandeDuClient(sousClient, simpleClient, email(), "Alice", "X SARL"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(capacites.existsBySocieteIdAndCapacite(sousClient, TypeCapacite.PARTENAIRE)).isFalse();
    }

    @Test
    void uneCibleDejaPartenaireOuGlobaleEstRefusee() {
        capacite(client, TypeCapacite.PARTENAIRE);
        assertThatThrownBy(() -> conversion.convertirSurDemandeDuClient(client, parent, email(), "Alice", "X SARL"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void uneAdresseDUnCompteEtrangerEstRefuseeSansEcriture() {
        String mail = email();
        compte(mail, societe());
        long tenantsAvant = compter("tenants");

        assertThatThrownBy(() -> conversion.convertirSurDemandeDuClient(client, parent, mail, "Alice", "X SARL"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(compter("tenants")).isEqualTo(tenantsAvant);
        assertThat(capacites.existsBySocieteIdAndCapacite(client, TypeCapacite.PARTENAIRE)).isFalse();
    }

    @Test
    void laSocieteGlobalePartenaireEstReferenteEtSonFilsResteDansSonPlafond() {
        String sg = siren();
        Long g = jdbc.queryForObject("INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') "
                + "RETURNING id", Long.class, sg, "FRT" + sg);
        globale.designer(g);
        capacite(g, TypeCapacite.PARTENAIRE);
        droitsService.fixerPlafond(g, Set.of("demandes.lire", "partenaires.creer"));
        Long clientDeG = clientDe(g);

        conversion.convertirSurDemandeDuClient(clientDeG, g, email(), "Alice", "Fils SARL");

        assertThat(capacites.existsBySocieteIdAndCapacite(clientDeG, TypeCapacite.PARTENAIRE)).isTrue();
        assertThat(plafondDe(clientDeG)).containsExactly("demandes.lire");
    }

    @Test
    void sansPartenaireAppelantRienNEstConverti() {
        assertThatThrownBy(() -> conversion.convertirSurDemandeDuClient(client, null, email(), "Alice", "X SARL"))
                .isInstanceOf(IllegalArgumentException.class);
    }

}
