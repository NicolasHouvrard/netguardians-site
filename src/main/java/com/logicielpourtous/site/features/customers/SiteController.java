package com.logicielpourtous.site.features.customers;

import com.logicielpourtous.site.features.clients.AccesRefuseException;
import com.logicielpourtous.site.features.clients.FicheAcces;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletResponse;

@Controller
@RequestMapping("/intra/customers/{customerId}/sites")
public class SiteController {

    private final SiteRepository siteRepository;
    private final CustomerRepository customerRepository;

    private final FicheAcces ficheAcces;
    private final ContactRepository contactRepository;
    private final ComptesDesContacts comptes;

    public SiteController(SiteRepository siteRepository, CustomerRepository customerRepository,
                          FicheAcces ficheAcces, ContactRepository contactRepository, ComptesDesContacts comptes) {
        this.contactRepository = contactRepository;
        this.comptes = comptes;
        this.siteRepository = siteRepository;
        this.customerRepository = customerRepository;
        this.ficheAcces = ficheAcces;
    }

    /** Champs saisis dans les formulaires de site ; l'identifiant, la fiche et les contacts sont fixés ici. */
    @InitBinder("site")
    void champsDuFormulaire(WebDataBinder binder) {
        binder.setAllowedFields("name", "address", "city", "zipCode", "country", "active");
    }

    private Customer ficheDe(Long customerId) {
        return customerRepository.findById(customerId).orElseThrow(AccesRefuseException::new);
    }

    /** Site de cette fiche client ; tout autre identifiant est refusé (même refus qu'une fiche hors périmètre). */
    private Site siteDeLaFiche(Long customerId, Long siteId) {
        return siteRepository.findById(siteId)
                .filter(s -> s.getCustomer() != null && customerId.equals(s.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
    }

    // -------------------------------------------------------
    // Quick-add depuis une modale (formulaire demande)
    // -------------------------------------------------------

    @GetMapping("/quick-form")
    public String quickForm(@PathVariable Long customerId, Model model) {
        ficheAcces.exigerLecture(customerId);
        ficheDe(customerId);
        model.addAttribute("site", new Site());
        model.addAttribute("customerId", customerId);
        return "feature/customers/sites/_quick-form :: form";
    }

    @PostMapping("/quick-save")
    public String quickSave(@PathVariable Long customerId,
                            @ModelAttribute Site site,
                            Model model,
                            HttpServletResponse response) {
        ficheAcces.exigerModification(customerId);
        Customer customer = ficheDe(customerId);
        site.setCustomer(customer);
        siteRepository.save(site);

        String trigger = String.format(
            "{\"siteAdded\":{\"id\":%d,\"name\":\"%s\"}}",
            site.getId(),
            site.getName() != null ? site.getName().replace("\"", "\\\"") : ""
        );
        response.setHeader("HX-Trigger-After-Settle", trigger);

        model.addAttribute("site", site);
        return "feature/customers/sites/_quick-form :: new-option";
    }

    // Formulaire nouveau site — retourne un fragment HTMX dans la modale
    @GetMapping("/new")
    public String newForm(@PathVariable Long customerId, Model model) {
        ficheAcces.exigerLecture(customerId);
        ficheDe(customerId);
        model.addAttribute("site", new Site());
        model.addAttribute("customerId", customerId);
        return "feature/customers/sites/form :: form";
    }

    // Formulaire édition — retourne un fragment HTMX dans la modale
    @GetMapping("/edit/{id}")
    public String edit(@PathVariable Long customerId,
                       @PathVariable Long id,
                       Model model) {
        ficheAcces.exigerLecture(customerId);
        ficheDe(customerId);
        Site site = siteDeLaFiche(customerId, id);
        model.addAttribute("site", site);
        model.addAttribute("customerId", customerId);
        return "feature/customers/sites/form :: form";
    }

    // Sauvegarde (création ou modification) — retourne le fragment liste mis à jour
    @PostMapping("/save")
    public String save(@PathVariable Long customerId,
                       @RequestParam(name = "id", required = false) Long idSite,
                       @ModelAttribute Site site,
                       Model model,
                       @RequestHeader(value = "HX-Request", required = false) String hxRequest) {
        ficheAcces.exigerModification(customerId);
        Customer customer = ficheDe(customerId);
        Long idSaisi = idSite;
        if (idSaisi != null) {
            // Site existant : celui de cette fiche seulement, dont seuls les champs du formulaire changent.
            Site existant = siteDeLaFiche(customerId, idSaisi);
            existant.setName(site.getName());
            existant.setAddress(site.getAddress());
            existant.setCity(site.getCity());
            existant.setZipCode(site.getZipCode());
            existant.setCountry(site.getCountry());
            existant.setActive(site.isActive());
            site = existant;
        }
        site.setCustomer(customer);
        siteRepository.save(site);

        // Recharge le customer pour avoir la liste sites à jour
        customer = ficheDe(customerId);
        model.addAttribute("customer", customer);

        if (hxRequest != null) {
            return "feature/customers/sites/_fragments :: sites-list";
        }
        return "redirect:/intra/customers/edit/" + customerId;
    }

    // Suppression — retourne le fragment liste mis à jour
    @DeleteMapping("/delete/{id}")
    public String delete(@PathVariable Long customerId,
                         @PathVariable Long id,
                         Model model) {
        ficheAcces.exigerModification(customerId);
        ficheDe(customerId);
        Site site = siteDeLaFiche(customerId, id);
        // Supprimer un site supprime ses contacts : ceux qui ont un compte ne partent qu'avec leur compte, par l'ADMIN.
        if (!comptes.supprimerLesComptes(contactRepository.findBySiteId(id), customerId)) {
            throw new AccesRefuseException();
        }
        siteRepository.delete(site);
        // Ecrit la suppression avant de recharger la fiche et sa liste de sites.
        siteRepository.flush();
        Customer customer = ficheDe(customerId);
        model.addAttribute("customer", customer);
        return "feature/customers/sites/_fragments :: sites-list";
    }
}
