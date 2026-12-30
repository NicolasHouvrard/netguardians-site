package com.logicielpourtous.site.features.auth;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Chaine web : une session est figee a la connexion. Pour tout compte authentifie non administrateur, ce filtre relit en
 * base, a chaque requete, les appartenances de la personne (et la fiche quand c'est elle qui porte les roles de la
 * session) et les compare a ceux de la session. En cas d'ecart (appartenance retiree ou ajoutee, roles changes, compte
 * desactive ou supprime) ou d'echec de lecture (refus ferme), la session est fermee et la personne renvoyee vers
 * {@code /login} (401 avec {@code HX-Redirect} pour une requete HTMX) ; la reconnexion recharge un etat frais.
 * <p>
 * Tout compte identifie est revalide, y compris sans appartenance en session (connexion unique, comptes historiques) :
 * sa fiche doit exister (un compte supprime est coupe), etre active et porter les roles de la session. Un principal qui
 * n'est pas un {@link CustomUserDetails} (utilisateur technique, jeton) n'est jamais concerne. Cout : une lecture de
 * la fiche et une des appartenances (avec leurs roles et tenants, en une requete) par requete. Pas un
 * composant Spring : il n'est enregistre que dans la chaine web.
 */
public class RevalidationAppartenancesFiltre extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RevalidationAppartenancesFiltre.class);

    private static final List<String> CHEMINS_IGNORES = List.of("/login", "/logout", "/deconnecte", "/error",
            "/css", "/js", "/images", "/webjars", "/uploads", "/actuator", "/favicon");

    private final AppartenanceRepository appartenances;
    private final UserRepository users;

    public RevalidationAppartenancesFiltre(AppartenanceRepository appartenances, UserRepository users) {
        this.appartenances = appartenances;
        this.users = users;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String chemin = request.getRequestURI().substring(request.getContextPath().length());
        return CHEMINS_IGNORES.stream().anyMatch(p -> chemin.equals(p) || chemin.startsWith(p + "/")
                || (p.equals("/favicon") && chemin.startsWith(p)));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetails compte
                && auth.getAuthorities().stream().noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))
                && !sessionConforme(compte)) {
            log.info("Session fermee : droits ou appartenances du compte {} modifies depuis la connexion", compte.getUserId());
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            SecurityContextHolder.clearContext();
            if (request.getHeader("HX-Request") != null) {
                response.setHeader("HX-Redirect", request.getContextPath() + "/login");
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            }
            else {
                response.sendRedirect(request.getContextPath() + "/login");
            }
            return;
        }
        chain.doFilter(request, response);
    }

    /** Vrai si l'etat en base correspond a celui de la session ; faux (refus ferme) au moindre doute ou erreur. */
    private boolean sessionConforme(CustomUserDetails compte) {
        try {
            if (compte.getUserId() == null) {
                return false;
            }
            // Compte supprime ou desactive : la session n'est plus valable.
            User fiche = users.findById(compte.getUserId()).orElse(null);
            if (fiche == null || !fiche.isActive()) {
                return false;
            }
            List<Appartenance> enSession = compte.appartenances();
            if (enSession.isEmpty()) {
                // Session sans appartenance (principal de connexion unique, compte historique) : si la base en donne
                // plusieurs, un choix de societe serait requis ; sinon seules les roles de la fiche comptent.
                if (appartenances.findAvecRolesParUtilisateur(compte.getUserId()).size() > 1) {
                    return false;
                }
            }
            else if (!appartenancesConformes(compte, enSession)) {
                return false;
            }
            return ficheConforme(compte, fiche);
        }
        catch (RuntimeException e) {
            log.warn("Revalidation des appartenances impossible : session fermee", e);
            return false;
        }
    }

    private boolean appartenancesConformes(CustomUserDetails compte, List<Appartenance> enSession) {
        Map<Long, Set<String>> base = new HashMap<>();
        Map<Long, Long> tenantsBase = new HashMap<>();
        for (Appartenance a : appartenances.findAvecRolesParUtilisateur(compte.getUserId())) {
            base.put(a.getId(), noms(a.getRoles()));
            tenantsBase.put(a.getId(), a.getTenant() == null ? null : a.getTenant().getId());
        }
        if (base.size() != enSession.size()) {
            return false;
        }
        for (Appartenance a : enSession) {
            Set<String> roles = base.get(a.getId());
            if (roles == null || !roles.equals(noms(a.getRoles()))
                    || !java.util.Objects.equals(tenantsBase.get(a.getId()), a.getTenant() == null ? null : a.getTenant().getId())) {
                return false;
            }
        }
        return true;
    }

    /** La fiche, quand ses roles sont ceux de la session (une seule societe, pas d'appartenance active), est inchangee. */
    private boolean ficheConforme(CustomUserDetails compte, User fiche) {
        if (compte.selectionRequise() || (compte.plusieursSocietes() && compte.appartenanceActiveId() != null)) {
            return true;
        }
        Set<String> session = compte.getAuthorities().stream().map(a -> a.getAuthority().toUpperCase(Locale.ROOT))
                .filter(a -> !"ROLE_ESN_USER".equals(a)).collect(Collectors.toSet());
        return session.equals(noms(fiche.getRoles()));
    }

    private static Set<String> noms(Set<Role> roles) {
        Set<String> noms = new HashSet<>();
        for (Role r : roles) {
            String n = r.getName();
            if (n != null) {
                String net = n.trim().toUpperCase(Locale.ROOT);
                noms.add(net.startsWith("ROLE_") ? net : "ROLE_" + net);
            }
        }
        return noms;
    }
}
