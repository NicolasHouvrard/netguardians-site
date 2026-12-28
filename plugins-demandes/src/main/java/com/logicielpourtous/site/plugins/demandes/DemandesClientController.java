package com.logicielpourtous.site.plugins.demandes;

import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationClient;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeClientVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DetailClient;
import com.logicielpourtous.site.plugins.demandes.DemandeService.MessageClientVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Pages des demandes pour le CLIENT (« Mes demandes », détail avec la discussion publique, création, réponse), servies
 * sous {@code /p/demandes/mes-demandes} par le noyau (session et CSRF côté noyau).
 *
 * <p>Ce contrôleur ne porte AUCUNE règle de sécurité : chaque route délègue au {@link DemandeService}, qui contrôle le
 * droit client PUIS la société et le partenaire propriétaires avant toute lecture ou écriture. Il n'utilise QUE les
 * méthodes « client » du service et leurs vues ({@link DemandeClientVue}, {@link MessageClientVue}) : les gabarits
 * n'ont donc, par construction, accès ni aux messages privés, ni au journal, ni à l'assigné, ni à la priorité interne,
 * ni aux coordonnées du demandeur. Ni la société, ni le partenaire, ni le canal, ni une visibilité ne sont lus dans la
 * requête : le message passe par {@link DemandeService#ajouterMessageClient}, qui n'a aucun paramètre de visibilité.</p>
 *
 * <p>Erreurs : {@link AccesRefuse} = 403 à page fixe ; {@link Introuvable} = 404 à page fixe, la MÊME pour « inconnue »,
 * « d'un autre client », « d'un autre partenaire » et identifiant mal formé ; {@link DonneeInvalide} = message neutre
 * du service affiché dans la page (réponse 200) ; {@link ServiceIndisponible} = page d'erreur neutre. Pour une requête
 * htmx ordinaire sur l'envoi d'un message, toute erreur répond par un fragment 200 (htmx ne remplace pas un 4xx).
 * Les pages d'erreur du client ne renvoient jamais vers un écran du partenaire.</p>
 */
@Controller
public class DemandesClientController {

	private static final Logger JOURNAL = Logger.getLogger(DemandesClientController.class.getName());

	private static final String V = "plugins/demandes/";
	private static final String BASE = "/p/demandes/mes-demandes";
	private static final String MODULE = "demandes";
	private static final Pattern IDENTIFIANT = Pattern.compile("^[0-9]{1,15}$");
	private static final int TAILLE_DEFAUT = 20;
	private static final int TAILLE_MAX = 50;

	/** Messages de succès fixes, choisis dans une liste blanche ({@code ok} inconnu ignoré). */
	private static final Map<String, String> SUCCES = Map.of("creee", "Demande créée.", "message", "Message ajouté.");

	private final DemandeService service;

	public DemandesClientController(DemandeService service) {
		this.service = service;
	}

	// ---- liste

	@GetMapping("/mes-demandes")
	public ModelAndView liste(@RequestParam(name = "page", required = false) String page,
			@RequestParam(name = "taille", required = false) String taille) {
		int p = entier(page, 0, 0, 10_000);
		int t = entier(taille, TAILLE_DEFAUT, 1, TAILLE_MAX);
		PageResultat<DemandeClientVue> resultat = service.listerPourClient(p, t);
		ModelAndView mav = vue("mes-demandes", "Mes demandes");
		mav.addObject("colonnes", colonnes());
		mav.addObject("lignes", lignes(resultat.elements()));
		mav.addObject("total", resultat.total());
		int taillePage = Math.max(resultat.taille(), 1);
		long nbPages = (resultat.total() + taillePage - 1) / taillePage;
		int dernier = (int) Math.max(nbPages - 1, 0);
		int courante = Math.min(resultat.page(), dernier);
		mav.addObject("nbPages", nbPages);
		mav.addObject("pageAffichee", courante + 1);
		if (courante < dernier) {
			mav.addObject("urlSuivante", urlListe(courante + 1, t));
		}
		if (resultat.page() > 0) {
			mav.addObject("urlPrecedente", urlListe(Math.min(resultat.page() - 1, dernier), t));
		}
		return mav;
	}

	// ---- détail avec discussion publique

	@GetMapping("/mes-demandes/{id}")
	public ModelAndView detail(@PathVariable("id") String id, @RequestParam(name = "ok", required = false) String ok,
			HttpServletRequest requete) {
		if (!valide(id, requete)) {
			return introuvable();
		}
		ModelAndView mav = detailPage(Long.parseLong(id));
		String succes = ok == null ? null : SUCCES.get(ok);
		if (succes != null) {
			mav.addObject("succes", succes);
		}
		return mav;
	}

	// ---- création

	@GetMapping("/mes-demandes/nouvelle")
	public ModelAndView nouvelle() {
		// le service n'a pas de contrôle de droit seul pour le client : une lecture d'une ligne (même garde) refuse tôt
		service.listerPourClient(0, 1);
		return formulaire(new LinkedHashMap<>(), null);
	}

	@PostMapping("/mes-demandes/nouvelle")
	public ModelAndView creer(@RequestParam(name = "type", required = false) String type,
			@RequestParam(name = "titre", required = false) String titre,
			@RequestParam(name = "description", required = false) String description) {
		DemandeClientVue creee;
		try {
			creee = service.creerParClient(new CreationClient(type, titre, description));
		}
		catch (DonneeInvalide e) {
			Map<String, String> brouillon = new LinkedHashMap<>();
			brouillon.put("type", type);
			brouillon.put("titre", titre);
			brouillon.put("description", description);
			return formulaire(brouillon, e.getMessage());
		}
		return redirection(creee.id(), "creee");
	}

	// ---- réponse : toujours publique (le chemin « client » du service n'a pas de visibilité)

	@PostMapping("/mes-demandes/{id}/message")
	public ModelAndView message(@PathVariable("id") String id,
			@RequestParam(name = "contenu", required = false) String contenu, HttpServletRequest requete) {
		boolean fragment = htmxOrdinaire(requete);
		try {
			if (!valide(id, requete)) {
				if (fragment) {
					return erreurFragment();
				}
				return introuvable();
			}
			long demande = Long.parseLong(id);
			try {
				service.ajouterMessageClient(demande, contenu);
			}
			catch (DonneeInvalide e) {
				ModelAndView mav = detailPage(demande);
				mav.addObject("erreurMessage", e.getMessage());
				mav.addObject("brouillon", contenu == null ? "" : contenu);
				if (fragment) {
					mav.setViewName(V + "mon-discussion :: contenu");
				}
				return mav;
			}
			if (fragment) {
				ModelAndView mav = detailPage(demande);
				mav.setViewName(V + "mon-discussion :: contenu");
				return mav;
			}
			return redirection(demande, "message");
		}
		catch (RuntimeException e) {
			if (!fragment) {
				throw e;
			}
			if (!(e instanceof AccesRefuse || e instanceof Introuvable || e instanceof ServiceIndisponible)) {
				JOURNAL.log(Level.SEVERE, "Erreur inattendue dans l'envoi d'un message du client", e);
			}
			return erreurFragment();
		}
	}

	// ---- erreurs : textes fixes, jamais le message de l'exception

	@ExceptionHandler(AccesRefuse.class)
	public ModelAndView refuse() {
		ModelAndView mav = vue("mon-refuse", "Accès refusé");
		mav.setStatus(HttpStatus.FORBIDDEN);
		return mav;
	}

	@ExceptionHandler(Introuvable.class)
	public ModelAndView introuvable() {
		ModelAndView mav = vue("mon-introuvable", "Introuvable");
		mav.setStatus(HttpStatus.NOT_FOUND);
		return mav;
	}

	@ExceptionHandler(ServiceIndisponible.class)
	public ModelAndView indisponible() {
		ModelAndView mav = vue("mon-erreur", "Service indisponible");
		mav.setStatus(HttpStatus.SERVICE_UNAVAILABLE);
		return mav;
	}

	@ExceptionHandler(RuntimeException.class)
	public ModelAndView erreur(RuntimeException e) {
		// détail uniquement dans le journal serveur, jamais dans la réponse
		JOURNAL.log(Level.SEVERE, "Erreur inattendue dans les pages des demandes du client", e);
		ModelAndView mav = vue("mon-erreur", "Erreur");
		mav.setStatus(HttpStatus.INTERNAL_SERVER_ERROR);
		return mav;
	}

	// ---- construction des pages

	private static ModelAndView erreurFragment() {
		return new ModelAndView(V + "mon-discussion :: erreur");
	}

	private static ModelAndView redirection(long id, String ok) {
		return new ModelAndView("redirect:" + BASE + "/" + id + "?ok=" + ok);
	}

	/** Détail : le service contrôle droit, société et partenaire avant tout ; seuls les messages publics en viennent. */
	private ModelAndView detailPage(long id) {
		DetailClient d = service.detailClient(id);
		DemandeClientVue demande = d.demande();
		ModelAndView mav = vue("mon-detail", "Demande " + demande.reference());
		mav.addObject("demande", demande);
		mav.addObject("descriptionLignes", lignesDe(demande.description()));
		mav.addObject("messages", messages(d.messages()));
		mav.addObject("libType", LibellesDemandes.type(demande.type()));
		mav.addObject("dateCreation", LibellesDemandes.date(demande.creeLe()));
		mav.addObject("dateMaj", LibellesDemandes.date(demande.majLe()));
		mav.addObject("etats", LibellesDemandes.statuts());
		return mav;
	}

	private ModelAndView formulaire(Map<String, String> saisie, String erreur) {
		ModelAndView mav = vue("nouvelle-client", "Nouvelle demande");
		mav.addObject("saisie", saisie);
		mav.addObject("types", LibellesDemandes.types());
		if (erreur != null) {
			mav.addObject("erreur", erreur);
		}
		return mav;
	}

	private static ModelAndView vue(String nom, String titre) {
		ModelAndView mav = new ModelAndView(V + nom);
		mav.addObject("titre", titre);
		mav.addObject("moduleActif", MODULE);
		return mav;
	}

	private static List<Map<String, Object>> colonnes() {
		List<Map<String, Object>> l = new ArrayList<>();
		String[][] c = { { "reference", "Référence" }, { "titre", "Titre" }, { "statut", "Statut" }, { "type", "Type" },
				{ "cree", "Créée le" } };
		for (String[] e : c) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("cle", e[0]);
			m.put("libelle", e[1]);
			m.put("tri", false);
			l.add(m);
		}
		return l;
	}

	private static List<Map<String, Object>> lignes(List<DemandeClientVue> demandes) {
		List<Map<String, Object>> l = new ArrayList<>();
		for (DemandeClientVue d : demandes) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", d.id());
			m.put("reference", d.reference());
			m.put("titre", d.titre());
			m.put("statut", LibellesDemandes.statut(d.statut()));
			m.put("type", LibellesDemandes.type(d.type()));
			m.put("cree", LibellesDemandes.date(d.creeLe()));
			l.add(m);
		}
		return l;
	}

	/** Messages publics seulement (le type n'a aucun champ de visibilité) ; ses propres messages sont signalés « Vous ». */
	private static List<Map<String, Object>> messages(List<MessageClientVue> messages) {
		List<Map<String, Object>> l = new ArrayList<>();
		for (MessageClientVue m : messages) {
			Map<String, Object> e = new LinkedHashMap<>();
			e.put("auteur", m.moi() ? "Vous" : m.auteurNom() == null || m.auteurNom().isBlank() ? "Partenaire" : m.auteurNom());
			e.put("moi", m.moi());
			e.put("lignes", lignesDe(m.contenu()));
			e.put("date", LibellesDemandes.date(m.creeLe()));
			l.add(e);
		}
		return l;
	}

	/** Lignes d'un texte brut : chaque ligne est rendue dans son paragraphe (th:text), sans HTML ni style. */
	private static List<String> lignesDe(String texte) {
		return texte == null ? List.of() : List.of(texte.split("\\R", -1));
	}

	private static String urlListe(int page, int taille) {
		UriComponentsBuilder b = UriComponentsBuilder.fromPath(BASE);
		if (page > 0) {
			b.queryParam("page", page);
		}
		if (taille != TAILLE_DEFAUT) {
			b.queryParam("taille", taille);
		}
		return b.build().toUriString();
	}

	// ---- analyse des paramètres (jamais d'exception : une valeur inconnue devient la valeur par défaut)

	/** Identifiant numérique, et aucun paramètre de chemin (;) dans l'adresse brute (Spring les retire avant la liaison). */
	private static boolean valide(String identifiant, HttpServletRequest requete) {
		return identifiant != null && !requete.getRequestURI().contains(";") && IDENTIFIANT.matcher(identifiant).matches();
	}

	private static int entier(String valeur, int defaut, int min, int max) {
		if (valeur == null || !valeur.matches("-?[0-9]{1,9}")) {
			return defaut;
		}
		int n = Integer.parseInt(valeur);
		return n < min ? defaut : Math.min(n, max);
	}

	/** Requête HTMX ordinaire : HX-Request à true, ni HX-Boosted ni HX-History-Restore-Request. */
	private static boolean htmxOrdinaire(HttpServletRequest requete) {
		return "true".equals(requete.getHeader("HX-Request")) && requete.getHeader("HX-Boosted") == null
				&& requete.getHeader("HX-History-Restore-Request") == null;
	}

}
