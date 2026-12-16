package com.logicielpourtous.site.features.role;

import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.user.UserRepository;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/intra/roles")
public class IntraRoleController {

    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final ServerRoleProperties serverRoleProperties;

    public IntraRoleController(RoleRepository roleRepository,
                               UserRepository userRepository,
                               ServerRoleProperties serverRoleProperties) {
        this.roleRepository = roleRepository;
        this.userRepository = userRepository;
        this.serverRoleProperties = serverRoleProperties;
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("esnRoles",    roleRepository.findByTypeOrderByLabel("ESN"));
        model.addAttribute("clientRoles", roleRepository.findByTypeOrderByLabel("CLIENT"));
        return "intra/roles/list";
    }

    @PostMapping
    public String create(@RequestParam String name,
                         @RequestParam String label,
                         @RequestParam String type,
                         RedirectAttributes ra) {
        String normalized = name.toUpperCase().trim();
        if (!normalized.startsWith("ROLE_")) normalized = "ROLE_" + normalized;

        if (AdminServeur.designe(normalized) || roleRepository.findByName(normalized).isPresent()) {
            ra.addFlashAttribute("errorMessage", "Le rôle « " + normalized + " » existe déjà.");
            return "redirect:/intra/roles";
        }
        roleRepository.save(new Role(normalized, label.trim(), type));
        ra.addFlashAttribute("successMessage", "Rôle « " + label + " » créé.");
        return "redirect:/intra/roles";
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable Long id, Authentication auth, RedirectAttributes ra) {
        roleRepository.findById(id).ifPresent(role -> {
            if (AdminServeur.designe(role.getName())
                    && !AdminServeur.peutGerer(auth.getAuthorities(), serverRoleProperties.getRole())) {
                ra.addFlashAttribute("errorMessage", "Ce rôle ne peut pas être supprimé ici.");
                return;
            }
            long users = userRepository.countByRolesContaining(role);
            if (users > 0) {
                ra.addFlashAttribute("errorMessage",
                        "Impossible : rôle utilisé par " + users + " utilisateur(s).");
            } else {
                roleRepository.delete(role);
                ra.addFlashAttribute("successMessage", "Rôle supprimé.");
            }
        });
        return "redirect:/intra/roles";
    }
}
