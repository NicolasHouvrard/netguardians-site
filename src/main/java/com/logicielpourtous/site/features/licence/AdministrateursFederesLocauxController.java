package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs.StatutCompte;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;

/**
 * Ecran en lecture seule « Administrateurs federes » d'un serveur enrole : les comptes que la synchronisation depuis le
 * Maitre a crees ou promus, avec leur etat actuel. Aucune action : la liste se modifie sur le Maitre. Reserve a
 * {@code ROLE_ADMIN}.
 */
@Controller
@RequestMapping("/admin/administrateurs-federes")
@PreAuthorize("hasRole('ADMIN')")
public class AdministrateursFederesLocauxController {

    /** Une ligne de l'ecran. */
    public record Ligne(String email, boolean compteExiste, boolean actif, boolean administrateur,
                        boolean ssoSeulement, boolean compteCreeParSynchro, boolean desactiveParSynchro,
                        Instant ajouteA) {
    }

    private final AdministrateurFedereLocalRepository repository;
    private final ComptesAdministrateurs comptes;
    private final ServerRoleProperties serverRole;

    public AdministrateursFederesLocauxController(AdministrateurFedereLocalRepository repository,
                                                  ComptesAdministrateurs comptes, ServerRoleProperties serverRole) {
        this.repository = repository;
        this.comptes = comptes;
        this.serverRole = serverRole;
    }

    @GetMapping
    public String afficher(Model model) {
        List<Ligne> lignes = repository.findAll().stream()
                .sorted(Comparator.comparing(AdministrateurFedereLocal::getEmail))
                .map(this::ligne)
                .toList();
        model.addAttribute("lignes", lignes);
        model.addAttribute("estMaitre", serverRole.getRole() == ServerRole.MASTER);
        model.addAttribute("titre", "Administrateurs fédérés");
        model.addAttribute("fil", List.of(Map.of("libelle", "Administration", "url", "/accueil"),
                Map.of("libelle", "Administrateurs fédérés")));
        return "admin/administrateurs-federes";
    }

    private Ligne ligne(AdministrateurFedereLocal l) {
        Optional<StatutCompte> statut = l.getUserId() != null ? comptes.trouverParId(l.getUserId())
                : Optional.empty();
        if (statut.isEmpty()) {
            try {
                statut = comptes.trouver(l.getEmail());
            }
            catch (IllegalStateException e) {
                statut = Optional.empty();
            }
        }
        return statut
                .map(s -> new Ligne(s.email(), true, s.actif(), s.administrateur(), s.ssoSeulement(),
                        l.isCompteCreeParSynchro(), l.isDesactiveParSynchro(), l.getAjouteA()))
                .orElseGet(() -> new Ligne(l.getEmail(), false, false, false, false, l.isCompteCreeParSynchro(),
                        l.isDesactiveParSynchro(), l.getAjouteA()));
    }
}
