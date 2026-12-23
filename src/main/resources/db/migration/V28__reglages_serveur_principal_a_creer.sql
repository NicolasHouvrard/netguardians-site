-- Cote serveur : raison sociale et e-mail du futur partenaire principal, recus du Maitre avec le SIREN. Idempotent.
ALTER TABLE reglages_serveur ADD COLUMN IF NOT EXISTS partenaire_principal_raison_sociale VARCHAR(255);
ALTER TABLE reglages_serveur ADD COLUMN IF NOT EXISTS partenaire_principal_email VARCHAR(255);
