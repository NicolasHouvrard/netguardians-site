package com.logicielpourtous.site.features.auth;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.portal.PortalUserService;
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
 * Chaine web : une session est figee a la connexion. Pour tout compte authentifie, ce filtre relit en
 * base, a chaque requete, les appartenances de la personne (et la fiche quand c'est elle qui porte les roles de la
 * session) et les compare a ceux de la session. En cas d'ecart (appartenance retiree ou ajoutee, roles changes, compte
 * desactive ou supprime) ou d'echec de lecture (refus ferme), la session est fermee et la personne renvoyee vers
 * {@code /login} (401 avec {@code HX-Redirect} pour une requete HTMX) ; la reconnexion recharge un etat frais.
 * <p>
 * Les administrateurs sont revalides aussi (memes comparaisons ; {@link RevalidationAdministrateurFiltre} y ajoute le
 * controle de la connexion unique). Tout compte identifie est revalide, y compris sans appartenance en session (connexion unique, comptes historiques) :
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

    /**
     * Page de resultat d'une invitation (chemin exact, sans le lien a jeton qui est en dessous) : l'ajout d'une
     * appartenance rend la session de l'invite perimee, et cette page, qui ne lit rien de la session, doit pouvoir
     * s'afficher quand meme.
     */
    private static final String PAGE_RESULTAT_INVITATION = "/compte/invitation";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String chemin = request.getRequestURI().substring(request.getContextPath().length());
        if (PAGE_RESULTAT_INVITATION.equals(chemin)) {
            return true;
        }
        return cheminIgnore(chemin);
    }

    /** Connexion, deconnexion, erreur, statiques et supervision : jamais revalides (pas de boucle de redirection). */
    static boolean cheminIgnore(String chemin) {
        return CHEMINS_IGNORES.stream().anyMatch(p -> chemin.equals(p) || chemin.startsWith(p + "/")
                || (p.equals("/favicon") && chemin.startsWith(p)));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetails compte
                && !sessionConforme(compte, auth.getAuthorities().stream()
                        .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority())))) {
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

    /**
     * Vrai si l'etat en base correspond a celui de la session ; faux (refus ferme) au moindre doute ou erreur. Seule
     * exception : un echec de LECTURE tolere les administrateurs locaux (pas ceux de la connexion unique), pour qu'une
     * panne de la base ne ferme pas les sessions qui servent a la diagnostiquer.
     */
    private boolean sessionConforme(CustomUserDetails compte, boolean administrateur) {
        if (compte.getUserId() == null) {
            return false;
        }
        User fiche;
        List<Appartenance> base;
        try {
            // Phase de LECTURE seule : l'unique cas ou un administrateur local est tolere en cas d'echec.
            fiche = users.findById(compte.getUserId()).orElse(null);
            if (fiche != null) {
                fiche.getRoles().size();
            }
            base = appartenances.findAvecRolesParUtilisateur(compte.getUserId());
        }
        catch (RuntimeException e) {
            if (administrateur && !compte.isSsoSeulement()) {
                log.warn("Lecture impossible : session d'administrateur local conservee", e);
                return true;
            }
            log.warn("Revalidation des appartenances impossible : session fermee", e);
            return false;
        }
        try {
            // Compte supprime ou desactive : la session n'est plus valable.
            if (fiche == null || !fiche.isActive()) {
                return false;
            }
            List<Appartenance> enSession = compte.appartenances();
            if (enSession.isEmpty()) {
                // Session sans appartenance (principal de connexion unique, compte historique) : si la base en donne
                // plusieurs, un choix de societe serait requis ; sinon seules les roles de la fiche comptent.
                if (base.size() > 1) {
                    return false;
                }
            }
            else if (!appartenancesConformes(compte, enSession, base)) {
                return false;
            }
            return ficheConforme(compte, fiche);
        }
        catch (RuntimeException e) {
            log.warn("Revalidation des appartenances impossible : session fermee", e);
            return false;
        }
    }

    private boolean appartenancesConformes(CustomUserDetails compte, List<Appartenance> enSession,
            List<Appartenance> lues) {
        Map<Long, Appartenance> base = new HashMap<>();
        for (Appartenance a : lues) {
            base.put(a.getId(), a);
        }
        if (base.size() != enSession.size()) {
            return false;
        }
        for (Appartenance a : enSession) {
            Appartenance b = base.get(a.getId());
            if (b == null || !noms(b.getRoles()).equals(noms(a.getRoles()))
                    || !Objects.equals(idTenant(b.getTenant()), idTenant(a.getTenant()))
                    || !Objects.equals(b.getSocieteId(), a.getSocieteId())
                    || !Objects.equals(b.getCustomerId(), a.getCustomerId())) {
                return false;
            }
        }
        return true;
    }

    /**
     * La fiche, quand elle porte les roles de la session (une seule societe, pas d'appartenance active), doit etre
     * inchangee : memes roles (normalises des deux cotes), meme tenant, meme fiche client.
     */
    private boolean ficheConforme(CustomUserDetails compte, User fiche) {
        if (compte.selectionRequise() || (compte.plusieursSocietes() && compte.appartenanceActiveId() != null)) {
            return true;
        }
        return compte.nomsDeRolesNormalises().equals(noms(fiche.getRoles()))
                && Objects.equals(idTenant(compte.getTenant()), idTenant(fiche.getTenant()))
                && Objects.equals(compte.getCustomerId(), fiche.getCustomerId());
    }

    private static Long idTenant(Tenant t) {
        return t == null ? null : t.getId();
    }

    private static Set<String> noms(Set<Role> roles) {
        Set<String> noms = new HashSet<>();
        for (Role r : roles) {
            String n = PortalUserService.nomDeRole(r.getName());
            if (n != null) {
                noms.add(n);
            }
        }
        return noms;
    }
}
