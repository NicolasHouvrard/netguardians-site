package com.logicielpourtous.site.features.clients;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Format d'un nom de personne affichable dans un courriel : lettres Unicode (avec accents combinants), espaces,
 * apostrophes, traits d'union et points (seulement en fin de mot : suivis d'une espace ou de la fin), 60 caracteres au plus, commencant par une lettre. Tout autre texte est refuse
 * (l'appelant choisit alors une formulation neutre).
 */
final class NomPersonne {

    static final int LONGUEUR_MAX = 60;
    private static final Pattern FORMAT = Pattern.compile("^\\p{L}(?:[\\p{L}\\p{M} '\u2019-]|\\.(?= |$))*$");

    private NomPersonne() {
    }

    /** Le nom nettoye (espaces de bord retires) s'il respecte le format, sinon vide. */
    static Optional<String> valide(String nom) {
        if (nom == null) {
            return Optional.empty();
        }
        String n = nom.strip();
        if (n.isEmpty() || n.length() > LONGUEUR_MAX || !FORMAT.matcher(n).matches()) {
            return Optional.empty();
        }
        return Optional.of(n);
    }
}
