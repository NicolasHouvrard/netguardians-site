package com.logicielpourtous.site.features.plateforme;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

import com.logicielpourtous.site.features.commun.HtmxRequetes;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

import com.logicielpourtous.site.features.plateforme.AppsAdvice.Apps;
import com.logicielpourtous.site.features.plateforme.AppsAdvice.TuileApp;

/**
 * Accueil à tuiles ({@code /accueil}) : les applications que l'utilisateur courant peut ouvrir. Réservé aux utilisateurs
 * authentifiés par la chaîne de sécurité (règle explicite). Les tuiles viennent de {@link AppsAdvice} : celles du socle,
 * filtrées par rôle, plus celles des plugins ({@link NavigationService}, qui applique les droits) quand la plateforme
 * est active ; une erreur de lecture donne l'écran sans application, jamais une erreur serveur. Toujours présent, même
 * sans plateforme : c'est l'entrée de l'intranet et de l'espace client après la connexion.
 */
@Controller
public class AccueilController {

	@GetMapping("/accueil")
	public String accueil(@RequestParam(name = "q", defaultValue = "") String q,
			@RequestParam(name = "espace", required = false) String espace, HttpServletRequest requete,
			@ModelAttribute(name = "apps", binding = false) Apps apps, Model model) {
		String motif = normaliser(q);
		// Seule la valeur exacte « client » filtre ; toute autre valeur est ignorée et n'est jamais renvoyée.
		boolean espaceClient = "client".equals(espace);
		List<TuileApp> grille = (espaceClient ? apps.tuilesClient() : apps.tuiles()).stream()
				.filter(t -> motif.isEmpty() || normaliser(t.libelle()).contains(motif)).toList();
		model.addAttribute("tuilesGrille", grille);
		model.addAttribute("q", q);
		model.addAttribute("espaceClient", espaceClient);
		if (HtmxRequetes.fragmentSeulement(requete)) {
			return "socle/accueil :: grille";
		}
		String titre = espaceClient ? "Mon espace client" : "Accueil";
		model.addAttribute("titre", titre);
		model.addAttribute("moduleActif", titre);
		return "socle/accueil";
	}

	/** Minuscules sans accents ni espaces de bord, pour comparer sans tenir compte de la casse ni des accents. */
	static String normaliser(String texte) {
		if (texte == null) {
			return "";
		}
		return Normalizer.normalize(texte.trim(), Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
				.toLowerCase(Locale.ROOT);
	}

}
