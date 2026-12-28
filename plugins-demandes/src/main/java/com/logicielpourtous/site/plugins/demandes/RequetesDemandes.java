package com.logicielpourtous.site.plugins.demandes;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import org.springframework.web.servlet.ModelAndView;

/**
 * Lecture défensive des requêtes, PARTAGÉE par les pages du partenaire et celles du client : une seule copie de la
 * logique « sensible » (identifiant valide, requête htmx ordinaire, pagination bornée, réponse neutre en cas d'erreur),
 * pour qu'un correctif ne puisse pas oublier un des deux contrôleurs. Aucune règle d'accès ici : ce sont des
 * contrôles de FORME ; le droit et le rattachement restent contrôlés par {@link DemandeService}.
 */
final class RequetesDemandes {

	/** Texte neutre : l'envoi du message a échoué (rien n'a été enregistré, ou on ne sait pas). */
	static final String ENVOI_ECHOUE = "Votre message n'a pas pu être envoyé. Rechargez la page puis réessayez.";

	/** Texte neutre : le message est enregistré mais la discussion n'a pas pu être relue. */
	static final String ACTUALISATION_ECHOUEE = "La discussion n'a pas pu être actualisée. Rechargez la page.";

	private static final Pattern IDENTIFIANT = Pattern.compile("^[0-9]{1,15}$");

	private RequetesDemandes() {
	}

	/**
	 * Identifiant de chemin acceptable : 1 à 15 chiffres, strictement positif, et AUCUN paramètre de chemin dans
	 * l'adresse brute ({@code ;} ou sa forme encodée {@code %3B} : Spring retire les paramètres de chemin avant la
	 * liaison, la valeur liée paraît donc propre).
	 */
	static boolean identifiantValide(String identifiant, HttpServletRequest requete) {
		if (identifiant == null || !IDENTIFIANT.matcher(identifiant).matches() || Long.parseLong(identifiant) == 0L) {
			return false;
		}
		String adresse = requete.getRequestURI();
		return adresse != null && !adresse.contains(";") && !adresse.toUpperCase(java.util.Locale.ROOT).contains("%3B");
	}

	/** Identifiant numérique (1 à 15 chiffres, zéro permis : il désigne alors un objet inexistant) ou {@code null}. */
	static Long identifiantOuNull(String valeur) {
		return valeur != null && IDENTIFIANT.matcher(valeur).matches() ? Long.valueOf(valeur) : null;
	}

	/** Entier borné : valeur absente, mal formée ou sous {@code min} => {@code defaut} ; au-dessus de {@code max} => {@code max}. */
	static int entier(String valeur, int defaut, int min, int max) {
		if (valeur == null || !valeur.matches("-?[0-9]{1,9}")) {
			return defaut;
		}
		int n = Integer.parseInt(valeur);
		return n < min ? defaut : Math.min(n, max);
	}

	/** Requête HTMX ordinaire : HX-Request à true, ni HX-Boosted ni HX-History-Restore-Request. */
	static boolean htmxOrdinaire(HttpServletRequest requete) {
		return "true".equals(requete.getHeader("HX-Request")) && requete.getHeader("HX-Boosted") == null
				&& requete.getHeader("HX-History-Restore-Request") == null;
	}

	/** Lignes d'un texte brut : chaque ligne est rendue dans son paragraphe (th:text), sans HTML ni style. */
	static List<String> lignesDe(String texte) {
		return texte == null ? List.of() : List.of(texte.split("\\R", -1));
	}

	/**
	 * Pagination affichable : la page affichée ne dépasse jamais le nombre de pages, les liens restent dans les bornes
	 * ({@code suivante} / {@code precedente} nuls quand il n'y a rien à suivre).
	 */
	record Pagination(long nbPages, int pageAffichee, Integer suivante, Integer precedente) {

		static Pagination de(int page, int taille, long total) {
			int t = Math.max(taille, 1);
			long nb = (Math.max(total, 0) + t - 1) / t;
			int dernier = (int) Math.max(nb - 1, 0);
			int courante = Math.min(Math.max(page, 0), dernier);
			return new Pagination(nb, courante + 1, courante < dernier ? courante + 1 : null,
					page > 0 ? Math.min(page - 1, dernier) : null);
		}

	}

	/**
	 * Traduction d'une erreur d'envoi de message en réponse neutre : hors requête htmx ordinaire, l'exception est
	 * relancée (pages d'erreur fixes des contrôleurs) ; en htmx ordinaire (qui ne remplace pas un 4xx), la réponse est le
	 * fragment d'erreur en 200 avec un texte fixe (jamais celui de l'exception), selon que le message était déjà
	 * enregistré ({@code enregistre}) ou non. {@code urlRecharger} (adresse construite par le contrôleur à partir d'un
	 * identifiant déjà validé) est facultative.
	 */
	static ModelAndView reponseNeutreHtmx(RuntimeException e, boolean htmx, boolean enregistre, String vueFragment,
			String urlRecharger, Logger journal, String contexte) {
		if (!htmx) {
			throw e;
		}
		if (!(e instanceof AccesRefuse || e instanceof Introuvable || e instanceof ServiceIndisponible)) {
			journal.log(Level.SEVERE, contexte, e);
		}
		ModelAndView mav = new ModelAndView(vueFragment);
		mav.addObject("texteErreur", enregistre ? ACTUALISATION_ECHOUEE : ENVOI_ECHOUE);
		if (urlRecharger != null) {
			mav.addObject("urlRecharger", urlRecharger);
		}
		return mav;
	}

}
