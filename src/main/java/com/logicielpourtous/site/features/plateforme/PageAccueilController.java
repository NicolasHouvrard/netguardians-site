package com.logicielpourtous.site.features.plateforme;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.logicielpourtous.site.features.commun.PageAccueilCompte;
import com.logicielpourtous.site.features.plateforme.AppsAdvice.Apps;
import com.logicielpourtous.site.features.plateforme.AppsAdvice.TuileApp;
import com.logicielpourtous.site.sdk.IdentiteContrat;

/**
 * Enregistre la tuile choisie par la personne connectée comme sa page d'accueil. L'identité vient de la session, jamais
 * de la requête ; la route est sous {@code /mon-compte/**} (authentification et jeton CSRF exigés par la chaîne web).
 * L'adresse n'est retenue que si elle est EXACTEMENT celle d'une tuile visible de la personne (grille partenaire ou
 * grille client) et de forme sûre ({@link #adresseAutorisee}) ; sinon 400 et rien n'est enregistré. Le paramètre {@code url}
 * est OBLIGATOIRE : absent ⇒ 400 sans rien changer ; présent mais vide ⇒ retire le choix. {@code q} (optionnel) filtre la
 * grille renvoyée comme {@code GET /accueil}, pour ne pas perdre la recherche en cours.
 */
@Controller
public class PageAccueilController {

	private static final Logger log = LoggerFactory.getLogger(PageAccueilController.class);

	private final PageAccueilCompte compte;

	private final IdentiteContrat identite;

	public PageAccueilController(PageAccueilCompte compte, IdentiteContrat identite) {
		this.compte = compte;
		this.identite = identite;
	}

	@PostMapping("/mon-compte/page-accueil")
	public Object enregistrer(@RequestParam(name = "url", required = false) String url,
			@RequestParam(name = "espace", required = false) String espace,
			@RequestParam(name = "q", required = false) String q,
			@ModelAttribute(name = "apps", binding = false) Apps apps, Model model) {
		// Identité de la session (contrat d'identité du noyau, module-safe) : jamais un paramètre de la requête.
		Long utilisateurId;
		try {
			utilisateurId = identite.courante().userId();
		}
		catch (IllegalStateException e) {
			return ResponseEntity.status(403).build();
		}
		if (utilisateurId == null) {
			return ResponseEntity.status(403).build();
		}
		// « url » ABSENT (ex. JSON de hx-vals invalide : htmx ne l'envoie pas) n'est pas une demande de retrait : 400, rien ne change.
		// « url » présent mais vide = retirer la page d'accueil choisie.
		if (url == null) {
			return ResponseEntity.badRequest().build();
		}
		String choix = url.isEmpty() ? null : url;
		if (choix != null) {
			boolean autorisee;
			try {
				autorisee = adresseAutorisee(choix, apps);
			}
			catch (RuntimeException e) {
				log.warn("Page d'accueil : lecture des tuiles en échec, rien n'est enregistré", e);
				autorisee = false;
			}
			if (!autorisee) {
				return ResponseEntity.badRequest().build();
			}
		}
		compte.enregistrer(utilisateurId, choix);
		boolean espaceClient = "client".equals(espace);
		AccueilController.remplirGrille(model, apps, q == null ? "" : q, espaceClient, choix);
		return "socle/accueil :: grille";
	}

	/**
	 * Vrai si l'adresse peut devenir une page d'accueil : exactement l'adresse d'une tuile de l'une des deux grilles de
	 * la personne, de forme sûre (relative au site : {@code /} initial, ni {@code //}, ni antislash, ni blanc ou
	 * caractère de contrôle, longueur bornée) et qui n'est pas l'accueil lui-même ({@code /accueil…}, pour éviter une
	 * boucle de redirection). Réutilisée à chaque redirection : une tuile devenue invisible invalide le choix.
	 */
	static boolean adresseAutorisee(String url, Apps apps) {
		if (!formeSure(url)) {
			return false;
		}
		return apps.tuiles().stream().map(TuileApp::url).anyMatch(url::equals)
				|| apps.tuilesClient().stream().map(TuileApp::url).anyMatch(url::equals);
	}

	static boolean formeSure(String url) {
		if (url == null || url.isEmpty() || url.length() > PageAccueilCompte.LONGUEUR_MAX || !url.startsWith("/")
				|| url.startsWith("//") || estAccueil(url)) {
			return false;
		}
		// ASCII imprimable uniquement (0x21-0x7E, sans accolades : variables d'URI) : exclut blancs (dont U+00A0), contrôles, invisibles (U+200B,
		// U+202E, U+FEFF) et tout caractère non ASCII ; l'antislash est donc à part.
		for (int i = 0; i < url.length(); i++) {
			char c = url.charAt(i);
			if (c < 0x21 || c > 0x7E || c == '\\' || c == '{' || c == '}') {
				return false;
			}
		}
		return true;
	}

	/**
	 * Vrai pour l'accueil lui-même : {@code /accueil} suivi de la fin, de {@code /}, {@code ?}, {@code ;} ou {@code #}
	 * (une page d'accueil qui y mènerait ferait une boucle de redirection). {@code /accueilx} reste une adresse
	 * légitime.
	 */
	static boolean estAccueil(String url) {
		if (!url.startsWith("/accueil")) {
			return false;
		}
		if (url.length() == "/accueil".length()) {
			return true;
		}
		char suite = url.charAt("/accueil".length());
		return suite == '/' || suite == '?' || suite == ';' || suite == '#';
	}

}
