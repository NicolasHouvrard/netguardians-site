package com.logicielpourtous.agent;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Regles sur les references d'image du site ({@code ghcr.io/<owner>/site:<tag>}) : validation d'une
 * version avant tout usage dans une commande Docker, et lecture du tag de l'image en place.
 */
final class ReferenceImage {

    /** Charset restreint (alphanumerique, {@code . _ -}), premier caractere alphanumerique, 128
     * caracteres au plus : rejette toute version contenant un {@code /}, des espaces, des caracteres
     * de controle, etc. avant qu'elle ne serve a construire une reference d'image Docker (expression
     * deplacee telle quelle depuis {@link OrchestrateurDeploiement}). */
    static final Pattern VERSION_AUTORISEE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$");

    private ReferenceImage() {
    }

    static boolean versionAutorisee(String version) {
        return version != null && VERSION_AUTORISEE.matcher(version).matches();
    }

    /**
     * Tag de l'image si elle vaut exactement {@code ghcr.io/<owner>/site:<tag>} (proprietaire
     * identique a la configuration, aucune reference par empreinte {@code @}, tag autorise) ; vide
     * sinon. Une image d'un autre proprietaire ou d'un autre depot n'est jamais consideree comme la
     * version en place : la comparer a la cible n'aurait aucun sens.
     */
    static Optional<String> tagDuSite(String image, String owner) {
        if (image == null || owner == null || owner.isBlank() || image.indexOf('@') >= 0) {
            return Optional.empty();
        }
        String prefixe = "ghcr.io/" + owner + "/site:";
        if (!image.startsWith(prefixe)) {
            return Optional.empty();
        }
        String tag = image.substring(prefixe.length());
        return versionAutorisee(tag) ? Optional.of(tag) : Optional.empty();
    }
}
