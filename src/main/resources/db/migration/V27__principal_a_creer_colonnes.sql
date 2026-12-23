-- Futur partenaire principal d'un serveur : raison sociale et e-mail saisis par le Maitre avec le SIREN.
ALTER TABLE licence_serveurs ADD COLUMN IF NOT EXISTS partenaire_principal_raison_sociale VARCHAR(255);
ALTER TABLE licence_serveurs ADD COLUMN IF NOT EXISTS partenaire_principal_email VARCHAR(255);
