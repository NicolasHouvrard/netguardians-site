package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import com.logicielpourtous.site.features.mail.MailTemplateRepository;
import com.logicielpourtous.site.features.mail.MailTemplateService;
import com.logicielpourtous.site.features.mail.MicrosoftMailService;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Mail de demande d'acceptation : lien, societe, echec visible, et aucun secret dans les journaux. */
class NotificationRattachementTest {

    private static final String ADRESSE = "marie.curie@exemple.fr";
    private static final String JETON = "JETON-CLAIR-SECRET-abc123";

    private final IdentiteCompteRepository identites = mock(IdentiteCompteRepository.class);
    private final MailTemplateRepository gabarits = mock(MailTemplateRepository.class);
    private final MailAccountRepository comptesMail = mock(MailAccountRepository.class);
    private final GoogleMailService google = mock(GoogleMailService.class);
    private final MicrosoftMailService microsoft = mock(MicrosoftMailService.class);

    private final ListAppender<ILoggingEvent> journal = new ListAppender<>();
    private final Logger racine = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

    private NotificationRattachement notification;
    private RattachementCompte rattachement;

    @BeforeEach
    void preparer() {
        journal.start();
        racine.addAppender(journal);

        IdentiteCompte identite = new IdentiteCompte();
        identite.setId(7L);
        identite.setEmail(ADRESSE);
        identite.setNom("Marie Curie");
        when(identites.findById(7L)).thenReturn(Optional.of(identite));
        when(gabarits.findByType(any())).thenReturn(Optional.empty());

        rattachement = new RattachementCompte();
        rattachement.setId(1L);
        rattachement.setIdentiteId(7L);
        rattachement.setExpireA(Instant.now().plus(72, ChronoUnit.HOURS));

        notification = new NotificationRattachement(identites, new MailTemplateService(gabarits),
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
    void le_courriel_contient_le_lien_d_acceptation_et_le_nom_de_la_societe() {
        compteGoogleActif();

        notification.demanderAcceptation(rattachement, JETON, "Dupont & Fils");

        ArgumentCaptor<String> sujet = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), sujet.capture(), html.capture());
        assertThat(html.getValue()).contains("https://maitre.exemple.fr/compte/acceptation/" + JETON);
        assertThat(html.getValue()).contains("Dupont &amp; Fils").contains("Marie Curie").contains("3 jours");
        assertThat(html.getValue()).doesNotContain("{{");
        assertThat(sujet.getValue()).isEqualTo("🔗 Demande de rattachement à Dupont & Fils");
    }

    @Test
    void un_nom_de_societe_contenant_un_marqueur_n_est_pas_re_substitue() {
        compteGoogleActif();

        notification.demanderAcceptation(rattachement, JETON, "X {{acceptUrl}} {{expiresIn}}");

        ArgumentCaptor<String> sujet = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), sujet.capture(), html.capture());
        String lien = "https://maitre.exemple.fr/compte/acceptation/" + JETON;
        // Le lien n'apparait que dans les deux emplacements du gabarit (bouton et lien de secours).
        assertThat(html.getValue().split(java.util.regex.Pattern.quote(lien), -1)).hasSize(3);
        assertThat(html.getValue()).contains("{ {acceptUrl}}").contains("{ {expiresIn}}");
        assertThat(sujet.getValue()).doesNotContain(JETON).contains("{ {acceptUrl}}");
    }

    @Test
    void une_societe_inconnue_est_remplacee_par_un_libelle_neutre() {
        compteGoogleActif();

        notification.demanderAcceptation(rattachement, JETON, "  ");

        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(google).sendHtmlEmail(any(MailAccount.class), eq(ADRESSE), any(), html.capture());
        assertThat(html.getValue()).contains("une société").doesNotContain("{{");
    }

    @Test
    void aucun_compte_mail_actif_leve_une_exception_et_journalise_sans_adresse_complete() {
        when(comptesMail.findByActiveTrueOrderByNameAsc()).thenReturn(List.of());

        assertThatThrownBy(() -> notification.demanderAcceptation(rattachement, JETON, "Dupont"))
                .isInstanceOf(IllegalStateException.class);

        String texte = journalComplet();
        assertThat(texte).isNotBlank().contains("m***@exemple.fr");
        assertThat(texte).doesNotContain(ADRESSE).doesNotContain("marie.curie").doesNotContain(JETON);
    }

    @Test
    void le_jeton_clair_n_est_jamais_journalise() {
        compteGoogleActif();
        doThrow(new RuntimeException("echec vers " + ADRESSE + " lien " + JETON)).when(google)
                .sendHtmlEmail(any(), any(), any(), any());

        assertThatThrownBy(() -> notification.demanderAcceptation(rattachement, JETON, "Dupont"))
                .isInstanceOf(IllegalStateException.class);

        String texte = journalComplet();
        assertThat(texte).isNotBlank();
        assertThat(texte).doesNotContain(JETON).doesNotContain(ADRESSE).doesNotContain("compte/acceptation");
    }
}
