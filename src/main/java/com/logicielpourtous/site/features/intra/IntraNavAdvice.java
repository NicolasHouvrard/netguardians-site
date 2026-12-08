package com.logicielpourtous.site.features.intra;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.auth.DemandesSocieteConnueService;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Données de la barre de l'intranet ({@code intra-layout.html}) : tenant courant et sa fiche client, adresse courante,
 * et, pour les administrateurs, le compteur des demandes de « société connue » non traitées (lien de la barre).
 */
@ControllerAdvice
public class IntraNavAdvice {

    private static final Set<String> ESN_ROLES = Set.of(
            "ROLE_ADMIN", "ROLE_USER", "ROLE_TECHNICIEN",
            "ROLE_COMMERCIAL", "ROLE_MARKETING", "ROLE_COMPTABLE");

    private final CustomerRepository customerRepository;
    private final DemandesSocieteConnueService demandesSocieteConnueService;

    public IntraNavAdvice(CustomerRepository customerRepository,
                          DemandesSocieteConnueService demandesSocieteConnueService) {
        this.customerRepository = customerRepository;
        this.demandesSocieteConnueService = demandesSocieteConnueService;
    }

    @ModelAttribute
    public void prepareIntraNav(Authentication auth,
                                HttpServletRequest request,
                                Model model) {
        if (auth == null || !auth.isAuthenticated()) return;
        if (!(auth.getPrincipal() instanceof CustomUserDetails principal)) return;

        Set<String> roles = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());

        boolean hasEsnRole = roles.stream().anyMatch(ESN_ROLES::contains);
        if (!hasEsnRole) return;

        // ── Tenant courant + customer associé ─────────────────────────────
        Tenant tenant = principal.getTenant();
        if (tenant != null) {
            model.addAttribute("currentTenant", tenant);
            if (tenant.getCustomerId() != null) {
                customerRepository.findById(tenant.getCustomerId())
                        .ifPresent(c -> model.addAttribute("tenantCustomer", c));
            }
        }

        model.addAttribute("currentUri", request.getRequestURI());

        // Demandes « société connue » : réservées aux administrateurs (comme l'écran), compteur de leur périmètre
        if (roles.contains("ROLE_ADMIN")) {
            model.addAttribute("demandesSocieteConnueNonTraitees",
                    (long) demandesSocieteConnueService.compter(tenant));
        }
    }
}
