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
}
