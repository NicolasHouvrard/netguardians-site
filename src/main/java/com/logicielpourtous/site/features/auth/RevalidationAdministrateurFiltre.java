package com.logicielpourtous.site.features.auth;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Chaine web : pour une session d'administrateur ouverte par la connexion unique seulement (administrateur federe),
 * relit a chaque requete l'etat actif et le role administrateur du compte en base. S'ils ont disparu (retrait par la
 * synchronisation, desactivation), la session est fermee et la personne renvoyee vers {@code /login}. Les autres
 * comptes (dont l'administrateur local de secours) ne sont pas concernes. Pas un composant Spring : il n'est
 * enregistre que dans la chaine web.
 */
public class RevalidationAdministrateurFiltre extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RevalidationAdministrateurFiltre.class);

    private final ComptesAdministrateurs comptes;

    public RevalidationAdministrateurFiltre(ComptesAdministrateurs comptes) {
        this.comptes = comptes;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetails compte && compte.isSsoSeulement()
                && auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))
                && !toujoursAdministrateur(compte.getUserId())) {
            log.info("Session d'administrateur fédéré fermée (rôle ou compte retiré) : {}", compte.getUsername());
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            SecurityContextHolder.clearContext();
            response.sendRedirect(request.getContextPath() + "/login");
            return;
        }
        chain.doFilter(request, response);
    }

    /** Echec ferme : sans reponse sure de la base, la session n'est pas gardee. */
    private boolean toujoursAdministrateur(Long userId) {
        try {
            return comptes.trouverParId(userId).map(s -> s.actif() && s.administrateur()).orElse(false);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
