package com.logicielpourtous.site.features.customers;

import com.logicielpourtous.site.features.clients.AccesRefuseException;
import com.logicielpourtous.site.features.clients.FicheAcces;
import com.logicielpourtous.site.features.portal.PortalUserService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.servlet.http.HttpServletResponse;

import java.util.List;
import java.util.Optional;

@Controller
public class ContactController {

    private final ContactRepository contactRepository;
    private final CustomerRepository customerRepository;
    private final SiteRepository siteRepository;
    private final PortalUserService portalUserService;
    private final FicheAcces ficheAcces;
    private final ComptesDesContacts comptes;
    private final SuppressionsClient suppressions;

    public ContactController(ContactRepository contactRepository,
                             CustomerRepository customerRepository,
                             SiteRepository siteRepository,
                             PortalUserService portalUserService,
                             FicheAcces ficheAcces,
                             ComptesDesContacts comptes,
                             SuppressionsClient suppressions) {
        this.contactRepository  = contactRepository;
        this.customerRepository = customerRepository;
        this.siteRepository     = siteRepository;
        this.portalUserService  = portalUserService;
        this.ficheAcces         = ficheAcces;
        this.comptes            = comptes;
        this.suppressions       = suppressions;
    }

    /** Champs saisis dans les formulaires de contact ; le client, le site et le compte lié sont fixés ici. */
    @InitBinder("contact")
    void champsDuFormulaire(WebDataBinder binder) {
        binder.setAllowedFields("firstName", "lastName", "email", "phone", "position");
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
     * champs du formulaire changent. Un contact existant qui a un compte suit les mêmes garde-fous que la route
     * {@code /update} ; retourne {@code null} (message d'erreur posé) s'ils refusent.
     */
    private Contact contactDuFormulaire(Long customerId, Long id, Contact saisi, RedirectAttributes redirectAttributes) {
        if (id == null) return saisi;
        Contact existant = contactDeLaFiche(customerId, id);
        String email = saisi.getEmail() != null && !saisi.getEmail().isBlank() ? saisi.getEmail() : null;
        Optional<String> refus = comptes.refusDeModification(existant, customerId, email, true);
        if (refus.isPresent()) {
            redirectAttributes.addFlashAttribute("errorMessage", refus.get());
            return null;
        }
        existant.setFirstName(saisi.getFirstName());
        existant.setLastName(saisi.getLastName());
        existant.setEmail(saisi.getEmail());
        existant.setPhone(saisi.getPhone());
        existant.setPosition(saisi.getPosition());
        comptes.propagerAuCompte(existant, email);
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
        if (!suppressions.supprimerContact(contact.getId(), customerId, true)) {
            redirectAttributes.addFlashAttribute("errorMessage", ComptesDesContacts.ACTION_IMPOSSIBLE);
            return false;
        }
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
        Site site = siteFacultatifDeLaFiche(customerId, selectedSiteId);
        Contact contact = contactDuFormulaire(customerId, id, saisi, redirectAttributes);
        if (contact == null) {
            return "redirect:/intra/customers/edit/" + customerId + "#contacts-pane";
        }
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
        String cleanEmail = email != null && !email.isBlank() ? email : null;
        Optional<String> refus = comptes.refusDeModification(contact, customerId, cleanEmail, true);
        if (refus.isPresent()) {
            redirectAttributes.addFlashAttribute("errorMessage", refus.get());
            return "redirect:/intra/customers/" + customerId;
        }
        contact.setFirstName(firstName);
        contact.setLastName(lastName);
        contact.setEmail(cleanEmail);
        contact.setPhone(phone != null && !phone.isBlank() ? phone : null);
        contact.setPosition(position != null && !position.isBlank() ? position : null);
        contact.setSite(site);
        comptes.propagerAuCompte(contact, cleanEmail);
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
        Contact contact = contactDuFormulaire(customerId, id, saisi, redirectAttributes);
        if (contact == null) {
            return "redirect:/intra/customers/" + customerId + "/sites/" + targetSiteId + "/contacts";
        }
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
