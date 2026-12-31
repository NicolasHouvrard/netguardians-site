package com.logicielpourtous.site.features.plateforme;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import com.logicielpourtous.site.features.commun.AdminPrincipalCourant;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.plateforme.NavigationService.Tuile;
import com.logicielpourtous.site.sdk.ManifestePlugin;
import com.logicielpourtous.site.sdk.ZoneNavigation;

/**
 * Expose à tous les écrans l'attribut {@code apps}, utilisé par le menu d'applications du socle. L'objet est PARESSEUX :
 * rien n'est lu tant qu'un gabarit n'appelle pas {@code apps.tuiles()} (aucun coût pour les écrans qui ne l'utilisent
 * pas), puis la lecture n'a lieu qu'une fois par requête. Toute erreur donne une liste vide (échec fermé).
 * <p>
 * Toujours présent, même sans {@code app.plateforme.actif=true} : l'accueil et les menus du socle en dépendent. Sans
 * plateforme, il n'y a pas de {@link NavigationService} : ni tuiles de plugins, ni tuile « Plugins ».
 */
@ControllerAdvice
public class AppsAdvice {

	/** Absent quand la plateforme de plugins est désactivée. */
	private final NavigationService navigation;

	/** Ce serveur est le Maître (même lecture de {@code app.role} que {@link SurServeurMaitre}). */
	private final boolean maitre;

	/** Absent (ou en panne) : l'utilisateur n'est jamais considéré comme admin principal. */
	private final AdminPrincipalCourant adminPrincipal;

	@Autowired
	public AppsAdvice(ObjectProvider<NavigationService> navigation, Environment environnement,
			ObjectProvider<AdminPrincipalCourant> adminPrincipal) {
		this(navigation.getIfAvailable(), environnement, adminPrincipal.getIfAvailable());
	}

	/** {@code navigation} nul : plateforme désactivée. */
	AppsAdvice(NavigationService navigation, Environment environnement) {
		this(navigation, environnement, (AdminPrincipalCourant) null);
	}

	AppsAdvice(NavigationService navigation, Environment environnement, AdminPrincipalCourant adminPrincipal) {
		this.adminPrincipal = adminPrincipal;
		this.navigation = navigation;
		ServerRoleProperties role = new ServerRoleProperties();
		role.setRole(environnement.getProperty("app.role"));
		this.maitre = role.getRole() == ServerRole.MASTER;
	}

	@ModelAttribute("apps")
	public Apps apps() {
		return new Apps(navigation, maitre, adminPrincipal);
	}

	/**
	 * Tuile prête à afficher : {@code chemin()} est l'adresse serveur COMPLÈTE (même nom que les fragments du socle ;
	 * attention, {@code NavigationService.Tuile#chemin()} est au contraire le chemin brut du manifeste),
	 * {@code icone()} la classe Bootstrap Icons complète, {@code couleur()} un nom de la liste fermée.
	 */
	public record TuileApp(String libelle, String icone, String couleur, String url) {

		public String chemin() {
			return url;
		}

		static TuileApp depuis(Tuile t) {
			String icone = t.icone() == null ? "" : t.icone().startsWith("bi-") ? t.icone().substring(3) : t.icone();
			if (!ManifestePlugin.ICONE_VALIDE.matcher(icone).matches()) {
				icone = "app";
			}
			String couleur = t.couleur() != null && ManifestePlugin.COULEURS_TUILE.contains(t.couleur())
					? t.couleur() : "primaire";
			return new TuileApp(t.libelle(), "bi-" + icone, couleur, t.url());
		}
	}

	/** Tuiles de l'utilisateur courant, lues au premier appel de {@link #tuiles()}. */
	public static final class Apps {

		private static final Logger log = LoggerFactory.getLogger(Apps.class);

		/** Écran du noyau (pas d'un plugin) : réglage du thème du serveur, réservé à ROLE_ADMIN. */
		private static final TuileApp TUILE_APPARENCE = new TuileApp("Apparence", "bi-palette", "primaire",
				"/admin/apparence");

		/** Écran du noyau d'un serveur enrôlé : comptes administrateurs synchronisés depuis le Maître (lecture seule). */
		private static final TuileApp TUILE_ADMINS_FEDERES = new TuileApp("Administrateurs fédérés", "bi-people", "primaire",
				"/admin/administrateurs-federes");

		/** Écran de la plateforme : gestion des plugins, réservé à ROLE_ADMIN et au serveur Maître à plateforme active. */
		private static final TuileApp TUILE_PLUGINS = new TuileApp("Plugins", "bi-puzzle", "primaire",
				"/admin/plugins");

		/**
		 * Écrans du noyau de gestion des serveurs et de la fédération (pages sous {@code /intra/licence} et
		 * {@code /intra/societes}, réservées à ROLE_ADMIN par leurs contrôleurs) : sans ces tuiles, aucun menu n'y mène.
		 */
		private static final TuileApp TUILE_FEDERATION = new TuileApp("Fédération", "bi-diagram-3", "primaire",
				"/intra/licence/federation");

		/** Réglage de l'annuaire lldap du Maître : écriture réservée au rôle ADMIN Serveur. */
		private static final TuileApp TUILE_LLDAP = new TuileApp("Annuaire (lldap)", "bi-journal-bookmark", "primaire",
				"/admin/lldap-config");

		private static final List<TuileApp> TUILES_SERVEURS = List.of(
				new TuileApp("Serveurs", "bi-hdd-network", "primaire", "/intra/licence/serveurs"),
				new TuileApp("Comptes licence", "bi-key", "primaire", "/intra/licence/comptes"),
				TUILE_FEDERATION,
				TUILE_LLDAP,
				new TuileApp("Doublons sociétés", "bi-files", "primaire", "/intra/societes/doublons"));

		/** Écran des demandes de partenariat : administrateur ou gestionnaire du partenaire principal. */
		private static final TuileApp TUILE_DEMANDES_PARTENARIAT = new TuileApp("Demandes de partenariat",
				"bi-person-plus", "primaire", "/intra/demandes-partenariat");

		/** Tuile d'un écran du socle, réservée aux autorités listées. */
		private record TuileSocle(TuileApp tuile, Set<String> roles) {
		}

		private static TuileSocle socle(String libelle, String icone, String url, String... roles) {
			return new TuileSocle(new TuileApp(libelle, icone, "primaire", url),
					Arrays.stream(roles).map(r -> "ROLE_" + r).collect(Collectors.toUnmodifiableSet()));
		}

		/**
		 * Écrans de l'intranet du socle (remplacent les anciens tableaux de bord {@code /intra}) : un administrateur les
		 * voit tous, les autres selon leur rôle.
		 */
		private static final List<TuileSocle> TUILES_INTRA = List.of(
				socle("Fiches clients", "bi-people", "/intra/customers", "ADMIN", "USER"),
				socle("Utilisateurs", "bi-person-gear", "/intra/users", "ADMIN"),
				socle("Rôles", "bi-shield-lock", "/intra/roles", "ADMIN"),
				socle("Équipes", "bi-diagram-2", "/intra/teams", "ADMIN"),
				socle("Messagerie", "bi-envelope", "/intra/mail/accounts", "ADMIN"),
				socle("Paramètres du site", "bi-sliders", "/intra/settings/site", "ADMIN"),
				socle("Société", "bi-building-gear", "/intra/settings/company", "ADMIN"),
				socle("Demandes de société connue", "bi-inbox", "/intra/demandes-societe-connue", "ADMIN"),
				socle("Pages du site", "bi-file-earmark-richtext", "/intra/pages", "ADMIN", "MARKETING"),
				socle("Menu du site", "bi-list", "/intra/menu", "ADMIN", "MARKETING"),
				socle("Médiathèque", "bi-images", "/intra/images", "ADMIN", "MARKETING"));

		/**
		 * Écrans de l'espace client du socle (remplacent l'ancien tableau de bord {@code /espace}) : jamais pour un
		 * administrateur.
		 */
		private static final List<TuileSocle> TUILES_ESPACE = List.of(
				socle("Mon profil", "bi-person-circle", "/espace/profile", "CLIENT", "GESTIONNAIRE"),
				socle("Ma société", "bi-building", "/espace/company", "GESTIONNAIRE"),
				socle("Membres", "bi-people-fill", "/espace/membres", "GESTIONNAIRE"));

		private final NavigationService navigation;

		private final boolean maitre;

		private final AdminPrincipalCourant adminPrincipal;

		private List<TuileApp> tuiles;

		private List<TuileApp> tuilesClient;

		/** {@code navigation} nul : plateforme désactivée. */
		Apps(NavigationService navigation, boolean maitre, AdminPrincipalCourant adminPrincipal) {
			this.navigation = navigation;
			this.maitre = maitre;
			this.adminPrincipal = adminPrincipal;
		}

		public synchronized List<TuileApp> tuiles() {
			if (tuiles == null) {
				List<TuileApp> liste = new ArrayList<>();
				if (navigation != null) {
					try {
						navigation.tuilesAutorisees(null).stream().filter(t -> t.url() != null).map(TuileApp::depuis)
								.forEach(liste::add);
					}
					catch (RuntimeException e) {
						log.warn("Accueil : lecture des applications en échec, liste vide", e);
						liste.clear();
					}
				}
				if (adminDuServeur()) {
					liste.add(TUILE_APPARENCE);
					if (!maitre) {
						liste.add(TUILE_ADMINS_FEDERES);
					}
					if (maitre) {
						// L'écran des plugins n'existe qu'avec la plateforme active.
						if (navigation != null) {
							liste.add(TUILE_PLUGINS);
						}
						boolean adminServeur = rolesCourants().contains("ROLE_ADMIN_SERVEUR");
							// La fédération est réservée au rôle ADMIN Serveur : pas de tuile menant à un refus.
							TUILES_SERVEURS.stream().filter(t -> adminServeur || !(TUILE_FEDERATION.equals(t) || TUILE_LLDAP.equals(t)))
									.forEach(liste::add);
					}
				}
				Set<String> roles = rolesCourants();
				if (roles.contains("ROLE_ADMIN")) {
					TUILES_INTRA.forEach(t -> liste.add(t.tuile()));
				}
				else {
					Stream.concat(TUILES_INTRA.stream(), TUILES_ESPACE.stream())
						.filter(t -> t.roles().stream().anyMatch(roles::contains))
						.forEach(t -> liste.add(t.tuile()));
				}
				if ((roles.contains("ROLE_ADMIN") || roles.contains("ROLE_GESTIONNAIRE_PRINCIPAL")) && peutGererEcransPrincipal()) {
					// L'écran refuse (403) tout autre administrateur : pas de tuile qui mène à un refus.
					liste.add(TUILE_DEMANDES_PARTENARIAT);
				}
				tuiles = List.copyOf(liste);
			}
			return tuiles;
		}

		/**
		 * Applications de l'espace client : tuiles du socle de cet espace filtrées par rôle (jamais pour un
		 * administrateur), puis tuiles de plugins de zone CLIENT. Ne modifie pas {@link #tuiles()}. Une erreur de
		 * lecture des plugins les omet seulement (échec fermé).
		 */
		public synchronized List<TuileApp> tuilesClient() {
			if (tuilesClient == null) {
				Set<String> roles = rolesCourants();
				List<TuileApp> liste = new ArrayList<>();
				if (roles.contains("ROLE_ADMIN")) {
					// Pas d'espace client pour un administrateur, hormis la gestion des membres de la societe de sa session
					// (la page refuse tout compte qui n'en est pas gestionnaire).
					TUILES_ESPACE.stream().filter(t -> "/espace/membres".equals(t.tuile().url()))
							.forEach(t -> liste.add(t.tuile()));
				}
				else {
					TUILES_ESPACE.stream().filter(t -> t.roles().stream().anyMatch(roles::contains))
							.forEach(t -> liste.add(t.tuile()));
					if (navigation != null) {
						try {
							navigation.tuilesAutorisees(null).stream()
									.filter(t -> t.zone() == ZoneNavigation.CLIENT && t.url() != null)
									.map(TuileApp::depuis).forEach(liste::add);
						}
						catch (RuntimeException e) {
							log.warn("Espace client : lecture des applications de plugins en échec, omises", e);
						}
					}
				}
				tuilesClient = List.copyOf(liste);
			}
			return tuilesClient;
		}

		/** Échec fermé : sans vérificateur, ou si la vérification échoue, la réponse est non. */
		private boolean peutGererEcransPrincipal() {
			if (adminPrincipal == null) {
				return false;
			}
			try {
				return adminPrincipal.peutGererEcransPrincipal();
			}
			catch (RuntimeException e) {
				return false;
			}
		}

		/** Autorités du compte connecté ; aucune pour un anonyme ou sans authentification. */
		static Set<String> rolesCourants() {
			Authentication auth = SecurityContextHolder.getContext().getAuthentication();
			if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
				return Set.of();
			}
			return auth.getAuthorities().stream().map(a -> a.getAuthority()).collect(Collectors.toUnmodifiableSet());
		}

		/** Même condition que la règle de sécurité de {@code /admin/**} : rôle ROLE_ADMIN. */
		private static boolean adminDuServeur() {
			Authentication auth = SecurityContextHolder.getContext().getAuthentication();
			return auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
					.anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
		}

	}

}
