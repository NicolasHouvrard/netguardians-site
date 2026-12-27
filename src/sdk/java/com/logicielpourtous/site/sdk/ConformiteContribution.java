package com.logicielpourtous.site.sdk;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Vérifie qu'un gabarit de contribution respecte le contrat du socle : pas de
 * document complet, pas de style ni de script propres au plugin, pas de HTML
 * non échappé, et usage du composant du socle exigé par le type d'emplacement.
 */
public final class ConformiteContribution {

	private static final int CASSE = Pattern.CASE_INSENSITIVE;

	private static final Pattern DOCUMENT = Pattern.compile("<\\s*(html|body)\\b", CASSE);
	private static final Pattern STYLE_BALISE = Pattern.compile("<\\s*style\\b", CASSE);
	private static final Pattern SCRIPT_BALISE = Pattern.compile("<\\s*script\\b", CASSE);
	private static final Pattern UTEXT = Pattern.compile("th:utext", CASSE);
	private static final Pattern STYLE_ATTRIBUT = Pattern.compile("\\bstyle\\s*=", CASSE);
	private static final Pattern COULEUR_HEX = Pattern.compile("(?<![\\w&])#[0-9a-fA-F]{3,8}\\b");
	private static final Pattern COULEUR_FONCTION = Pattern.compile("\\b(rgba?|hsla?)\\s*\\(", CASSE);
	private static final Pattern BANDEAU_ELEMENT = Pattern.compile("composants\\s*::\\s*bandeau-element");
	private static final Pattern CARTE_WIDGET = Pattern.compile("composants\\s*::\\s*carte-widget");
	private static final Pattern FORMULAIRE = Pattern.compile("<\\s*form\\b", CASSE);
	private static final Pattern CHAMPS_WIDGET_PUBLIC = Pattern.compile("widget-public\\s*::\\s*champs");
	/** Envoi par htmx, lié à l'adresse fournie par le cœur : {@code th:attr="hx-post=${urlEnvoiPublic}"} ou {@code th:hx-post}. */
	private static final Pattern HX_POST_URL_ENVOI = Pattern.compile("hx-post\\s*=\\s*[\"']?\\$\\{\\s*urlEnvoiPublic\\s*\\}");
	private static final Pattern TH_ACTION = Pattern.compile("\\bth:action\\b");

	private ConformiteContribution() {
	}

	/**
	 * Liste les écarts du gabarit au contrat, en français ; une liste vide signifie
	 * que le gabarit est conforme.
	 */
	public static List<String> violations(String gabarit, Emplacements.Type type) {
		String texte = gabarit == null ? "" : gabarit;
		List<String> violations = new ArrayList<>();
		verifier(violations, texte, DOCUMENT, "Document complet interdit (balise html ou body) : renvoyer un fragment.");
		verifier(violations, texte, STYLE_BALISE, "Balise style interdite : utiliser les composants du socle.");
		verifier(violations, texte, SCRIPT_BALISE, "Balise script interdite.");
		verifier(violations, texte, UTEXT, "th:utext interdit : le HTML non échappé n'est pas autorisé.");
		verifier(violations, texte, STYLE_ATTRIBUT, "Attribut style interdit : utiliser les composants du socle.");
		verifier(violations, texte, COULEUR_HEX, "Couleur codée en dur (hexadécimal) interdite.");
		verifier(violations, texte, COULEUR_FONCTION, "Couleur codée en dur (rgb/hsl) interdite.");
		if (type == Emplacements.Type.BANDEAU && !BANDEAU_ELEMENT.matcher(texte).find()) {
			violations.add("Un bandeau doit utiliser le composant « composants :: bandeau-element ».");
		}
		if (type == Emplacements.Type.WIDGETS && !CARTE_WIDGET.matcher(texte).find()) {
			violations.add("Un widget doit utiliser le composant « composants :: carte-widget ».");
		}
		return violations;
	}

	/**
	 * Écarts d'un gabarit de WIDGET PUBLIC (passerelle {@code /pub}, envoi anonyme) : les mêmes interdits que
	 * {@link #violations(String, Emplacements.Type)} (sans exigence propre à un type d'emplacement), et, pour tout
	 * gabarit qui contient un {@code <form}, l'appel du fragment {@code widget-public :: champs} (jeton et champ piège
	 * fournis par le cœur) et un envoi htmx lié à {@code urlEnvoiPublic} ({@code hx-post}), sans {@code th:action}. Un gabarit sans
	 * formulaire n'a pas à les inclure. Une liste vide signifie que le gabarit est conforme.
	 */
	public static List<String> violationsWidgetPublic(String gabarit) {
		String texte = gabarit == null ? "" : gabarit;
		List<String> violations = violations(texte, null);
		if (FORMULAIRE.matcher(texte).find()) {
			if (!CHAMPS_WIDGET_PUBLIC.matcher(texte).find()) {
				violations.add("Un formulaire de widget public doit inclure « widget-public :: champs » (jeton d'envoi et champ piège).");
			}
			if (!HX_POST_URL_ENVOI.matcher(texte).find()) {
				violations.add("Un formulaire de widget public doit envoyer par htmx : th:attr=\"hx-post=${urlEnvoiPublic}\" (adresse fournie par le cœur).");
			}
			if (TH_ACTION.matcher(texte).find()) {
				violations.add("Un formulaire de widget public ne doit pas employer « th:action » (jeton CSRF de session et envoi hors de la page) : utiliser hx-post.");
			}
		}
		return violations;
	}

	private static void verifier(List<String> violations, String texte, Pattern motif, String message) {
		if (motif.matcher(texte).find()) {
			violations.add(message);
		}
	}
}
