-- Mode d'affichage choisi par la personne (clair, sombre ou automatique) ; nul = pas de choix, le defaut du site s'applique.
ALTER TABLE users ADD COLUMN IF NOT EXISTS mode_affichage VARCHAR(8) CHECK (mode_affichage IN ('clair','sombre','auto'));
