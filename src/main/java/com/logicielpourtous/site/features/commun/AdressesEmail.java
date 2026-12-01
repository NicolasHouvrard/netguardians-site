package com.logicielpourtous.site.features.commun;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Normalisation et validation uniques des adresses e-mail des administrateurs federes, partagees par le Maitre (saisie
 * de la liste) et les serveurs enroles (lecture de la liste) : une adresse acceptee d'un cote l'est de l'autre.
 * <p>
 * Espaces de bord retires ({@link String#strip()}), minuscules, au plus {@value #LONGUEUR_MAX} caracteres, forme
 * simple {@code x@y} sans aucun espace, separateur ni caractere de controle ou de format, Unicode compris.
 */
public final class AdressesEmail {

	public static final int LONGUEUR_MAX = 254;

	private static final Pattern FORME = Pattern.compile("^[^@\\s\\p{Z}\\p{C}]+@[^@\\s\\p{Z}\\p{C}]+$",
			Pattern.UNICODE_CHARACTER_CLASS);

	private AdressesEmail() {
	}

	/** Adresse normalisee, ou vide si elle est absente ou invalide. */
	public static Optional<String> normaliser(String brute) {
		if (brute == null) {
			return Optional.empty();
		}
		String email = brute.strip().toLowerCase(Locale.ROOT);
		if (email.isEmpty() || email.length() > LONGUEUR_MAX || !FORME.matcher(email).matches()) {
			return Optional.empty();
		}
		return Optional.of(email);
	}
}
