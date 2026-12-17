package com.logicielpourtous.site.features.licence;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import com.logicielpourtous.site.features.clients.AccesRefuseException;
import com.logicielpourtous.site.features.clients.FicheAcces;
import com.logicielpourtous.site.features.clients.PartenaireReferentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.CustomerRepository;

/**
 * Ecran I-4 : gestion administrative du registre local des {@link SecondaryServer} (serveurs
 * enroles aupres de CETTE instance), sinon gerable seulement via du SQL manuel. Reservé au role
 * {@code ROLE_ADMIN} (meme garde que les autres ecrans {@code intra} administratifs du depot), MAIS
 * — contrairement a {@link CompteLicenceAdminController} (reserve au role {@code app.role=MASTER})
 * — l'ecran {@code /serveurs} est disponible quel que soit le role de CETTE instance : un {@code
 * PARTNER} gere lui aussi SES propres {@code SecondaryServer} (ses {@code CLIENT} enroles),
 * exactement comme un {@code MASTER} le fait pour ses {@code PARTNER}/{@code CLIENT}. Seule la
 * generation de jeton d'installation (bouton par {@code Customer}) est reservee aux instances
 * {@code PARTNER} (voir {@link #genererJeton}). L'ancien ecran des conflits de synchronisation a
 * ete retire (reduction au socle, vague 0).
 */
@Controller
@RequestMapping("/intra/licence")
@PreAuthorize("hasRole('ADMIN')")
public class GestionServeursController {

    /**
     * Duree de validite d'un code d'enrolement genere MANUELLEMENT par un admin sur cet ecran : plus
     * longue que les 15 min de {@code LicenceEnrolementController#DUREE_CODE_ENROLEMENT} (echange
     * immediat par un flux automatique) car ce code est transmis hors-perimetre — l'admin le
     * communique a qui installe le serveur secondaire — avant d'etre consomme via le {@code POST
     * /api/sync/enroll} deja existant ; meme raisonnement que {@code
     * LicenceEnrolementController#DUREE_VALIDITE_JETON}.
     */
    private static final Duration DUREE_CODE_MANUEL = Duration.ofDays(7);

    private final SecondaryServerRepository secondaryServerRepository;
    private final CustomerRepository customerRepository;
    private final ServerRoleProperties serverRoleProperties;
    private final Optional<LicenceClient> licenceClient;
    private final PartenaireReferentService partenaireReferent;


    private final FicheAcces ficheAcces;

    /** Reglages du serveur : reserves a l'ADMIN du partenaire principal ; tout autre appelant recoit un 404. */
    @ModelAttribute
    void reserverALAdminPrincipal(HttpServletRequest requete) {
        if (!ficheAcces.estAdminPrincipal() && !ecranAvertissementPourAdmin(requete)) {
            throw new AccesRefuseException();
        }
    }

    /**
     * Quand le partenaire principal recu du Maitre n'est pas resolu, aucun ADMIN rattache a une societe n'est
     * principal : l'ecran (lecture seule) reste ouvert a tout ADMIN pour qu'il y voie l'avertissement, sans rien
     * d'autre que cet avertissement.
     */
    private boolean ecranAvertissementPourAdmin(HttpServletRequest requete) {
        return "GET".equals(requete.getMethod()) && requete.getRequestURI().endsWith("/serveurs")
                && ficheAcces.estAdmin() && partenaireReferent.sirenAttenduNonResolu().isPresent();
    }

    @ExceptionHandler(AccesRefuseException.class)
    void refuse(HttpServletResponse response) throws java.io.IOException {
        response.sendError(HttpServletResponse.SC_NOT_FOUND);
    }

    public GestionServeursController(SecondaryServerRepository secondaryServerRepository,
                                     CustomerRepository customerRepository,
                                     ServerRoleProperties serverRoleProperties,
                                     Optional<LicenceClient> licenceClient,
                                     FicheAcces ficheAcces,
                                     PartenaireReferentService partenaireReferent) {
        this.ficheAcces = ficheAcces;
        this.partenaireReferent = partenaireReferent;
        this.secondaryServerRepository = secondaryServerRepository;
        this.customerRepository = customerRepository;
        this.serverRoleProperties = serverRoleProperties;
        this.licenceClient = licenceClient;
    }

    // ── Ecran /intra/licence/serveurs ─────────────────────────────────────────

    @GetMapping("/serveurs")
    public String serveurs(Model model) {
        boolean principal = ficheAcces.estAdminPrincipal();
        model.addAttribute("serveurs", principal ? secondaryServerRepository.findAll() : java.util.List.of());
        model.addAttribute("customers", principal ? customerRepository.findCustomers() : java.util.List.of());
        model.addAttribute("estPartner", serverRoleProperties.getRole() == ServerRole.PARTNER);
        model.addAttribute("partenairePrincipalNonResolu", partenaireReferent.sirenAttenduNonResolu().orElse(null));
        return "feature/licence/serveurs";
    }

    /**
     * Cree un {@link SecondaryServer} (aucun autre mecanisme ne le fait aujourd'hui pour cette
     * entite — contrairement a {@link LicenceServeur}, elle n'a pas d'auto-enrolement) ET lui genere
     * immediatement un code d'enrolement, en un seul envoi de formulaire : c'est exactement ce que le
     * SQL manuel faisait (INSERT + code), remplace ici par cet ecran.
     */
    @PostMapping("/serveurs")
    public String creerServeur(@RequestParam String nom,
                               @RequestParam ServerRole role,
                               @RequestParam(required = false) Long customerId,
                               RedirectAttributes ra) {
        if (role != ServerRole.CLIENT && role != ServerRole.PARTNER) {
            ra.addFlashAttribute("errorMessage", "Rôle invalide : un serveur secondaire est CLIENT ou PARTNER.");
            return "redirect:/intra/licence/serveurs";
        }
        if (customerId != null && customerRepository.findById(customerId).isEmpty()) {
            ra.addFlashAttribute("errorMessage", "Client introuvable : aucun serveur créé.");
            return "redirect:/intra/licence/serveurs";
        }
        SecondaryServer serveur = new SecondaryServer();
        serveur.setNom(nom);
        serveur.setRole(role);
        serveur.setCustomerId(customerId);
        String code = genererCodeManuel(serveur);
        secondaryServerRepository.save(serveur);
        ra.addFlashAttribute("successMessage",
                "Serveur créé. Code d'enrôlement à transmettre (POST /api/sync/enroll) : " + code);
        return "redirect:/intra/licence/serveurs";
    }

    @PostMapping("/serveurs/{id}/revoquer")
    public String revoquerServeur(@PathVariable Long id, RedirectAttributes ra) {
        SecondaryServer serveur = secondaryServerRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        serveur.setStatut(SecondaryServer.SecondaryServerStatut.REVOQUE);
        secondaryServerRepository.save(serveur);
        ra.addFlashAttribute("successMessage", "Serveur révoqué.");
        return "redirect:/intra/licence/serveurs";
    }

    /**
     * Code a usage unique, haute entropie : {@link UUID#randomUUID()} directement — pas de classe
     * partagee dediee pour ce seul besoin (ni {@code SyncApiKeys} ni {@code LicenceCles}, qui portent
     * chacun une semantique de module distincte ; en creer une 3e pour une simple chaine aleatoire
     * serait une indirection sans valeur ici).
     */
    private String genererCodeManuel(SecondaryServer serveur) {
        String code = UUID.randomUUID().toString();
        serveur.setEnrollmentCode(code);
        serveur.setEnrollmentCodeExpiresAt(Instant.now().plus(DUREE_CODE_MANUEL));
        return code;
    }

    // ── Generation de jeton d'installation CLIENT (instances PARTNER uniquement) ──

    /**
     * Appelle le maitre ({@link LicenceClient#genererJeton}) pour obtenir un jeton d'installation
     * pour {@code customerId}. Reservee aux instances {@code PARTNER} (404 sinon, meme choix que
     * {@link CompteLicenceAdminController#requireMaster}).
     *
     * <p><b>Validation du {@code customerId}</b> : l'ecran entier est reserve a l'ADMIN du partenaire principal
     * (voir {@code reserverALAdminPrincipal}). On verifie que le {@code Customer} existe et est actif AVANT d'appeler
     * le maitre : un id invalide ou perime ne doit pas generer un jeton inutilisable (le maitre ne valide pas
     * l'existence du client).
     */
    @PostMapping("/serveurs/jetons")
    public String genererJeton(@RequestParam Long customerId, RedirectAttributes ra) {
        if (serverRoleProperties.getRole() != ServerRole.PARTNER) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (licenceClient.isEmpty()) {
            ra.addFlashAttribute("errorMessage",
                    "Génération de jeton indisponible : app.licence.master-url non configurée.");
            return "redirect:/intra/licence/serveurs";
        }
        Customer customer = customerRepository.findById(customerId).filter(Customer::isActive).orElse(null);
        if (customer == null) {
            ra.addFlashAttribute("errorMessage", "Client introuvable ou inactif.");
            return "redirect:/intra/licence/serveurs";
        }
        try {
            LicenceClient.JetonGenere jeton = licenceClient.get().genererJeton(customerId);
            ra.addFlashAttribute("successMessage", "Jeton d'installation pour " + customer.getCompanyName()
                    + " : " + jeton.jeton() + " (expire le " + jeton.expireA() + ")");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("errorMessage", "Échec de la génération du jeton : " + e.getMessage());
        }
        return "redirect:/intra/licence/serveurs";
    }

}
