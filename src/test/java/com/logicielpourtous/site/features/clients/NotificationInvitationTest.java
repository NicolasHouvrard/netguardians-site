package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import com.logicielpourtous.site.features.mail.EnvoiMailSysteme;
import com.logicielpourtous.site.features.mail.GoogleMailService;
import com.logicielpourtous.site.features.mail.MailAccount;
import com.logicielpourtous.site.features.mail.MailAccountRepository;
import com.logicielpourtous.site.features.mail.MailTemplate;
import com.logicielpourtous.site.features.mail.MailTemplateRepository;
import com.logicielpourtous.site.features.mail.MailTemplateService;
import com.logicielpourtous.site.features.mail.MailTemplateType;
import com.logicielpourtous.site.features.mail.MicrosoftMailService;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Courriel d'invitation : lien, valeurs echappees, retour booleen, aucun secret dans les journaux. */
class NotificationInvitationTest {

    private static final String ADRESSE = "marie.curie@exemple.fr";
    private static final String JETON = "JETON-CLAIR-SECRET-abc123";

    private final MailTemplateRepository gabarits = mock(MailTemplateRepository.class);
    private final MailAccountRepository comptesMail = mock(MailAccountRepository.class);
    private final GoogleMailService google = mock(GoogleMailService.class);
    private final MicrosoftMailService microsoft = mock(MicrosoftMailService.class);

    private final ListAppender<ILoggingEvent> journal = new ListAppender<>();
    private final Logger racine = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

    private NotificationInvitation notification;
    private InvitationSociete invitation;

    @BeforeEach
    void preparer() {
        journal.start();
        racine.addAppender(journal);
        when(gabarits.findByType(any())).thenReturn(Optional.empty());

        invitation = new InvitationSociete();
        invitation.setId(1L);
        invitation.setEmail(ADRESSE);
        invitation.setNom("Marie Curie");
        invitation.setExpireA(Instant.now().plus(7, ChronoUnit.DAYS).plusSeconds(60));

        notification = new NotificationInvitation(new MailTemplateService(gabarits),
                new EnvoiMailSysteme(comptesMail, google, microsoft), "https://maitre.exemple.fr/");
    }

    @AfterEach
    void nettoyer() {
        racine.detachAppender(journal);
        journal.stop();
    }

    private void compteGoogleActif() {
        MailAccount compte = new MailAccount();
        compte.setName("Systeme");
        compte.setUsername("systeme@maitre.exemple.fr");
        compte.setAuthType(MailAccount.AuthType.GOOGLE_OAUTH2);
        when(comptesMail.findByActiveTrueOrderByNameAsc()).thenReturn(List.of(compte));
    }

    private String journalComplet() {
        StringBuilder sb = new StringBuilder();
        for (ILoggingEvent e : journal.list) {
            sb.append(e.getFormattedMessage()).append('\n');
            if (e.getThrowableProxy() != null) {
                sb.append(e.getThrowableProxy().getMessage()).append('\n');
            }
        }
        return sb.toString();
    }

    @Test
    void le_courriel_contient_le_lien_d_invitation_la_societe_et_l_inviteur() {
        compteGoogleActif();

        boolean envoye = notification.envoyer(invitation, JETON, "Dupont & Fils", "Jean Martin");

        assertThat(envoye).isTrue();
        ArgumentCaptor<String> sujet = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), sujet.capture(), html.capture());
        assertThat(html.getValue()).contains("https://maitre.exemple.fr/compte/invitation/" + JETON);
        assertThat(html.getValue()).contains("Dupont &amp; Fils").contains("Jean Martin").contains("Marie Curie");
        assertThat(html.getValue()).contains("7 jours").doesNotContain("{{");
        assertThat(sujet.getValue()).contains("Dupont & Fils").doesNotContain(JETON);
    }

    @Test
    void un_nom_d_inviteur_ou_d_invite_hors_format_de_personne_est_remplace_par_une_formulation_neutre() {
        compteGoogleActif();
        invitation.setNom("www.pirate.com");

        notification.envoyer(invitation, JETON, "Dupont", "pirate.example");

        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), any(), html.capture());
        assertThat(html.getValue()).doesNotContain("pirate").contains("Madame, Monsieur").contains("Un membre de la société");
    }

    @Test
    void un_nom_de_personne_valide_est_conserve_pour_l_inviteur() {
        compteGoogleActif();
        invitation.setNom("Jean-Pierre O'Neil");

        notification.envoyer(invitation, JETON, "Dupont", "Zoë Müller-Łukasiewicz");

        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), any(), html.capture());
        assertThat(html.getValue()).contains("Zoë Müller-Łukasiewicz").contains("Jean-Pierre O&#39;Neil");
    }

    @Test
    void les_valeurs_hostiles_sont_echappees_dans_le_corps() {
        compteGoogleActif();

        notification.envoyer(invitation, JETON, "<script>alert(1)</script>", "<img src=x onerror=y>");

        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), any(), html.capture());
        assertThat(html.getValue()).doesNotContain("<script>").doesNotContain("<img src=x");
        assertThat(html.getValue()).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
    }

    @Test
    void un_marqueur_dans_une_valeur_n_est_pas_re_substitue() {
        compteGoogleActif();

        notification.envoyer(invitation, JETON, "X {{acceptUrl}} {{expiresIn}}", "Y {{societe}}");

        ArgumentCaptor<String> sujet = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), sujet.capture(), html.capture());
        String lien = "https://maitre.exemple.fr/compte/invitation/" + JETON;
        assertThat(html.getValue().split(java.util.regex.Pattern.quote(lien), -1)).hasSize(3);
        assertThat(html.getValue()).contains("{ {acceptUrl}}").contains("{ {expiresIn}}");
        assertThat(sujet.getValue()).doesNotContain(JETON).contains("{ {acceptUrl}}");
    }

    @Test
    void des_accolades_imbriquees_ne_reforment_jamais_un_marqueur() {
        compteGoogleActif();

        notification.envoyer(invitation, JETON, "{{{acceptUrl}}} {{{{expiresIn}}}}", "{{{acceptUrl}}} {{{{expiresIn}}}}");

        ArgumentCaptor<String> sujet = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), sujet.capture(), html.capture());
        assertThat(sujet.getValue()).doesNotContain(JETON).doesNotContain("{{");
        String lien = "https://maitre.exemple.fr/compte/invitation/" + JETON;
        assertThat(html.getValue().split(java.util.regex.Pattern.quote(lien), -1)).hasSize(3);
        assertThat(html.getValue()).doesNotContain("{{");
    }

    @Test
    void les_retours_a_la_ligne_ne_passent_pas_dans_le_sujet() {
        compteGoogleActif();

        notification.envoyer(invitation, JETON, "A\r\nBcc: x@y", "B\nC\rD");

        ArgumentCaptor<String> sujet = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), sujet.capture(), any());
        assertThat(sujet.getValue()).doesNotContain("\r").doesNotContain("\n").contains("A  Bcc: x@y");
    }

    @Test
    void un_envoi_qui_echoue_renvoie_false_sans_exception_ni_adresse_dans_les_journaux() {
        compteGoogleActif();
        doThrow(new RuntimeException("echec vers " + ADRESSE + " lien " + JETON)).when(google)
                .sendHtmlEmail(any(), any(), any(), any());

        boolean envoye = notification.envoyer(invitation, JETON, "Dupont", "Jean");

        assertThat(envoye).isFalse();
        String texte = journalComplet();
        assertThat(texte).isNotBlank();
        assertThat(texte).doesNotContain(ADRESSE).doesNotContain("marie.curie").doesNotContain(JETON);
    }

    @Test
    void aucun_compte_mail_actif_renvoie_false_et_masque_l_adresse() {
        when(comptesMail.findByActiveTrueOrderByNameAsc()).thenReturn(List.of());

        assertThat(notification.envoyer(invitation, JETON, "Dupont", "Jean")).isFalse();

        String texte = journalComplet();
        assertThat(texte).contains("m***@exemple.fr").doesNotContain(ADRESSE).doesNotContain(JETON);
    }

    @Test
    void le_gabarit_par_defaut_existe_et_est_creable_pour_l_ecran_d_edition() {
        MailTemplateRepository depot = mock(MailTemplateRepository.class);
        when(depot.findByType(MailTemplateType.INVITATION_SOCIETE)).thenReturn(Optional.empty());
        when(depot.save(any(MailTemplate.class))).thenAnswer(a -> a.getArgument(0));

        MailTemplate tpl = new MailTemplateService(depot).getOrCreateDefault(MailTemplateType.INVITATION_SOCIETE);

        assertThat(tpl.getSubject()).contains("{{societe}}");
        assertThat(tpl.getHtmlBody()).contains("{{acceptUrl}}", "{{fullName}}", "{{inviteur}}", "{{expiresIn}}");
        assertThat(MailTemplateType.INVITATION_SOCIETE.variables).contains("{{acceptUrl}}", "{{inviteur}}");
    }
}
