package com.logicielpourtous.site.features.clients;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.logicielpourtous.site.sdk.IdentiteContrat;

/**
 * Écran {@code /intra/demandes-partenariat} : demandes de partenariat en attente, saisie d'une demande par le
 * partenaire principal, acceptation et refus. Réservé à l'administrateur du partenaire principal ou au porteur du rôle dédié dans la société
 * principale (403 pour tout autre compte). L'auteur d'une décision vient de la session, jamais de la requête. Les règles sont dans
 * {@link DemandePartenariatService}.
 */
@Controller
@RequestMapping("/intra/demandes-partenariat")
@PreAuthorize("hasAnyRole('ADMIN', 'GESTIONNAIRE_PRINCIPAL')")
public class DemandesPartenariatPrincipalController {

    private static final String PAGE = "redirect:/intra/demandes-partenariat";

    private final DemandePartenariatService service;
    private final FicheAcces ficheAcces;
    private final IdentiteContrat identite;

    public DemandesPartenariatPrincipalController(DemandePartenariatService service, FicheAcces ficheAcces,
            IdentiteContrat identite) {
        this.service = service;
        this.ficheAcces = ficheAcces;
        this.identite = identite;
    }

    @GetMapping
    public String page(Model model) {
        exigerPrincipal();
        model.addAttribute("demandes", service.enAttente());
        return "feature/clients/demandes-partenariat";
    }

    @PostMapping
    public String saisir(@RequestParam(required = false) String siren,
            @RequestParam(required = false) String raisonSociale, @RequestParam(required = false) String email,
            @RequestParam(required = false) String nom, RedirectAttributes ra) {
        exigerPrincipal();
        try {
            service.saisirParPrincipal(siren, raisonSociale, email, nom);
            ra.addFlashAttribute("successMessage", "Demande enregistrée.");
        }
        catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", e.getMessage());
        }
        return PAGE;
    }

    @PostMapping("/{id}/accepter")
    public String accepter(@PathVariable Long id, RedirectAttributes ra) {
        String auteur = exigerPrincipal();
        try {
            switch (service.accepter(id, auteur)) {
                case CREE -> ra.addFlashAttribute("successMessage", "Demande acceptée : le partenaire est créé.");
                case CONVERTI -> ra.addFlashAttribute("successMessage",
                        "Demande acceptée : la société est devenue partenaire.");
                case REFUSEE_PAR_LA_GARDE -> ra.addFlashAttribute("errorMessage",
                        "Cette demande ne peut pas être acceptée pour le moment : elle reste en attente.");
            }
        }
        catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", e.getMessage());
        }
        return PAGE;
    }

    @PostMapping("/{id}/refuser")
    public String refuser(@PathVariable Long id, @RequestParam(required = false) String motif,
            RedirectAttributes ra) {
        String auteur = exigerPrincipal();
        try {
            service.refuser(id, motif, auteur);
            ra.addFlashAttribute("successMessage", "Demande refusée.");
        }
        catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", e.getMessage());
        }
        return PAGE;
    }

    /**
     * Refus 403 sauf pour l'administrateur du partenaire principal ; rend l'auteur à enregistrer, issu de l'identité de
     * la session (jamais d'un champ de formulaire).
     */
    private String exigerPrincipal() {
        try {
            if (ficheAcces.peutGererEcransPrincipal()) {
                Long userId = identite.courante().userId();
                if (userId != null) {
                    return "utilisateur #" + userId;
                }
            }
        }
        catch (RuntimeException e) {
            // Identité indisponible : même refus.
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
