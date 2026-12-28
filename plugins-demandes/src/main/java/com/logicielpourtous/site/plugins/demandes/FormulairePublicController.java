package com.logicielpourtous.site.plugins.demandes;

import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationWeb;
import com.logicielpourtous.site.sdk.WidgetPublic;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;

/**
 * Formulaire de demande PUBLIC du plugin (widget {@code pub.1} du manifeste), servi sous {@code /pub/demandes} par la
 * passerelle du noyau : requêtes ANONYMES, sans session ni tenant.
 *
 * <p>Règles de sécurité :
 * <ul>
 * <li>Aucune identité n'est lue : ce contrôleur ne dépend que du {@link DemandeService}, qui rattache la demande au
 * partenaire principal du serveur, sans client.</li>
 * <li>Le jeton d'envoi ({@code _jeton}) et le champ piège ({@code site_web}) sont contrôlés par le noyau AVANT ce
 * contrôleur : ils ne sont jamais lus ici. Le noyau fournit aussi {@code jetonPublic} et {@code urlEnvoiPublic} au
 * modèle de toute vue rendue, y compris après un envoi (le formulaire réaffiché reçoit donc un jeton neuf).</li>
 * <li>La saisie n'est réaffichée que par {@code th:value} / {@code th:text} (échappés) ; les messages d'erreur sont les
 * textes NEUTRES du service, jamais une valeur saisie.</li>
 * <li>Toutes les réponses d'un envoi traité sont en 200 (htmx ne remplace pas une réponse 4xx). La réponse ne dépend pas
 * de l'existence d'un compte pour le courriel saisi (aucun rapprochement) ; aucun courriel n'est envoyé. Toute autre
 * exception est volontairement laissée au noyau, qui répond 503 sans détail.</li>
 * </ul>
 */
@Controller
@WidgetPublic
public class FormulairePublicController {

	private static final String V = "plugins/demandes/";

	private final DemandeService service;

	public FormulairePublicController(DemandeService service) {
		this.service = service;
	}

	@GetMapping("/formulaire")
	public ModelAndView afficher() {
		return formulaire(null, Map.of());
	}

	@PostMapping("/envoyer")
	public ModelAndView envoyer(@RequestParam(name = "nom", required = false) String nom,
			@RequestParam(name = "courriel", required = false) String courriel,
			@RequestParam(name = "telephone", required = false) String telephone,
			@RequestParam(name = "type", required = false) String type,
			@RequestParam(name = "titre", required = false) String titre,
			@RequestParam(name = "message", required = false) String message) {
		Map<String, String> saisie = new LinkedHashMap<>();
		saisie.put("nom", nom);
		saisie.put("courriel", courriel);
		saisie.put("telephone", telephone);
		saisie.put("type", type);
		saisie.put("titre", titre);
		saisie.put("message", message);
		// Borne du formulaire public (le service accepte jusqu'à la taille d'une description) : rien n'est créé.
		if (message != null && message.length() > DemandeService.MESSAGE_MAX) {
			return formulaire("Message trop long.", saisie);
		}
		try {
			String reference = service.creerDepuisWeb(new CreationWeb(nom, courriel, telephone, type, titre, message));
			ModelAndView mav = new ModelAndView(V + "formulaire-merci");
			mav.addObject("reference", reference);
			return mav;
		}
		catch (DonneeInvalide e) {
			return formulaire(e.getMessage(), saisie);
		}
		catch (ServiceIndisponible e) {
			return new ModelAndView(V + "formulaire-indisponible");
		}
	}

	private static ModelAndView formulaire(String erreur, Map<String, String> saisie) {
		ModelAndView mav = new ModelAndView(V + "formulaire");
		mav.addObject("erreur", erreur);
		mav.addObject("saisie", saisie);
		List<Map<String, String>> types = new ArrayList<>();
		for (TypeDemande t : TypeDemande.values()) {
			types.add(Map.of("code", t.name(), "libelle", LibellesDemandes.type(t.name())));
		}
		mav.addObject("types", types);
		return mav;
	}

}
