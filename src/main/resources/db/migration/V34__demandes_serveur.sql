-- Demandes de nouveau serveur : le partenaire principal d'un serveur signale au Maitre qu'il souhaite un serveur de
-- plus. C'est un simple signal : le Maitre n'ouvre aucune licence automatiquement, l'ADMIN Serveur cree le serveur a la
-- main apres avoir traite la demande.
CREATE TABLE IF NOT EXISTS demandes_serveur (
    id BIGSERIAL PRIMARY KEY,
    licence_serveur_id BIGINT NOT NULL REFERENCES licence_serveurs (id),
    siren VARCHAR(9) NOT NULL,
    raison_sociale VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    motif VARCHAR(1000) NOT NULL,
    statut VARCHAR(20) NOT NULL DEFAULT 'RECUE' CHECK (statut IN ('RECUE', 'TRAITEE', 'REFUSEE')),
    cree_a TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    traitee_par VARCHAR(255),
    traitee_a TIMESTAMP WITH TIME ZONE
);

CREATE INDEX IF NOT EXISTS ix_demandes_serveur_serveur_statut ON demandes_serveur (licence_serveur_id, statut);
