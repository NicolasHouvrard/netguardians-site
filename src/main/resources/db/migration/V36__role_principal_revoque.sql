-- Revocation explicite du role dedie du principal (ROLE_GESTIONNAIRE_PRINCIPAL) : le rattrapage periodique ne le
-- redonne jamais a une appartenance revoquee. Un nouveau gestionnaire (nouvelle appartenance) repart de faux.
ALTER TABLE appartenances ADD COLUMN IF NOT EXISTS role_principal_revoque boolean NOT NULL DEFAULT false;
