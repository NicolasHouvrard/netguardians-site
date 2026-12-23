package com.logicielpourtous.site.features.licence;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;

/**
 * Ecran {@code /intra/licence/demandes-serveur} (Maitre uniquement, role ADMIN Serveur) : demandes de nouveau serveur des
 * partenaires principaux. Approuver cree la licence, la fiche serveur et le partenaire principal ; refuser ou marquer
 * traitee (serveur cree a la main) ne creent rien. L'auteur
 * de la decision vient de la session, jamais de la requete.
 */
@Controller
@RequestMapping("/intra/licence/demandes-serveur")
@PreAuthorize("hasRole('ADMIN_SERVEUR')")
public class DemandeServeurAdminController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DemandeServeurAdminController.class);
    private static final String PAGE = "redirect:/intra/licence/demandes-serveur";
    private static final int HISTORIQUE_MAX = 30;

    private final DemandeServeurService service;
    private final DemandeServeurRepository demandes;
    private final ServerRoleProperties serverRoleProperties;

    public DemandeServeurAdminController(DemandeServeurService service, DemandeServeurRepository demandes,
                                         ServerRoleProperties serverRoleProperties) {
        this.service = service;
        this.demandes = demandes;
        this.serverRoleProperties = serverRoleProperties;
    }

    @GetMapping
    public String page(Model model) {
        requireMaster();
        model.addAttribute("recues", demandes.findByStatutOrderByCreeAAsc(DemandeServeur.RECUE));
        model.addAttribute("tranchees", demandes.findByStatutNotOrderByCreeADesc(DemandeServeur.RECUE,
                PageRequest.of(0, HISTORIQUE_MAX)));
        return "feature/licence/demandes-serveur";
    }

    @PostMapping("/{id}/traiter")
    public String traiter(@PathVariable Long id, Authentication authentication, RedirectAttributes ra) {
        requireMaster();
        try {
            service.traiter(id, authentication.getName());
            ra.addFlashAttribute("successMessage", "Demande marquée traitée. Créez le serveur à la main si besoin.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", e.getMessage());
        }
        return PAGE;
    }

    /**
     * Approuve la demande : licence + fiche serveur + partenaire principal en une transaction. Les identifiants de la
     * licence ne sont montres qu'une fois, a l'ADMIN Serveur, dans le message de l'ecran (jamais journalises). Tout autre
     * echec que les refus metier connus donne un message fixe : aucun texte technique n'est renvoye.
     */
    @PostMapping("/{id}/approuver")
    public String approuver(@PathVariable Long id, Authentication authentication, RedirectAttributes ra) {
        requireMaster();
        try {
            DemandeServeurService.Approbation a = service.approuver(id, authentication.getName());
            ra.addFlashAttribute("successMessage", "Demande approuvée : serveur et licence créés. Identifiants à transmettre "
                    + "pour installer la machine (affichés une seule fois) : identifiant « " + a.login()
                    + " », mot de passe « " + a.motDePasse() + " ».");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Approbation de la demande {} echouee : {}", id, e.getClass().getSimpleName());
            ra.addFlashAttribute("errorMessage", "L'approbation a échoué : rien n'a été enregistré. Réessayez plus tard.");
        }
        return PAGE;
    }

    @PostMapping("/{id}/refuser")
    public String refuser(@PathVariable Long id, Authentication authentication, RedirectAttributes ra) {
        requireMaster();
        try {
            service.refuser(id, authentication.getName());
            ra.addFlashAttribute("successMessage", "Demande refusée.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", e.getMessage());
        }
        return PAGE;
    }

    private void requireMaster() {
        if (serverRoleProperties.getRole() != ServerRole.MASTER) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
