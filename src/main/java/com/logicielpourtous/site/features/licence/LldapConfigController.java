package com.logicielpourtous.site.features.licence;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.commun.SurMaitre;
import com.logicielpourtous.site.features.licence.ConfigurationLldap.ReglagesEnBase;
import com.logicielpourtous.site.features.licence.ConfigurationLldap.ReglagesModifies;
import com.logicielpourtous.site.features.role.AdminServeur;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Ecran « Annuaire (lldap) » du Maitre : adresse, identifiant de service et mot de passe de service, enregistres en
 * base et appliques sans redemarrage ; test de connexion. Le mot de passe est en ECRITURE SEULE : il n'est jamais
 * affiche, ni pre-rempli, ni mis en attribut flash, ni journalise. Ecriture reservee au role ADMIN Serveur ; la page
 * n'existe pas hors Maitre.
 */
@Controller
@Conditional(SurMaitre.class)
@RequestMapping("/admin/lldap-config")
class LldapConfigController {

    private static final Logger LOG = LoggerFactory.getLogger(LldapConfigController.class);
    private static final String VUE = "admin/lldap-config";
    private static final String PAGE = "redirect:/admin/lldap-config";

    private final ConfigurationLldap configuration;
    private final AnnuaireLldap annuaire;
    private final ServerRoleProperties serverRole;

    LldapConfigController(ConfigurationLldap configuration, AnnuaireLldap annuaire, ServerRoleProperties serverRole) {
        this.configuration = configuration;
        this.annuaire = annuaire;
        this.serverRole = serverRole;
    }

    @GetMapping
    public String index(Authentication auth, Model model, HttpServletResponse reponse) {
        exigerDroitEcriture(auth);
        interdireCache(reponse);
        ReglagesEnBase base = configuration.lireReglagesEnBase();
        return afficher(model, base.url(), base.utilisateur(), base, null);
    }

    @PostMapping("/reglages")
    public String enregistrer(@RequestParam(required = false) String url,
                              @RequestParam(required = false) String utilisateur,
                              @RequestParam(required = false) String nouveauMotDePasse,
                              Authentication auth, Model model, HttpServletResponse reponse, RedirectAttributes flash) {
        exigerDroitEcriture(auth);
        ReglagesModifies saisie = new ReglagesModifies(rogne(url), rogne(utilisateur), nouveauMotDePasse);
        ReglagesEnBase avant = configuration.lireReglagesEnBase();

        List<String> champs = new ArrayList<>();
        if (saisie.url() != null && !saisie.url().equals(avant.url())) {
            champs.add("url");
        }
        if (saisie.utilisateur() != null && !saisie.utilisateur().equals(avant.utilisateur())) {
            champs.add("utilisateur");
        }
        if (nouveauMotDePasse != null && !nouveauMotDePasse.isBlank()) {
            champs.add("motDePasse");
        }
        if (champs.isEmpty()) {
            flash.addFlashAttribute("message", "Aucune modification.");
            return PAGE;
        }
        try {
            configuration.enregistrer(saisie, auteur(auth));
        } catch (IllegalArgumentException e) {
            // Message fixe de la validation (jamais une valeur saisie) ; le mot de passe saisi n'est pas reaffiche.
            LOG.info("lldap : reglages refuses pour {}", auteur(auth));
            interdireCache(reponse);
            return afficher(model, nn(saisie.url()), nn(saisie.utilisateur()), avant, e.getMessage());
        }
        LOG.info("lldap : reglages modifies par {} (champs : {})", auteur(auth), String.join(", ", champs));
        flash.addFlashAttribute("message", "Réglages enregistrés : ils sont appliqués sans redémarrage.");
        return PAGE;
    }

    @PostMapping("/effacer-mot-de-passe")
    public String effacerMotDePasse(Authentication auth, RedirectAttributes flash) {
        exigerDroitEcriture(auth);
        boolean environnementReprend = configuration.effacerMotDePasse(auteur(auth));
        LOG.info("lldap : mot de passe de service efface par {}", auteur(auth));
        flash.addFlashAttribute("message", environnementReprend
                ? "Mot de passe de service effacé de la base : celui de l'environnement est de nouveau utilisé."
                : "Mot de passe de service effacé : l'annuaire n'est plus configuré.");
        return PAGE;
    }

    @PostMapping("/tester")
    public String tester(Authentication auth, RedirectAttributes flash) {
        exigerDroitEcriture(auth);
        ResultatTest r = annuaire.tester();
        String message = switch (r) {
            case OK -> "Connexion à l'annuaire réussie.";
            case IDENTIFIANTS_REFUSES -> "L'annuaire est joignable mais refuse l'identifiant ou le mot de passe de service.";
            case INJOIGNABLE -> "L'annuaire est injoignable ou a répondu de façon inattendue.";
            case NON_CONFIGURE -> "L'annuaire n'est pas configuré : adresse, identifiant et mot de passe de service sont nécessaires.";
        };
        flash.addFlashAttribute(r == ResultatTest.OK ? "message" : "erreurGlobale", message);
        return PAGE;
    }

    private String afficher(Model model, String url, String utilisateur, ReglagesEnBase base,
            String erreur) {
        model.addAttribute("url", url);
        model.addAttribute("utilisateur", utilisateur);
        model.addAttribute("etat", configuration.etatEffectif());
        model.addAttribute("modifiePar", base.modifiePar());
        if (erreur != null) {
            model.addAttribute("erreurGlobale", erreur);
        }
        return VUE;
    }

    /** Lecture et ecriture : Maitre ET role ADMIN Serveur (jamais un simple ROLE_ADMIN, meme si la condition tombait). */
    private void exigerDroitEcriture(Authentication auth) {
        if (auth == null || serverRole.getRole() != ServerRole.MASTER || !AdminServeur.detient(auth.getAuthorities())) {
            throw new AccessDeniedException("Reglages reserves au role ADMIN Serveur");
        }
    }

    private static void interdireCache(HttpServletResponse reponse) {
        reponse.setHeader("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate");
        reponse.setHeader("Pragma", "no-cache");
        reponse.setHeader("Expires", "0");
    }

    private static String auteur(Authentication auth) {
        String nom = auth == null ? "inconnu" : auth.getName();
        return nom == null ? "inconnu" : nom.replaceAll("[\\r\\n\\t]", "_");
    }

    private static String rogne(String v) {
        return v == null ? null : v.trim();
    }

    private static String nn(String v) {
        return v == null ? "" : v;
    }
}
