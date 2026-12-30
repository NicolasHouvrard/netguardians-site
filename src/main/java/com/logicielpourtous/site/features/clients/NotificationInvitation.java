package com.logicielpourtous.site.features.clients;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.logicielpourtous.site.features.mail.EnvoiMailSysteme;
import com.logicielpourtous.site.features.mail.MailTemplateService;
import com.logicielpourtous.site.features.mail.MailTemplateType;

/**
 * Courriel d'invitation a rejoindre une societe : lien {@code {base}/compte/invitation/{jeton}}. Ne leve rien : renvoie
 * {@code false} si aucun courriel n'a pu partir. Ne journalise ni le jeton ni l'adresse complete.
 */
@Component
public class NotificationInvitation {

    static final String SOCIETE_NEUTRE = "une société";
    private static final String INVITEUR_NEUTRE = "Un membre de la société";
    private static final String NOM_NEUTRE = "Madame, Monsieur";

    private final MailTemplateService gabarits;
    private final EnvoiMailSysteme envoi;
    private final String baseUrl;

    public NotificationInvitation(MailTemplateService gabarits, EnvoiMailSysteme envoi,
                                  @Value("${app.oauth.redirect-base:http://localhost:8080}") String baseUrl) {
        this.gabarits = gabarits;
        this.envoi = envoi;
        this.baseUrl = baseUrl;
    }

    /** @return {@code true} si le courriel a ete remis au fournisseur de messagerie. */
    public boolean envoyer(InvitationSociete inv, String jetonClair, String nomSociete, String nomInviteur) {
        try {
            String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            String lien = base + "/compte/invitation/" + URLEncoder.encode(jetonClair, StandardCharsets.UTF_8);

            // Valeurs brutes (sujet = texte brut) ; « {{ » neutralise pour qu'une valeur ne soit jamais re-substituee.
            Map<String, String> brut = new HashMap<>();
            brut.put("fullName", neutraliser(vide(inv.getNom()) ? NOM_NEUTRE : inv.getNom().strip()));
            brut.put("societe", neutraliser(vide(nomSociete) ? SOCIETE_NEUTRE : nomSociete.strip()));
            brut.put("inviteur", neutraliser(vide(nomInviteur) ? INVITEUR_NEUTRE : nomInviteur.strip()));
            brut.put("acceptUrl", lien);
            brut.put("expiresIn", dureeValidite(inv.getExpireA()));

            Map<String, String> html = new HashMap<>();
            brut.forEach((cle, valeur) -> html.put(cle, HtmlUtils.htmlEscape(valeur, "UTF-8")));

            MailTemplateService.RenderedMail sujet = gabarits.render(MailTemplateType.INVITATION_SOCIETE, brut);
            MailTemplateService.RenderedMail corps = gabarits.render(MailTemplateType.INVITATION_SOCIETE, html);
            return envoi.envoyer(inv.getEmail(),
                    new MailTemplateService.RenderedMail(sujet.subject(), corps.html()));
        } catch (RuntimeException e) {
            // Le message peut citer l'adresse ou le lien : seule la classe est journalisee.
            org.slf4j.LoggerFactory.getLogger(NotificationInvitation.class)
                    .error("Préparation du courriel d'invitation impossible : {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private static String neutraliser(String s) {
        String r = s.replace('\r', ' ').replace('\n', ' ');
        // Boucle : « {{{x}}} » redonnerait « {{x}} » apres un seul passage.
        while (r.contains("{{")) {
            r = r.replace("{{", "{ {");
        }
        return r;
    }

    private static boolean vide(String s) {
        return s == null || s.isBlank();
    }

    private static String dureeValidite(Instant expireA) {
        if (expireA == null) {
            return "quelques jours";
        }
        long heures = Math.max(1, Math.round(Duration.between(Instant.now(), expireA).toMinutes() / 60.0));
        if (heures >= 48) {
            return Math.round(heures / 24.0) + " jours";
        }
        return heures + (heures == 1 ? " heure" : " heures");
    }
}
