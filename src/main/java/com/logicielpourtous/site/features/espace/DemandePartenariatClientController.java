package com.logicielpourtous.site.features.espace;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.logicielpourtous.site.features.clients.DemandePartenariatService;
import com.logicielpourtous.site.features.clients.ManagersService;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Écran {@code /espace/demande-partenariat} : un client demande à devenir partenaire. La société demandeuse est
 * celle de la session (jamais un champ du formulaire), et seul un manager de cette société peut déposer. Chaque
 * client ne voit que les demandes de sa propre société. Les règles sont dans {@link DemandePartenariatService}.
 */
@Controller
@RequestMapping("/espace/demande-partenariat")
@PreAuthorize("hasAnyRole('CLIENT', 'GESTIONNAIRE')")
public class DemandePartenariatClientController {

    private static final String PAGE = "redirect:/espace/demande-partenariat";

    private final DemandePartenariatService service;
    private final IdentiteContrat identite;

    public DemandePartenariatClientController(DemandePartenariatService service, IdentiteContrat identite) {
        this.service = service;
        this.identite = identite;
    }

    @GetMapping
    public String page(Model model) {
        IdentiteCourante moi = moi();
        Long societeId = moi.societeId();
        model.addAttribute("sansSociete", societeId == null);
        model.addAttribute("peutDeposer", societeId != null && estManager(moi));
        model.addAttribute("demandes", service.deLaSociete(societeId));
        return "feature/espace/demande-partenariat";
    }

    @PostMapping
    public String deposer(@RequestParam(required = false) String email,
            @RequestParam(required = false) String nomContact, RedirectAttributes ra) {
        IdentiteCourante moi = moi();
        // Société de la session et rôle de manager : jamais lus dans la requête.
        if (moi.societeId() == null || !estManager(moi)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        try {
            service.deposerParClient(moi.societeId(), email, nomContact);
            ra.addFlashAttribute("successMessage", "Votre demande a été transmise.");
        }
        catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", e.getMessage());
        }
        return PAGE;
    }

    private IdentiteCourante moi() {
        try {
            return identite.courante();
        }
        catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private static boolean estManager(IdentiteCourante moi) {
        return moi.roles().contains(ManagersService.ROLE_MANAGER);
    }
}
