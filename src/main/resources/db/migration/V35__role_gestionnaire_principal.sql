-- Role dedie aux ecrans du partenaire principal (demandes de partenariat, demande de nouveau serveur).
-- Donne au premier gestionnaire du principal (ManagersService) ; ne suffit jamais seul : la societe active doit
-- aussi etre le partenaire principal du serveur (FicheAcces.peutGererEcransPrincipal).
-- Type distinct de CLIENT : un manager client ne peut pas l'attribuer (ManagersService n'attribue que le type CLIENT).
-- Aucune donnee existante n'est modifiee : ajout du seul role.
INSERT INTO roles (name, label, type)
VALUES ('ROLE_GESTIONNAIRE_PRINCIPAL', 'Gestionnaire du partenaire principal', 'PARTENAIRE')
ON CONFLICT (name) DO NOTHING;
