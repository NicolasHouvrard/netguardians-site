package com.logicielpourtous.site.features.auth;

import java.io.IOException;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.logicielpourtous.site.config.CompteUniqueLogoutHandler;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs.StatutCompte;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Chaine web : revalidation de tous les administrateurs (locaux ou federes). Pour toute session portant
 * {@code ROLE_ADMIN}, le compte est relu en base a chaque requete (une seule lecture) : la session n'est gardee que si
 * le compte existe, est actif et detient toujours le role administrateur (fiche ou appartenance active). Un compte
 * ouvert seulement par la connexion unique (en base ou dans la session) exige en plus une session ouverte par Authelia
 * (marqueur {@link CompteUniqueLogoutHandler#COMPTE_UNIQUE}). Sinon la session est fermee et la personne renvoyee vers
 * {@code /login} (401 avec {@code HX-Redirect} pour une requete HTMX).
 * <p>
 * Seul l'echec de lecture (exception) tolere les comptes administrateurs locaux (pas ceux de la connexion unique), pour
 * qu'une panne de la base ne ferme pas les sessions qui permettent de la diagnostiquer. La comparaison des roles, du
 * tenant et des appartenances de la session avec la base est faite par {@link RevalidationAppartenancesFiltre}. Les chemins de
 * connexion, d'erreur, les statiques et la supervision ne sont jamais filtres. Pas un composant Spring : il n'est
 * enregistre que dans la chaine web.
 */
public class RevalidationAdministrateurFiltre extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RevalidationAdministrateurFiltre.class);

    private final ComptesAdministrateurs comptes;

    public RevalidationAdministrateurFiltre(ComptesAdministrateurs comptes) {
        this.comptes = comptes;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return RevalidationAppartenancesFiltre.cheminIgnore(
                request.getRequestURI().substring(request.getContextPath().length()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetails compte
                && auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            HttpSession session = request.getSession(false);
            boolean parAuthelia = session != null
                    && Boolean.TRUE.equals(session.getAttribute(CompteUniqueLogoutHandler.COMPTE_UNIQUE));
            if (!sessionAdmise(compte, parAuthelia)) {
                log.info("Session d'administrateur fermée : compte {}", compte.getUserId());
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
        }
        chain.doFilter(request, response);
    }

    private boolean sessionAdmise(CustomUserDetails compte, boolean parAuthelia) {
        Optional<StatutCompte> statut;
        try {
            statut = comptes.trouverParId(compte.getUserId());
        } catch (RuntimeException e) {
            // Echec de lecture : seuls les administrateurs locaux restent servis ; la connexion unique est coupee.
            return !compte.isSsoSeulement();
        }
        // Lecture reussie : le compte doit exister, etre actif et rester administrateur, local ou federe.
        if (statut.isEmpty() || !statut.get().actif() || !statut.get().administrateur()) {
            return false;
        }
        return !(compte.isSsoSeulement() || statut.get().ssoSeulement()) || parAuthelia;
    }
}
