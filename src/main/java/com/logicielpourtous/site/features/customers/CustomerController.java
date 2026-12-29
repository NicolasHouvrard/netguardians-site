package com.logicielpourtous.site.features.customers;

import com.logicielpourtous.site.features.clients.AccesRefuseException;
import com.logicielpourtous.site.features.clients.FicheAcces;
import com.logicielpourtous.site.features.clients.DernierManagerException;
import com.logicielpourtous.site.features.portal.PortalUserService;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;


import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Controller
@RequestMapping("/intra/customers")
public class CustomerController {

    /** Compte que ces écrans ne gèrent pas (connexion unique seulement, ou compte hors portail). */
    private static final String ACTION_IMPOSSIBLE = "Action impossible pour ce compte.";
    private static final String DERNIER_GESTIONNAIRE =
            "Impossible : c'est le dernier gestionnaire de la société. Nommez d'abord un autre gestionnaire.";

    private final CustomerRepository        customerRepository;
    private final UserRepository            userRepository;
    private final PortalUserService         portalUserService;
    private final PasswordEncoder           passwordEncoder;
    private final ContactRepository         contactRepository;
    private final SiteRepository            siteRepository;
    private final FicheAcces                ficheAcces;
    private final SuppressionsClient        suppressions;
    private final ComptesDesContacts        comptes;

    public CustomerController(CustomerRepository customerRepository,
                              UserRepository userRepository,
                              PortalUserService portalUserService,
                              PasswordEncoder passwordEncoder,
                              ContactRepository contactRepository,
                              SiteRepository siteRepository,
                              FicheAcces ficheAcces,
                              SuppressionsClient suppressions,
                              ComptesDesContacts comptes) {
        this.customerRepository     = customerRepository;
        this.userRepository         = userRepository;
        this.portalUserService      = portalUserService;
        this.passwordEncoder        = passwordEncoder;
        this.contactRepository      = contactRepository;
        this.siteRepository         = siteRepository;
        this.ficheAcces             = ficheAcces;
        this.suppressions           = suppressions;
        this.comptes                = comptes;
    }

    /** Reserve a l'ADMIN : refus indiscernable de celui d'une fiche hors perimetre. */
    private void exigerAdmin() {
        if (!ficheAcces.estAdmin()) {
            throw new AccesRefuseException();
        }
    }

    /** Creation d'une fiche depuis l'ecran : fiche sans proprietaire, donc ADMIN du partenaire principal seul. */
    private void exigerAdminPrincipal() {
        if (!ficheAcces.estAdminPrincipal()) {
            throw new AccesRefuseException();
        }
    }

    /** Routes qui touchent aux comptes de connexion : acces a la fiche ET role ADMIN. */
    private void exigerGestionDesComptes(Long id) {
        exigerAdmin(); // avant la fiche : meme refus, sans tracer un acces qui n'aura pas lieu
        ficheAcces.exigerModification(id);
    }

    @GetMapping
    public String list(@RequestParam(required = false) String q, Model model) {
        // Perimetre et recherche se combinent en base : aucune fiche hors perimetre n'est jamais chargee.
        List<Customer> all = customerRepository.rechercherParmi(
                ficheAcces.fichesVisibles().toArray(Long[]::new), q != null ? q.trim() : "");

        model.addAttribute("customers", all);
        model.addAttribute("q", q != null ? q : "");
        model.addAttribute("peutCreerFiche", ficheAcces.estAdminPrincipal());
        return "intra/customers/list";
    }

    @GetMapping("/new")
    public String newForm(@RequestParam(required = false) String email, Model model) {
        exigerAdminPrincipal();
        model.addAttribute("prefillEmail", email);
        return "intra/customers/new";
    }

    @PostMapping
    public String create(@RequestParam String companyName,
                         @RequestParam(required = false) String contactName,
                         @RequestParam(required = false) String email,
                         @RequestParam(required = false) String phone,
                         @RequestParam(required = false) String website,
                         RedirectAttributes ra) {
        // La fiche creee ici n'a pas de proprietaire (ligne de registre absente) : creation reservee a l'ADMIN du
        // partenaire principal, seul a la voir ensuite.
        exigerAdminPrincipal();
        Customer c = new Customer();
        c.setCompanyName(companyName);
        c.setContactName(contactName);
        c.setEmail(email);
        c.setPhone(phone);
        c.setWebsite(website);
        c.setCustomer(true);
        customerRepository.save(c);
        ra.addFlashAttribute("successMessage", "Client « " + companyName + " » créé.");
        return "redirect:/intra/customers/" + c.getId();
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public String detail(@PathVariable Long id, Model model) {
        ficheAcces.exigerLecture(id);
        Customer customer = customerRepository.findById(id).orElseThrow(AccesRefuseException::new);

        customer.getContacts().size();
        customer.getSites().size();

        List<User> teamUsers = userRepository.findByCustomerId(id);
        Map<Long, User> userMap = new HashMap<>();
        Set<Long> gestionnaireUserIds = new HashSet<>();
        for (User u : teamUsers) {
            userMap.put(u.getId(), u);
            if (u.getRoles().stream().anyMatch(PortalUserService::estGestionnaire)) {
                gestionnaireUserIds.add(u.getId());
            }
        }

        model.addAttribute("customer",            customer);
        model.addAttribute("userMap",             userMap);
        model.addAttribute("gestionnaireUserIds", gestionnaireUserIds);
        model.addAttribute("fiscalZones",         Customer.FiscalZone.values());
        return "intra/customers/detail";
    }

    @PostMapping("/{id}")
    public String save(@PathVariable Long id,
                       @RequestParam String companyName,
                       @RequestParam(required = false) String contactName,
                       @RequestParam(required = false) String email,
                       @RequestParam(required = false) String phone,
                       @RequestParam(required = false) String address,
                       @RequestParam(required = false) Customer.FiscalZone fiscalZone,
                       @RequestParam(required = false) String vatNumber,
                       @RequestParam(required = false) String siren,
                       @RequestParam(required = false) String siret,
                       @RequestParam(required = false) String nafCode,
                       @RequestParam(required = false) String legalForm,
                       @RequestParam(required = false) String rcsCity,
                       RedirectAttributes ra) {
        ficheAcces.exigerModification(id);
        Customer customer = customerRepository.findById(id).orElseThrow(AccesRefuseException::new);
        customer.setCompanyName(companyName);
        customer.setContactName(contactName);
        customer.setEmail(email);
        customer.setPhone(phone);
        customer.setAddress(address);
        customer.setFiscalZone(fiscalZone != null ? fiscalZone : Customer.FiscalZone.FRANCE);
        customer.setVatNumber(vatNumber != null && vatNumber.isBlank() ? null : vatNumber);
        customer.setSiren(siren != null && siren.isBlank() ? null : siren);
        customer.setSiret(siret != null && siret.isBlank() ? null : siret);
        customer.setNafCode(nafCode != null && nafCode.isBlank() ? null : nafCode);
        customer.setLegalForm(legalForm != null && legalForm.isBlank() ? null : legalForm);
        customer.setRcsCity(rcsCity != null && rcsCity.isBlank() ? null : rcsCity);
        customerRepository.save(customer);
        ra.addFlashAttribute("successMessage", "Fiche mise à jour.");
        return "redirect:/intra/customers/" + id;
    }

    // ── Contacts (unified contacts + portal access) ───────────────────────

    @PostMapping("/{id}/contacts")
    public String addContact(@PathVariable Long id,
                             @RequestParam String firstName,
                             @RequestParam String lastName,
                             @RequestParam(required = false) String email,
                             @RequestParam(required = false) String phone,
                             @RequestParam(required = false) String position,
                             @RequestParam(required = false) String password,
                             @RequestParam(defaultValue = "CLIENT") String role,
                             RedirectAttributes ra) {
        boolean avecCompte = email != null && !email.isBlank() && password != null && !password.isBlank();
        if (avecCompte) {
            exigerAdmin();
        }
        ficheAcces.exigerModification(id);
        Customer customer = customerRepository.findById(id).orElseThrow(AccesRefuseException::new);
        Contact contact = new Contact();
        contact.setFirstName(firstName);
        contact.setLastName(lastName);
        contact.setEmail(email);
        contact.setPhone(phone);
        contact.setPosition(position);
        contact.setCustomer(customer);

        if (email != null && !email.isBlank() && password != null && !password.isBlank()) {
            if (userRepository.findByEmail(email).isPresent()) {
                ra.addFlashAttribute("warningMessage", email + " est déjà associé à un compte portail.");
            } else {
                PortalUserService.CreationResult result =
                        portalUserService.createExplicit(email, firstName + " " + lastName, password, id, role);
                contact.setUserId(result.user().getId());
                ra.addFlashAttribute("successMessage",
                        firstName + " " + lastName + " ajouté — accès portail créé. Mot de passe : " + password);
            }
        }
        if (!ra.getFlashAttributes().containsKey("successMessage")) {
            ra.addFlashAttribute("successMessage", firstName + " " + lastName + " ajouté.");
        }
        contactRepository.save(contact);
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/contacts/{cid}/create-access")
    public String createAccess(@PathVariable Long id, @PathVariable Long cid,
                               @RequestParam(defaultValue = "CLIENT") String role,
                               RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        Contact contact = contactRepository.findById(cid)
                .filter(c -> id.equals(c.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
        if (contact.getEmail() == null || contact.getEmail().isBlank()) {
            ra.addFlashAttribute("errorMessage", "Ce contact n'a pas d'email — impossible de créer un accès portail.");
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        if (userRepository.findByEmail(contact.getEmail()).isPresent()) {
            ra.addFlashAttribute("warningMessage", "Un compte portail existe déjà pour " + contact.getEmail());
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        String tempPwd = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        PortalUserService.CreationResult result =
                portalUserService.createExplicit(contact.getEmail(),
                        contact.getFirstName() + " " + contact.getLastName(), tempPwd, id, role);
        contact.setUserId(result.user().getId());
        contactRepository.save(contact);
        ra.addFlashAttribute("successMessage",
                "Accès portail créé pour " + contact.getFirstName() + ". Mot de passe provisoire : " + tempPwd);
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/contacts/{cid}/revoke-access")
    public String revokeAccess(@PathVariable Long id, @PathVariable Long cid, RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        Contact contact = contactRepository.findById(cid)
                .filter(c -> id.equals(c.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
        if (contact.getUserId() != null) {
            if (compteNonGerable(contact.getUserId(), id)) {
                ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
                return "redirect:/intra/customers/" + id + "#tab-contacts";
            }
            try {
                userRepository.findById(contact.getUserId()).ifPresent(portalUserService::supprimerCompte);
            } catch (DernierManagerException e) {
                ra.addFlashAttribute("errorMessage", DERNIER_GESTIONNAIRE);
                return "redirect:/intra/customers/" + id + "#tab-contacts";
            }
            contact.setUserId(null);
            contactRepository.save(contact);
        }
        ra.addFlashAttribute("successMessage", "Accès portail révoqué.");
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/contacts/{cid}/reset-password")
    public String resetPassword(@PathVariable Long id, @PathVariable Long cid,
                                @RequestParam(required = false) String password,
                                RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        Contact contact = contactRepository.findById(cid)
                .filter(c -> id.equals(c.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
        if (contact.getUserId() == null) {
            ra.addFlashAttribute("errorMessage", "Ce contact n'a pas d'accès portail.");
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        User user = userRepository.findById(contact.getUserId()).orElseThrow(AccesRefuseException::new);
        if (user.isSsoSeulement() || !comptes.gerable(user, id)) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        String newPwd = (password != null && !password.isBlank())
                ? password
                : UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        user.setPassword(passwordEncoder.encode(newPwd));
        user.setMustChangePassword(true);
        userRepository.save(user);
        ra.addFlashAttribute("successMessage",
                "Mot de passe réinitialisé pour " + contact.getFirstName() + ". Nouveau mot de passe : " + newPwd);
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/contacts/{cid}/promote")
    public String promoteContact(@PathVariable Long id, @PathVariable Long cid, RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        Contact contact = contactRepository.findById(cid)
                .filter(c -> id.equals(c.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
        User user = userRepository.findById(contact.getUserId()).orElseThrow(AccesRefuseException::new);
        if (!comptes.gerable(user, id)) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        try {
            portalUserService.promoteToGestionnaire(user);
        } catch (DernierManagerException e) {
            ra.addFlashAttribute("errorMessage", DERNIER_GESTIONNAIRE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        ra.addFlashAttribute("successMessage",
                contact.getFirstName() + " " + contact.getLastName() + " promu Gestionnaire.");
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/contacts/{cid}/demote")
    public String demoteContact(@PathVariable Long id, @PathVariable Long cid, RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        Contact contact = contactRepository.findById(cid)
                .filter(c -> id.equals(c.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
        User user = userRepository.findById(contact.getUserId()).orElseThrow(AccesRefuseException::new);
        if (!comptes.gerable(user, id)) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        try {
            portalUserService.demoteToClient(user);
        } catch (DernierManagerException e) {
            ra.addFlashAttribute("errorMessage", DERNIER_GESTIONNAIRE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        ra.addFlashAttribute("successMessage",
                contact.getFirstName() + " " + contact.getLastName() + " rétrogradé Utilisateur.");
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/contacts/{cid}/delete")
    public String deleteContact(@PathVariable Long id, @PathVariable Long cid, RedirectAttributes ra) {
        ficheAcces.exigerModification(id);
        Contact contact = contactRepository.findById(cid)
                .filter(c -> id.equals(c.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
        // Compte lie : ADMIN seulement (verifie par le service), compte et contact supprimes en une transaction.
        if (!suppressions.supprimerContact(contact.getId(), id, true)) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        ra.addFlashAttribute("successMessage", "Contact supprimé.");
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    // ── Équipe portail (legacy endpoints, kept for compatibility) ─────────

    @PostMapping("/{id}/team/add")
    public String addTeamMember(@PathVariable Long id,
                                @RequestParam String fullName,
                                @RequestParam String email,
                                @RequestParam String password,
                                @RequestParam(defaultValue = "CLIENT") String role,
                                RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        Customer customer = customerRepository.findById(id).orElseThrow(AccesRefuseException::new);
        if (userRepository.findByEmail(email).isPresent()) {
            ra.addFlashAttribute("errorMessage", "Cet email est déjà utilisé.");
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        PortalUserService.CreationResult result =
                portalUserService.createExplicit(email, fullName, password, id, role);
        String[] parts = fullName.trim().split(" ", 2);
        Contact contact = new Contact();
        contact.setFirstName(parts[0]);
        contact.setLastName(parts.length > 1 ? parts[1] : "");
        contact.setEmail(email);
        contact.setCustomer(customer);
        contact.setUserId(result.user().getId());
        contactRepository.save(contact);
        ra.addFlashAttribute("successMessage", fullName + " ajouté au portail et aux contacts.");
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/team/{userId}/promote")
    public String promoteTeamMember(@PathVariable Long id, @PathVariable Long userId, RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        User target = membreDeLEquipe(id, userId);
        if (!comptes.gerable(target, id)) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        try {
            portalUserService.promoteToGestionnaire(target);
        } catch (DernierManagerException e) {
            ra.addFlashAttribute("errorMessage", DERNIER_GESTIONNAIRE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        ra.addFlashAttribute("successMessage", target.getFullName() + " promu Gestionnaire.");
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/team/{userId}/demote")
    public String demoteTeamMember(@PathVariable Long id, @PathVariable Long userId, RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        User target = membreDeLEquipe(id, userId);
        if (!comptes.gerable(target, id)) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        try {
            portalUserService.demoteToClient(target);
        } catch (DernierManagerException e) {
            ra.addFlashAttribute("errorMessage", DERNIER_GESTIONNAIRE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        ra.addFlashAttribute("successMessage", target.getFullName() + " rétrogradé Client.");
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/team/{userId}/edit")
    public String editTeamMember(@PathVariable Long id, @PathVariable Long userId,
                                 @RequestParam String fullName, @RequestParam String email,
                                 @RequestParam(required = false) String password,
                                 @RequestParam(defaultValue = "CLIENT") String role,
                                 RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        User target = membreDeLEquipe(id, userId);
        if (!comptes.gerable(target, id)) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        if (target.isSsoSeulement()) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        target.setFullName(fullName);
        target.changerEmail(email);
        if (password != null && !password.isBlank()) {
            target.setPassword(passwordEncoder.encode(password));
            target.setMustChangePassword(true);
        }
        boolean isGestionnaire = target.getRoles().stream()
                .anyMatch(PortalUserService::estGestionnaire);
        if ("GESTIONNAIRE".equals(role) && !isGestionnaire) {
            try {
            portalUserService.promoteToGestionnaire(target);
        } catch (DernierManagerException e) {
            ra.addFlashAttribute("errorMessage", DERNIER_GESTIONNAIRE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        } else if ("CLIENT".equals(role) && isGestionnaire) {
            try {
            portalUserService.demoteToClient(target);
        } catch (DernierManagerException e) {
            ra.addFlashAttribute("errorMessage", DERNIER_GESTIONNAIRE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        } else {
            userRepository.save(target);
        }
        ra.addFlashAttribute("successMessage", fullName + " mis à jour.");
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    @PostMapping("/{id}/team/{userId}/delete")
    public String deleteTeamMember(@PathVariable Long id, @PathVariable Long userId, RedirectAttributes ra) {
        exigerGestionDesComptes(id);
        User target = membreDeLEquipe(id, userId);
        if (!comptes.gerable(target, id)) {
            ra.addFlashAttribute("errorMessage", ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        try {
            portalUserService.supprimerCompte(target);
        } catch (DernierManagerException e) {
            ra.addFlashAttribute("errorMessage", DERNIER_GESTIONNAIRE);
            return "redirect:/intra/customers/" + id + "#tab-contacts";
        }
        ra.addFlashAttribute("successMessage", target.getFullName() + " supprimé.");
        return "redirect:/intra/customers/" + id + "#tab-contacts";
    }

    /** Vrai si le compte lié existe et n'est pas gérable depuis la fiche client par l'utilisateur connecté. */
    private boolean compteNonGerable(Long userId, Long id) {
        return userRepository.findById(userId)
                .filter(u -> !comptes.gerable(u, id))
                .isPresent();
    }

    /** Compte de l'équipe de la fiche : rattaché à cette fiche et lié à l'un de ses contacts (schéma courant). */
    private User membreDeLEquipe(Long id, Long userId) {
        return userRepository.findById(userId)
                .filter(u -> id.equals(u.getCustomerId()))
                .filter(u -> contactRepository.existsByCustomerIdAndUserId(id, u.getId()))
                .orElseThrow(AccesRefuseException::new);
    }

    // ── Sites ─────────────────────────────────────────────────────────────

    @PostMapping("/{id}/sites")
    public String addSite(@PathVariable Long id,
                          @RequestParam String name,
                          @RequestParam(required = false) String address,
                          @RequestParam(required = false) String city,
                          @RequestParam(required = false) String zipCode,
                          RedirectAttributes ra) {
        ficheAcces.exigerModification(id);
        Customer customer = customerRepository.findById(id).orElseThrow(AccesRefuseException::new);
        Site site = new Site();
        site.setName(name);
        site.setAddress(address);
        site.setCity(city);
        site.setZipCode(zipCode);
        site.setCustomer(customer);
        siteRepository.save(site);
        ra.addFlashAttribute("successMessage", "Site « " + name + " » ajouté.");
        return "redirect:/intra/customers/" + id + "#tab-sites";
    }

    @PostMapping("/{id}/sites/{sid}/delete")
    public String deleteSite(@PathVariable Long id, @PathVariable Long sid, RedirectAttributes ra) {
        ficheAcces.exigerModification(id);
        siteRepository.findById(sid)
                .filter(s -> id.equals(s.getCustomer().getId()))
                .orElseThrow(AccesRefuseException::new);
        // Supprimer un site supprime ses contacts : ceux qui ont un compte ne partent qu'avec leur compte, par l'ADMIN.
        if (!suppressions.supprimerSite(sid, id, true)) {
            ra.addFlashAttribute("errorMessage", ComptesDesContacts.ACTION_IMPOSSIBLE);
            return "redirect:/intra/customers/" + id + "#tab-sites";
        }
        ra.addFlashAttribute("successMessage", "Site supprimé.");
        return "redirect:/intra/customers/" + id + "#tab-sites";
    }
}
