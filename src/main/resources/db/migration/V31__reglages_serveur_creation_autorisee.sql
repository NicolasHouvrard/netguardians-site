-- Cote serveur : la creation du partenaire principal n'est permise qu'apres un premier enrolement (SIREN range passe de
-- vide a une valeur). Les lignes existantes valent FAUX (echec ferme : societe deja creee a la main). Idempotent.
ALTER TABLE reglages_serveur ADD COLUMN IF NOT EXISTS creation_autorisee BOOLEAN NOT NULL DEFAULT FALSE;
