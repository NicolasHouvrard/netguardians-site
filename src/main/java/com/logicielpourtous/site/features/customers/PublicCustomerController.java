package com.logicielpourtous.site.features.customers;


import com.logicielpourtous.site.features.clients.AccesRefuseException;
import com.logicielpourtous.site.features.clients.FicheAcces;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import jakarta.validation.Valid;

@Controller
@RequestMapping("/intra/customers")
public class PublicCustomerController {

    private final CustomerRepository       customerRepository;
    private final SiteRepository           siteRepository;
    private final FicheAcces               ficheAcces;
    private final ContactRepository        contactRepository;
    private final ComptesDesContacts       comptes;

    public PublicCustomerController(CustomerRepository customerRepository,
                                    SiteRepository siteRepository,
                                    FicheAcces ficheAcces,
                                    ContactRepository contactRepository,
                                    ComptesDesContacts comptes) {
        this.ficheAcces           = ficheAcces;
        this.contactRepository    = contactRepository;
        this.comptes              = comptes;
        this.customerRepository   = customerRepository;
        this.siteRepository       = siteRepository;
    }

    /** Seuls les champs de la fiche sont liés par le formulaire, pas ses contacts, sites ni demandes. */
    @InitBinder("customer")
    void champsDeLaFiche(WebDataBinder binder) {
        binder.setDisallowedFields("contacts*", "sites*", "requests*", "subscriptions*");
    }

    @GetMapping("/add")
    public String addForm(Model model) {
        reserverALAdmin();
        model.addAttribute("customer", new Customer());
        return "feature/customers/form";
    }

    @PostMapping("/save")
    public String save(@Valid @ModelAttribute("customer") Customer customer,
                       BindingResult result,
                       RedirectAttributes redirectAttributes) {

        if (customer.getId() == null) {
            reserverALAdmin(); // fiche creee sans proprietaire : ADMIN du partenaire principal seulement
        } else {
            ficheAcces.exigerModification(customer.getId());
        }
        if (result.hasErrors()) {
            return "feature/customers/form";
        }

        boolean isNew = customer.getId() == null;

        // Fiche existante : seuls les champs du formulaire changent ; contacts et sites (cascade, orphanRemoval)
        // ne sont jamais touches.
        if (!isNew) {
            Customer existante = customerRepository.findById(customer.getId()).orElseThrow(AccesRefuseException::new);
            existante.setCompanyName(customer.getCompanyName());
            existante.setContactName(customer.getContactName());
            existante.setEmail(customer.getEmail());
            existante.setPhone(customer.getPhone());
            existante.setAddress(customer.getAddress());
            existante.setActive(customer.isActive());
            customer = existante;
        }

        try {
            customerRepository.save(customer);

            // Création automatique du site "Siège" pour tout nouveau client
            if (isNew) {
                Site siege = new Site();
                siege.setName("Siège");
                siege.setCustomer(customer);
                siteRepository.save(siege);
                redirectAttributes.addFlashAttribute("successMessage",
                        "Client créé avec un site « Siège » par défaut.");
                return "redirect:/intra/customers/" + customer.getId();
            }

            redirectAttributes.addFlashAttribute("successMessage", "Fiche client mise à jour.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("errorMessage", "Erreur : " + e.getMessage());
        }

        return "redirect:/intra/customers";
    }

    @GetMapping("/edit/{id}")
    public String editForm(@PathVariable Long id) {
        return "redirect:/intra/customers/" + id;
    }

    @PostMapping("/delete/{id}")
    public String delete(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        ficheAcces.exigerModification(id);
        // Supprimer une fiche supprime ses contacts : ceux qui ont un compte ne partent qu'avec leur compte, par l'ADMIN.
        if (!comptes.supprimerLesComptes(contactRepository.findByCustomerId(id), id)) {
            throw new AccesRefuseException();
        }
        customerRepository.deleteById(id);
        redirectAttributes.addFlashAttribute("message", "Client supprimé.");
        return "redirect:/intra/customers";
    }

    private void reserverALAdmin() {
        if (!ficheAcces.estAdminPrincipal()) {
            throw new AccesRefuseException();
        }
    }
}
