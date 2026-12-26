package com.logicielpourtous.site.features.plateforme;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import com.logicielpourtous.site.features.plateforme.AppsAdvice.Apps;
import com.logicielpourtous.site.sdk.ZoneNavigation;

/**
 * Expose à tous les écrans l'attribut {@code espaces} : la liste des espaces entre lesquels l'utilisateur connecté peut
 * naviguer (menu « Espaces » de la barre commune). Comme {@link AppsAdvice}, l'objet est PARESSEUX : rien n'est calculé
 * tant qu'un gabarit n'appelle pas {@code espaces.liste()}, puis le calcul n'a lieu qu'une fois par requête. Toute
 * erreur donne une liste vide (échec fermé).
 * <p>
 * Aucune règle de droit n'est dupliquée : l'espace des clients du partenaire se déduit des tuiles que le service de
 * navigation a déjà filtrées selon les droits.
 */
@ControllerAdvice
public class EspacesAdvice {

	/** Absent quand la plateforme de plugins est désactivée. */
	private final NavigationService navigation;

	@Autowired
	public EspacesAdvice(ObjectProvider<NavigationService> navigation) {
		this(navigation.getIfAvailable());
	}

	/** {@code navigation} nul : plateforme désactivée. */
	EspacesAdvice(NavigationService navigation) {
		this.navigation = navigation;
	}

	@ModelAttribute("espaces")
	public Espaces espaces() {
		return new Espaces(navigation);
	}

	/** Un espace vers lequel l'utilisateur peut aller : {@code icone} est la classe Bootstrap Icons complète. */
	public record EspaceAcces(String cle, String libelle, String icone, String url) {
	}

	/** Espaces de l'utilisateur courant, calculés au premier appel de {@link #liste()}. */
	public static final class Espaces {

		private static final Logger log = LoggerFactory.getLogger(Espaces.class);

		private final NavigationService navigation;

		private List<EspaceAcces> liste;

		/** {@code navigation} nul : plateforme désactivée. */
		Espaces(NavigationService navigation) {
			this.navigation = navigation;
		}

		public synchronized List<EspaceAcces> liste() {
			if (liste == null) {
				try {
					liste = List.copyOf(calculer());
				}
				catch (RuntimeException e) {
					log.warn("Barre commune : calcul des espaces en échec, liste vide", e);
					liste = List.of();
				}
			}
			return liste;
		}

		private List<EspaceAcces> calculer() {
			Set<String> roles = Apps.rolesCourants();
			List<EspaceAcces> resultat = new ArrayList<>();
			if (roles.isEmpty() || roles.contains("ROLE_SELECTION_SOCIETE")) {
				return resultat;
			}
			// Retour à la grille des applications : tout connecté (hors choix de société), en tête de liste.
			resultat.add(new EspaceAcces("applications", "Mes applications", "bi-grid-3x3-gap", "/accueil"));
			resultat.add(new EspaceAcces("public", "Site public", "bi-globe", "/"));
			// Même condition que les tuiles de l'espace client dans AppsAdvice : jamais pour un administrateur.
			if ((roles.contains("ROLE_CLIENT") || roles.contains("ROLE_GESTIONNAIRE")) && !roles.contains("ROLE_ADMIN")) {
				resultat.add(new EspaceAcces("client", "Mon espace client", "bi-person-badge", "/accueil?espace=client"));
			}
			if (navigation != null) {
				navigation.tuilesAutorisees(null).stream()
					.filter(t -> "clients".equals(t.plugin()) && t.zone() == ZoneNavigation.PARTENAIRE && t.url() != null)
					.findFirst()
					.ifPresent(t -> resultat.add(new EspaceAcces("clients-du-partenaire", "Espace de mes clients",
							"bi-people", t.url())));
			}
			return resultat;
		}

	}

}
