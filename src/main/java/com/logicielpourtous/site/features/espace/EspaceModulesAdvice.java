package com.logicielpourtous.site.features.espace;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Données communes de l'espace client : liste des clients pour un utilisateur interne, et page « compte non relié »
 * quand un compte du portail n'a pas de fiche client. Le menu de l'espace est statique ({@code espace/nav.html}).
 */
@ControllerAdvice
public class EspaceModulesAdvice {

    private final CustomerRepository customerRepository;

    public EspaceModulesAdvice(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    @ModelAttribute
    public void addAdminContext(@AuthenticationPrincipal CustomUserDetails userDetails,
                                HttpSession session, Model model) {
        if (userDetails == null) return;
        boolean isInternal = userDetails.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")
                            || a.getAuthority().equals("ROLE_USER"));
        if (isInternal) {
            model.addAttribute("allClients", customerRepository.findAll());
            model.addAttribute("portalViewClientId", session.getAttribute("portalViewClientId"));
        }
    }

    @ExceptionHandler(PortalNotLinkedException.class)
    public String handleNotLinked(Authentication auth, Model model) {
        boolean isInternalUser = auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")
                            || a.getAuthority().equals("ROLE_USER"));
        if (isInternalUser) return "redirect:/accueil";
        model.addAttribute("customer", null);
        return "espace/not-linked";
    }
}
