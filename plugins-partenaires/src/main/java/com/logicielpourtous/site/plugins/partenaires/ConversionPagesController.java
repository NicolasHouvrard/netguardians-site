package com.logicielpourtous.site.plugins.partenaires;

import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheClient;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat.Issue;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat.ResultatConversion;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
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
 * Conversion d'un client DIRECT de la société de session en partenaire, depuis sa fiche. Sert, à une même adresse
 * ({@code /p/partenaires/convertir/{id}}) :
 * <ul>
 * <li>le bouton « En faire un partenaire » de la fiche client (emplacement {@code client.fiche.boutons}), en requête
 * HTMX ordinaire seulement ;</li>
 * <li>la page de conversion (toute autre requête : navigation, lien boosté, restauration d'historique) ;</li>
 * <li>l'envoi du formulaire (POST).</li>
 * </ul>
 *
 * <p>Règles : l'identité vient UNIQUEMENT de {@link IdentiteContrat} (jamais de la requête) ; le formulaire ne porte aucun
 * identifiant de partenaire ni de société (l'identifiant du client est celui du chemin, validé), le contrat déduit
 * lui-même le partenaire appelant. Sans identité, sans société de session ou sans le droit {@code partenaires.creer} :
 * 403 fixe. Ensuite, client inconnu, d'un autre partenaire, sans lien, déjà partenaire, identifiant mal formé ou avec
 * paramètre de chemin : le MÊME 404 (aucun oracle). Tout refus de la conversion, quelle qu'en soit la cause (y compris
 * l'indisponibilité du contrat), donne le même message neutre ; les causes ne figurent que dans le journal du cœur.</p>
 */
@Controller
public class ConversionPagesController {

	private static final Logger JOURNAL = Logger.getLogger(ConversionPagesController.class.getName());

	static final String DROIT = "partenaires.creer";

	/** Texte unique du refus : jamais la cause. */
	static final String MSG_NEUTRE = "Cette conversion n'a pas pu être effectuée. Vérifiez l'adresse et vos droits.";

	private static final String V = "plugins/partenaires/";
	private static final Pattern IDENTIFIANT = Pattern.compile("^[0-9]{1,15}$");
	private static final int MAX = 255;

	private final IdentiteContrat identite;
	private final AnnuaireClientsContrat annuaire;
	private final ConversionPartenaireContrat conversion;

	public ConversionPagesController(IdentiteContrat identite, AnnuaireClientsContrat annuaire,
			ConversionPartenaireContrat conversion) {
		this.identite = identite;
		this.annuaire = annuaire;
		this.conversion = conversion;
	}

	/** Bouton (HTMX ordinaire) ou page de conversion (le reste). */
	@GetMapping("/convertir/{id}")
	public ModelAndView afficher(@PathVariable("id") String id, HttpServletRequest requete) {
		boolean htmx = htmxOrdinaire(requete);
		Optional<IdentiteCourante> moi = moi();
		if (moi.isEmpty()) {
			return refuse(htmx);
		}
		Optional<FicheClient> fiche = ficheConvertible(id, requete, moi.get());
		if (fiche.isEmpty()) {
			if (htmx && dejaPartenaireDuParent(id, requete, moi.get())) {
				// bouton devenu sans objet (client converti) : corps vide, l'emplacement disparait au lieu d'afficher « Indisponible »
				return new ModelAndView((modele, rq, rs) -> rs.setStatus(200));
			}
			return introuvable(htmx);
		}
		long client = Long.parseLong(id);
		if (htmx) {
			ModelAndView mav = new ModelAndView(V + "ext-bouton");
			mav.addObject("id", client);
			return mav;
		}
		Map<String, String> saisie = new LinkedHashMap<>();
		String nom = fiche.get().resume() == null ? null : fiche.get().resume().nom();
		saisie.put("raisonSociale", nom);
		return page(client, fiche.get(), saisie, null, HttpStatus.OK);
	}

	@PostMapping("/convertir/{id}")
	public ModelAndView convertir(@PathVariable("id") String id, HttpServletRequest requete,
			@RequestParam(name = "email", required = false) String email,
			@RequestParam(name = "nom", required = false) String nom,
			@RequestParam(name = "raisonSociale", required = false) String raisonSociale) {
		Optional<IdentiteCourante> moi = moi();
		if (moi.isEmpty()) {
			return refuse(false);
		}
		Optional<FicheClient> fiche = ficheConvertible(id, requete, moi.get());
		if (fiche.isEmpty()) {
			return introuvable(false);
		}
		long client = Long.parseLong(id);
		Map<String, String> saisie = new LinkedHashMap<>();
		saisie.put("email", email);
		saisie.put("nom", nom);
		saisie.put("raisonSociale", raisonSociale);
		if (!texteValide(nom) || !texteValide(raisonSociale) || !emailValide(email)) {
			return page(client, fiche.get(), saisie, MSG_NEUTRE, HttpStatus.BAD_REQUEST);
		}
		ResultatConversion resultat;
		try {
			// le contrat déduit le partenaire appelant de l'identité courante : aucun identifiant de partenaire n'est transmis
			resultat = conversion.convertir(client, email, nom, raisonSociale);
		}
		catch (RuntimeException e) {
			// contrat indisponible (503) ou erreur imprévue : même message ; seule la classe est journalisée (jamais de saisie)
			JOURNAL.log(Level.WARNING, "Conversion en partenaire impossible : {0}", e.getClass().getSimpleName());
			resultat = null;
		}
		if (resultat != null && resultat.issue() == Issue.CONVERTI) {
			return new ModelAndView("redirect:/p/clients/" + client + "/fiche?ok=converti");
		}
		return page(client, fiche.get(), saisie, MSG_NEUTRE, HttpStatus.BAD_REQUEST);
	}

	// ---- erreurs : textes fixes, jamais le message de l'exception

	@ExceptionHandler(RuntimeException.class)
	public ModelAndView erreur(RuntimeException e, HttpServletRequest requete) {
		// Seule la classe est journalisée (la cause peut contenir une saisie) ; jamais de détail à l'écran.
		JOURNAL.log(Level.WARNING, "Erreur dans la conversion en partenaire : {0}", e.getClass().getSimpleName());
		if (htmxOrdinaire(requete)) {
			// bouton : l'emplacement disparaît, sans erreur visible
			return new ModelAndView((modele, rq, rs) -> rs.setStatus(200));
		}
		ModelAndView mav = new ModelAndView(V + "erreur");
		mav.setStatus(HttpStatus.SERVICE_UNAVAILABLE);
		mav.addObject("titre", "Erreur");
		mav.addObject("moduleActif", "partenaires");
		return mav;
	}

	// ---- utilitaires

	/** Identité complète et droit sur la société de session ; vide sinon (refus, sans lire aucune fiche). */
	private Optional<IdentiteCourante> moi() {
		IdentiteCourante courante;
		try {
			courante = identite.courante();
		}
		catch (RuntimeException e) {
			return Optional.empty();
		}
		if (courante == null || courante.userId() == null || courante.societeId() == null || courante.userId() <= 0
				|| courante.societeId() <= 0) {
			return Optional.empty();
		}
		try {
			if (!annuaire.autorise(courante.userId(), courante.societeId(), DROIT)) {
				return Optional.empty();
			}
		}
		catch (SecurityException e) {
			return Optional.empty();
		}
		return Optional.of(courante);
	}

	/**
	 * Fiche du client si, et seulement si : identifiant valide (sans paramètre de chemin), fiche lisible et cohérente,
	 * société de session = partenaire direct du client, client pas déjà partenaire. Toute autre cause : vide (même 404).
	 */
	private Optional<FicheClient> ficheConvertible(String id, HttpServletRequest requete, IdentiteCourante moi) {
		if (!identifiantValide(id, requete)) {
			return Optional.empty();
		}
		long client = Long.parseLong(id);
		Optional<FicheClient> fiche;
		try {
			fiche = annuaire.fiche(client);
		}
		catch (SecurityException e) {
			return Optional.empty();
		}
		if (fiche == null || fiche.isEmpty()) {
			return Optional.empty();
		}
		FicheClient f = fiche.get();
		if (f.partenaireSocieteId() == null || !f.partenaireSocieteId().equals(moi.societeId())) {
			return Optional.empty();
		}
		if (f.resume() == null || f.resume().societeId() == null || f.resume().societeId() != client) {
			return Optional.empty();
		}
		if (f.capacites().contains("PARTENAIRE")) {
			return Optional.empty();
		}
		return fiche;
	}

	/** Vrai seulement si le client est lisible, DIRECT pour la société de session, et déjà partenaire (seul cas du corps vide). */
	private boolean dejaPartenaireDuParent(String id, HttpServletRequest requete, IdentiteCourante moi) {
		if (!identifiantValide(id, requete)) {
			return false;
		}
		long client = Long.parseLong(id);
		try {
			Optional<FicheClient> fiche = annuaire.fiche(client);
			if (fiche == null || fiche.isEmpty()) {
				return false;
			}
			FicheClient f = fiche.get();
			return f.partenaireSocieteId() != null && f.partenaireSocieteId().equals(moi.societeId())
					&& f.resume() != null && f.resume().societeId() != null && f.resume().societeId() == client
					&& f.capacites().contains("PARTENAIRE");
		}
		catch (SecurityException e) {
			return false;
		}
	}

	private static boolean identifiantValide(String identifiant, HttpServletRequest requete) {
		if (identifiant == null || !IDENTIFIANT.matcher(identifiant).matches() || Long.parseLong(identifiant) == 0L) {
			return false;
		}
		String adresse = requete.getRequestURI();
		return adresse != null && !adresse.contains(";") && !adresse.toUpperCase(java.util.Locale.ROOT).contains("%3B");
	}

	/** Requête HTMX ordinaire : HX-Request à true, ni HX-Boosted ni HX-History-Restore-Request. */
	private static boolean htmxOrdinaire(HttpServletRequest requete) {
		return "true".equals(requete.getHeader("HX-Request")) && requete.getHeader("HX-Boosted") == null
				&& requete.getHeader("HX-History-Restore-Request") == null;
	}

	private static boolean texteValide(String valeur) {
		return valeur != null && !valeur.isBlank() && valeur.length() <= MAX;
	}

	/** E-mail : non vide, 255 au plus, un seul @ avec du texte de chaque côté, sans espace. */
	private static boolean emailValide(String email) {
		int a = email == null ? -1 : email.indexOf(64);
		return email != null && !email.isBlank() && email.length() <= MAX && a > 0 && a < email.length() - 1
				&& email.indexOf(64, a + 1) < 0 && email.chars().noneMatch(Character::isWhitespace);
	}

	private static ModelAndView page(long client, FicheClient fiche, Map<String, String> saisie, String erreur,
			HttpStatus statut) {
		ModelAndView mav = new ModelAndView(V + "convertir");
		mav.setStatus(statut);
		mav.addObject("titre", "Faire de ce client un partenaire");
		mav.addObject("moduleActif", "partenaires");
		mav.addObject("clientId", client);
		mav.addObject("nomClient", fiche.resume().nom());
		mav.addObject("sirenClient", fiche.resume().siren());
		mav.addObject("saisie", saisie);
		if (erreur != null) {
			mav.addObject("erreur", erreur);
		}
		return mav;
	}

	/** 404 unique : la même page quelle qu'en soit la cause. */
	private static ModelAndView introuvable(boolean fragment) {
		if (fragment) {
			ModelAndView f = new ModelAndView(V + "ext-introuvable");
			f.setStatus(HttpStatus.NOT_FOUND);
			return f;
		}
		ModelAndView mav = new ModelAndView(V + "convertir-refuse");
		mav.setStatus(HttpStatus.NOT_FOUND);
		mav.addObject("titre", "Introuvable");
		mav.addObject("moduleActif", "partenaires");
		mav.addObject("introuvable", true);
		return mav;
	}

	private static ModelAndView refuse(boolean fragment) {
		if (fragment) {
			ModelAndView f = new ModelAndView(V + "ext-refuse");
			f.setStatus(HttpStatus.FORBIDDEN);
			return f;
		}
		ModelAndView mav = new ModelAndView(V + "convertir-refuse");
		mav.setStatus(HttpStatus.FORBIDDEN);
		mav.addObject("titre", "Accès refusé");
		mav.addObject("moduleActif", "partenaires");
		return mav;
	}

}
