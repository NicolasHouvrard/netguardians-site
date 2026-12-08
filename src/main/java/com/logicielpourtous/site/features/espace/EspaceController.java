package com.logicielpourtous.site.features.espace;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@Controller
@RequestMapping("/espace")
public class EspaceController {

    private final EspaceContextService ctx;

    public EspaceController(EspaceContextService ctx) {
        this.ctx = ctx;
    }

    /** L'ancien tableau de bord de l'espace client est remplacé par l'accueil à tuiles. */
    @GetMapping
    public String accueil() {
        return "redirect:/accueil";
    }

    @GetMapping("/accounts")
    public String accounts(@AuthenticationPrincipal CustomUserDetails userDetails,
                           HttpSession session, Model model) {
        model.addAttribute("customer", ctx.loadCustomer(userDetails, session));
        return "espace/accounts";
    }

    // ── Sélecteur de client (admin / user interne) ────────────────────────────

    @PostMapping("/switch-client")
    public String switchClient(@RequestParam Long clientId, HttpSession session) {
        session.setAttribute("portalViewClientId", clientId);
        return "redirect:/accueil";
    }

    @PostMapping("/exit-client")
    public String exitClient(HttpSession session) {
        session.removeAttribute("portalViewClientId");
        return "redirect:/accueil";
    }
}
