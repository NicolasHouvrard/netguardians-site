package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.sdk.ManifestePlugin;

/**
 * Migration V40 : droits demandes.* accordes aux partenaires et clients existants. Le contexte de test a deja applique
 * la migration (Flyway) : on construit l'etat « avant » avec des lignes inserees par le test (base neuve en CI, aucune
 * ligne supposee), puis on REJOUE le script a la main.
 */
@SpringBootTest
@Transactional
class MigrationV40DroitsDemandesTest {

    private static final Set<String> DROITS_PARTENAIRE = Set.of("demandes.lire", "demandes.creer", "demandes.traiter");
    private static final String MANAGER = "ROLE_GESTIONNAIRE";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private DroitsService droits;

    private long tenantId;
    private String sql;

    @BeforeEach
    void preparer() throws Exception {
        sql = new String(getClass().getResourceAsStream("/db/migration/V40__droits_demandes.sql").readAllBytes(),
                StandardCharsets.UTF_8);
        tenantId = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES ('t40', ?) RETURNING id",
                Long.class, "t40_" + UUID.randomUUID().toString().replace("-", ""));
        jdbc.update("INSERT INTO roles (name, label, type) VALUES ('ROLE_GESTIONNAIRE', 'Gestionnaire', 'CLIENT') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO roles (name, label, type) VALUES ('ROLE_GESTIONNAIRE_PARTENAIRE', 'Gestionnaire partenaire', 'CLIENT') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO roles (name, label, type) VALUES ('ROLE_AUTRE_SANS_DROIT', 'Autre', 'CLIENT') ON CONFLICT DO NOTHING");
    }

    private long societe(String... capacites) {
        String k = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        long id = jdbc.queryForObject("INSERT INTO societes_identites (tva, type) VALUES (?, 'CLIENT') RETURNING id",
                Long.class, "FR" + k);
        for (String c : capacites) {
            jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, ?)", id, c);
        }
        return id;
    }

    /** Partenaire NATIF : tenant proprietaire = celui de ses membres, reglage du modele de depart sur ROLE_GESTIONNAIRE. */
    private long natif(String... capacites) {
        long id = societe(capacites);
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenantId, id);
        jdbc.update("INSERT INTO plafonds_client VALUES (?, 'clients.lire')", id);
        jdbc.update("INSERT INTO reglages_manager VALUES (?, ?, 'clients.lire')", id, MANAGER);
        return id;
    }

    private long tenantPrincipal() {
        return jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES ('t40p', ?) RETURNING id", Long.class,
                "t40p_" + UUID.randomUUID().toString().replace("-", ""));
    }

    private long utilisateur() {
        return jdbc.queryForObject("INSERT INTO users (email, password, tenant_id, active) VALUES (?, 'x', ?, true) RETURNING id",
                Long.class, "v40-" + UUID.randomUUID() + "@x.org", tenantId);
    }

    /** Appartenance d'un utilisateur a la societe, avec le role donne (tenant different par societe : contrainte d'unicite). */
    private long membre(long societeId, String... roles) {
        return membreDuTenant(tenantId, societeId, roles);
    }

    private long membreDuTenant(long tenant, long societeId, String... roles) {
        long user = utilisateur();
        long appartenance = jdbc.queryForObject(
                "INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?) RETURNING id", Long.class,
                user, tenant, societeId);
        for (String role : roles) {
            jdbc.update("INSERT INTO appartenances_roles (appartenance_id, role_id) SELECT ?, id FROM roles WHERE name = ?",
                    appartenance, role);
        }
        return user;
    }

    private Set<String> plafond(long societeId) {
        return Set.copyOf(jdbc.queryForList("SELECT droit FROM plafonds_client WHERE client_societe_id = ?", String.class,
                societeId));
    }

    private Set<String> reglage(long societeId, String role) {
        return Set.copyOf(jdbc.queryForList("SELECT droit FROM reglages_manager WHERE client_societe_id = ? AND role_nom = ?",
                String.class, societeId, role));
    }

    private void rejouer() {
        jdbc.execute(sql);
    }

    @Test
    void lesTroisDroitsSontValidesEtLeModeleDesNouveauxPartenairesLesContient() {
        for (String d : List.of("demandes.lire", "demandes.creer", "demandes.traiter", "demandes.client")) {
            assertThat(ManifestePlugin.DROIT_VALIDE.matcher(d).matches()).as(d).isTrue();
        }
        rejouer();
        assertThat(Set.copyOf(jdbc.queryForList("SELECT droit FROM modele_droits_partenaire", String.class)))
                .containsAll(DROITS_PARTENAIRE).contains("clients.lire", "clients.creer", "clients.entrer")
                .doesNotContain("demandes.client");
        assertThat(Set.copyOf(jdbc.queryForList("SELECT droit FROM modele_droits_client", String.class)))
                .containsExactly("demandes.client");
    }

    @Test
    void unPartenaireAvecManagerRecoitLesTroisDroitsAuPlafondEtAuRole() {
        long p = natif("PARTENAIRE");
        membre(p, MANAGER);

        rejouer();

        assertThat(plafond(p)).containsExactlyInAnyOrder("clients.lire", "demandes.lire", "demandes.creer", "demandes.traiter");
        assertThat(reglage(p, MANAGER)).containsExactlyInAnyOrder("clients.lire", "demandes.lire", "demandes.creer",
                "demandes.traiter");
    }

    @Test
    void unPartenaireSansManagerRecoitLePlafondSeulementSansErreur() {
        long p = societe("PARTENAIRE");

        rejouer();

        assertThat(plafond(p)).containsExactlyInAnyOrderElementsOf(DROITS_PARTENAIRE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reglages_manager WHERE client_societe_id = ?", Long.class, p))
                .isZero();
    }

    /** Societe convertie : proprietaire = tenant du partenaire ; Alice (designee) dedans, Bob (ancien client) dans le tenant du principal. */
    private long convertie(boolean reglageDeConversion) {
        long principal = tenantPrincipal();
        long s = societe("PARTENAIRE", "CLIENT");
        jdbc.update("UPDATE societes_identites SET proprietaire_tenant_id = ? WHERE id = ?", tenantId, s);
        if (reglageDeConversion) {
            // Trace durable laissee par la conversion (droits de depart sur le role partenaire).
            jdbc.update("INSERT INTO plafonds_client VALUES (?, 'clients.lire')", s);
            jdbc.update("INSERT INTO reglages_manager VALUES (?, 'ROLE_GESTIONNAIRE_PARTENAIRE', 'clients.lire')", s);
        }
        convertiePrincipal = principal;
        return s;
    }

    private long convertiePrincipal;

    @Test
    void uneSocieteConvertieReserveLesDroitsPartenaireAuRoleGestionnairePartenaire() {
        long p = convertie(true);
        long alice = membre(p, MANAGER, "ROLE_GESTIONNAIRE_PARTENAIRE");
        long bob = membreDuTenant(convertiePrincipal, p, MANAGER);

        rejouer();

        assertThat(reglage(p, "ROLE_GESTIONNAIRE_PARTENAIRE")).containsAll(DROITS_PARTENAIRE);
        assertThat(reglage(p, MANAGER)).containsExactly("demandes.client");
        assertThat(droits.autorise(alice, p, "demandes.traiter")).isTrue();
        assertThat(droits.autorise(alice, p, "demandes.client")).isTrue();
        for (String d : DROITS_PARTENAIRE) {
            assertThat(droits.autorise(bob, p, d)).as(d).isFalse();
        }
        assertThat(droits.autorise(bob, p, "demandes.client")).isTrue();
    }

    @Test
    void uneSocieteConvertieSansDesigneeNeDonneAucunDroitPartenaireAuxAnciensGestionnairesClients() {
        // Alice (designee) a ete retiree : il ne reste que Bob, ROLE_GESTIONNAIRE seul, dans le tenant du principal.
        for (boolean traceDeConversion : new boolean[] {true, false}) {
            long p = convertie(traceDeConversion);
            long bob = membreDuTenant(convertiePrincipal, p, MANAGER);

            rejouer();

            assertThat(plafond(p)).as("plafond " + traceDeConversion).containsAll(DROITS_PARTENAIRE);
            for (String d : DROITS_PARTENAIRE) {
                assertThat(droits.autorise(bob, p, d)).as(d + " " + traceDeConversion).isFalse();
                assertThat(reglage(p, MANAGER)).doesNotContain(d);
            }
            assertThat(droits.autorise(bob, p, "demandes.client")).isTrue();
        }
    }

    @Test
    void unPartenaireDontLOrigineEstIndecidableNeRecoitQueLePlafond() {
        // Ni proprietaire, ni reglage de depart, ni role partenaire : on ne sait pas s'il est natif ou converti.
        long p = societe("PARTENAIRE");
        long manager = membre(p, MANAGER);

        rejouer();

        assertThat(plafond(p)).containsExactlyInAnyOrderElementsOf(DROITS_PARTENAIRE);
        for (String d : DROITS_PARTENAIRE) {
            assertThat(droits.autorise(manager, p, d)).as(d).isFalse();
        }
    }

    @Test
    void unClientExistantRecoitDemandesClientAuPlafondEtAuRoleManager() {
        long c = societe("CLIENT");
        membre(c, MANAGER);

        rejouer();

        assertThat(plafond(c)).containsExactly("demandes.client");
        assertThat(reglage(c, MANAGER)).containsExactly("demandes.client");
    }

    @Test
    void unPartenairePurNeRecoitPasDemandesClientEtUnClientPurPasLesDroitsPartenaire() {
        long p = societe("PARTENAIRE");
        membre(p, MANAGER);
        long c = societe("CLIENT");
        membre(c, MANAGER);
        long fournisseur = societe("FOURNISSEUR");
        membre(fournisseur, MANAGER);

        rejouer();

        assertThat(plafond(p)).doesNotContain("demandes.client");
        assertThat(reglage(p, MANAGER)).doesNotContain("demandes.client");
        assertThat(plafond(c)).doesNotContain("demandes.lire", "demandes.creer", "demandes.traiter");
        assertThat(reglage(c, MANAGER)).doesNotContain("demandes.lire", "demandes.creer", "demandes.traiter");
        assertThat(plafond(fournisseur)).isEmpty();
        assertThat(reglage(fournisseur, MANAGER)).isEmpty();
    }

    @Test
    void unPartenaireNatifAvecLesDeuxCapacitesRecoitChaqueDroitSurLeRoleGestionnaire() {
        long s = natif("PARTENAIRE", "CLIENT");
        membre(s, MANAGER);

        rejouer();

        assertThat(plafond(s)).contains("demandes.lire", "demandes.creer", "demandes.traiter",
                "demandes.client");
        assertThat(reglage(s, MANAGER)).contains("demandes.lire", "demandes.creer", "demandes.traiter",
                "demandes.client");
    }

    @Test
    void laSocieteGlobaleNeRecoitRien() {
        long g = societe("GLOBALE");
        membre(g, MANAGER);

        rejouer();

        assertThat(plafond(g)).isEmpty();
        assertThat(reglage(g, MANAGER)).isEmpty();
    }

    @Test
    void rejouerDeuxFoisNeCreeAucunDoublonNiErreur() {
        long p = natif("PARTENAIRE", "CLIENT");
        membre(p, MANAGER);

        rejouer();
        long plafonds = jdbc.queryForObject("SELECT count(*) FROM plafonds_client WHERE client_societe_id = ?", Long.class, p);
        long reglages = jdbc.queryForObject("SELECT count(*) FROM reglages_manager WHERE client_societe_id = ?", Long.class, p);
        long modele = jdbc.queryForObject("SELECT count(*) FROM modele_droits_partenaire", Long.class);
        rejouer();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM plafonds_client WHERE client_societe_id = ?", Long.class, p))
                .isEqualTo(plafonds);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reglages_manager WHERE client_societe_id = ?", Long.class, p))
                .isEqualTo(reglages);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM modele_droits_partenaire", Long.class)).isEqualTo(modele);
    }

    @Test
    void aucuneLigneExistanteNEstModifieeNiRetireeEtUnDroitAbsentLeResteAilleurs() {
        long p = societe("PARTENAIRE");
        membre(p, MANAGER);
        // Le partenaire a un plafond restreint (clients.creer volontairement absent) et un reglage plus restreint encore.
        jdbc.update("INSERT INTO plafonds_client VALUES (?, 'clients.lire'), (?, 'autre.droit')", p, p);
        jdbc.update("INSERT INTO reglages_manager VALUES (?, ?, 'clients.lire')", p, MANAGER);
        jdbc.update("INSERT INTO reglages_manager VALUES (?, 'ROLE_AUTRE', 'autre.droit')", p);
        // Un autre partenaire, deja dote de demandes.lire seulement : on ne touche pas a ses autres lignes.
        long q = societe("PARTENAIRE");
        membre(q, MANAGER);
        jdbc.update("INSERT INTO plafonds_client VALUES (?, 'demandes.lire')", q);
        long avantPlafonds = jdbc.queryForObject("SELECT count(*) FROM plafonds_client", Long.class);
        long avantReglages = jdbc.queryForObject("SELECT count(*) FROM reglages_manager", Long.class);
        long avantModele = jdbc.queryForObject("SELECT count(*) FROM modele_droits_partenaire", Long.class);

        rejouer();

        assertThat(plafond(p)).contains("clients.lire", "autre.droit").doesNotContain("clients.creer", "clients.entrer");
        assertThat(reglage(p, "ROLE_AUTRE")).containsExactly("autre.droit");
        assertThat(reglage(p, MANAGER)).contains("clients.lire").doesNotContain("clients.creer");
        // Aucune ligne n'a disparu : seuls des ajouts (au moins les nouveaux droits de p et q).
        assertThat(jdbc.queryForObject("SELECT count(*) FROM plafonds_client", Long.class)).isGreaterThanOrEqualTo(avantPlafonds);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reglages_manager", Long.class)).isGreaterThanOrEqualTo(avantReglages);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM modele_droits_partenaire", Long.class)).isGreaterThanOrEqualTo(avantModele);
        assertThat(plafond(q)).containsExactlyInAnyOrderElementsOf(DROITS_PARTENAIRE);
    }

    @Test
    void lAutorisationDeBoutEnBoutAccepteLeManagerEtRefuseLUtilisateurSansRole() {
        long p = natif("PARTENAIRE");
        long manager = membre(p, MANAGER);
        long simple = membre(p, "ROLE_AUTRE_SANS_DROIT");
        long etranger = utilisateur();

        rejouer();

        assertThat(droits.autorise(manager, p, "demandes.lire")).isTrue();
        assertThat(droits.autorise(manager, p, "demandes.traiter")).isTrue();
        assertThat(droits.autorise(manager, p, "demandes.client")).isFalse();
        assertThat(droits.autorise(etranger, p, "demandes.lire")).isFalse();
        // Un role sans reglage n'obtient rien, meme si le plafond contient le droit.
        assertThat(droits.autorise(simple, p, "demandes.lire")).isFalse();
    }

    @Test
    void lAutorisationDuManagerClientPasseParLesTroisCouches() {
        long c = societe("CLIENT");
        long manager = membre(c, MANAGER);

        rejouer();

        assertThat(droits.autorise(manager, c, "demandes.client")).isTrue();
        assertThat(droits.autorise(manager, c, "demandes.lire")).isFalse();
    }
}
