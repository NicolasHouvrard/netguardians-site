package com.logicielpourtous.site.features.mail;

import java.util.List;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

/**
 * Envoi d'un mail « systeme » par le premier compte mail actif (Google, Microsoft ou SMTP), meme comportement que
 * l'envoi prive de {@code ContactAccountApiController}. Ne journalise jamais l'adresse complete du destinataire.
 */
@Service
public class EnvoiMailSysteme {

    private static final Logger log = LoggerFactory.getLogger(EnvoiMailSysteme.class);

    private final MailAccountRepository mailAccountRepository;
    private final GoogleMailService googleMailService;
    private final MicrosoftMailService microsoftMailService;

    public EnvoiMailSysteme(MailAccountRepository mailAccountRepository, GoogleMailService googleMailService,
                            MicrosoftMailService microsoftMailService) {
        this.mailAccountRepository = mailAccountRepository;
        this.googleMailService = googleMailService;
        this.microsoftMailService = microsoftMailService;
    }

    /** @return {@code true} si le mail a ete remis au fournisseur, {@code false} sinon (aucun compte actif ou echec). */
    public boolean envoyer(String destinataire, MailTemplateService.RenderedMail mail) {
        List<MailAccount> actifs = mailAccountRepository.findByActiveTrueOrderByNameAsc();
        if (actifs.isEmpty()) {
            log.warn("Aucun compte mail configuré pour {}", masquer(destinataire));
            return false;
        }
        MailAccount compte = actifs.get(0);
        try {
            if (compte.getAuthType() == MailAccount.AuthType.GOOGLE_OAUTH2) {
                googleMailService.sendHtmlEmail(compte, destinataire, mail.subject(), mail.html());
            } else if (compte.getAuthType() == MailAccount.AuthType.MICROSOFT_OAUTH2) {
                microsoftMailService.sendHtmlEmail(compte, destinataire, mail.subject(), mail.html());
            } else {
                envoyerSmtp(compte, destinataire, mail.subject(), mail.html());
            }
            return true;
        } catch (Exception e) {
            // Le message de l'exception peut citer l'adresse : on ne journalise que sa classe.
            log.error("Erreur envoi mail à {} : {}", masquer(destinataire), e.getClass().getSimpleName());
            return false;
        }
    }

    /** « jean.dupont@exemple.fr » devient « j***@exemple.fr ». */
    public static String masquer(String adresse) {
        if (adresse == null || adresse.isBlank()) {
            return "(vide)";
        }
        int arobase = adresse.indexOf('@');
        if (arobase <= 0) {
            return "***";
        }
        return adresse.charAt(0) + "***" + adresse.substring(arobase);
    }

    private void envoyerSmtp(MailAccount compte, String to, String sujet, String html) throws Exception {
        Properties props = new Properties();
        props.put("mail.smtp.host", compte.getSmtpHost());
        props.put("mail.smtp.port", String.valueOf(compte.getSmtpPort()));
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.ssl.enable", String.valueOf(compte.isSmtpSsl()));
        props.put("mail.smtp.starttls.enable", String.valueOf(compte.isSmtpStarttls()));
        Session session = Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(compte.getUsername(), compte.getEncryptedPassword());
            }
        });
        MimeMessage msg = new MimeMessage(session);
        msg.setFrom(new InternetAddress(compte.getUsername(),
                compte.getFromName() != null ? compte.getFromName() : compte.getUsername(), "UTF-8"));
        msg.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
        msg.setSubject(sujet, "UTF-8");
        msg.setContent(html, "text/html; charset=UTF-8");
        Transport.send(msg);
    }
}
