package com.logicielpourtous.site.features.licence;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

/**
 * Roles qu'un serveur enrole peut demander pour un compte : ceux de la liste {@code app.comptes.roles-autorises}
 * (par defaut {@link #ROLES_PAR_DEFAUT}), jamais {@value #ROLE_ADMIN} meme s'il y figure. Comparaison exacte : un
 * role absent, vide ou inconnu est refuse.
 */
@Component
@Conditional(SurMaitre.class)
public class PlafondRoles {

    static final String ROLE_ADMIN = "ROLE_ADMIN";

    static final List<String> ROLES_PAR_DEFAUT =
            List.of("ROLE_USER", "ROLE_GESTIONNAIRE", "ROLE_COLLABORATEUR", "ROLE_CLIENT");

    private final Set<String> autorises;

    public PlafondRoles(
            @Value("${app.comptes.roles-autorises:ROLE_USER,ROLE_GESTIONNAIRE,ROLE_COLLABORATEUR,ROLE_CLIENT}")
            List<String> autorises) {
        this.autorises = autorises.stream()
                .map(String::strip)
                .filter(r -> !r.isEmpty() && !ROLE_ADMIN.equals(r))
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean autorise(String role) {
        return role != null && autorises.contains(role);
    }
}
