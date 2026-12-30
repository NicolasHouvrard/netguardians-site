package com.logicielpourtous.site.features.espace;

import org.springframework.context.annotation.Conditional;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.logicielpourtous.site.features.clients.AccesMembresRefuseException;
import com.logicielpourtous.site.features.clients.InvitationsSocieteService;
import com.logicielpourtous.site.features.clients.InvitationsSocieteService.RoleInvite;
import com.logicielpourtous.site.features.commun.SurMaitre;

/**
 * Invitation d'un membre depuis l'ecran des membres ; reserve au Maitre (hors Maitre ces routes n'existent pas : 404).
 * La societe vient toujours de la session, jamais d'un parametre. Le message affiche est un texte fixe, identique quelle
 * que soit l'issue de l'invitation ; un refus est lui aussi un texte fixe, sans cause.
 */
@Controller
@Conditional(SurMaitre.class)
@RequestMapping("/espace/membres")
@PreAuthorize("hasAnyRole('GESTIONNAIRE', 'ADMIN')")
public class EspaceInvitationsController {

    private static final String PAGE = "redirect:/espace/membres";
    static final String MESSAGE_NEUTRE = "Si l'adresse est valide, une invitation a été envoyée";
    private static final String ACTION_IMPOSSIBLE = "Action impossible.";

    private final InvitationsSocieteService invitations;

    public EspaceInvitationsController(InvitationsSocieteService invitations) {
        this.invitations = invitations;
    }

    @PostMapping("/inviter")
    public String inviter(@RequestParam(required = false) String email, @RequestParam(required = false) String nom,
            @RequestParam(required = false) String role, RedirectAttributes ra) {
        RoleInvite choisi = RoleInvite.COLLABORATEUR;
        if (role != null && !role.isBlank()) {
            try {
                choisi = RoleInvite.valueOf(role.trim());
            }
            catch (IllegalArgumentException e) {
                ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
                return PAGE;
            }
        }
        try {
            invitations.inviter(email, nom, choisi);
            ra.addFlashAttribute("successMessage", MESSAGE_NEUTRE);
        }
        catch (AccesMembresRefuseException e) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
        }
        return PAGE;
    }

    @PostMapping("/invitations/{id}/annuler")
    public String annuler(@PathVariable Long id, RedirectAttributes ra) {
        try {
            invitations.annuler(id);
            ra.addFlashAttribute("successMessage", "Si l'invitation était en attente, elle a été annulée.");
        }
        catch (AccesMembresRefuseException e) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
        }
        return PAGE;
    }

    @PostMapping("/invitations/{id}/renvoyer")
    public String renvoyer(@PathVariable Long id, RedirectAttributes ra) {
        try {
            invitations.renvoyer(id);
            ra.addFlashAttribute("successMessage", "Si l'invitation peut être renvoyée, elle l'a été.");
        }
        catch (AccesMembresRefuseException e) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
        }
        return PAGE;
    }
}
