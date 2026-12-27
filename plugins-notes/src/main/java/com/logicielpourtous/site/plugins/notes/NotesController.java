package com.logicielpourtous.site.plugins.notes;

import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheClient;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;

/**
 * Contributions « notes » (bandeau et onglet de la fiche client, widget d'accueil), servies sous {@code /p/notes}
 * par le noyau (session et CSRF cote noyau).
 *
 * <p>Regles de securite (echec ferme) : le filtre par droit fait a l'affichage n'est pas une protection, donc CHAQUE
 * route verifie elle-meme le droit {@code notes.lire} sur la societe du partenaire courant (lue dans l'identite,
 * jamais dans la requete). Le client {id} n'est servi que s'il est rattache a CE partenaire ; sinon (inconnu, autre
 * partenaire, identifiant mal forme) la reponse est la meme page 404. Sans droit ni identite : 403 a page fixe.
 * Seules les requetes HTMX ordinaires sont servies (ni navigation boostee, ni restauration d'historique).</p>
 */
@Controller
public class NotesController {

	private static final Logger JOURNAL = Logger.getLogger(NotesController.class.getName());

	static final String DROIT_LIRE = "notes.lire";

	private static final String V = "plugins/notes/";
	private static final String BASE = "/p/notes";
	private static final Pattern IDENTIFIANT = Pattern.compile("^[0-9]{1,15}$");
	private static final int DERNIERES = 5;
	private static final String MSG_REFUS = "Note refusée : texte vide, trop long (500 caractères au plus) ou nombre maximal de notes atteint.";

	private final IdentiteContrat identite;
	private final AnnuaireClientsContrat annuaire;
	private final NotesStockage stockage;

	public NotesController(IdentiteContrat identite, AnnuaireClientsContrat annuaire, NotesStockage stockage) {
		this.identite = identite;
		this.annuaire = annuaire;
		this.stockage = stockage;
	}

	private record Moi(long userId, long societeId) {
	}

	// ---- bandeau de la fiche client

	@GetMapping("/bandeau/{id}")
	public ModelAndView bandeau(@PathVariable("id") String id, HttpServletRequest requete) {
		Moi moi = exiger();
		if (!htmxOrdinaire(requete)) {
			return introuvable();
		}
		Long client = clientDuPartenaire(id, moi, requete);
		if (client == null) {
			return introuvable();
		}
		ModelAndView mav = new ModelAndView(V + "bandeau :: contenu");
		mav.addObject("id", client);
		mav.addObject("nombre", stockage.lister(moi.userId(), client).size());
		mav.addObject("lien", BASE + "/onglet/" + client);
		return mav;
	}

	// ---- onglet de la fiche client

	@GetMapping("/onglet/{id}")
	public ModelAndView onglet(@PathVariable("id") String id, HttpServletRequest requete) {
		Moi moi = exiger();
		if (!htmxOrdinaire(requete)) {
			return introuvable();
		}
		Long client = clientDuPartenaire(id, moi, requete);
		if (client == null) {
			return introuvable();
		}
		return panneau(moi, client, null, HttpStatus.OK);
	}

	@PostMapping("/onglet/{id}")
	public ModelAndView ajouter(@PathVariable("id") String id,
			@RequestParam(name = "texte", required = false) String texte, HttpServletRequest requete) {
		Moi moi = exiger();
		if (!htmxOrdinaire(requete)) {
			return introuvable();
		}
		Long client = clientDuPartenaire(id, moi, requete);
		if (client == null) {
			return introuvable();
		}
		if (!stockage.ajouter(moi.userId(), client, texte)) {
			return panneau(moi, client, MSG_REFUS, HttpStatus.BAD_REQUEST);
		}
		return panneau(moi, client, null, HttpStatus.OK);
	}

	// ---- widget d'accueil (aucune societe cliente : les 5 dernieres notes de l'utilisateur)

	@GetMapping("/widget")
	public ModelAndView widget(HttpServletRequest requete) {
		Moi moi = exiger();
		if (!htmxOrdinaire(requete)) {
			return introuvable();
		}
		ModelAndView mav = new ModelAndView(V + "widget :: contenu");
		mav.addObject("notes", stockage.dernieres(moi.userId(), DERNIERES));
		mav.addObject("total", stockage.total(moi.userId()));
		return mav;
	}

	// ---- erreurs : textes fixes, jamais le message de l'exception

	@ExceptionHandler(SecurityException.class)
	public ModelAndView refuse() {
		ModelAndView mav = new ModelAndView(V + "refuse");
		mav.setStatus(HttpStatus.FORBIDDEN);
		return mav;
	}

	@ExceptionHandler(RuntimeException.class)
	public ModelAndView erreur(RuntimeException e) {
		JOURNAL.log(Level.SEVERE, "Erreur inattendue dans le plugin notes", e);
		ModelAndView mav = new ModelAndView(V + "erreur");
		mav.setStatus(HttpStatus.INTERNAL_SERVER_ERROR);
		return mav;
	}

	// ---- utilitaires

	private ModelAndView panneau(Moi moi, long client, String erreur, HttpStatus statut) {
		ModelAndView mav = new ModelAndView(V + "onglet :: contenu");
		mav.setStatus(statut);
		mav.addObject("id", client);
		mav.addObject("notes", stockage.lister(moi.userId(), client));
		if (erreur != null) {
			mav.addObject("erreur", erreur);
		}
		return mav;
	}

	/** Utilisateur et societe du partenaire courant, ou {@link SecurityException} (403) sans identite ou sans droit. */
	private Moi exiger() {
		IdentiteCourante moi;
		try {
			moi = identite.courante();
		}
		catch (IllegalStateException e) {
			throw new SecurityException("Identite indisponible");
		}
		if (moi == null || moi.userId() == null || moi.societeId() == null
				|| !annuaire.autorise(moi.userId(), moi.societeId(), DROIT_LIRE)) {
			throw new SecurityException("Droit manquant : " + DROIT_LIRE);
		}
		return new Moi(moi.userId(), moi.societeId());
	}

	/** Requete HTMX ordinaire : HX-Request present, ni HX-Boosted ni HX-History-Restore-Request. */
	private static boolean htmxOrdinaire(HttpServletRequest requete) {
		return requete.getHeader("HX-Request") != null && requete.getHeader("HX-Boosted") == null
				&& requete.getHeader("HX-History-Restore-Request") == null;
	}

	/** Identifiant du client s'il est bien forme et rattache au partenaire courant ; null sinon (meme 404). */
	private Long clientDuPartenaire(String id, Moi moi, HttpServletRequest requete) {
		if (!valide(id, requete)) {
			return null;
		}
		long client = Long.parseLong(id);
		Optional<FicheClient> fiche = annuaire.fiche(client);
		if (fiche == null || fiche.isEmpty() || !Long.valueOf(moi.societeId()).equals(fiche.get().partenaireSocieteId())) {
			return null;
		}
		return client;
	}

	/** Identifiant numerique, et aucun parametre de chemin (;) dans l'adresse brute (Spring les retire avant la liaison). */
	private static boolean valide(String identifiant, HttpServletRequest requete) {
		return identifiant != null && !requete.getRequestURI().contains(";") && IDENTIFIANT.matcher(identifiant).matches();
	}

	private static ModelAndView introuvable() {
		ModelAndView mav = new ModelAndView(V + "introuvable");
		mav.setStatus(HttpStatus.NOT_FOUND);
		return mav;
	}
}
