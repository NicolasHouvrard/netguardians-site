package com.logicielpourtous.site.features.mail;

import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class MailTemplateService {

    private final MailTemplateRepository templateRepository;

    public MailTemplateService(MailTemplateRepository templateRepository) {
        this.templateRepository = templateRepository;
    }

    public record RenderedMail(String subject, String html) {}

    public RenderedMail render(MailTemplateType type, Map<String, String> vars) {
        MailTemplate tpl = templateRepository.findByType(type)
                .orElseGet(() -> buildDefault(type));
        return new RenderedMail(
                replaceVars(tpl.getSubject(), vars),
                replaceVars(tpl.getHtmlBody(), vars)
        );
    }

    public MailTemplate getOrCreateDefault(MailTemplateType type) {
        return templateRepository.findByType(type)
                .orElseGet(() -> {
                    MailTemplate tpl = buildDefault(type);
                    return templateRepository.save(tpl);
                });
    }

    private String replaceVars(String text, Map<String, String> vars) {
        if (text == null) return "";
        for (Map.Entry<String, String> e : vars.entrySet()) {
            text = text.replace("{{" + e.getKey() + "}}", e.getValue() != null ? e.getValue() : "");
        }
        return text;
    }

    // ── Modèles par défaut ────────────────────────────────────────────────────

    private MailTemplate buildDefault(MailTemplateType type) {
        MailTemplate tpl = new MailTemplate();
        tpl.setType(type);
        return switch (type) {
            case PASSWORD_RESET -> {
                tpl.setSubject("🔐 Réinitialisation de votre mot de passe");
                tpl.setHtmlBody(PASSWORD_RESET_HTML);
                yield tpl;
            }
            case REGISTRATION_CONFIRMATION -> {
                tpl.setSubject("✉️ Confirmez votre adresse email");
                tpl.setHtmlBody(REGISTRATION_CONFIRMATION_HTML);
                yield tpl;
            }
            case DEMANDE_RATTACHEMENT -> {
                tpl.setSubject("🔗 Demande de rattachement à {{societe}}");
                tpl.setHtmlBody(DEMANDE_RATTACHEMENT_HTML);
                yield tpl;
            }
            case INVITATION_SOCIETE -> {
                tpl.setSubject("✉️ Invitation à rejoindre {{societe}}");
                tpl.setHtmlBody(INVITATION_SOCIETE_HTML);
                yield tpl;
            }
        };
    }

    // ── Templates HTML par défaut ─────────────────────────────────────────────

    private static final String REGISTRATION_CONFIRMATION_HTML = """
        <!DOCTYPE html>
        <html><body style="margin:0;padding:0;background:#f8fafc;font-family:'Segoe UI',Arial,sans-serif">
        <table width="100%" cellpadding="0" cellspacing="0" style="background:#f8fafc;padding:32px 0">
        <tr><td align="center">
        <table width="600" cellpadding="0" cellspacing="0" style="background:#fff;border-radius:12px;box-shadow:0 2px 8px rgba(0,0,0,.06);overflow:hidden">
          <tr><td style="background:#0ea5e9;padding:28px 32px">
            <h1 style="margin:0;color:#fff;font-size:22px;font-weight:700">✉️ Confirmez votre adresse email</h1>
          </td></tr>
          <tr><td style="padding:32px">
            <p style="margin:0 0 16px;color:#374151;font-size:16px">Bonjour <strong>{{fullName}}</strong>,</p>
            <p style="margin:0 0 24px;color:#374151">
              Merci de vous être inscrit(e) pour <strong>{{companyName}}</strong>.<br>
              Pour activer votre compte, veuillez confirmer votre adresse email en cliquant sur le bouton ci-dessous.
            </p>
            <div style="text-align:center;margin:0 0 24px">
              <a href="{{verifyUrl}}"
                 style="display:inline-block;padding:14px 32px;background:#0ea5e9;color:#fff;border-radius:8px;text-decoration:none;font-weight:700;font-size:16px">
                Confirmer mon adresse email
              </a>
            </div>
            <hr style="border:none;border-top:1px solid #e5e7eb;margin:24px 0">
            <p style="margin:0 0 8px;color:#9ca3af;font-size:12px">
              Si vous n'êtes pas à l'origine de cette inscription, ignorez cet email.
            </p>
            <p style="margin:0;color:#9ca3af;font-size:12px">
              Si le bouton ne fonctionne pas, copiez ce lien dans votre navigateur :<br>
              <span style="color:#6b7280;word-break:break-all">{{verifyUrl}}</span>
            </p>
          </td></tr>
        </table>
        </td></tr></table>
        </body></html>
        """;

    private static final String DEMANDE_RATTACHEMENT_HTML = """
        <!DOCTYPE html>
        <html><body style="margin:0;padding:0;background:#f8fafc;font-family:'Segoe UI',Arial,sans-serif">
        <table width="100%" cellpadding="0" cellspacing="0" style="background:#f8fafc;padding:32px 0">
        <tr><td align="center">
        <table width="600" cellpadding="0" cellspacing="0" style="background:#fff;border-radius:12px;box-shadow:0 2px 8px rgba(0,0,0,.06);overflow:hidden">
          <tr><td style="background:#0d9488;padding:28px 32px">
            <h1 style="margin:0;color:#fff;font-size:22px;font-weight:700">🔗 Demande de rattachement</h1>
          </td></tr>
          <tr><td style="padding:32px">
            <p style="margin:0 0 16px;color:#374151;font-size:16px">Bonjour <strong>{{fullName}}</strong>,</p>
            <p style="margin:0 0 24px;color:#374151">
              <strong>{{societe}}</strong> souhaite vous rattacher à son espace avec votre adresse email.
              Pour accepter, cliquez sur le bouton ci-dessous.
            </p>
            <p style="margin:0 0 24px;color:#374151">
              Ce lien est valable <strong>{{expiresIn}}</strong>.
            </p>
            <div style="text-align:center;margin:0 0 24px">
              <a href="{{acceptUrl}}"
                 style="display:inline-block;padding:14px 32px;background:#0d9488;color:#fff;border-radius:8px;text-decoration:none;font-weight:700;font-size:16px">
                Examiner la demande
              </a>
            </div>
            <hr style="border:none;border-top:1px solid #e5e7eb;margin:24px 0">
            <p style="margin:0 0 8px;color:#9ca3af;font-size:12px">
              Si vous n'êtes pas concerné(e) par cette demande, ignorez cet email : rien ne sera fait sans votre accord.
            </p>
            <p style="margin:0;color:#9ca3af;font-size:12px">
              Si le bouton ne fonctionne pas, copiez ce lien dans votre navigateur :<br>
              <span style="color:#6b7280;word-break:break-all">{{acceptUrl}}</span>
            </p>
          </td></tr>
        </table>
        </td></tr></table>
        </body></html>
        """;

    private static final String INVITATION_SOCIETE_HTML = """
        <!DOCTYPE html>
        <html><body style="margin:0;padding:0;background:#f8fafc;font-family:'Segoe UI',Arial,sans-serif">
        <table width="100%" cellpadding="0" cellspacing="0" style="background:#f8fafc;padding:32px 0">
        <tr><td align="center">
        <table width="600" cellpadding="0" cellspacing="0" style="background:#fff;border-radius:12px;box-shadow:0 2px 8px rgba(0,0,0,.06);overflow:hidden">
          <tr><td style="background:#0d9488;padding:28px 32px">
            <h1 style="margin:0;color:#fff;font-size:22px;font-weight:700">✉️ Invitation à rejoindre une société</h1>
          </td></tr>
          <tr><td style="padding:32px">
            <p style="margin:0 0 16px;color:#374151;font-size:16px">Bonjour <strong>{{fullName}}</strong>,</p>
            <p style="margin:0 0 24px;color:#374151">
              <strong>{{inviteur}}</strong> vous invite à rejoindre <strong>{{societe}}</strong>.
              Pour accepter ou refuser, cliquez sur le bouton ci-dessous.
            </p>
            <p style="margin:0 0 24px;color:#374151">
              Ce lien est valable <strong>{{expiresIn}}</strong>.
            </p>
            <div style="text-align:center;margin:0 0 24px">
              <a href="{{acceptUrl}}"
                 style="display:inline-block;padding:14px 32px;background:#0d9488;color:#fff;border-radius:8px;text-decoration:none;font-weight:700;font-size:16px">
                Examiner l'invitation
              </a>
            </div>
            <hr style="border:none;border-top:1px solid #e5e7eb;margin:24px 0">
            <p style="margin:0 0 8px;color:#9ca3af;font-size:12px">
              Si vous n'êtes pas concerné(e) par cette invitation, ignorez cet email : rien ne sera fait sans votre accord.
            </p>
            <p style="margin:0;color:#9ca3af;font-size:12px">
              Si le bouton ne fonctionne pas, copiez ce lien dans votre navigateur :<br>
              <span style="color:#6b7280;word-break:break-all">{{acceptUrl}}</span>
            </p>
          </td></tr>
        </table>
        </td></tr></table>
        </body></html>
        """;

    private static final String PASSWORD_RESET_HTML = """
        <!DOCTYPE html>
        <html><body style="margin:0;padding:0;background:#f8fafc;font-family:'Segoe UI',Arial,sans-serif">
        <table width="100%" cellpadding="0" cellspacing="0" style="background:#f8fafc;padding:32px 0">
        <tr><td align="center">
        <table width="600" cellpadding="0" cellspacing="0" style="background:#fff;border-radius:12px;box-shadow:0 2px 8px rgba(0,0,0,.06);overflow:hidden">
          <tr><td style="background:#4f46e5;padding:28px 32px">
            <h1 style="margin:0;color:#fff;font-size:22px;font-weight:700">🔐 Réinitialisation de votre mot de passe</h1>
          </td></tr>
          <tr><td style="padding:32px">
            <p style="margin:0 0 16px;color:#374151;font-size:16px">Bonjour <strong>{{fullName}}</strong>,</p>
            <p style="margin:0 0 24px;color:#374151">
              Vous avez demandé la réinitialisation de votre mot de passe. Cliquez sur le bouton ci-dessous pour choisir un nouveau mot de passe.
            </p>
            <p style="margin:0 0 24px;color:#374151">
              Ce lien est valable <strong>{{expiresIn}}</strong>.
            </p>
            <div style="text-align:center;margin:0 0 24px">
              <a href="{{resetUrl}}"
                 style="display:inline-block;padding:14px 32px;background:#4f46e5;color:#fff;border-radius:8px;text-decoration:none;font-weight:700;font-size:16px">
                Réinitialiser mon mot de passe
              </a>
            </div>
            <div style="background:#fef3c7;border-left:4px solid #f59e0b;padding:16px;border-radius:4px;margin-bottom:24px">
              <p style="margin:0 0 8px;color:#92400e;font-weight:600">⚠️ Avertissement de sécurité</p>
              <p style="margin:0;color:#92400e;font-size:14px">
                Si vous n'êtes pas à l'origine de cette demande, ignorez cet email. Votre mot de passe ne sera pas modifié.
                En cas de doute sur la sécurité de votre compte, contactez-nous immédiatement.
              </p>
            </div>
            <hr style="border:none;border-top:1px solid #e5e7eb;margin:24px 0">
            <p style="margin:0;color:#9ca3af;font-size:12px">
              Si le bouton ne fonctionne pas, copiez ce lien dans votre navigateur :<br>
              <span style="color:#6b7280;word-break:break-all">{{resetUrl}}</span>
            </p>
          </td></tr>
        </table>
        </td></tr></table>
        </body></html>
        """;
}
