package com.logicielpourtous.site.features.licence;

import java.util.List;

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

import com.logicielpourtous.site.features.clients.ActivationRacineService;
import com.logicielpourtous.site.features.clients.ActivationRacineService.DeclarationRacine;
import com.logicielpourtous.site.features.clients.ActivationRacineService.ResultatRacine;
import com.logicielpourtous.site.features.clients.CapaciteSociete;
import com.logicielpourtous.site.features.clients.CapaciteSocieteRepository;
import com.logicielpourtous.site.features.clients.SocieteGlobaleService;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Ecran admin {@code /intra/licence/societe-globale} (Maitre uniquement, role ADMIN Serveur) : designation de la
 * societe globale parmi les societes du registre, choisie par SIREN. Les regles sont dans
 * {@link SocieteGlobaleService}. Il permet aussi de declarer la societe du Maitre puis de l'activer comme racine des
 * partenaires, ou d'activer la societe globale deja designee ({@link ActivationRacineService}).
 */
@Controller
@RequestMapping("/intra/licence/societe-globale")
@PreAuthorize("hasRole('ADMIN_SERVEUR')")
public class SocieteGlobaleAdminController {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(SocieteGlobaleAdminController.class);

    private static final String PAGE = "redirect:/intra/licence/societe-globale";

    private final SocieteGlobaleService societeGlobaleService;
    private final SocieteIdentiteRepository registre;
    private final ServerRoleProperties serverRoleProperties;
    private final ActivationRacineService activationRacine;
    private final CapaciteSocieteRepository capacites;
    private final AppartenanceRepository appartenances;
    private final UserRepository users;

    /** Membre de la societe globale dans le tenant public, tel qu'affiche (nom et courriel, echappes par le gabarit). */
    public record MembreAffiche(String nom, String email) {
    }

    public SocieteGlobaleAdminController(SocieteGlobaleService societeGlobaleService,
                                         SocieteIdentiteRepository registre,
                                         ServerRoleProperties serverRoleProperties,
                                         ActivationRacineService activationRacine,
                                         CapaciteSocieteRepository capacites,
                                         AppartenanceRepository appartenances,
                                         UserRepository users) {
        this.activationRacine = activationRacine;
        this.capacites = capacites;
        this.appartenances = appartenances;
        this.users = users;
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
        boolean racine = false;
        if (actuelle != null) {
            racine = societeGlobaleService.estGlobaleEtPartenaire(actuelle.getId());
            model.addAttribute("capacites", capacites.findBySocieteId(actuelle.getId()).stream()
                    .map(CapaciteSociete::getCapacite).map(Enum::name).sorted().toList());
            model.addAttribute("tenantProprietaireId", actuelle.getProprietaireTenantId());
            if (!racine) {
                model.addAttribute("membresPublic", membresDuTenantPublic(actuelle.getId()));
            }
        }
        model.addAttribute("racineActive", racine);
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

    @PostMapping("/declarer")
    public String declarer(@RequestParam(required = false) String siren,
                           @RequestParam(required = false) String tva, RedirectAttributes ra) {
        requireMaster();
        try {
            messageIssue(activationRacine.declarerEtActiver(new DeclarationRacine(siren, tva)), ra);
        } catch (RuntimeException e) {
            // Message fixe : ni detail interne ni saisie reflechie (conflit d'unicite, concurrence, donnee invalide...).
            LOG.warn("Activation de la racine en échec", e);
            ra.addFlashAttribute("errorMessage", MESSAGE_ECHEC);
        }
        return PAGE;
    }

    @PostMapping("/activer")
    public String activer(RedirectAttributes ra) {
        requireMaster();
        try {
            messageIssue(activationRacine.activerRacineExistante(), ra);
        } catch (RuntimeException e) {
            LOG.warn("Activation de la racine en échec", e);
            ra.addFlashAttribute("errorMessage", MESSAGE_ECHEC);
        }
        return PAGE;
    }

    private static final String MESSAGE_ECHEC =
            "L'opération n'a pas pu aboutir ; actualisez la page et vérifiez l'état de la société globale.";

    private static void messageIssue(ResultatRacine r, RedirectAttributes ra) {
        switch (r.issue()) {
            case ACTIVEE -> ra.addFlashAttribute("successMessage",
                    "La société globale est désormais la racine des partenaires.");
            case DEJA_ACTIVE -> ra.addFlashAttribute("successMessage",
                    "La société globale était déjà la racine des partenaires.");
            default -> ra.addFlashAttribute("errorMessage",
                    "Opération refusée : vérifiez le SIREN et le numéro de TVA, et que la société est éligible "
                            + "(aucune autre société globale, ni client, ni partenaire existant).");
        }
    }

    /** Membres de la societe globale dans le tenant public : ils recevraient le perimetre partenaire de la racine. */
    private List<MembreAffiche> membresDuTenantPublic(Long societeId) {
        List<Long> ids = appartenances.findBySocieteIdOrderById(societeId).stream()
                .filter(a -> a.getTenant() != null && "public".equals(a.getTenant().getSchemaName()))
                .map(Appartenance::getUserId).distinct().toList();
        return users.findAllById(ids).stream()
                .map(u -> new MembreAffiche(u.getFullName(), u.getEmail())).toList();
    }

    private void requireMaster() {
        if (serverRoleProperties.getRole() != ServerRole.MASTER) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
