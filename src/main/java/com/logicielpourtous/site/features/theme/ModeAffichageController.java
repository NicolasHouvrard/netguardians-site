package com.logicielpourtous.site.features.theme;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ModeAffichageCompte;

/**
 * Enregistre le mode d'affichage choisi par la personne connectee. L'identite vient de la session, jamais de la
 * requete ; la route est sous {@code /mon-compte/**} (authentification et jeton CSRF exiges par la chaine web).
 */
@Controller
public class ModeAffichageController {

    private final ModeAffichageCompte compte;

    public ModeAffichageController(ModeAffichageCompte compte) {
        this.compte = compte;
    }

    @PostMapping("/mon-compte/mode")
    public ResponseEntity<Void> enregistrer(@AuthenticationPrincipal CustomUserDetails principal,
            @RequestParam(name = "valeur", required = false) String valeur) {
        if (principal == null || principal.getUserId() == null) {
            return ResponseEntity.status(403).build();
        }
        if (valeur == null || !ModeAffichageCompte.VALEURS.contains(valeur)) {
            return ResponseEntity.badRequest().build();
        }
        compte.enregistrer(principal.getUserId(), valeur);
        return ResponseEntity.noContent().build();
    }
}
