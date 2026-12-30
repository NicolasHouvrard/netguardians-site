package com.logicielpourtous.site.features.espace;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.logicielpourtous.site.features.clients.AccesMembresRefuseException;
import com.logicielpourtous.site.features.clients.DernierManagerException;
import com.logicielpourtous.site.features.clients.MembresSocieteService;
import com.logicielpourtous.site.features.clients.MembresSocieteService.Membre;

/**
 * Ecran des membres de la societe de la session. Les droits sont relus en base par {@link MembresSocieteService} a
 * chaque requete (lecture comme ecriture) : la session web ne decide jamais seule. Les messages affiches sont des textes
 * fixes, jamais le message d'une exception ; un refus est identique quelle qu'en soit la cause.
 */
@Controller
@RequestMapping("/espace/membres")
@PreAuthorize("hasAnyRole('GESTIONNAIRE', 'ADMIN')")
public class EspaceMembresController {

    private static final String PAGE = "redirect:/espace/membres";
    private static final String ESPACE = "redirect:/espace";

    private static final String ACTION_IMPOSSIBLE = "Action impossible.";
    private static final String DERNIER_GESTIONNAIRE =
            "Impossible : c'est le dernier gestionnaire de la société. Nommez d'abord un autre gestionnaire.";

    private final MembresSocieteService membres;

    public EspaceMembresController(MembresSocieteService membres) {
        this.membres = membres;
    }

    @GetMapping
    public String liste(Model model) {
        try {
            model.addAttribute("membres", membres.lister());
        }
        catch (AccesMembresRefuseException e) {
            throw new AccessDeniedException("Acces refuse.");
        }
        return "espace/membres";
    }

    @PostMapping("/{appartenanceId}/elever")
    public String elever(@PathVariable Long appartenanceId, RedirectAttributes ra) {
        return agir(appartenanceId, ra, false, "Le membre est maintenant gestionnaire.", membres::elever);
    }

    @PostMapping("/{appartenanceId}/retrograder")
    public String retrograder(@PathVariable Long appartenanceId, RedirectAttributes ra) {
        return agir(appartenanceId, ra, true, "Le membre n'est plus gestionnaire.", membres::retrograder);
    }

    @PostMapping("/{appartenanceId}/retirer")
    public String retirer(@PathVariable Long appartenanceId, RedirectAttributes ra) {
        return agir(appartenanceId, ra, true, "Le membre a été retiré de la société.", membres::retirer);
    }

    /**
     * Execute l'action puis redirige (PRG). Pour une action qui retire a l'auteur son droit de gestion, il est ensuite
     * renvoye hors de cette page.
     */
    private String agir(Long appartenanceId, RedirectAttributes ra, boolean peutPerdreLeDroit, String succes,
            java.util.function.Consumer<Long> action) {
        try {
            boolean surSoi = peutPerdreLeDroit && membres.lister().stream()
                    .anyMatch(m -> m.moi() && m.appartenanceId().equals(appartenanceId));
            action.accept(appartenanceId);
            ra.addFlashAttribute("successMessage", succes);
            return surSoi ? ESPACE : PAGE;
        }
        catch (DernierManagerException e) {
            ra.addFlashAttribute("errorMessage", DERNIER_GESTIONNAIRE);
        }
        catch (AccesMembresRefuseException e) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
        }
        return PAGE;
    }
}
