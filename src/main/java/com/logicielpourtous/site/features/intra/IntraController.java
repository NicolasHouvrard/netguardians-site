package com.logicielpourtous.site.features.intra;

import org.springframework.security.access.annotation.Secured;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Anciennes adresses des tableaux de bord de l'intranet : ils ont été remplacés par l'accueil à tuiles
 * {@code /accueil}, vers lequel ces adresses (signets, liens restants) renvoient désormais.
 */
@Controller
@Secured({"ROLE_ADMIN", "ROLE_USER", "ROLE_COMMERCIAL", "ROLE_TECHNICIEN",
          "ROLE_MARKETING", "ROLE_COMPTABLE"})
public class IntraController {

    @GetMapping({"/intra", "/intra/", "/intra/dashboard", "/intra/dashboard/**"})
    public String accueil() {
        return "redirect:/accueil";
    }
}
