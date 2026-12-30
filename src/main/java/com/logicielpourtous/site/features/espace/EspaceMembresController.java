package com.logicielpourtous.site.features.espace;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.function.Function;

import org.springframework.beans.factory.ObjectProvider;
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
import com.logicielpourtous.site.features.clients.InvitationsSocieteService;
import com.logicielpourtous.site.features.clients.MembresSocieteService;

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

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")
            .withZone(ZoneId.of("Europe/Paris"));

    private final MembresSocieteService membres;
    /** Absent hors Maitre : l'ecran n'y propose alors ni formulaire ni carte d'invitations. */
    private final ObjectProvider<InvitationsSocieteService> invitations;

    public EspaceMembresController(MembresSocieteService membres,
            ObjectProvider<InvitationsSocieteService> invitations) {
        this.membres = membres;
        this.invitations = invitations;
    }

    @GetMapping
    public String liste(Model model) {
        try {
            model.addAttribute("membres", membres.lister());
            InvitationsSocieteService service = invitations.getIfAvailable();
            model.addAttribute("invitationsActives", service != null);
            if (service != null) {
                model.addAttribute("invitations", service.enAttente().stream()
                        .map(i -> new LigneInvitation(i.id(), i.nom(), i.email(), i.role(), DATE.format(i.expireA())))
                        .toList());
            }
        }
        catch (AccesMembresRefuseException e) {
            throw new AccessDeniedException("Acces refuse.");
        }
        return "espace/membres";
    }

    @PostMapping("/{appartenanceId}/elever")
    public String elever(@PathVariable Long appartenanceId, RedirectAttributes ra) {
        return agir(appartenanceId, ra, "Le membre est maintenant gestionnaire.", id -> {
            membres.elever(id);
            return false;
        });
    }

    @PostMapping("/{appartenanceId}/retrograder")
    public String retrograder(@PathVariable Long appartenanceId, RedirectAttributes ra) {
        return agir(appartenanceId, ra, "Le membre n'est plus gestionnaire.", membres::retrograder);
    }

    @PostMapping("/{appartenanceId}/retirer")
    public String retirer(@PathVariable Long appartenanceId, RedirectAttributes ra) {
        return agir(appartenanceId, ra, "Le membre a été retiré de la société.", membres::retirer);
    }

    /**
     * Execute l'action puis redirige (PRG). L'action indique, sous le verrou de la societe, si elle visait l'auteur
     * lui-meme : il est alors renvoye hors de cette page, sans lecture prealable de la liste.
     */
    private String agir(Long appartenanceId, RedirectAttributes ra, String succes, Function<Long, Boolean> action) {
        try {
            boolean surSoi = action.apply(appartenanceId);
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

    /** Ligne de la carte « Invitations en attente » : textes deja prets a afficher, aucun jeton. */
    public record LigneInvitation(Long id, String nom, String email, String role, String expiration) {
    }
}
