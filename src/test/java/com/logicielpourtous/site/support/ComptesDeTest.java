package com.logicielpourtous.site.support;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Comptes enregistrés pour les tests d'écrans : à appeler dans la transaction du test (tout est annulé avec elle). Avec
 * une société, le compte a une unique appartenance sur cette société (société active de la session).
 */
public final class ComptesDeTest {

    private ComptesDeTest() {
    }

    public static CustomUserDetails compte(UserRepository users, RoleRepository roles,
            AppartenanceRepository appartenances, Tenant tenant, Long societeId, String... nomsRoles) {
        Set<Role> ensemble = new HashSet<>();
        for (String nom : nomsRoles) {
            ensemble.add(roles.findByName(nom)
                    .orElseGet(() -> roles.save(new Role(nom, nom, "ROLE_ADMIN".equals(nom) ? "ESN" : "CLIENT"))));
        }
        User u = new User();
        u.setEmail("ecran-" + UUID.randomUUID() + "@example.test");
        u.setPassword("test");
        u.setFullName("Compte de test");
        u.setActive(true);
        u.setTenant(tenant);
        u.setRoles(new HashSet<>(ensemble));
        u = users.saveAndFlush(u);
        if (societeId == null) {
            return new CustomUserDetails(u);
        }
        Appartenance a = new Appartenance();
        a.setUserId(u.getId());
        a.setTenant(tenant);
        a.setSocieteId(societeId);
        a.setRoles(new HashSet<>(ensemble));
        a = appartenances.saveAndFlush(a);
        return new CustomUserDetails(u, List.of(a), null);
    }

    /**
     * Enregistre en base le compte d'un principal fabrique (la revalidation de session relit la fiche en base : un
     * compte qui n'y est pas, ou aux roles differents, est coupe ; les administrateurs aussi). Les roles de la fiche deviennent ceux du principal ;
     * un compte sans identifiant est enregistre (l'identifiant est porte par l'objet partage avec le principal).
     * A appeler dans la transaction du test, avant la premiere requete.
     */
    public static <P extends CustomUserDetails> P persister(P principal) {
        var ctx = ContexteDeTestCourant.contexte();
        UserRepository users = ctx.getBean(UserRepository.class);
        RoleRepository roles = ctx.getBean(RoleRepository.class);
        User fiche = (User) org.springframework.test.util.ReflectionTestUtils.getField(principal, "user");
        if (fiche.getTenant() == null) {
            // Un compte sans tenant est invisible des lectures filtrees par tenant : il en faut un.
            fiche.setTenant(TenantsDeTest.premier(ctx.getBean(com.logicielpourtous.site.features.commun.TenantRepository.class)));
        }
        Set<Role> persistes = new HashSet<>();
        for (Role r : fiche.getRoles()) {
            persistes.add(roles.findByName(nomEnBase(r.getName()))
                    .orElseGet(() -> creerRole(roles, r)));
        }
        if (fiche.getId() != null) {
            User enBase = users.findById(fiche.getId()).orElse(null);
            if (enBase != null) {
                enBase.setRoles(new HashSet<>(persistes));
                enBase.setActive(fiche.isActive());
                enBase.setCustomerId(fiche.getCustomerId());
                enBase.setTenant(fiche.getTenant());
                users.saveAndFlush(enBase);
                persisterAppartenances(principal, enBase.getId(), roles, ctx.getBean(AppartenanceRepository.class));
                return principal;
            }
            org.springframework.test.util.ReflectionTestUtils.setField(fiche, "id", null);
        }
        fiche.setRoles(new HashSet<>(persistes));
        users.saveAndFlush(fiche);
        persisterAppartenances(principal, fiche.getId(), roles, ctx.getBean(AppartenanceRepository.class));
        return principal;
    }

    /**
     * Les administrateurs sont relus en base a chaque requete (role {@code ROLE_ADMIN} de la fiche) : un role de test
     * nomme {@code ADMIN} (sans prefixe) est enregistre sous le nom reel du role, que la revalidation reconnait.
     */
    private static String nomEnBase(String nom) {
        return nom != null && "ROLE_ADMIN".equals(com.logicielpourtous.site.features.portal.PortalUserService.nomDeRole(nom))
                ? "ROLE_ADMIN" : nom;
    }

    /** Roles crees par {@link #persister} (a supprimer a la fin d'une classe sans transaction de test). */
    private static final Set<Long> ROLES_CREES = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static Role creerRole(RoleRepository roles, Role modele) {
        Role cree = roles.save(new Role(modele.getName(), modele.getLabel(), modele.getType()));
        ROLES_CREES.add(cree.getId());
        return cree;
    }

    /**
     * Supprime les roles crees par {@link #persister} qui ne sont plus utilises : a appeler en fin de test, apres la
     * suppression des comptes, dans les classes SANS transaction de test (les autres sont annulees avec elle).
     */
    public static void nettoyerRolesCrees(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        for (Long id : ROLES_CREES) {
            jdbc.update("DELETE FROM roles WHERE id = ? AND NOT EXISTS (SELECT 1 FROM users_roles WHERE role_id = ?) "
                    + "AND NOT EXISTS (SELECT 1 FROM appartenances_roles WHERE role_id = ?)", id, id, id);
        }
        ROLES_CREES.clear();
    }

    /** Les appartenances sans identifiant de la session (fabriquees) sont enregistrees pour la personne. */
    private static void persisterAppartenances(CustomUserDetails principal, Long userId, RoleRepository roles,
            AppartenanceRepository appartenances) {
        for (Appartenance a : principal.appartenances()) {
            if (a.getId() == null) {
                a.setUserId(userId);
                Set<Role> persistes = new HashSet<>();
                for (Role r : a.getRoles()) {
                    persistes.add(roles.findByName(nomEnBase(r.getName())).orElseGet(() -> creerRole(roles, r)));
                }
                a.setRoles(persistes);
                appartenances.saveAndFlush(a);
            }
        }
    }
}
