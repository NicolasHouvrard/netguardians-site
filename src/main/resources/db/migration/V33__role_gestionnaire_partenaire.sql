-- Role porte par le manager d'une societe convertie de client en partenaire (appartenance du tenant du partenaire).
-- Les droits de depart du partenaire lui sont accordes a lui seul, sans toucher aux droits de client des autres membres.
-- Type distinct de CLIENT : un manager client ne peut pas l'attribuer (ManagersService n'attribue que le type CLIENT).
INSERT INTO roles (name, label, type)
VALUES ('ROLE_GESTIONNAIRE_PARTENAIRE', 'Gestionnaire partenaire', 'PARTENAIRE')
ON CONFLICT (name) DO NOTHING;
