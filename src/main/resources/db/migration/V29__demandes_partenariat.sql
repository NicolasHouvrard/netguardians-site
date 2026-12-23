-- Demandes de partenariat : une societe cliente (source CLIENT) ou le principal (source PRINCIPAL) demande
-- l'ouverture d'un partenaire. La source PUBLIC est prevue par la contrainte mais aucune route ne la cree.
CREATE TABLE IF NOT EXISTS demandes_partenariat (
    id BIGSERIAL PRIMARY KEY,
    source VARCHAR(20) NOT NULL CHECK (source IN ('CLIENT', 'PRINCIPAL', 'PUBLIC')),
    societe_demandeuse_id BIGINT NULL,
    siren VARCHAR(9) NOT NULL,
    raison_sociale VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    nom_contact VARCHAR(255) NOT NULL,
    statut VARCHAR(20) NOT NULL DEFAULT 'EN_ATTENTE' CHECK (statut IN ('EN_ATTENTE', 'ACCEPTEE', 'REFUSEE')),
    motif_refus VARCHAR(1000),
    cree_a TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    tranche_a TIMESTAMP WITH TIME ZONE,
    tranche_par VARCHAR(255)
);

-- Une seule demande ouverte par SIREN, et une seule par societe demandeuse.
CREATE UNIQUE INDEX IF NOT EXISTS ux_demandes_partenariat_siren_ouverte
    ON demandes_partenariat (siren) WHERE statut = 'EN_ATTENTE';
CREATE UNIQUE INDEX IF NOT EXISTS ux_demandes_partenariat_societe_ouverte
    ON demandes_partenariat (societe_demandeuse_id) WHERE statut = 'EN_ATTENTE' AND societe_demandeuse_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_demandes_partenariat_societe ON demandes_partenariat (societe_demandeuse_id);
