package com.logicielpourtous.site.features.licence;

import org.springframework.data.domain.Sort;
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

import com.logicielpourtous.site.features.clients.SocieteGlobaleService;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;

/**
 * Ecran admin {@code /intra/licence/societe-globale} (Maitre uniquement, role ADMIN Serveur) : designation de la
 * societe globale parmi les societes du registre, choisie par SIREN. Les regles sont dans
 * {@link SocieteGlobaleService}.
 */
@Controller
@RequestMapping("/intra/licence/societe-globale")
@PreAuthorize("hasRole('ADMIN_SERVEUR')")
public class SocieteGlobaleAdminController {

    private static final String PAGE = "redirect:/intra/licence/societe-globale";

    private final SocieteGlobaleService societeGlobaleService;
    private final SocieteIdentiteRepository registre;
    private final ServerRoleProperties serverRoleProperties;

    public SocieteGlobaleAdminController(SocieteGlobaleService societeGlobaleService,
                                         SocieteIdentiteRepository registre,
                                         ServerRoleProperties serverRoleProperties) {
        this.societeGlobaleService = societeGlobaleService;
        this.registre = registre;
        this.serverRoleProperties = serverRoleProperties;
    }

    @GetMapping
    public String page(Model model) {
        requireMaster();
        SocieteIdentite actuelle = societeGlobaleService.societeGlobaleId()
                .flatMap(registre::findById).orElse(null);
        model.addAttribute("societeGlobale", actuelle);
        model.addAttribute("societes", registre.findAll(Sort.by("siren")).stream()
                .filter(s -> s.getSiren() != null && !s.getSiren().isBlank())
                .filter(s -> societeGlobaleService.estEligible(s.getId())).toList());
        return "feature/licence/societe-globale";
    }

    @PostMapping
    public String designer(@RequestParam(required = false) String siren, RedirectAttributes ra) {
        requireMaster();
        try {
            String chiffres = NumerosSociete.chiffres(siren);
            SocieteIdentite societe = chiffres == null ? null : registre.findBySiren(chiffres).orElse(null);
            if (societe == null) {
                throw new IllegalArgumentException("Aucune société du registre ne porte ce SIREN.");
            }
            societeGlobaleService.designer(societe.getId());
            ra.addFlashAttribute("successMessage", "Société globale désignée.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", e.getMessage());
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // Deux désignations simultanées : l'unicité en base a tranché.
            ra.addFlashAttribute("errorMessage", "Une société globale vient d'être désignée ; actualisez la page.");
        }
        return PAGE;
    }

    private void requireMaster() {
        if (serverRoleProperties.getRole() != ServerRole.MASTER) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
