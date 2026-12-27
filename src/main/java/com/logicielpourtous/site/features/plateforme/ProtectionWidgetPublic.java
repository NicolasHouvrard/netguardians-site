package com.logicielpourtous.site.features.plateforme;

import com.logicielpourtous.site.sdk.WidgetPublicDeclare;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Protection de la passerelle publique {@code /pub/<plugin>/...} contre l'abus anonyme : jeton d'envoi, champ piège,
 * limitation de débit et taille maximale du corps. Elle s'applique AVANT le plugin, qui n'est jamais appelé pour une
 * requête refusée.
 *
 * <h2>Jeton</h2>
 * Sans état côté serveur : {@code base64url(horodatage[8] || sel[8] || HMAC-SHA256[32])}, soit exactement 64
 * caractères. Le HMAC porte sur {@code <plugin>:<id>}, l'horodatage et le sel : un jeton n'est donc valable que pour
 * le widget pour lequel il a été émis. La clé HMAC n'est jamais le secret brut : elle est dérivée du secret serveur
 * {@code app.jwt.secret} par {@code HMAC-SHA256(secret, "widget-public")} (séparation de domaine : un jeton de widget
 * ne peut servir à rien d'autre, et inversement). Le jeton est valable 2 h, refusé s'il a moins de 2 s (un robot qui
 * poste aussitôt la page lue), et réutilisable pendant sa validité. Chaque affichage en émet un neuf. La comparaison
 * est en temps constant ({@link MessageDigest#isEqual}).
 * <p>
 * Secret par défaut : {@code app.jwt.secret} vaut {@code CHANGEME-min-32-bytes} sans variable
 * {@code APP_JWT_SECRET}. En profil {@code prod}, {@code SecretsProductionGuard} refuse déjà de démarrer avec une valeur
 * par défaut publique (elle vaut pour ce jeton comme pour les JWT : une clé prévisible n'est jamais acceptée en
 * production). Hors production, la valeur par défaut est tolérée (développement, tests) et un avertissement est écrit
 * au démarrage ; un secret vide est refusé partout.
 *
 * <h2>Ordre des contrôles d'un envoi (POST)</h2>
 * <ol>
 * <li><b>taille</b> : sans état, le moins cher, d'abord ; le corps n'est jamais lu au-delà de la borne
 * ({@link FiltreCorpsPublic}) ;</li>
 * <li><b>jeton</b> (présent, bien formé, authentique, lié au widget, ni trop récent ni expiré) : sans état ;</li>
 * <li><b>champ piège</b> {@code site_web} non vide : réponse 200 VIDE, sans en-tête révélateur (le robot ne doit pas
 * apprendre qu'il a été détecté) ;</li>
 * <li><b>débit</b>, par adresse source ET par widget : le SEUL contrôle qui garde un état, donc le dernier. Il ne
 * compte que les envois qui ont passé les trois précédents. Conséquences voulues : une requête invalide (sans jeton,
 * falsifiée, piège rempli) ne consomme aucun quota, donc un robot sans jeton ne peut pas bloquer une adresse partagée
 * légitime ni inonder le compteur ; et le quota d'une victime ne peut pas être épuisé de l'extérieur, puisque la clé
 * est l'adresse source de la connexion (jamais un en-tête fourni par le client).</li>
 * </ol>
 * Un envoi accepté consomme une place même si le plugin échoue ensuite.
 *
 * <h2>Limitation de débit</h2>
 * Fenêtre glissante, trois plafonds appliqués ENSEMBLE (un envoi n'est compté que si les trois l'acceptent) :
 * <ul>
 * <li>au plus {@code limite-par-bloc-48-par-heure} envois acceptés par bloc IPv6 /48 et par widget (défaut 30) : niveau
 * intermédiaire entre l'adresse et le widget, car un opérateur reçoit au moins un /48 (65 536 blocs /64) ; l'IPv4
 * n'a pas de niveau intermédiaire (sa clé est déjà l'adresse entière) ;</li>
 * <li>au plus {@code limite-par-heure} envois acceptés par (adresse normalisée, widget) sur la dernière heure
 * (défaut 10) ;</li>
 * <li>au plus {@code limite-globale-par-heure} envois acceptés par widget, toutes adresses confondues (défaut 200) :
 * c'est la borne qui reste quand l'espace d'adresses de l'appelant est trop vaste pour être compté (IPv6).
 * Ce plafond PROTÈGE LE PLUGIN contre un flot ; en contrepartie, un appelant qui dispose de très nombreuses adresses peut
 * le saturer et refuser ainsi les visiteurs légitimes du widget jusqu'à la fin de la fenêtre (compromis assumé). Pour
 * l'exploitation, un avertissement {@code plafond global atteint pour <plugin>:<id>} est écrit au journal, au plus une
 * fois par minute et par widget, sans adresse ni contenu.</li>
 * </ul>
 * Un refus ne crée ni ne modifie aucune entrée des compteurs et ne consomme aucune place d'aucun plafond ; l'acceptation
 * enregistre les trois ensemble. Les compteurs globaux sont dans une table à part, jamais évincée par des adresses
 * (bornée à {@value #WIDGETS_MAX} widgets distincts, refus fermé au-delà).
 * Adresse normalisée ({@link #cleAdresse}) : IPv4 telle quelle ; IPv6 « IPv4-mappée » ramenée à son IPv4 ; autre IPv6
 * réduite à son préfixe /64 (un abonné reçoit un /64 entier : compter l'adresse complète ne limiterait rien) ; adresse
 * illisible : clé fixe {@code inconnue}. Aucune résolution de nom n'est jamais faite.
 * <p>
 * Mémoire bornée : {@value #ENTREES_MAX} clés au plus ; quand le compteur est plein, la clé la moins récemment utilisée
 * est évincée (sans parcours). Les clés dont tous les envois ont plus d'une heure sont purgées au plus UNE fois par
 * minute (un parcours complet par requête serait un levier de lenteur). Le compteur est local à l'instance (non
 * partagé entre serveurs) et perdu au redémarrage.
 *
 * <h2>Adresse source</h2>
 * {@link HttpServletRequest#getRemoteAddr()} tel que le serveur le calcule. Le code ne lit JAMAIS
 * {@code X-Forwarded-For} lui-même. La configuration livrée pose {@code server.forward-headers-strategy=native} :
 * Tomcat ({@code RemoteIpValve}) ne remplace l'adresse par celle de {@code X-Forwarded-For} que si la connexion
 * vient d'un relais de confiance ({@code server.tomcat.remoteip.internal-proxies}, par défaut les plages privées et
 * la boucle locale) ; une connexion directe d'un client public ne peut donc pas choisir son adresse. Si le serveur
 * est exposé derrière un relais hors de ces plages, il faut l'y déclarer, sinon toutes les requêtes partagent
 * l'adresse du relais (et son quota).
 */
@Component
@ConditionalOnProperty(name = "app.plateforme.actif", havingValue = "true")
public class ProtectionWidgetPublic {

	private static final Logger log = LoggerFactory.getLogger(ProtectionWidgetPublic.class);

	/** Motif de refus, avec son code technique (en-tête {@code X-Widget-Refus}). */
	public enum Refus {
		JETON_ABSENT("jeton-absent"), JETON_INVALIDE("jeton-invalide"), JETON_EXPIRE("jeton-expire"),
		TROP_RAPIDE("trop-rapide"), DEBIT("debit"), TAILLE("taille");

		private final String code;

		Refus(String code) {
			this.code = code;
		}

		public String code() {
			return code;
		}
	}

	static final String MESSAGE_REFUS = "Envoi refusé. Rechargez la page puis réessayez.";

	static final String MESSAGE_DEBIT = "Trop d'envois, réessayez plus tard.";

	/** Nom du champ de formulaire qui porte le jeton. */
	public static final String CHAMP_JETON = "_jeton";

	/** Nom du champ piège (doit rester vide : un humain ne le voit pas). */
	public static final String CHAMP_PIEGE = "site_web";

	static final String SEPARATEUR_DOMAINE = "widget-public";

	/** 8 (horodatage) + 8 (sel) + 32 (HMAC). */
	private static final int OCTETS_JETON = 48;

	/** Longueur exacte d'un jeton en base64url sans remplissage. */
	static final int LONGUEUR_JETON = 64;

	private static final Pattern FORME_JETON = Pattern.compile("[A-Za-z0-9_-]{" + LONGUEUR_JETON + "}");

	static final int ENTREES_MAX = 10_000;

	/** Widgets distincts suivis par le plafond global (garde-fou large ; au-delà, refus fermé). */
	static final int WIDGETS_MAX = 1000;

	private static final long HEURE_MS = 3_600_000L;

	private static final String HMAC = "HmacSHA256";

	private final byte[] cle;

	private final Clock horloge;

	private final long dureeVieMs;

	private final long ageMinMs;

	private final long tailleMax;

	/**
	 * Moteur de gabarits, résolu à la demande (au premier refus, jamais à la construction) : il dépend, via le
	 * résolveur de gabarits de plugins, du gestionnaire de plugins puis de ce routage, donc de cette classe : le
	 * prendre au démarrage ferait une boucle. Le rendu des deux refus (textes constants) est mis en cache.
	 */
	private final java.util.function.Supplier<ITemplateEngine> moteur;

	private final Map<String, String> rendusRefus = new java.util.concurrent.ConcurrentHashMap<>();

	private final SecureRandom hasard = new SecureRandom();

	private final int limiteParHeure;

	private final int limiteGlobaleParHeure;

	private final int limiteBloc48ParHeure;

	private final Limiteur limiteur;

	@Autowired
	public ProtectionWidgetPublic(
			@Value("${app.jwt.secret:${APP_JWT_SECRET:dev-secret-key-must-be-at-least-32-bytes!!}}") String secret,
			@Value("${app.plateforme.widget-public.limite-par-heure:10}") int limiteParHeure,
			@Value("${app.plateforme.widget-public.limite-globale-par-heure:200}") int limiteGlobaleParHeure,
			@Value("${app.plateforme.widget-public.limite-par-bloc-48-par-heure:30}") int limiteBloc48ParHeure,
			@Value("${app.plateforme.widget-public.duree-vie-heures:2}") long dureeVieHeures,
			@Value("${app.plateforme.widget-public.age-min-secondes:2}") long ageMinSecondes,
			@Value("${app.plateforme.widget-public.taille-max:16384}") long tailleMax,
			ObjectProvider<Clock> horloge, ObjectProvider<ITemplateEngine> moteur) {
		this(secret, limiteParHeure, limiteGlobaleParHeure, limiteBloc48ParHeure, dureeVieHeures * HEURE_MS, ageMinSecondes * 1000L, tailleMax,
				horloge.getIfAvailable(Clock::systemUTC), moteur::getIfAvailable);
	}

	/** Pour les tests : durées en millisecondes, horloge et moteur fournis. */
	ProtectionWidgetPublic(String secret, int limiteParHeure, int limiteGlobaleParHeure, int limiteBloc48ParHeure, long dureeVieMs, long ageMinMs, long tailleMax,
			Clock horloge, java.util.function.Supplier<ITemplateEngine> moteur) {
		if (secret == null || secret.isBlank()) {
			throw new IllegalStateException("app.jwt.secret est vide : le jeton des widgets publics ne peut pas être signé.");
		}
		String bas = secret.toLowerCase(java.util.Locale.ROOT);
		if (bas.startsWith("changeme") || bas.startsWith("dev-secret")) {
			log.warn("Widgets publics : le secret de signature a encore sa valeur par défaut publique "
					+ "(tolérée hors profil prod, refusée en prod au démarrage).");
		}
		if (limiteParHeure < 1 || limiteGlobaleParHeure < 1 || limiteBloc48ParHeure < 1 || dureeVieMs < 1 || ageMinMs < 0 || tailleMax < 1) {
			throw new IllegalStateException("Réglages app.plateforme.widget-public.* invalides.");
		}
		this.cle = hmac(secret.getBytes(StandardCharsets.UTF_8), SEPARATEUR_DOMAINE.getBytes(StandardCharsets.UTF_8));
		this.horloge = horloge;
		this.dureeVieMs = dureeVieMs;
		this.ageMinMs = ageMinMs;
		this.tailleMax = tailleMax;
		this.moteur = moteur;
		this.limiteParHeure = limiteParHeure;
		this.limiteGlobaleParHeure = limiteGlobaleParHeure;
		this.limiteBloc48ParHeure = limiteBloc48ParHeure;
		this.limiteur = new Limiteur(horloge);
	}

	long tailleMax() {
		return tailleMax;
	}

	int nombreDeCles() {
		return limiteur.taille();
	}

	int purgesDuCompteur() {
		return limiteur.purges();
	}

	// ---- jeton ----

	/** Émet un jeton neuf lié au widget {@code <plugin>:<id>}. */
	public String emettre(String plugin, String id) {
		byte[] brut = new byte[OCTETS_JETON];
		ByteBuffer tampon = ByteBuffer.wrap(brut);
		tampon.putLong(horloge.millis());
		byte[] sel = new byte[8];
		hasard.nextBytes(sel);
		tampon.put(sel);
		tampon.put(signer(plugin, id, brut));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(brut);
	}

	/** Vide si le jeton est valable pour ce widget maintenant ; sinon le motif du refus. */
	public Optional<Refus> verifier(String plugin, String id, String jeton) {
		if (jeton == null || jeton.isEmpty()) {
			return Optional.of(Refus.JETON_ABSENT);
		}
		if (jeton.length() != LONGUEUR_JETON || !FORME_JETON.matcher(jeton).matches()) {
			return Optional.of(Refus.JETON_INVALIDE);
		}
		byte[] brut;
		try {
			brut = Base64.getUrlDecoder().decode(jeton);
		}
		catch (IllegalArgumentException e) {
			return Optional.of(Refus.JETON_INVALIDE);
		}
		if (brut.length != OCTETS_JETON) {
			return Optional.of(Refus.JETON_INVALIDE);
		}
		byte[] attendu = signer(plugin, id, brut);
		byte[] recu = new byte[32];
		System.arraycopy(brut, 16, recu, 0, 32);
		if (!MessageDigest.isEqual(attendu, recu)) {
			return Optional.of(Refus.JETON_INVALIDE);
		}
		long age = horloge.millis() - ByteBuffer.wrap(brut).getLong();
		if (age < ageMinMs) {
			return Optional.of(Refus.TROP_RAPIDE);
		}
		if (age > dureeVieMs) {
			return Optional.of(Refus.JETON_EXPIRE);
		}
		return Optional.empty();
	}

	/** HMAC (clé dérivée) de {@code <plugin>:<id>}, de l'horodatage et du sel (16 premiers octets de {@code brut}). */
	private byte[] signer(String plugin, String id, byte[] brut) {
		byte[] widget = (plugin + ":" + id).getBytes(StandardCharsets.UTF_8);
		byte[] donnees = new byte[widget.length + 1 + 16];
		System.arraycopy(widget, 0, donnees, 0, widget.length);
		donnees[widget.length] = 0;
		System.arraycopy(brut, 0, donnees, widget.length + 1, 16);
		return hmac(cle, donnees);
	}

	private static byte[] hmac(byte[] cle, byte[] donnees) {
		try {
			Mac mac = Mac.getInstance(HMAC);
			mac.init(new SecretKeySpec(cle, HMAC));
			return mac.doFinal(donnees);
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC-SHA256 indisponible", e);
		}
	}

	// ---- limitation de débit ----

	/**
	 * Place prise (plafond global du widget, bloc /48 pour l'IPv6, adresse) : vide ; sinon délai conseillé avant un
	 * nouvel essai, en secondes. Atomique : un refus ne crée ni ne modifie aucune entrée, l'acceptation enregistre les
	 * trois ensemble.
	 */
	Optional<Long> prendrePlace(String adresse, String plugin, String id) {
		String widget = plugin + ":" + id;
		String cle = cleAdresse(adresse);
		Limiteur.Decision d = limiteur.prendre(widget, cle + "|" + widget, limiteParHeure, bloc48(cle, widget),
				limiteBloc48ParHeure, limiteGlobaleParHeure);
		if (d.journaliser()) {
			log.warn("Widgets publics : plafond global atteint pour {} (les envois sont refuses jusqu'a la fin de la fenetre)",
					widget);
		}
		return d.attente() == null ? Optional.empty() : Optional.of(d.attente());
	}

	/** Clé du bloc /48 d'une clé IPv6 ({@code v6/aaaa:bbbb:cccc:dddd}), ou {@code null} (IPv4, inconnue). */
	private static String bloc48(String cle, String widget) {
		return cle.startsWith("v6/") ? cle.substring(0, "v6/aaaa:bbbb:cccc".length()) + "/48|" + widget : null;
	}

	int compteAdresse(String adresse, String plugin, String id) {
		String widget = plugin + ":" + id;
		return limiteur.compte(Limiteur.Table.ADRESSES, cleAdresse(adresse) + "|" + widget);
	}

	int compteGlobal(String plugin, String id) {
		return limiteur.compte(Limiteur.Table.GLOBAUX, plugin + ":" + id);
	}

	int compteBloc(String adresse, String plugin, String id) {
		String bloc = bloc48(cleAdresse(adresse), plugin + ":" + id);
		return bloc == null ? 0 : limiteur.compte(Limiteur.Table.BLOCS, bloc);
	}

	int nombreDeBlocs() {
		return limiteur.taille(Limiteur.Table.BLOCS);
	}

	int nombreDeGlobaux() {
		return limiteur.taille(Limiteur.Table.GLOBAUX);
	}

	private static final java.util.regex.Pattern IPV4 = java.util.regex.Pattern
			.compile("\\d{1,3}(?:\\.\\d{1,3}){3}");

	private static final java.util.regex.Pattern IPV6 = java.util.regex.Pattern.compile("[0-9a-f:.]*:[0-9a-f:.]*");

	/**
	 * Clé de débit d'une adresse source (voir la Javadoc de la classe). Ne lève jamais d'exception et ne résout jamais
	 * de nom : seules des adresses LITTÉRALES (chiffres, {@code a-f}, {@code :} et {@code .}) sont analysées.
	 */
	static String cleAdresse(String adresse) {
		if (adresse == null) {
			return "inconnue";
		}
		String a = adresse.strip().toLowerCase(java.util.Locale.ROOT);
		if (a.startsWith("[") && a.endsWith("]")) {
			a = a.substring(1, a.length() - 1);
		}
		int zone = a.indexOf('%');
		if (zone >= 0) {
			a = a.substring(0, zone);
		}
		if (a.length() > 45 || !(IPV4.matcher(a).matches() || IPV6.matcher(a).matches())) {
			return "inconnue";
		}
		try {
			// ofLiteral (JDK 22+) : n'analyse QUE des litteraux, ne resout jamais de nom (getByName enverrait au
			// resolveur une chaine comme "999.1.1.1" ou ".:").
			java.net.InetAddress ip = java.net.InetAddress.ofLiteral(a);
			if (ip instanceof java.net.Inet4Address) {
				return ip.getHostAddress(); // IPv4, ou IPv6 IPv4-mappée déjà ramenée à l'IPv4 par le JDK
			}
			byte[] o = ip.getAddress();
			return String.format("v6/%02x%02x:%02x%02x:%02x%02x:%02x%02x", o[0], o[1], o[2], o[3], o[4], o[5], o[6],
					o[7]);
		}
		catch (RuntimeException e) {
			return "inconnue";
		}
	}

	/**
	 * Fenêtres glissantes d'une heure, en trois tables SÉPARÉES : adresses (clé = adresse normalisée + widget), blocs
	 * /48 IPv6 (clé = bloc + widget) et compteurs globaux (clé = widget). Les deux premières sont bornées par
	 * {@link #ENTREES_MAX} (éviction de la plus ancienne entrée ENREGISTRÉE) ; les compteurs globaux ne sont JAMAIS
	 * évincés par des adresses : leur table est bornée par {@link #WIDGETS_MAX} widgets distincts (au-delà, refus fermé :
	 * un widget inconnu du compteur n'est pas servi).
	 * <p>
	 * Règle : {@link #prendre} lit sans créer, vérifie les trois plafonds (global, bloc, adresse) et ne crée ni ne
	 * modifie aucune entrée tant que l'envoi n'est pas accepté par les trois ; un refus ne consomme donc rien et ne crée
	 * rien, et l'acceptation enregistre les trois sous le même verrou. La purge des entrées périmées a lieu au plus
	 * une fois par minute.
	 */
	static final class Limiteur {

		enum Table { ADRESSES, BLOCS, GLOBAUX }

		/** Résultat : {@code attente} (secondes) vaut {@code null} si l'envoi est accepté. */
		record Decision(Long attente, boolean journaliser) {
		}

		private static final long PERIODE_PURGE_MS = 60_000L;

		private static final long PERIODE_JOURNAL_MS = 60_000L;

		private final Clock horloge;

		private final Map<String, ArrayDeque<Long>> adresses = new LinkedHashMap<>();

		private final Map<String, ArrayDeque<Long>> blocs = new LinkedHashMap<>();

		private final Map<String, ArrayDeque<Long>> globaux = new LinkedHashMap<>();

		private final Map<String, Long> dernierJournal = new java.util.HashMap<>();

		private long dernierNettoyage;

		private int purges;

		Limiteur(Clock horloge) {
			this.horloge = horloge;
			this.dernierNettoyage = horloge.millis();
		}

		private Map<String, ArrayDeque<Long>> table(Table t) {
			return switch (t) {
				case ADRESSES -> adresses;
				case BLOCS -> blocs;
				case GLOBAUX -> globaux;
			};
		}

		synchronized int taille(Table t) {
			return table(t).size();
		}

		synchronized int taille() {
			return adresses.size();
		}

		/** Nombre de parcours complets de purge réalisés (pour les tests). */
		synchronized int purges() {
			return purges;
		}

		/** Envois comptés dans la fenêtre pour cette clé (lecture seule). */
		synchronized int compte(Table t, String cle) {
			ArrayDeque<Long> instants = table(t).get(cle);
			return instants == null ? 0 : valides(instants, horloge.millis());
		}

		synchronized Decision prendre(String widget, String cleAdresse, int limiteAdresse, String cleBloc,
				int limiteBloc, int limiteGlobale) {
			long maintenant = horloge.millis();
			if (maintenant - dernierNettoyage >= PERIODE_PURGE_MS) {
				purger(maintenant);
			}
			ArrayDeque<Long> global = globaux.get(widget);
			if (global == null && globaux.size() >= WIDGETS_MAX) {
				return new Decision(HEURE_MS / 1000L, false); // refus ferme : table des widgets pleine
			}
			Long attente = null;
			boolean globalAtteint = false;
			Long a = attente(global, limiteGlobale, maintenant);
			if (a != null) {
				globalAtteint = true;
				attente = a;
			}
			a = attente(cleBloc == null ? null : blocs.get(cleBloc), limiteBloc, maintenant);
			attente = plusLong(attente, a);
			a = attente(adresses.get(cleAdresse), limiteAdresse, maintenant);
			attente = plusLong(attente, a);
			if (attente != null) {
				boolean journaliser = false;
				if (globalAtteint) {
					Long dernier = dernierJournal.get(widget);
					if (dernier == null || maintenant - dernier >= PERIODE_JOURNAL_MS) {
						dernierJournal.put(widget, maintenant);
						journaliser = true;
					}
				}
				return new Decision(attente, journaliser);
			}
			// Accepte par les trois : enregistrement atomique (le verrou est tenu).
			if (global == null) {
				global = new ArrayDeque<>();
				globaux.put(widget, global);
			}
			global.addLast(maintenant);
			if (cleBloc != null) {
				enregistrer(blocs, cleBloc, maintenant);
			}
			enregistrer(adresses, cleAdresse, maintenant);
			return new Decision(null, false);
		}

		private static Long plusLong(Long x, Long y) {
			return x == null ? y : y == null ? x : Long.valueOf(Math.max(x, y));
		}

		/** Ajoute un instant, en créant l'entrée (éviction de la plus ancienne si la table est pleine) ; rafraîchit l'ordre. */
		private static void enregistrer(Map<String, ArrayDeque<Long>> table, String cle, long maintenant) {
			ArrayDeque<Long> instants = table.remove(cle);
			if (instants == null) {
				if (table.size() >= ENTREES_MAX) {
					Iterator<String> plusAncienne = table.keySet().iterator();
					plusAncienne.next();
					plusAncienne.remove();
				}
				instants = new ArrayDeque<>();
			}
			instants.addLast(maintenant);
			table.put(cle, instants);
		}

		/** Nombre d'envois encore dans la fenêtre (retire les instants périmés : aucune entrée n'est créée). */
		private static int valides(ArrayDeque<Long> instants, long maintenant) {
			while (!instants.isEmpty() && maintenant - instants.peekFirst() >= HEURE_MS) {
				instants.removeFirst();
			}
			return instants.size();
		}

		/** Secondes avant qu'une place se libère, ou {@code null} s'il en reste une. */
		private static Long attente(ArrayDeque<Long> instants, int limite, long maintenant) {
			if (instants == null || valides(instants, maintenant) < limite) {
				return null;
			}
			long reste = HEURE_MS - (maintenant - instants.peekFirst());
			return Math.max(1L, (reste + 999L) / 1000L);
		}

		private void purger(long maintenant) {
			dernierNettoyage = maintenant;
			purges++;
			adresses.values().removeIf(i -> i.isEmpty() || maintenant - i.peekLast() >= HEURE_MS);
			blocs.values().removeIf(i -> i.isEmpty() || maintenant - i.peekLast() >= HEURE_MS);
			globaux.values().removeIf(i -> i.isEmpty() || maintenant - i.peekLast() >= HEURE_MS);
			dernierJournal.keySet().removeIf(w -> !globaux.containsKey(w));
		}

	}

	// ---- intercepteur de la chaîne /pub ----

	/** Intercepteur du widget {@code plugin}/{@code widget}, à poser sur la chaîne d'un gestionnaire {@code /pub}. */
	HandlerInterceptor intercepteur(String plugin, WidgetPublicDeclare widget) {
		return new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest requete, HttpServletResponse reponse, Object handler)
					throws IOException {
				if (!"POST".equals(requete.getMethod())) {
					return true;
				}
				// Un traitement asynchrone rejoue preHandle : seul le passage initial est controle (et compte).
				if (requete.getDispatcherType() == jakarta.servlet.DispatcherType.ASYNC) {
					return true;
				}
				return controlerEnvoi(plugin, widget, requete, reponse);
			}

			@Override
			public void postHandle(HttpServletRequest requete, HttpServletResponse reponse, Object handler,
					ModelAndView mav) {
				// GET, et POST accepte qui reaffiche une vue (formulaire avec message) : jeton neuf, age minimal
				// compte depuis son emission.
				boolean get = "GET".equals(requete.getMethod());
				boolean post = "POST".equals(requete.getMethod());
				if (!(get || post) || mav == null || !mav.hasView() || (mav.getViewName() != null
						&& (mav.getViewName().startsWith("redirect:") || mav.getViewName().startsWith("forward:")))) {
					return;
				}
				mav.addObject("jetonPublic", emettre(plugin, widget.id()));
				mav.addObject("urlEnvoiPublic",
						widget.cheminEnvoi() == null ? null : RoutagePlugins.PREFIXE_PUB + plugin + widget.cheminEnvoi());
			}
		};
	}

	private boolean controlerEnvoi(String plugin, WidgetPublicDeclare widget, HttpServletRequest requete,
			HttpServletResponse reponse) throws IOException {
		// 1. Taille.
		if (Boolean.TRUE.equals(requete.getAttribute(FiltreCorpsPublic.ATTRIBUT_DEPASSE))
				|| FiltreCorpsPublic.longueurDeclaree(requete) > tailleMax) {
			refuser(reponse, Refus.TAILLE);
			return false;
		}
		// 2. Jeton (un seul champ _jeton : un doublon est une anomalie).
		String[] valeurs = requete.getParameterValues(CHAMP_JETON);
		Optional<Refus> refus = valeurs == null || valeurs.length == 0 ? Optional.of(Refus.JETON_ABSENT)
				: valeurs.length > 1 ? Optional.of(Refus.JETON_INVALIDE) : verifier(plugin, widget.id(), valeurs[0]);
		if (refus.isPresent()) {
			refuser(reponse, refus.get());
			return false;
		}
		// 3. Champ piège : 200 vide, aucun indice pour le robot.
		String[] piege = requete.getParameterValues(CHAMP_PIEGE);
		if (piege != null) {
			for (String v : piege) {
				if (v != null && !v.isEmpty()) {
					reponse.setStatus(HttpServletResponse.SC_OK);
					reponse.setHeader("Cache-Control", "no-store");
					reponse.setContentType("text/html;charset=UTF-8");
					return false;
				}
			}
		}
		// 4. Débit (seul contrôle avec état : en dernier).
		Optional<Long> attente = prendrePlace(requete.getRemoteAddr(), plugin, widget.id());
		if (attente.isPresent()) {
			reponse.setHeader("Retry-After", Long.toString(attente.get()));
			refuser(reponse, Refus.DEBIT);
			return false;
		}
		return true;
	}

	/** Refus neutre : 200, fragment du cœur au texte fixe, jamais mis en cache, code technique en en-tête interne. */
	private void refuser(HttpServletResponse reponse, Refus motif) throws IOException {
		reponse.setStatus(HttpServletResponse.SC_OK);
		reponse.setHeader("Cache-Control", "no-store");
		reponse.setHeader("X-Widget-Refus", motif.code());
		reponse.setContentType("text/html;charset=UTF-8");
		reponse.setCharacterEncoding("UTF-8");
		reponse.getWriter().write(fragmentRefus(motif == Refus.DEBIT ? MESSAGE_DEBIT : MESSAGE_REFUS));
		reponse.getWriter().flush();
	}

	private String fragmentRefus(String message) {
		String connu = rendusRefus.get(message);
		if (connu != null) {
			return connu;
		}
		ITemplateEngine moteur = this.moteur.get();
		if (moteur != null) {
			try {
				Context ctx = new Context(java.util.Locale.FRENCH);
				ctx.setVariable("message", message);
				String rendu = moteur.process("socle/fragments/widget-public", Set.of("refus"), ctx);
				rendusRefus.put(message, rendu);
				return rendu;
			}
			catch (RuntimeException e) {
				log.warn("Widgets publics : fragment de refus indisponible, texte de secours", e);
			}
		}
		return "<div class=\"alert alert-warning widget-public-refus\" role=\"alert\">" + message.replace("'", "&#39;")
				+ "</div>";
	}

}
