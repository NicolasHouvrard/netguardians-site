-- Compte de licence ouvert par l'approbation d'une demande de nouveau serveur : le serveur principal (role PARTNER)
-- n'occupe pas de siege, le siege unique reste disponible pour les serveurs clients. Les comptes existants gardent
-- le comportement actuel (faux par defaut).
ALTER TABLE comptes_licence ADD COLUMN IF NOT EXISTS siege_principal_gratuit boolean NOT NULL DEFAULT false;
