package com.logicielpourtous.site.plugins.demandes;

import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.FiltreListe;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.servlet.ModelAndView;

/**
 * Contributions « demandes » aux écrans des autres (bandeau et onglet de la fiche client, carte d'accueil), servies sous
 * {@code /p/demandes} par le noyau (session et CSRF côté noyau).
 *
 * <p>Règles de sécurité (échec fermé) : le filtre par droit fait à l'affichage n'est pas une protection, donc CHAQUE
 * route passe par le {@link DemandeService}, qui contrôle le droit {@code demandes.lire} sur la société de l'identité
 * PUIS le rattachement du client {id} à ce partenaire avant toute lecture. Inconnu, d'un autre partenaire ou identifiant
 * mal formé : la MÊME page 404 ; sans droit ni identité : 403 à page fixe. Seules les requêtes HTMX ordinaires sont
 * servies (ni navigation boostée, ni restauration d'historique) ; les autres reçoivent 404 sans que le service soit
 * appelé. Le noyau retire de lui-même le bandeau ou la carte sur une réponse non 2xx.</p>
 *
 * <p>Ces fragments ne contiennent que des compteurs et des listes de demandes (référence, titre, statut, date) : aucun
 * message, ni public ni privé, aucune coordonnée du demandeur, aucun assigné. Les valeurs sont construites ici à partir
 * des vues du service, jamais lues dans la requête (hors l'identifiant validé).</p>
 */
@Controller
public class ContributionsController {

	private static final Logger JOURNAL = Logger.getLogger(ContributionsController.class.getName());

	private static final String V = "plugins/demandes/";
	private static final String BASE = "/p/demandes";
	/** Demandes montrées dans l'onglet de la fiche client. */
	static final int LISTE_ONGLET = 10;
	/** Demandes montrées dans la carte d'accueil. */
	static final int LISTE_WIDGET = 5;

	private final DemandeService service;

	public ContributionsController(DemandeService service) {
		this.service = service;
	}

	// ---- bandeau de la fiche client

	@GetMapping("/bandeau/{id}")
	public ModelAndView bandeau(@PathVariable("id") String id, HttpServletRequest requete) {
		if (!RequetesDemandes.htmxOrdinaire(requete) || !RequetesDemandes.identifiantValide(id, requete)) {
			return introuvable();
		}
		long client = Long.parseLong(id);
		long nombre = service.compterEnCours(client);
		ModelAndView mav = new ModelAndView(V + "bandeau :: contenu");
		mav.addObject("nombre", nombre);
		mav.addObject("etat", nombre > 0 ? "attention" : "neutre");
		// adresse construite sur l'identifiant VALIDE ; la liste des demandes accepte ce filtre (rattachement re-contrôlé)
		mav.addObject("lien", BASE + "/liste?client=" + client);
		return mav;
	}

	// ---- onglet de la fiche client

	@GetMapping("/onglet/{id}")
	public ModelAndView onglet(@PathVariable("id") String id, HttpServletRequest requete) {
		if (!RequetesDemandes.htmxOrdinaire(requete) || !RequetesDemandes.identifiantValide(id, requete)) {
			return introuvable();
		}
		long client = Long.parseLong(id);
		PageResultat<DemandeVue> page = service
			.lister(new FiltreListe(null, false, client, null, 0, LISTE_ONGLET));
		ModelAndView mav = new ModelAndView(V + "onglet-client :: contenu");
		mav.addObject("id", client);
		mav.addObject("demandes", lignes(page.elements()));
		mav.addObject("total", page.total());
		mav.addObject("autres", Math.max(page.total() - page.elements().size(), 0));
		mav.addObject("peutCreer", peutCreer());
		return mav;
	}

	// ---- carte d'accueil (aucune société cliente : le partenaire courant)

	@GetMapping("/widget")
	public ModelAndView widget(HttpServletRequest requete) {
		if (!RequetesDemandes.htmxOrdinaire(requete)) {
			return introuvable();
		}
		PageResultat<DemandeVue> page = service.aTraiter(LISTE_WIDGET);
		ModelAndView mav = new ModelAndView(V + "widget :: contenu");
		mav.addObject("demandes", lignes(page.elements()));
		mav.addObject("total", page.total());
		return mav;
	}

	// ---- erreurs : textes fixes, jamais le message de l'exception

	@ExceptionHandler(AccesRefuse.class)
	public ModelAndView refuse() {
		ModelAndView mav = new ModelAndView(V + "ext-refuse");
		mav.setStatus(HttpStatus.FORBIDDEN);
		return mav;
	}

	@ExceptionHandler(Introuvable.class)
	public ModelAndView introuvable() {
		ModelAndView mav = new ModelAndView(V + "ext-introuvable");
		mav.setStatus(HttpStatus.NOT_FOUND);
		return mav;
	}

	@ExceptionHandler(RuntimeException.class)
	public ModelAndView erreur(RuntimeException e) {
		JOURNAL.log(Level.SEVERE, "Erreur inattendue dans les contributions du plugin demandes", e);
		ModelAndView mav = new ModelAndView(V + "ext-erreur");
		mav.setStatus(HttpStatus.INTERNAL_SERVER_ERROR);
		return mav;
	}

	// ---- utilitaires

	/** Le bouton « Nouvelle demande » n'est proposé qu'à qui a le droit de créer (sinon le lien mènerait à un refus). */
	private boolean peutCreer() {
		try {
			service.exigerDroitCreation();
			return true;
		}
		catch (AccesRefuse e) {
			return false;
		}
	}

	/** Lignes affichables : référence, titre, statut, date et identifiant seulement (jamais d'autre champ de la demande). */
	private static List<Map<String, Object>> lignes(List<DemandeVue> demandes) {
		List<Map<String, Object>> l = new ArrayList<>();
		for (DemandeVue d : demandes) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", d.id());
			m.put("reference", d.reference());
			m.put("titre", d.titre());
			m.put("statut", LibellesDemandes.statut(d.statut()));
			m.put("date", LibellesDemandes.date(d.creeLe()));
			l.add(m);
		}
		return l;
	}

}
