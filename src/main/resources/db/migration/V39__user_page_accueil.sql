-- Page d'accueil choisie par la personne (adresse relative du site) ; nul = pas de choix, l'accueil par defaut s'applique.
ALTER TABLE users ADD COLUMN IF NOT EXISTS page_accueil VARCHAR(255);
