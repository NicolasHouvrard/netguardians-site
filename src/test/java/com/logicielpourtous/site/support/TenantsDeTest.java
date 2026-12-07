package com.logicielpourtous.site.support;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;

/**
 * Tenants pour les tests : aucun test ne suppose que la base contient deja un tenant (la base de l'integration continue
 * est vide au depart, seul le schema y est construit).
 *
 * <p>Dans un test {@code @Transactional}, utiliser les variantes {@link TenantRepository} : ce qu'elles creent est
 * annule avec la transaction du test. Hors transaction de test, utiliser les variantes {@link JdbcTemplate}, qui notent
 * les tenants crees pour que le test les supprime en fin d'execution ({@link #supprimer(JdbcTemplate, List)}).
 *
 * <p>Le schema PostgreSQL nomme par un tenant de test n'est jamais cree.
 */
public final class TenantsDeTest {

    private TenantsDeTest() {
    }

    /**
     * Premier tenant de la base (celui que retient un serveur a defaut d'administrateur actif) ; cree s'il n'en existe
     * aucun. A appeler dans la transaction du test.
     */
    public static Tenant premier(TenantRepository tenants) {
        return tenants.findFirstByOrderByIdAsc().orElseGet(() -> nouveau(tenants));
    }

    /** Tenant neuf, au nom et au schema uniques. A appeler dans la transaction du test. */
    public static Tenant nouveau(TenantRepository tenants) {
        String suffixe = suffixe();
        Tenant t = new Tenant();
        t.setName("Tenant de test " + suffixe);
        t.setSchemaName("test_" + suffixe);
        return tenants.saveAndFlush(t);
    }

    /**
     * Id du premier tenant de la base ; s'il n'en existe aucun, un tenant est cree (valide aussitot) et son id ajoute a
     * {@code crees}, a supprimer en fin de test.
     */
    public static long premier(JdbcTemplate jdbc, List<Long> crees) {
        Long id = jdbc.queryForObject("SELECT min(id) FROM tenants", Long.class);
        if (id != null) {
            return id;
        }
        String suffixe = suffixe();
        long cree = jdbc.queryForObject("INSERT INTO tenants (name, schema_name) VALUES (?, ?) RETURNING id", Long.class,
                "Tenant de test " + suffixe, "test_" + suffixe);
        crees.add(cree);
        return cree;
    }

    /** Supprime les tenants crees par {@link #premier(JdbcTemplate, List)} (apres les comptes qui s'y rattachent). */
    public static void supprimer(JdbcTemplate jdbc, List<Long> crees) {
        for (Long id : crees) {
            jdbc.update("DELETE FROM tenants WHERE id = ?", id);
        }
        crees.clear();
    }

    private static String suffixe() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }
}
