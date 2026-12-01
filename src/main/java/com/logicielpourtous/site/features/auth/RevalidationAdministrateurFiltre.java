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
 * Chaine web : les administrateurs federes (comptes ouverts seulement par la connexion unique) ne s'authentifient que
 * par Authelia. Pour toute session portant {@code ROLE_ADMIN}, le compte est relu en base a chaque requete ; s'il est
 * ouvert seulement par la connexion unique (en base ou dans la session), la session n'est gardee que si elle a ete
 * ouverte par Authelia (marqueur {@link CompteUniqueLogoutHandler#COMPTE_UNIQUE}) et si le compte est toujours actif
 * et administrateur. Sinon la session est fermee et la personne renvoyee vers {@code /login}.
 * <p>
 * Les autres comptes (dont l'administrateur local de secours) ne sont pas concernes : un compte introuvable ou une
 * erreur de lecture ne ferme que la session d'un compte deja connu comme connexion unique (echec ferme pour eux).
 * Pas un composant Spring : il n'est enregistre que dans la chaine web.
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
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetails compte
                && auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            HttpSession session = request.getSession(false);
            boolean parAuthelia = session != null
                    && Boolean.TRUE.equals(session.getAttribute(CompteUniqueLogoutHandler.COMPTE_UNIQUE));
            if (!sessionAdmise(compte, parAuthelia)) {
                log.info("Session d'administrateur fédéré fermée : {}", compte.getUsername());
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
                response.sendRedirect(request.getContextPath() + "/login");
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
            // Echec ferme pour un compte de la connexion unique ; les autres ne dependent pas de cette lecture.
            return !compte.isSsoSeulement();
        }
        boolean ssoSeulement = compte.isSsoSeulement() || statut.map(StatutCompte::ssoSeulement).orElse(false);
        if (!ssoSeulement) {
            return true;
        }
        return parAuthelia && statut.map(s -> s.actif() && s.administrateur()).orElse(false);
    }
}
