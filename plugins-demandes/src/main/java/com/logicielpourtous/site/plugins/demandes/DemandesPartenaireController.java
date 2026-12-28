package com.logicielpourtous.site.plugins.demandes;

import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationPartenaire;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DetailPartenaire;
import com.logicielpourtous.site.plugins.demandes.DemandeService.FiltreListe;
import com.logicielpourtous.site.plugins.demandes.DemandeService.MessageVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ClientResume;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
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
 * Pages des demandes pour le partenaire (liste, détail avec discussion, création, actions du traitant), servies sous
 * {@code /p/demandes} par le noyau (session et CSRF côté noyau).
 *
 * <p>Ce contrôleur ne porte AUCUNE règle de sécurité : chaque route délègue au {@link DemandeService}, qui contrôle le
 * droit PUIS le rattachement avant toute lecture ou écriture, et le contrôleur traduit ses exceptions :
 * {@link AccesRefuse} = 403 à page fixe ; {@link Introuvable} = 404 à page fixe, la MÊME pour « inconnue », « d'un
 * autre partenaire » et identifiant mal formé ; {@link DonneeInvalide} = message neutre du service affiché dans la page
 * (réponse 200, htmx ne remplaçant pas une réponse 4xx) ; {@link ServiceIndisponible} = page d'erreur neutre. Le
 * partenaire n'est jamais lu dans la requête. L'identité n'est lue que pour de l'affichage (liste des clients
 * proposés, « pris en charge par vous ») et jamais pour décider d'un accès.</p>
 *
 * <p>Les messages passent EXPLICITEMENT par {@link DemandeService#ajouterMessagePartenaire} (jamais par le chemin
 * client). Les valeurs inconnues d'énumération sont transmises nulles au service, qui répond par un message neutre ;
 * aucun message d'erreur ne reprend une valeur saisie.</p>
 */
@Controller
public class DemandesPartenaireController {

	private static final Logger JOURNAL = Logger.getLogger(DemandesPartenaireController.class.getName());

	private static final String V = "plugins/demandes/";
	private static final String BASE = "/p/demandes";
	private static final String MODULE = "demandes";
	private static final Pattern IDENTIFIANT = Pattern.compile("^[0-9]{1,15}$");
	private static final int TAILLE_DEFAUT = 20;
	private static final int TAILLE_MAX = 50;
	private static final String PUBLIC = VisibiliteMessage.PUBLIC.name();
	private static final String PRIVE = VisibiliteMessage.PRIVE.name();

	/** Messages de succès fixes, choisis dans une liste blanche ({@code ok} inconnu ignoré). */
	private static final Map<String, String> SUCCES = Map.of("creee", "Demande créée.", "message", "Message ajouté.",
			"statut", "Statut mis à jour.", "priorite", "Priorité mise à jour.", "type", "Type mis à jour.", "prise",
			"Demande prise en charge.", "liberee", "Demande libérée.", "client", "Client rattaché.");

	private final DemandeService service;
	private final IdentiteContrat identite;
	private final AnnuaireClientsContrat annuaire;

	public DemandesPartenaireController(DemandeService service, IdentiteContrat identite,
			AnnuaireClientsContrat annuaire) {
		this.service = service;
		this.identite = identite;
		this.annuaire = annuaire;
	}

	// ---- liste

	@GetMapping("/liste")
	public ModelAndView liste(@RequestParam(name = "statut", required = false) String statut,
			@RequestParam(name = "moi", required = false) String moi,
			@RequestParam(name = "client", required = false) String client,
			@RequestParam(name = "q", required = false) String q,
			@RequestParam(name = "page", required = false) String page,
			@RequestParam(name = "taille", required = false) String taille) {
		FiltreListe filtre = new FiltreListe(statut(statut), coche(moi), identifiantOuNull(client),
				q == null || q.isBlank() ? null : q, entier(page, 0, 0, 10_000), entier(taille, TAILLE_DEFAUT, 1, TAILLE_MAX));
		String erreur = null;
		PageResultat<DemandeVue> resultat;
		try {
			resultat = service.lister(filtre);
		}
		catch (DonneeInvalide e) {
			erreur = e.getMessage();
			resultat = new PageResultat<>(List.of(), filtre.page(), filtre.taille(), 0);
		}
		List<Map<String, String>> clients = clientsProposes();
		Map<String, String> noms = nomsDesClients(clients);
		ModelAndView mav = vue("liste", "Demandes");
		mav.addObject("colonnes", colonnes());
		mav.addObject("lignes", lignes(resultat.elements(), noms));
		mav.addObject("clients", clients);
		mav.addObject("statuts", LibellesDemandes.statuts());
		mav.addObject("filtre", filtreAffiche(statut(statut), filtre));
		mav.addObject("total", resultat.total());
		int taillePage = Math.max(resultat.taille(), 1);
		long nbPages = (resultat.total() + taillePage - 1) / taillePage;
		int dernier = (int) Math.max(nbPages - 1, 0);
		int courante = Math.min(resultat.page(), dernier);
		mav.addObject("page", resultat.page());
		mav.addObject("nbPages", nbPages);
		// « page N sur M » : N ne dépasse jamais M, même pour une page demandée hors bornes
		mav.addObject("pageAffichee", courante + 1);
		if (courante < dernier) {
			mav.addObject("urlSuivante", urlListe(filtre, courante + 1));
		}
		if (resultat.page() > 0) {
			mav.addObject("urlPrecedente", urlListe(filtre, Math.min(resultat.page() - 1, dernier)));
		}
		if (erreur != null) {
			mav.addObject("erreur", erreur);
		}
		return mav;
	}

	// ---- détail avec discussion

	@GetMapping("/{id}")
	public ModelAndView detail(@PathVariable("id") String id, @RequestParam(name = "ok", required = false) String ok,
			HttpServletRequest requete) {
		if (!valide(id, requete)) {
			return introuvable();
		}
		ModelAndView mav = detailPage(Long.parseLong(id), PUBLIC);
		String succes = ok == null ? null : SUCCES.get(ok);
		if (succes != null) {
			mav.addObject("succes", succes);
		}
		return mav;
	}

	// ---- création

	@GetMapping("/nouvelle")
	public ModelAndView nouvelle() {
		service.exigerDroitCreation();
		return formulaire(new LinkedHashMap<>(), null);
	}

	@PostMapping("/nouvelle")
	public ModelAndView creer(@RequestParam(name = "demandeurNom", required = false) String nom,
			@RequestParam(name = "demandeurEmail", required = false) String email,
			@RequestParam(name = "demandeurTelephone", required = false) String telephone,
			@RequestParam(name = "titre", required = false) String titre,
			@RequestParam(name = "description", required = false) String description,
			@RequestParam(name = "type", required = false) String type,
			@RequestParam(name = "canal", required = false) String canal,
			@RequestParam(name = "client", required = false) String client) {
		Long clientId = null;
		if (client != null && !client.isBlank()) {
			// identifiant mal forme : 0 (jamais rattache) => meme 404 qu'un client inconnu
			clientId = identifiantOuNull(client.strip());
			if (clientId == null) {
				clientId = 0L;
			}
		}
		CreationPartenaire saisie = new CreationPartenaire(clientId, nom, email, telephone, type, titre, description,
				canal(canal), null);
		DemandeVue creee;
		try {
			creee = service.creerParPartenaire(saisie);
		}
		catch (DonneeInvalide e) {
			Map<String, String> brouillon = new LinkedHashMap<>();
			brouillon.put("demandeurNom", nom);
			brouillon.put("demandeurEmail", email);
			brouillon.put("demandeurTelephone", telephone);
			brouillon.put("titre", titre);
			brouillon.put("description", description);
			brouillon.put("type", type);
			brouillon.put("canal", canal);
			brouillon.put("client", client);
			return formulaire(brouillon, e.getMessage());
		}
		return redirection(creee.id(), "creee");
	}

	// ---- discussion : le chemin « partenaire » est appelé explicitement, la visibilité vient de l'onglet actif

	@PostMapping("/{id}/message")
	public ModelAndView message(@PathVariable("id") String id,
			@RequestParam(name = "visibilite", required = false) String visibilite,
			@RequestParam(name = "contenu", required = false) String contenu, HttpServletRequest requete) {
		boolean fragment = htmxOrdinaire(requete);
		try {
			return envoyerMessage(id, visibilite, contenu, requete, fragment);
		}
		catch (RuntimeException e) {
			// htmx ne remplace pas une réponse 4xx/5xx : une requête htmx ordinaire reçoit un fragment neutre en 200
			if (!fragment) {
				throw e;
			}
			if (!(e instanceof AccesRefuse || e instanceof Introuvable || e instanceof ServiceIndisponible)) {
				JOURNAL.log(Level.SEVERE, "Erreur inattendue dans l'envoi d'un message", e);
			}
			return new ModelAndView(V + "discussion :: erreur");
		}
	}

	private ModelAndView envoyerMessage(String id, String visibilite, String contenu, HttpServletRequest requete,
			boolean fragment) {
		if (!valide(id, requete)) {
			if (fragment) {
				throw new Introuvable();
			}
			return introuvable();
		}
		long demande = Long.parseLong(id);
		VisibiliteMessage v = visibilite == null || visibilite.isEmpty() ? VisibiliteMessage.PUBLIC
				: visibilite(visibilite);
		String onglet = v == VisibiliteMessage.PRIVE ? PRIVE : PUBLIC;
		try {
			service.ajouterMessagePartenaire(demande, v, contenu);
		}
		catch (DonneeInvalide e) {
			ModelAndView mav = detailPage(demande, onglet);
			mav.addObject("erreurMessage", e.getMessage());
			mav.addObject("brouillon", contenu == null ? "" : contenu);
			if (fragment) {
				mav.setViewName(V + "discussion :: contenu");
			}
			return mav;
		}
		if (fragment) {
			ModelAndView mav = detailPage(demande, onglet);
			mav.setViewName(V + "discussion :: contenu");
			return mav;
		}
		return redirection(demande, "message");
	}

	// ---- actions du traitant (chaque POST est re-controle par le service)

	@PostMapping("/{id}/statut")
	public ModelAndView statut(@PathVariable("id") String id,
			@RequestParam(name = "statut", required = false) String statut, HttpServletRequest requete) {
		StatutDemande s = statut(statut);
		return action(id, requete, "statut", n -> service.changerStatut(n, s));
	}

	@PostMapping("/{id}/priorite")
	public ModelAndView priorite(@PathVariable("id") String id,
			@RequestParam(name = "priorite", required = false) String priorite, HttpServletRequest requete) {
		PrioriteDemande p = priorite(priorite);
		return action(id, requete, "priorite", n -> service.changerPriorite(n, p));
	}

	@PostMapping("/{id}/type")
	public ModelAndView type(@PathVariable("id") String id, @RequestParam(name = "type", required = false) String type,
			HttpServletRequest requete) {
		return action(id, requete, "type", n -> service.changerType(n, type));
	}

	@PostMapping("/{id}/prise-en-charge")
	public ModelAndView priseEnCharge(@PathVariable("id") String id, HttpServletRequest requete) {
		return action(id, requete, "prise", service::sePrendreEnCharge);
	}

	@PostMapping("/{id}/liberation")
	public ModelAndView liberation(@PathVariable("id") String id, HttpServletRequest requete) {
		return action(id, requete, "liberee", service::seLiberer);
	}

	@PostMapping("/{id}/client")
	public ModelAndView client(@PathVariable("id") String id,
			@RequestParam(name = "client", required = false) String client, HttpServletRequest requete) {
		Long c = client == null ? null : identifiantOuNull(client.strip());
		return action(id, requete, "client", n -> service.rattacherClient(n, c));
	}

	// ---- erreurs : textes fixes, jamais le message de l'exception

	@ExceptionHandler(AccesRefuse.class)
	public ModelAndView refuse() {
		ModelAndView mav = vue("refuse", "Accès refusé");
		mav.setStatus(HttpStatus.FORBIDDEN);
		return mav;
	}

	@ExceptionHandler(Introuvable.class)
	public ModelAndView introuvable() {
		ModelAndView mav = vue("introuvable", "Introuvable");
		mav.setStatus(HttpStatus.NOT_FOUND);
		return mav;
	}

	@ExceptionHandler(ServiceIndisponible.class)
	public ModelAndView indisponible() {
		ModelAndView mav = vue("erreur", "Service indisponible");
		mav.setStatus(HttpStatus.SERVICE_UNAVAILABLE);
		return mav;
	}

	@ExceptionHandler(RuntimeException.class)
	public ModelAndView erreur(RuntimeException e) {
		// detail uniquement dans le journal serveur, jamais dans la reponse
		JOURNAL.log(Level.SEVERE, "Erreur inattendue dans les pages des demandes", e);
		ModelAndView mav = vue("erreur", "Erreur");
		mav.setStatus(HttpStatus.INTERNAL_SERVER_ERROR);
		return mav;
	}

	// ---- construction des pages

	private ModelAndView action(String id, HttpServletRequest requete, String ok, java.util.function.LongConsumer travail) {
		if (!valide(id, requete)) {
			return introuvable();
		}
		long demande = Long.parseLong(id);
		try {
			travail.accept(demande);
		}
		catch (DonneeInvalide e) {
			ModelAndView mav = detailPage(demande, PUBLIC);
			mav.addObject("erreur", e.getMessage());
			return mav;
		}
		return redirection(demande, ok);
	}

	private static ModelAndView redirection(long id, String ok) {
		return new ModelAndView("redirect:" + BASE + "/" + id + "?ok=" + ok);
	}

	/** Page de détail : le service contrôle droit et rattachement avant tout ; les notes internes viennent de lui. */
	private ModelAndView detailPage(long id, String ongletActif) {
		DetailPartenaire d = service.detailPartenaire(id);
		DemandeVue demande = d.demande();
		List<Map<String, String>> clients = clientsProposes();
		Map<String, String> noms = nomsDesClients(clients);
		ModelAndView mav = vue("detail", "Demande " + demande.reference());
		mav.addObject("demande", demande);
		mav.addObject("descriptionLignes", lignesDe(demande.description()));
		mav.addObject("peutTraiter", d.peutTraiter());
		mav.addObject("messages", messages(d.messages()));
		mav.addObject("ongletActif", d.peutTraiter() && PRIVE.equals(ongletActif) ? PRIVE : PUBLIC);
		mav.addObject("clients", clients);
		mav.addObject("clientNom", demande.clientSocieteId() == null ? null
				: noms.getOrDefault(String.valueOf(demande.clientSocieteId()), "Société n° " + demande.clientSocieteId()));
		mav.addObject("libStatut", LibellesDemandes.statut(demande.statut()));
		mav.addObject("libPriorite", LibellesDemandes.priorite(demande.priorite()));
		mav.addObject("libType", LibellesDemandes.type(demande.type()));
		mav.addObject("libCanal", LibellesDemandes.canal(demande.canal()));
		mav.addObject("dateCreation", LibellesDemandes.date(demande.creeLe()));
		mav.addObject("dateMaj", LibellesDemandes.date(demande.majLe()));
		Long moi = utilisateurCourant();
		boolean aMoi = moi != null && moi.equals(demande.assigneUserId());
		mav.addObject("assigneAMoi", aMoi);
		mav.addObject("assignation", demande.assigneUserId() == null ? "Personne" : aMoi ? "Vous" : "Un autre membre de l'équipe");
		mav.addObject("etats", LibellesDemandes.statuts());
		mav.addObject("statuts", LibellesDemandes.statuts());
		mav.addObject("priorites", LibellesDemandes.priorites());
		mav.addObject("types", LibellesDemandes.types());
		return mav;
	}

	private ModelAndView formulaire(Map<String, String> saisie, String erreur) {
		ModelAndView mav = vue("nouvelle", "Nouvelle demande");
		mav.addObject("saisie", saisie);
		mav.addObject("clients", clientsProposes());
		mav.addObject("types", LibellesDemandes.types());
		mav.addObject("canaux", LibellesDemandes.canauxDeSaisie());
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
		String[][] c = { { "reference", "Référence" }, { "titre", "Titre" }, { "statut", "Statut" },
				{ "priorite", "Priorité" }, { "type", "Type" }, { "client", "Client" }, { "cree", "Créée le" } };
		for (String[] e : c) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("cle", e[0]);
			m.put("libelle", e[1]);
			m.put("tri", false);
			l.add(m);
		}
		return l;
	}

	private static List<Map<String, Object>> lignes(List<DemandeVue> demandes, Map<String, String> noms) {
		List<Map<String, Object>> l = new ArrayList<>();
		for (DemandeVue d : demandes) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", d.id());
			m.put("reference", d.reference());
			m.put("titre", d.titre());
			m.put("statut", LibellesDemandes.statut(d.statut()));
			m.put("priorite", LibellesDemandes.priorite(d.priorite()));
			m.put("type", LibellesDemandes.type(d.type()));
			m.put("client", d.clientSocieteId() == null ? "—"
					: noms.getOrDefault(String.valueOf(d.clientSocieteId()), "Société n° " + d.clientSocieteId()));
			m.put("cree", LibellesDemandes.date(d.creeLe()));
			l.add(m);
		}
		return l;
	}

	private static List<Map<String, Object>> messages(List<MessageVue> messages) {
		List<Map<String, Object>> l = new ArrayList<>();
		for (MessageVue m : messages) {
			Map<String, Object> e = new LinkedHashMap<>();
			e.put("prive", m.visibilite() == VisibiliteMessage.PRIVE);
			e.put("systeme", Message.AUTEUR_SYSTEME.equals(m.auteurNom()));
			e.put("auteur", m.auteurNom());
			e.put("contenu", m.contenu());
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

	private static Map<String, Object> filtreAffiche(StatutDemande statut, FiltreListe f) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("statut", statut == null ? "" : statut.name());
		m.put("moi", f.moi());
		m.put("client", f.clientSocieteId() == null ? "" : String.valueOf(f.clientSocieteId()));
		m.put("q", f.texte() == null ? "" : f.texte());
		return m;
	}

	/** Adresse d'une page de la liste en conservant les filtres (valeurs encodées strictement). */
	private static String urlListe(FiltreListe f, int page) {
		UriComponentsBuilder b = UriComponentsBuilder.fromPath(BASE + "/liste");
		Map<String, Object> variables = new LinkedHashMap<>();
		if (f.statut() != null) {
			b.queryParam("statut", "{statut}");
			variables.put("statut", f.statut().name());
		}
		if (f.moi()) {
			b.queryParam("moi", "{moi}");
			variables.put("moi", "true");
		}
		if (f.clientSocieteId() != null) {
			b.queryParam("client", "{client}");
			variables.put("client", String.valueOf(f.clientSocieteId()));
		}
		if (f.texte() != null) {
			b.queryParam("q", "{q}");
			variables.put("q", f.texte());
		}
		if (page > 0) {
			b.queryParam("page", "{page}");
			variables.put("page", String.valueOf(page));
		}
		return b.encode().buildAndExpand(variables).toUriString();
	}

	// ---- affichage seulement : jamais une décision d'accès (le service a déjà contrôlé ou contrôlera)

	/** Clients du partenaire courant (identité), pour les listes de choix ; vide si l'identité ou l'annuaire manque. */
	private List<Map<String, String>> clientsProposes() {
		Long societe = societeCourante();
		List<Map<String, String>> l = new ArrayList<>();
		if (societe == null) {
			return l;
		}
		List<ClientResume> clients = annuaire.clientsDuPartenaire(societe);
		if (clients == null) {
			return l;
		}
		for (ClientResume c : clients) {
			Map<String, String> m = new LinkedHashMap<>();
			m.put("id", String.valueOf(c.societeId()));
			m.put("libelle", c.nom() == null || c.nom().isBlank() ? "Société n° " + c.societeId() : c.nom());
			l.add(m);
		}
		return l;
	}

	private static Map<String, String> nomsDesClients(List<Map<String, String>> clients) {
		Map<String, String> m = new LinkedHashMap<>();
		for (Map<String, String> c : clients) {
			m.put(c.get("id"), c.get("libelle"));
		}
		return m;
	}

	private Long societeCourante() {
		IdentiteCourante moi = identiteOuNull();
		return moi == null ? null : moi.societeId();
	}

	private Long utilisateurCourant() {
		IdentiteCourante moi = identiteOuNull();
		return moi == null ? null : moi.userId();
	}

	private IdentiteCourante identiteOuNull() {
		try {
			return identite.courante();
		}
		catch (IllegalStateException e) {
			return null;
		}
	}

	// ---- analyse des paramètres (jamais d'exception : une valeur inconnue devient nulle)

	/** Identifiant numérique, et aucun paramètre de chemin (;) dans l'adresse brute (Spring les retire avant la liaison). */
	private static boolean valide(String identifiant, HttpServletRequest requete) {
		return identifiant != null && !requete.getRequestURI().contains(";") && IDENTIFIANT.matcher(identifiant).matches();
	}

	private static Long identifiantOuNull(String valeur) {
		return valeur != null && IDENTIFIANT.matcher(valeur).matches() ? Long.valueOf(valeur) : null;
	}

	private static boolean coche(String valeur) {
		return "true".equalsIgnoreCase(valeur) || "on".equalsIgnoreCase(valeur) || "1".equals(valeur);
	}

	private static int entier(String valeur, int defaut, int min, int max) {
		if (valeur == null || !valeur.matches("-?[0-9]{1,9}")) {
			return defaut;
		}
		int n = Integer.parseInt(valeur);
		return n < min ? defaut : Math.min(n, max);
	}

	private static StatutDemande statut(String valeur) {
		return valeur == null ? null : enumeration(StatutDemande.class, valeur);
	}

	private static PrioriteDemande priorite(String valeur) {
		return valeur == null ? null : enumeration(PrioriteDemande.class, valeur);
	}

	private static CanalDemande canal(String valeur) {
		return valeur == null ? null : enumeration(CanalDemande.class, valeur);
	}

	private static VisibiliteMessage visibilite(String valeur) {
		return enumeration(VisibiliteMessage.class, valeur);
	}

	private static <E extends Enum<E>> E enumeration(Class<E> type, String valeur) {
		for (E e : type.getEnumConstants()) {
			if (e.name().equals(valeur)) {
				return e;
			}
		}
		return null;
	}

	/** Requête HTMX ordinaire : HX-Request à true, ni HX-Boosted ni HX-History-Restore-Request. */
	private static boolean htmxOrdinaire(HttpServletRequest requete) {
		return "true".equals(requete.getHeader("HX-Request")) && requete.getHeader("HX-Boosted") == null
				&& requete.getHeader("HX-History-Restore-Request") == null;
	}

}
