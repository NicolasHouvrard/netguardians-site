package com.logicielpourtous.site.features.licence;

import java.util.regex.Pattern;

import com.logicielpourtous.site.features.identite.NumerosSociete;

/**
 * Regles de forme d'une demande de nouveau serveur, communes a l'API du Maitre et a l'ecran du principal : aucune valeur
 * n'est tronquee en silence, une valeur hors regle est refusee.
 */
public final class DemandeServeurValidation {

    public static final int RAISON_MAX = 255;
    public static final int EMAIL_MAX = 255;
    public static final int MOTIF_MAX = 1000;

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    /** Demande validee : SIREN normalise (9 chiffres), autres valeurs inchangees. */
    public record Demande(String siren, String raisonSociale, String email, String motif) {
    }

    private DemandeServeurValidation() {
    }

    /** La demande validee, ou {@code null} pour tout ecart (absent, trop long, caractere interdit, SIREN faux). */
    public static Demande valider(String siren, String raisonSociale, String email, String motif) {
        String chiffres = NumerosSociete.chiffres(siren);
        if (chiffres == null || !NumerosSociete.sirenValide(chiffres)) {
            return null;
        }
        if (vide(raisonSociale) || raisonSociale.length() > RAISON_MAX || ComptesApiController.contientControle(raisonSociale)) {
            return null;
        }
        if (vide(email) || email.length() > EMAIL_MAX || ComptesApiController.contientControle(email)
                || !EMAIL.matcher(email).matches()) {
            return null;
        }
        if (vide(motif) || motif.length() > MOTIF_MAX || contientControleHorsSauts(motif)) {
            return null;
        }
        return new Demande(chiffres, raisonSociale, email, motif);
    }

    private static boolean vide(String s) {
        return s == null || s.isBlank();
    }

    /** Le motif peut passer a la ligne : seuls les sauts de ligne et tabulations echappent au controle. */
    private static boolean contientControleHorsSauts(String texte) {
        return texte.codePoints().anyMatch(c -> c != '\n' && c != '\r' && c != '\t'
                && ComptesApiController.contientControle(new String(Character.toChars(c))));
    }
}
