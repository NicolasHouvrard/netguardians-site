package com.logicielpourtous.site.features.licence;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.logicielpourtous.site.features.commun.SurMaitre;
import com.logicielpourtous.site.features.mail.EnvoiMailSysteme;
import com.logicielpourtous.site.features.mail.MailTemplateService;
import com.logicielpourtous.site.features.mail.MailTemplateType;

/**
 * Envoi, par le Maitre, de la demande d'acceptation d'un rattachement : un mail portant le lien
 * {@code {base}/compte/acceptation/{jeton}}. Echoue (exception) si aucun mail n'a pu partir, pour que l'appelant
 * retire le jeton. Ne journalise ni le jeton ni l'adresse complete.
 */
@Component
@Conditional(SurMaitre.class)
public class NotificationRattachement implements NotificationsCreation {

    static final String SOCIETE_NEUTRE = "une société";
    private static final String NOM_NEUTRE = "Madame, Monsieur";

    private final IdentiteCompteRepository identites;
    private final MailTemplateService gabarits;
    private final EnvoiMailSysteme envoi;
    private final String baseUrl;

    public NotificationRattachement(IdentiteCompteRepository identites, MailTemplateService gabarits,
                                    EnvoiMailSysteme envoi,
                                    @Value("${app.oauth.redirect-base:http://localhost:8080}") String baseUrl) {
        this.identites = identites;
        this.gabarits = gabarits;
        this.envoi = envoi;
        this.baseUrl = baseUrl;
    }

    @Override
    public void demanderAcceptation(RattachementCompte r, String jetonClair, String nomSociete) {
        IdentiteCompte identite = identites.findById(r.getIdentiteId())
                .orElseThrow(() -> new IllegalStateException("Identité du rattachement introuvable"));

        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String lien = base + "/compte/acceptation/" + URLEncoder.encode(jetonClair, StandardCharsets.UTF_8);

        // Valeurs brutes (sujet = texte brut) ; « {{ » neutralise pour qu'une valeur ne soit jamais re-substituee.
        Map<String, String> brut = new HashMap<>();
        brut.put("fullName", neutraliser(vide(identite.getNom()) ? NOM_NEUTRE : identite.getNom().strip()));
        brut.put("societe", neutraliser(vide(nomSociete) ? SOCIETE_NEUTRE : nomSociete.strip()));
        brut.put("acceptUrl", lien);
        brut.put("expiresIn", dureeValidite(r.getExpireA()));

        // Corps HTML : memes valeurs, echappees.
        Map<String, String> html = new HashMap<>();
        brut.forEach((cle, valeur) -> html.put(cle, echapper(valeur)));

        MailTemplateService.RenderedMail sujet = gabarits.render(MailTemplateType.DEMANDE_RATTACHEMENT, brut);
        MailTemplateService.RenderedMail corps = gabarits.render(MailTemplateType.DEMANDE_RATTACHEMENT, html);
        MailTemplateService.RenderedMail mail = new MailTemplateService.RenderedMail(sujet.subject(), corps.html());

        if (!envoi.envoyer(identite.getEmail(), mail)) {
            throw new IllegalStateException("Demande d'acceptation non envoyée");
        }
    }

    private static String neutraliser(String s) {
        return s.replace("{{", "{ {");
    }

    /** Echappe seulement les caracteres HTML sensibles (les accents restent tels quels, le mail est en UTF-8). */
    private static String echapper(String s) {
        return HtmlUtils.htmlEscape(s, "UTF-8");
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
