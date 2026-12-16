package com.logicielpourtous.site.features.espace;

import org.springframework.security.core.Authentication;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * Gestion commune de l'espace client : page « compte non relié »
 * quand un compte du portail n'a pas de fiche client. Le menu de l'espace est statique ({@code espace/nav.html}).
 */
@ControllerAdvice
public class EspaceModulesAdvice {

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
