package com.logicielpourtous.site.features.mail;

public enum MailTemplateType {

    PASSWORD_RESET(
            "Réinitialisation du mot de passe",
            "{{fullName}}, {{resetUrl}}, {{expiresIn}}"
    ),
    REGISTRATION_CONFIRMATION(
            "Validation de l'adresse email",
            "{{fullName}}, {{companyName}}, {{verifyUrl}}"
    ),
    DEMANDE_RATTACHEMENT(
            "Demande de rattachement à une société",
            "{{fullName}}, {{societe}}, {{acceptUrl}}, {{expiresIn}}"
    ),
    INVITATION_SOCIETE(
            "Invitation à rejoindre une société",
            "{{fullName}}, {{societe}}, {{inviteur}}, {{acceptUrl}}, {{expiresIn}}"
    );

    public final String label;
    public final String variables;

    MailTemplateType(String label, String variables) {
        this.label     = label;
        this.variables = variables;
    }
}
