package com.logicielpourtous.site.sdk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Manifeste d'un plugin, lu depuis son fichier {@code plugin.properties}. */
public record ManifestePlugin(
		String nom,
		String version,
		String coeurMin,
		String coeurMax,
		ModeMiseAJour miseAJour,
		String paquet,
		String configuration,
		List<String> dependances,
		List<String> tablesReferencees,
		List<EntreeNavigation> entrees,
		List<BlocFiche> blocs,
		List<ExtensionUi> extensions,
		List<WidgetPublicDeclare> widgetsPublics) {

	/** Emplacement : segments en minuscules séparés par des points, au moins deux (ex. {@code clients.fiche.onglets}). */
	public static final Pattern EMPLACEMENT_VALIDE = Pattern.compile("^[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+$");

	private static final Pattern CHEMIN_EXT_VALIDE = Pattern.compile("^/[A-Za-z0-9/_\\-.?=&{}]*$");

	private static final Pattern QUERY_EXT_VALIDE = Pattern.compile("^[A-Za-z0-9_=&{}-]*$");

	private static final Pattern ORDRE_VALIDE = Pattern.compile("^[0-9]{1,4}$");

	private static final Pattern ID_WIDGET_VALIDE = Pattern.compile("^[a-z][a-z0-9-]{0,39}$");

	private static final Pattern CHEMIN_PUB_VALIDE = Pattern.compile("^(/[A-Za-z0-9_-][A-Za-z0-9_.-]*)+$");

	/** Manifeste sans extensions d'écran (liste vide). */
	public ManifestePlugin(String nom, String version, String coeurMin, String coeurMax, ModeMiseAJour miseAJour,
			String paquet, String configuration, List<String> dependances, List<String> tablesReferencees,
			List<EntreeNavigation> entrees, List<BlocFiche> blocs) {
		this(nom, version, coeurMin, coeurMax, miseAJour, paquet, configuration, dependances, tablesReferencees,
				entrees, blocs, List.of(), List.of());
	}

	/** Manifeste sans widgets publics (liste vide). */
	public ManifestePlugin(String nom, String version, String coeurMin, String coeurMax, ModeMiseAJour miseAJour,
			String paquet, String configuration, List<String> dependances, List<String> tablesReferencees,
			List<EntreeNavigation> entrees, List<BlocFiche> blocs, List<ExtensionUi> extensions) {
		this(nom, version, coeurMin, coeurMax, miseAJour, paquet, configuration, dependances, tablesReferencees,
				entrees, blocs, extensions, List.of());
	}

	/** Nom sûr : il sert tel quel dans {@code plugin_<nom>}, {@code flyway_schema_history_<nom>} et {@code /api/plugins/<nom>}. */
	public static final Pattern NOM_VALIDE = Pattern.compile("^[a-z][a-z0-9_]{0,39}$");

	/** Droit sûr : il est comparé tel quel aux droits de l'utilisateur. */
	public static final Pattern DROIT_VALIDE = Pattern.compile("^[a-z][a-z0-9_.]{0,59}$");

	/** Icône sûre : nom d'icône Bootstrap Icons, rendu {@code bi bi-<icône>} (jamais interprété comme HTML ou CSS). */
	public static final Pattern ICONE_VALIDE = Pattern.compile("^[a-z0-9-]{1,40}$");

	/** Couleurs de tuile autorisées (liste fermée : correspondent aux classes CSS {@code app-couleur-*}). */
	public static final java.util.Set<String> COULEURS_TUILE = java.util.Set.of("primaire", "violet", "sarcelle",
			"orange", "ambre", "rose", "ardoise", "vert");

	/** Le nom est validé quelle que soit la façon de construire le manifeste (il entre dans du SQL et des URL). */
	public ManifestePlugin {
		if (nom == null || !NOM_VALIDE.matcher(nom).matches()) {
			throw new IllegalArgumentException("Nom de plugin invalide dans le manifeste : '" + nom
					+ "' (attendu : " + NOM_VALIDE.pattern()
					+ ", car le nom entre dans des noms de schéma et de table SQL et dans des URL)");
		}
		extensions = extensions == null ? List.of() : List.copyOf(extensions);
		widgetsPublics = widgetsPublics == null ? List.of() : List.copyOf(widgetsPublics);
	}

	public static ManifestePlugin depuis(Properties p) {
		String miseAJour = obligatoire(p, "mise-a-jour");
		ModeMiseAJour mode = switch (miseAJour.toLowerCase()) {
			case "chaud" -> ModeMiseAJour.CHAUD;
			case "coeur" -> ModeMiseAJour.COEUR;
			default -> throw new IllegalArgumentException(
					"Valeur inconnue pour 'mise-a-jour' : " + miseAJour + " (attendu : chaud ou coeur)");
		};
		return new ManifestePlugin(
				obligatoire(p, "nom"),
				obligatoire(p, "version"),
				obligatoire(p, "coeur-min"),
				facultative(p, "coeur-max"),
				mode,
				obligatoire(p, "paquet"),
				obligatoire(p, "configuration"),
				liste(p, "dependances"),
				liste(p, "tables-referencees"),
				entrees(p),
				blocs(p),
				extensions(p),
				widgetsPublics(p));
	}

	/** Lit {@code entree.1}, {@code entree.2}, … : {@code ZONE|libellé|icône|chemin|droit[|couleur]}. */
	private static List<EntreeNavigation> entrees(Properties p) {
		List<EntreeNavigation> entrees = new ArrayList<>();
		for (int n = 1; p.getProperty("entree." + n) != null; n++) {
			String cle = "entree." + n;
			String[] champs = champs(p.getProperty(cle), 5, 6, cle, "ZONE|libellé|icône|chemin|droit[|couleur]");
			ZoneNavigation zone;
			try {
				zone = ZoneNavigation.valueOf(champs[0]);
			}
			catch (IllegalArgumentException e) {
				throw new IllegalArgumentException("Zone inconnue dans " + cle + " : '" + court(champs[0])
						+ "' (attendu : " + Arrays.toString(ZoneNavigation.values()) + ")");
			}
			verifierChemin(champs[3], cle);
			verifierDroit(champs[4], cle);
			if (!ICONE_VALIDE.matcher(champs[2]).matches()) {
				throw new IllegalArgumentException("icône invalide dans " + cle + " : '" + court(champs[2])
						+ "' (attendu : " + ICONE_VALIDE.pattern() + ")");
			}
			String couleur = champs.length == 6 ? champs[5] : EntreeNavigation.COULEUR_PAR_DEFAUT;
			if (!COULEURS_TUILE.contains(couleur)) {
				throw new IllegalArgumentException("couleur invalide dans " + cle + " : '" + court(couleur)
						+ "' (attendu : " + new TreeSet<>(COULEURS_TUILE) + ")");
			}
			entrees.add(new EntreeNavigation(zone, champs[1], champs[2], champs[3], champs[4], couleur));
		}
		verifierNumerotation(p, "entree.", entrees.size());
		return List.copyOf(entrees);
	}

	/** Lit {@code bloc.1}, {@code bloc.2}, … : {@code id|libellé|chemin|droit}. */
	private static List<BlocFiche> blocs(Properties p) {
		List<BlocFiche> blocs = new ArrayList<>();
		for (int n = 1; p.getProperty("bloc." + n) != null; n++) {
			String cle = "bloc." + n;
			String[] champs = champs(p.getProperty(cle), 4, cle, "id|libellé|chemin|droit");
			if (!NOM_VALIDE.matcher(champs[0]).matches()) {
				throw new IllegalArgumentException("id de bloc invalide dans " + cle + " : '" + court(champs[0])
						+ "' (attendu : " + NOM_VALIDE.pattern() + ")");
			}
			verifierChemin(champs[2], cle);
			verifierDroit(champs[3], cle);
			blocs.add(new BlocFiche(champs[0], champs[1], champs[2], champs[3]));
		}
		verifierNumerotation(p, "bloc.", blocs.size());
		return List.copyOf(blocs);
	}

	/** Lit {@code ext.1}, {@code ext.2}, … : {@code emplacement|libellé|chemin|droit|ordre}. */
	private static List<ExtensionUi> extensions(Properties p) {
		List<ExtensionUi> extensions = new ArrayList<>();
		for (int n = 1; p.getProperty("ext." + n) != null; n++) {
			String cle = "ext." + n;
			String[] champs = champs(p.getProperty(cle), 5, cle, "emplacement|libellé|chemin|droit|ordre");
			if (champs[0].length() > 80 || !EMPLACEMENT_VALIDE.matcher(champs[0]).matches()) {
				throw new IllegalArgumentException("emplacement invalide dans " + cle + " : '" + court(champs[0])
						+ "' (attendu : " + EMPLACEMENT_VALIDE.pattern() + ", 80 caractères au plus)");
			}
			verifierLibelle(champs[1], cle);
			verifierCheminExtension(champs[2], cle);
			verifierDroit(champs[3], cle);
			if (!ORDRE_VALIDE.matcher(champs[4]).matches()) {
				throw new IllegalArgumentException("ordre invalide dans " + cle + " : '" + court(champs[4])
						+ "' (attendu : entier de 0 à 9999)");
			}
			extensions.add(new ExtensionUi(champs[0], champs[1], champs[2], champs[3], Integer.parseInt(champs[4])));
		}
		verifierNumerotation(p, "ext.", extensions.size());
		return List.copyOf(extensions);
	}

	/** Lit {@code pub.1}, {@code pub.2}, … : {@code id|libellé|cheminAffichage[|cheminEnvoi]}. */
	private static List<WidgetPublicDeclare> widgetsPublics(Properties p) {
		List<WidgetPublicDeclare> widgets = new ArrayList<>();
		Set<String> ids = new HashSet<>();
		Set<String> chemins = new HashSet<>();
		for (int n = 1; p.getProperty("pub." + n) != null; n++) {
			String cle = "pub." + n;
			String[] champs = champs(p.getProperty(cle), 3, 4, cle, "id|libellé|cheminAffichage[|cheminEnvoi]");
			if (!ID_WIDGET_VALIDE.matcher(champs[0]).matches()) {
				throw new IllegalArgumentException("id de widget invalide dans " + cle + " : '" + court(champs[0])
						+ "' (attendu : " + ID_WIDGET_VALIDE.pattern() + ")");
			}
			if (!ids.add(champs[0])) {
				throw new IllegalArgumentException("id de widget en double dans " + cle + " : '" + champs[0] + "'");
			}
			verifierLibelle(champs[1], cle);
			if (champs[1].chars().anyMatch(c -> c == '<' || c == '>' || c == 0x2028 || c == 0x2029)) {
				throw new IllegalArgumentException("libellé invalide dans " + cle + " : '" + court(champs[1])
						+ "' (les caractères <, > et les séparateurs de ligne Unicode sont interdits)");
			}
			verifierCheminPublic(champs[2], cle);
			verifierSansChevauchement(chemins, champs[2], cle);
			String envoi = null;
			if (champs.length == 4) {
				envoi = champs[3];
				verifierCheminPublic(envoi, cle);
				if (envoi.equals(champs[2])) {
					throw new IllegalArgumentException("chemin d'envoi identique au chemin d'affichage dans " + cle
							+ " : '" + court(envoi) + "'");
				}
				verifierSansChevauchement(chemins, envoi, cle);
			}
			widgets.add(new WidgetPublicDeclare(champs[0], champs[1], champs[2], envoi));
		}
		verifierNumerotation(p, "pub.", widgets.size());
		return List.copyOf(widgets);
	}

	/** Un chemin ne peut servir qu'une fois dans un plugin, sans tenir compte de la casse. */
	private static void verifierSansChevauchement(Set<String> chemins, String chemin, String cle) {
		if (!chemins.add(chemin.toLowerCase(java.util.Locale.ROOT))) {
			throw new IllegalArgumentException("chemin déjà utilisé par un autre widget public dans " + cle + " : '"
					+ court(chemin) + "' (comparaison sans tenir compte de la casse)");
		}
	}

	/** Chemin de widget public : jeu de caractères fermé, segments non vides sans {@code .} ni {@code ..}, sans barre finale. */
	private static void verifierCheminPublic(String chemin, String cle) {
		verifierChemin(chemin, cle);
		if (chemin.length() > 200 || chemin.contains("..") || !CHEMIN_PUB_VALIDE.matcher(chemin).matches()) {
			throw new IllegalArgumentException("chemin invalide dans " + cle + " : '" + court(chemin)
					+ "' (200 caractères au plus, segments A-Z a-z 0-9 _ - . séparés par /, sans barre finale, sans « .. » ni segment commençant par un point ; ni variable ni paramètre)");
		}
	}

	private static void verifierLibelle(String libelle, String cle) {
		boolean controle = libelle.chars().anyMatch(Character::isISOControl);
		if (libelle.isEmpty() || libelle.length() > 60 || controle) {
			throw new IllegalArgumentException("libellé invalide dans " + cle + " : '" + court(libelle)
					+ "' (attendu : 1 à 60 caractères, sans caractère de contrôle)");
		}
	}

	/** Chemin d'extension : au plus un {@code {id}}, jeu de caractères fermé, ni {@code ..} ni {@code //}. */
	private static void verifierCheminExtension(String chemin, String cle) {
		verifierChemin(chemin, cle);
		String sansMarqueur = chemin.replaceFirst("\\{id\\}", "");
		int q = chemin.indexOf('?');
		boolean valide = chemin.length() <= 200 && CHEMIN_EXT_VALIDE.matcher(chemin).matches()
				&& !chemin.contains("..") && !chemin.contains("//") && !sansMarqueur.contains("{")
				&& !sansMarqueur.contains("}") && (q < 0 || (chemin.indexOf('?', q + 1) < 0
						&& QUERY_EXT_VALIDE.matcher(chemin.substring(q + 1)).matches()));
		if (!valide) {
			throw new IllegalArgumentException("chemin invalide dans " + cle + " : '" + court(chemin)
					+ "' (200 caractères au plus, un seul {id}, caractères A-Z a-z 0-9 / _ - . ? = &)");
		}
	}

	/** Toute clé {@code prefixe*} non lue par la boucle contiguë (trou, {@code .0}, {@code .x}, {@code .01}) est refusée. */
	private static void verifierNumerotation(Properties p, String prefixe, int lues) {
		for (String cle : new TreeSet<>(p.stringPropertyNames())) {
			if (cle.startsWith(prefixe) && !estLue(cle, prefixe, lues)) {
				throw new IllegalArgumentException("Clé " + cle + " non contiguë ou hors numérotation (attendu : "
						+ prefixe + "1, " + prefixe + "2, …)");
			}
		}
	}

	private static boolean estLue(String cle, String prefixe, int lues) {
		for (int n = 1; n <= lues; n++) {
			if (cle.equals(prefixe + n)) {
				return true;
			}
		}
		return false;
	}

	private static String[] champs(String valeur, int attendus, String cle, String format) {
		return champs(valeur, attendus, attendus, cle, format);
	}

	private static String[] champs(String valeur, int min, int max, String cle, String format) {
		String[] champs = valeur.split("\\|", -1);
		if (champs.length < min || champs.length > max) {
			throw new IllegalArgumentException("Format invalide pour " + cle + " : '" + court(valeur)
					+ "' (attendu : " + format + ")");
		}
		for (int i = 0; i < champs.length; i++) {
			champs[i] = champs[i].trim();
		}
		return champs;
	}

	/** Valeur du manifeste tronquée pour un message d'erreur (jamais d'écho d'une entrée démesurée). */
	private static String court(String valeur) {
		return valeur.length() <= 60 ? valeur : valeur.substring(0, 60) + "…";
	}

	private static void verifierChemin(String chemin, String cle) {
		if (!chemin.startsWith("/")) {
			throw new IllegalArgumentException("chemin invalide dans " + cle + " : '" + court(chemin)
					+ "' (doit commencer par /)");
		}
	}

	private static void verifierDroit(String droit, String cle) {
		if (!DROIT_VALIDE.matcher(droit).matches()) {
			throw new IllegalArgumentException("droit invalide dans " + cle + " : '" + court(droit)
					+ "' (attendu : " + DROIT_VALIDE.pattern() + ")");
		}
	}

	private static String obligatoire(Properties p, String cle) {
		String valeur = p.getProperty(cle);
		if (valeur == null || valeur.isBlank()) {
			throw new IllegalArgumentException("Clé obligatoire absente du manifeste : " + cle);
		}
		return valeur.trim();
	}

	private static String facultative(Properties p, String cle) {
		String valeur = p.getProperty(cle);
		return valeur == null || valeur.isBlank() ? null : valeur.trim();
	}

	private static List<String> liste(Properties p, String cle) {
		String valeur = p.getProperty(cle);
		if (valeur == null || valeur.isBlank()) {
			return List.of();
		}
		return Arrays.stream(valeur.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
	}
}
