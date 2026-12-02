package com.logicielpourtous.site.features.licence;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.SurMaitre;

/**
 * Roles qu'un serveur enrole peut demander pour un compte, selon son type :
 * <ul>
 *   <li>{@code PARTNER} : {@code app.comptes.roles-autorises.partner} (par defaut {@link #PARTNER_PAR_DEFAUT}) ;</li>
 *   <li>{@code CLIENT} : {@code app.comptes.roles-autorises.client} (par defaut {@link #CLIENT_PAR_DEFAUT}) ;</li>
 *   <li>tout autre type, ou type absent : aucun role.</li>
 * </ul>
 * {@value #ROLE_ADMIN} n'est jamais accorde, meme s'il figure dans une liste. Comparaison exacte : un role absent,
 * vide ou inconnu est refuse.
 */
@Component
@Conditional(SurMaitre.class)
public class PlafondRoles {

    static final String ROLE_ADMIN = "ROLE_ADMIN";

    static final List<String> PARTNER_PAR_DEFAUT =
            List.of("ROLE_COLLABORATEUR", "ROLE_GESTIONNAIRE", "ROLE_USER", "ROLE_CLIENT");
    static final List<String> CLIENT_PAR_DEFAUT = List.of("ROLE_GESTIONNAIRE", "ROLE_USER");

    private final Map<ServerRole, Set<String>> autorises = new EnumMap<>(ServerRole.class);

    public PlafondRoles(
            @Value("${app.comptes.roles-autorises.partner:ROLE_COLLABORATEUR,ROLE_GESTIONNAIRE,ROLE_USER,ROLE_CLIENT}")
            List<String> partner,
            @Value("${app.comptes.roles-autorises.client:ROLE_GESTIONNAIRE,ROLE_USER}") List<String> client) {
        autorises.put(ServerRole.PARTNER, nettoyer(partner));
        autorises.put(ServerRole.CLIENT, nettoyer(client));
    }

    private static Set<String> nettoyer(List<String> roles) {
        return roles.stream()
                .map(String::strip)
                .filter(r -> !r.isEmpty() && !ROLE_ADMIN.equals(r))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Vrai si un serveur de ce type peut demander ce role. */
    public boolean autorise(ServerRole typeServeur, String role) {
        return typeServeur != null && role != null && autorises.getOrDefault(typeServeur, Set.of()).contains(role);
    }
}
