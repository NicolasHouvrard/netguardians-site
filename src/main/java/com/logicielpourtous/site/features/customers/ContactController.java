package com.logicielpourtous.site.features.customers;

import com.logicielpourtous.site.features.clients.AccesRefuseException;
import com.logicielpourtous.site.features.clients.FicheAcces;
import com.logicielpourtous.site.features.portal.PortalUserService;
import com.logicielpourtous.site.features.user.UserRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.servlet.http.HttpServletResponse;

@Controller
public class ContactController {

    private final ContactRepository contactRepository;
    private final CustomerRepository customerRepository;
    private final SiteRepository siteRepository;
    private final PortalUserService portalUserService;
    private final UserRepository userRepository;
    private final FicheAcces ficheAcces;

    public ContactController(ContactRepository contactRepository,
                             CustomerRepository customerRepository,
                             SiteRepository siteRepository,
                             PortalUserService portalUserService,
                             UserRepository userRepository,
                             FicheAcces ficheAcces) {
        this.contactRepository  = contactRepository;
        this.customerRepository = customerRepository;
        this.siteRepository     = siteRepository;
        this.portalUserService  = portalUserService;
        this.userRepository     = userRepository;
        this.ficheAcces         = ficheAcces;
    }

    /** Champs saisis dans les formulaires de contact ; le client, le site et le compte lié sont fixés ici. */
    @InitBinder("contact")
    void champsDuFormulaire(WebDataBinder binder) {
        binder.setAllowedFields("firstName", "lastName", "email", "phone", "position");
    }

    /** Reserve a l'ADMIN : refus indiscernable de celui d'une fiche hors perimetre. */
    private void exigerAdmin() {
        if (!ficheAcces.estAdmin()) {
            throw new AccesRefuseException();
        }
    }

    private Customer ficheDe(Long customerId) {
        return customerRepository.findById(customerId).orElseThrow(AccesRefuseException::new);
    }

    /** Contact de cette fiche client ; tout autre identifiant est refusé (même refus qu'une fiche hors périmètre). */
    private Contact contactDeLaFiche(Long customerId, Long contactId) {
        return contactRepository.findById(contactId)
                .filter(c -> c.getCustomer() != null && customerId.equals(c.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
    }

    /** Site de cette fiche client ; tout autre identifiant est refusé. */
    private Site siteDeLaFiche(Long customerId, Long siteId) {
        return siteRepository.findById(siteId)
                .filter(s -> s.getCustomer() != null && customerId.equals(s.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
    }

    /** Site de rattachement facultatif : absent, ou site de cette fiche. */
    private Site siteFacultatifDeLaFiche(Long customerId, Long siteId) {
        return siteId == null ? null : siteDeLaFiche(customerId, siteId);
    }

    /**
     * Contact à enregistrer : le contact saisi s'il est nouveau, sinon le contact existant de ce client, dont seuls les
     * champs du formulaire changent.
     */
    private Contact contactDuFormulaire(Long customerId, Long id, Contact saisi) {
        if (id == null) return saisi;
        Contact existant = contactDeLaFiche(customerId, id);
        existant.setFirstName(saisi.getFirstName());
        existant.setLastName(saisi.getLastName());
        existant.setEmail(saisi.getEmail());
        existant.setPhone(saisi.getPhone());
        existant.setPosition(saisi.getPosition());
        return existant;
    }

    /** Crée le compte portail du contact s'il n'en a pas : opération sur les comptes de connexion, ADMIN seulement. */
    private void creerCompteSiAdmin(Contact contact, Long customerId, boolean esnAccess,
                                    RedirectAttributes redirectAttributes) {
        if (contact.getUserId() != null || !ficheAcces.estAdmin()) {
            return;
        }
        String[] roles = esnAccess
                ? new String[]{"CLIENT", "ROLE_USER"}
                : new String[]{"CLIENT"};
        portalUserService.createForContact(contact, customerId, roles).ifPresent(r -> {
            contact.setUserId(r.user().getId());
            contactRepository.save(contact);
            String msg = "Compte portail créé pour " + contact.getEmail()
                    + " — mot de passe temporaire : " + r.tempPassword();
            if (esnAccess) msg += " (accès ESN activé)";
            redirectAttributes.addFlashAttribute("successMessage", msg);
        });
    }

    /** Supprime le contact ; s'il a un compte de connexion, le compte part avec lui : ADMIN seulement. */
    private boolean supprimerContact(Contact contact, Long customerId, RedirectAttributes redirectAttributes) {
        if (contact.getUserId() != null) {
            exigerAdmin();
            if (userRepository.findById(contact.getUserId())
                    .filter(u -> !portalUserService.gerableDepuisLesEcransClients(u, customerId)).isPresent()) {
                redirectAttributes.addFlashAttribute("errorMessage", "Action impossible pour ce compte.");
                return false;
            }
            userRepository.findById(contact.getUserId()).ifPresent(userRepository::delete);
        }
        contactRepository.delete(contact);
        return true;
    }

    // -------------------------------------------------------
    // Contacts depuis l'onglet "Contacts" de la fiche client
    // -------------------------------------------------------

    @GetMapping("/intra/customers/{customerId}/contacts/add")
    public String showAddForm(@PathVariable Long customerId, Model model) {
        ficheAcces.exigerLecture(customerId);
        Customer customer = ficheDe(customerId);
        Contact contact = new Contact();
        contact.setCustomer(customer);
        model.addAttribute("contact", contact);
        model.addAttribute("customer", customer);
        model.addAttribute("customerSites", siteRepository.findByCustomerId(customerId));
        return "feature/contacts/form";
    }

    @PostMapping("/intra/customers/{customerId}/contacts/save")
    public String save(@PathVariable Long customerId,
                       @RequestParam(required = false) Long selectedSiteId,
                       @RequestParam(defaultValue = "false") boolean esnAccess,
                       @RequestParam(name = "id", required = false) Long id,
                       @ModelAttribute("contact") Contact saisi,
                       RedirectAttributes redirectAttributes) {
        ficheAcces.exigerModification(customerId);
        Customer customer = ficheDe(customerId);
        Contact contact = contactDuFormulaire(customerId, id, saisi);
        Site site = siteFacultatifDeLaFiche(customerId, selectedSiteId);
        contact.setCustomer(customer);
        contact.setSite(site);
        contactRepository.save(contact);
        creerCompteSiAdmin(contact, customerId, esnAccess, redirectAttributes);
        return "redirect:/intra/customers/edit/" + customerId + "#contacts-pane";
    }

    @PostMapping("/intra/customers/{customerId}/contacts/{contactId}/update")
    public String updateContact(@PathVariable Long customerId,
                                @PathVariable Long contactId,
                                @RequestParam String firstName,
                                @RequestParam String lastName,
                                @RequestParam(required = false) String email,
                                @RequestParam(required = false) String phone,
                                @RequestParam(required = false) String position,
                                @RequestParam(required = false) Long selectedSiteId,
                                RedirectAttributes redirectAttributes) {
        ficheAcces.exigerModification(customerId);
        Contact contact = contactDeLaFiche(customerId, contactId);
        Site site = siteFacultatifDeLaFiche(customerId, selectedSiteId);
        if (contact.getUserId() != null) {
            // Modifier un contact qui a un compte modifie le compte (nom, adresse de connexion) : ADMIN seulement.
            exigerAdmin();
        }
        if (contact.getUserId() != null && userRepository.findById(contact.getUserId())
                .filter(u -> !portalUserService.gerableDepuisLesEcransClients(u, customerId)).isPresent()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Action impossible pour ce compte.");
            return "redirect:/intra/customers/" + customerId;
        }
        String cleanEmail = email != null && !email.isBlank() ? email : null;
        if (contact.getUserId() != null && userRepository.findById(contact.getUserId())
                .filter(u -> u.changementEmailInterdit(cleanEmail)).isPresent()) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "L'adresse de ce compte est gérée par la connexion unique et ne peut pas être changée ici.");
            return "redirect:/intra/customers/" + customerId;
        }
        contact.setFirstName(firstName);
        contact.setLastName(lastName);
        contact.setEmail(cleanEmail);
        contact.setPhone(phone != null && !phone.isBlank() ? phone : null);
        contact.setPosition(position != null && !position.isBlank() ? position : null);
        contact.setSite(site);
        if (contact.getUserId() != null) {
            userRepository.findById(contact.getUserId()).ifPresent(u -> {
                u.setFullName(firstName + " " + lastName);
                if (cleanEmail != null) u.changerEmail(cleanEmail);
                userRepository.save(u);
            });
        }
        contactRepository.save(contact);
        redirectAttributes.addFlashAttribute("successMessage", firstName + " " + lastName + " mis à jour.");
        return "redirect:/intra/customers/" + customerId;
    }

    @GetMapping("/intra/customers/{customerId}/contacts/edit/{contactId}")
    public String showEditForm(@PathVariable Long customerId,
                               @PathVariable Long contactId,
                               Model model) {
        ficheAcces.exigerLecture(customerId);
        Customer customer = ficheDe(customerId);
        Contact contact = contactDeLaFiche(customerId, contactId);
        model.addAttribute("contact", contact);
        model.addAttribute("customer", customer);
        model.addAttribute("customerSites", siteRepository.findByCustomerId(customerId));
        return "feature/contacts/form";
    }

    // -------------------------------------------------------
    // Quick-add depuis une modale (formulaire demande)
    // -------------------------------------------------------

    @GetMapping("/intra/customers/{customerId}/contacts/quick-form")
    public String quickForm(@PathVariable Long customerId, Model model) {
        ficheAcces.exigerLecture(customerId);
        ficheDe(customerId);
        model.addAttribute("customerId", customerId);
        model.addAttribute("customerSites", siteRepository.findByCustomerId(customerId));
        return "feature/customers/contacts/_quick-form :: form";
    }

    @PostMapping("/intra/customers/{customerId}/contacts/quick-save")
    public String quickSave(@PathVariable Long customerId,
                            @RequestParam(required = false) Long selectedSiteId,
                            @ModelAttribute Contact contact,
                            Model model,
                            HttpServletResponse response) {
        ficheAcces.exigerModification(customerId);
        Customer customer = ficheDe(customerId);
        Site site = siteFacultatifDeLaFiche(customerId, selectedSiteId);
        contact.setCustomer(customer);
        if (site != null) {
            contact.setSite(site);
        }
        contactRepository.save(contact);

        // HX-Trigger-After-Settle : le JS s'exécute APRÈS que le OOB swap a posé l'option dans le DOM
        String trigger = String.format(
            "{\"contactAdded\":{\"id\":%d,\"name\":\"%s\",\"position\":\"%s\",\"email\":\"%s\",\"phone\":\"%s\",\"siteId\":%s,\"siteName\":\"%s\"}}",
            contact.getId(),
            escape(contact.getFirstName() + " " + contact.getLastName()),
            escape(contact.getPosition()),
            escape(contact.getEmail()),
            escape(contact.getPhone()),
            contact.getSite() != null ? contact.getSite().getId() : "null",
            contact.getSite() != null ? escape(contact.getSite().getName()) : ""
        );
        response.setHeader("HX-Trigger-After-Settle", trigger);

        model.addAttribute("contact", contact);
        return "feature/customers/contacts/_quick-form :: new-option";
    }

    private String escape(String s) {
        return s != null ? s.replace("\"", "\\\"") : "";
    }

    @PostMapping("/intra/customers/{customerId}/contacts/delete/{contactId}")
    public String delete(@PathVariable Long customerId,
                         @PathVariable Long contactId,
                         RedirectAttributes redirectAttributes) {
        ficheAcces.exigerModification(customerId);
        Contact contact = contactDeLaFiche(customerId, contactId);
        if (supprimerContact(contact, customerId, redirectAttributes)) {
            redirectAttributes.addFlashAttribute("message", "Contact supprimé avec succès !");
        }
        return "redirect:/intra/customers/edit/" + customerId + "#contacts-pane";
    }

    // -------------------------------------------------------
    // Contacts rattachés à un site spécifique
    // -------------------------------------------------------

    @GetMapping("/intra/customers/{customerId}/sites/{siteId}/contacts")
    public String listSiteContacts(@PathVariable Long customerId,
                                   @PathVariable Long siteId,
                                   Model model) {
        ficheAcces.exigerLecture(customerId);
        Customer customer = ficheDe(customerId);
        Site site = siteRepository.findByIdWithContacts(siteId)
                .filter(s -> s.getCustomer() != null && customerId.equals(s.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
        model.addAttribute("customer", customer);
        model.addAttribute("site", site);
        return "feature/customers/sites/contacts";
    }

    @GetMapping("/intra/customers/{customerId}/sites/{siteId}/contacts/new")
    public String newSiteContactForm(@PathVariable Long customerId,
                                     @PathVariable Long siteId,
                                     Model model) {
        ficheAcces.exigerLecture(customerId);
        Customer customer = ficheDe(customerId);
        Site site = siteDeLaFiche(customerId, siteId);
        Contact contact = new Contact();
        contact.setCustomer(customer);
        contact.setSite(site);
        model.addAttribute("contact", contact);
        model.addAttribute("customer", customer);
        model.addAttribute("site", site);
        model.addAttribute("customerSites", siteRepository.findByCustomerId(customerId));
        return "feature/customers/sites/contact-form";
    }

    @PostMapping("/intra/customers/{customerId}/sites/{siteId}/contacts/save")
    public String saveSiteContact(@PathVariable Long customerId,
                                  @PathVariable Long siteId,
                                  @RequestParam(required = false) Long selectedSiteId,
                                  @RequestParam(defaultValue = "false") boolean esnAccess,
                                  @RequestParam(name = "id", required = false) Long id,
                                  @ModelAttribute("contact") Contact saisi,
                                  RedirectAttributes redirectAttributes) {
        ficheAcces.exigerModification(customerId);
        Customer customer = ficheDe(customerId);
        siteDeLaFiche(customerId, siteId);
        Long targetSiteId = (selectedSiteId != null) ? selectedSiteId : siteId;
        Site site = siteDeLaFiche(customerId, targetSiteId);
        Contact contact = contactDuFormulaire(customerId, id, saisi);
        contact.setCustomer(customer);
        contact.setSite(site);
        contactRepository.save(contact);
        creerCompteSiAdmin(contact, customerId, esnAccess, redirectAttributes);
        return "redirect:/intra/customers/" + customerId + "/sites/" + targetSiteId + "/contacts";
    }

    @GetMapping("/intra/customers/{customerId}/sites/{siteId}/contacts/edit/{contactId}")
    public String editSiteContactForm(@PathVariable Long customerId,
                                      @PathVariable Long siteId,
                                      @PathVariable Long contactId,
                                      Model model) {
        ficheAcces.exigerLecture(customerId);
        Customer customer = ficheDe(customerId);
        Site site = siteDeLaFiche(customerId, siteId);
        Contact contact = contactDeLaFiche(customerId, contactId);
        model.addAttribute("contact", contact);
        model.addAttribute("customer", customer);
        model.addAttribute("site", site);
        model.addAttribute("customerSites", siteRepository.findByCustomerId(customerId));
        return "feature/customers/sites/contact-form";
    }

    @PostMapping("/intra/customers/{customerId}/sites/{siteId}/contacts/delete/{contactId}")
    public String deleteSiteContact(@PathVariable Long customerId,
                                    @PathVariable Long siteId,
                                    @PathVariable Long contactId,
                                    RedirectAttributes redirectAttributes) {
        ficheAcces.exigerModification(customerId);
        siteDeLaFiche(customerId, siteId);
        Contact contact = contactDeLaFiche(customerId, contactId);
        if (supprimerContact(contact, customerId, redirectAttributes)) {
            redirectAttributes.addFlashAttribute("message", "Contact supprimé.");
        }
        return "redirect:/intra/customers/" + customerId + "/sites/" + siteId + "/contacts";
    }
}
