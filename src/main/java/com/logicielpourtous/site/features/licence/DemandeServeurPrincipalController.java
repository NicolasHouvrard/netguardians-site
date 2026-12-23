package com.logicielpourtous.site.features.licence;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.logicielpourtous.site.features.clients.FicheAcces;

/**
 * Action « demander un nouveau serveur » du partenaire principal ({@code /intra/licence/nouveau-serveur}) : transmet un
 * simple signal au Maitre (SIREN, raison sociale, e-mail, motif). Reservee a l'administrateur du partenaire principal ou au porteur du role dedie dans la societe principale
 * (403 pour tout autre compte) ; le serveur demandeur est celui de la cle de licence, jamais un champ du formulaire.
 */
@Controller
@RequestMapping("/intra/licence/nouveau-serveur")
@PreAuthorize("hasAnyRole('ADMIN', 'GESTIONNAIRE_PRINCIPAL')")
public class DemandeServeurPrincipalController {

    private static final String PAGE = "redirect:/intra/licence/nouveau-serveur";

    private final FicheAcces ficheAcces;
    private final ObjectProvider<LicenceClient> licenceClient;

    public DemandeServeurPrincipalController(FicheAcces ficheAcces, ObjectProvider<LicenceClient> licenceClient) {
        this.ficheAcces = ficheAcces;
        this.licenceClient = licenceClient;
    }

    @GetMapping
    public String page() {
        exigerPrincipal();
        return "feature/licence/nouveau-serveur";
    }

    @PostMapping
    public String demander(@RequestParam(required = false) String siren,
                           @RequestParam(required = false) String raisonSociale,
                           @RequestParam(required = false) String email,
                           @RequestParam(required = false) String motif, RedirectAttributes ra) {
        exigerPrincipal();
        // Le navigateur envoie les sauts de ligne en CR LF (2 caracteres) alors que sa limite les compte pour 1.
        String motifNormalise = motif == null ? null : motif.replace("\r\n", "\n");
        DemandeServeurValidation.Demande demande = DemandeServeurValidation.valider(siren, raisonSociale, email,
                motifNormalise);
        if (demande == null) {
            // Saisie conservee pour le formulaire (affichee avec th:value / th:text, donc echappee).
            java.util.Map<String, String> saisie = new java.util.HashMap<>();
            saisie.put("siren", siren);
            saisie.put("raisonSociale", raisonSociale);
            saisie.put("email", email);
            saisie.put("motif", motif);
            ra.addFlashAttribute("saisie", saisie);
            ra.addFlashAttribute("errorMessage", "Demande invalide : vérifiez le SIREN (9 chiffres), la raison sociale "
                    + "(255 caractères au plus), l'e-mail et le motif (1000 caractères au plus).");
            return PAGE;
        }
        LicenceClient client = licenceClient.getIfAvailable();
        if (client == null) {
            ra.addFlashAttribute("errorMessage", "Ce serveur n'est pas relié à un Maître : demande impossible.");
            return PAGE;
        }
        switch (client.envoyerDemandeServeur(demande.siren(), demande.raisonSociale(), demande.email(), demande.motif())) {
            case ENVOYEE -> ra.addFlashAttribute("successMessage",
                    "Demande transmise au Maître, qui créera le serveur après examen.");
            case LIMITE_ATTEINTE -> ra.addFlashAttribute("errorMessage",
                    "Trop de demandes en attente de traitement : patientez avant d'en déposer une autre.");
            case REFUSEE -> ra.addFlashAttribute("errorMessage", "Le Maître a refusé cette demande.");
            case CLE_NON_ACCEPTEE -> ra.addFlashAttribute("errorMessage",
                    "Ce serveur n'est plus reconnu par le Maître (clé de licence refusée) : contactez l'administrateur du Maître.");
            case INDISPONIBLE -> ra.addFlashAttribute("errorMessage",
                    "Le Maître est injoignable pour le moment : réessayez plus tard.");
        }
        return PAGE;
    }

    private void exigerPrincipal() {
        try {
            if (ficheAcces.peutGererEcransPrincipal()) {
                return;
            }
        } catch (RuntimeException e) {
            // Identite indisponible : meme refus.
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
