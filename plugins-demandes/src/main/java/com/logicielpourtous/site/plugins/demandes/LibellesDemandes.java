package com.logicielpourtous.site.plugins.demandes;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Libellés français et mise en forme des valeurs affichées par les pages (statut, priorité, type, canal, date).
 * Les listes d'options sont des paires {@code code}/{@code libelle} : le code part dans le formulaire, le libellé à
 * l'écran (toujours rendu par {@code th:text}).
 */
final class LibellesDemandes {

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.FRANCE)
		.withZone(ZoneId.of("Europe/Paris"));

	private LibellesDemandes() {
	}

	static String statut(StatutDemande statut) {
		if (statut == null) {
			return "";
		}
		return switch (statut) {
			case NOUVELLE -> "Nouvelle";
			case EN_COURS -> "En cours";
			case TERMINEE -> "Terminée";
			case ANNULEE -> "Annulée";
		};
	}

	static String priorite(PrioriteDemande priorite) {
		if (priorite == null) {
			return "";
		}
		return switch (priorite) {
			case BASSE -> "Basse";
			case NORMALE -> "Normale";
			case HAUTE -> "Haute";
			case URGENTE -> "Urgente";
		};
	}

	static String canal(CanalDemande canal) {
		if (canal == null) {
			return "";
		}
		return switch (canal) {
			case TELEPHONE -> "Téléphone";
			case COURRIEL -> "Courriel";
			case SITE_WEB -> "Site web";
			case ESPACE_CLIENT -> "Espace client";
		};
	}

	/** Type : libellé connu, sinon la valeur telle quelle (la colonne est un texte extensible ; rendue échappée). */
	static String type(String type) {
		if (type == null) {
			return "";
		}
		for (TypeDemande t : TypeDemande.values()) {
			if (t.name().equals(type)) {
				return switch (t) {
					case ASSISTANCE -> "Assistance";
					case DEVIS -> "Devis";
					case INTERVENTION -> "Intervention";
					case COMMANDE -> "Commande";
					case AUTRE -> "Autre";
				};
			}
		}
		return type;
	}

	static String date(Instant instant) {
		return instant == null ? "" : DATE.format(instant);
	}

	static List<Map<String, String>> statuts() {
		List<Map<String, String>> l = new ArrayList<>();
		for (StatutDemande s : StatutDemande.values()) {
			l.add(option(s.name(), statut(s)));
		}
		return l;
	}

	static List<Map<String, String>> priorites() {
		List<Map<String, String>> l = new ArrayList<>();
		for (PrioriteDemande p : PrioriteDemande.values()) {
			l.add(option(p.name(), priorite(p)));
		}
		return l;
	}

	static List<Map<String, String>> types() {
		List<Map<String, String>> l = new ArrayList<>();
		for (TypeDemande t : TypeDemande.values()) {
			l.add(option(t.name(), type(t.name())));
		}
		return l;
	}

	/** Canaux de saisie par le partenaire (téléphone ou courriel) ; les autres canaux viennent des écrans publics. */
	static List<Map<String, String>> canauxDeSaisie() {
		return List.of(option(CanalDemande.TELEPHONE.name(), canal(CanalDemande.TELEPHONE)),
				option(CanalDemande.COURRIEL.name(), canal(CanalDemande.COURRIEL)));
	}

	private static Map<String, String> option(String code, String libelle) {
		Map<String, String> m = new LinkedHashMap<>();
		m.put("code", code);
		m.put("libelle", libelle);
		return m;
	}

}
