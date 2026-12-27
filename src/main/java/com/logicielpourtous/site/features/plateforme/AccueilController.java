package com.logicielpourtous.site.features.plateforme;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

import com.logicielpourtous.site.features.commun.HtmxRequetes;
import com.logicielpourtous.site.features.commun.PageAccueilCompte;
import org.springframework.web.servlet.view.RedirectView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

	private static final Logger log = LoggerFactory.getLogger(AccueilController.class);

	private final PageAccueilCompte pageAccueil;

	public AccueilController(PageAccueilCompte pageAccueil) {
		this.pageAccueil = pageAccueil;
	}

	@GetMapping("/accueil")
	public Object accueil(@RequestParam(name = "q", defaultValue = "") String q,
			@RequestParam(name = "espace", required = false) String espace, HttpServletRequest requete,
			@ModelAttribute(name = "apps", binding = false) Apps apps, Model model) {
		// Seule la valeur exacte « client » filtre ; toute autre valeur est ignorée et n'est jamais renvoyée.
		boolean espaceClient = "client".equals(espace);
		// Le drapeau de connexion est toujours consommé, redirection ou non : il ne vaut que pour la première visite.
		boolean apresConnexion = consommerDrapeauConnexion(requete);
		String adresse = adresseChoisie();
		if (apresConnexion && q.isEmpty() && espace == null && !HtmxRequetes.fragmentSeulement(requete)
				&& adresseAutorisee(adresse, apps)) {
			// RedirectView sans expansion : « redirect: » traiterait {…} comme une variable d'URI (500).
			RedirectView vue = new RedirectView(adresse, true, false, false);
			vue.setExpandUriTemplateVariables(false);
			vue.setStatusCode(org.springframework.http.HttpStatus.FOUND);
			return vue;
		}
		remplirGrille(model, apps, q, espaceClient, adresse);
		if (HtmxRequetes.fragmentSeulement(requete)) {
			return "socle/accueil :: grille";
		}
		String titre = espaceClient ? "Mon espace client" : "Accueil";
		model.addAttribute("titre", titre);
		model.addAttribute("moduleActif", titre);
		return "socle/accueil";
	}

	/** Lit puis retire le drapeau « juste après la connexion » ; la session n'est jamais créée ici. */
	private static boolean consommerDrapeauConnexion(HttpServletRequest requete) {
		HttpSession session = requete.getSession(false);
		if (session == null) {
			return false;
		}
		try {
			boolean pose = Boolean.TRUE.equals(session.getAttribute(PageAccueilCompte.DRAPEAU_APRES_CONNEXION));
			session.removeAttribute(PageAccueilCompte.DRAPEAU_APRES_CONNEXION);
			return pose;
		}
		catch (IllegalStateException e) {
			// Session invalidée entre-temps : pas de redirection.
			return false;
		}
	}

	/** Vrai si l'adresse est celle d'une tuile visible et de forme sûre ; toute erreur donne faux (grille). */
	private static boolean adresseAutorisee(String adresse, Apps apps) {
		try {
			return PageAccueilController.adresseAutorisee(adresse, apps);
		}
		catch (RuntimeException e) {
			log.warn("Accueil : validation de la page d'accueil choisie en échec", e);
			return false;
		}
	}

	/** Adresse choisie par le compte ; {@code null} si rien n'est choisi ou si la lecture échoue (jamais d'erreur). */
	private String adresseChoisie() {
		try {
			return pageAccueil.pageDuCompteCourant();
		}
		catch (RuntimeException e) {
			log.warn("Accueil : lecture de la page d'accueil choisie en échec", e);
			return null;
		}
	}

	/**
	 * Renseigne le modèle de la grille (partagé avec {@link PageAccueilController}) : tuiles filtrées par la recherche,
	 * espace, recherche et adresse choisie ({@code pageAccueil}, nulle si aucune).
	 */
	static void remplirGrille(Model model, Apps apps, String q, boolean espaceClient, String pageAccueil) {
		String motif = normaliser(q);
		List<TuileApp> grille = (espaceClient ? apps.tuilesClient() : apps.tuiles()).stream()
				.filter(t -> motif.isEmpty() || normaliser(t.libelle()).contains(motif)).toList();
		model.addAttribute("tuilesGrille", grille);
		model.addAttribute("q", q);
		model.addAttribute("espaceClient", espaceClient);
		model.addAttribute("pageAccueil", pageAccueil);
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
