-- Societe globale du Maitre : nouvelle capacite GLOBALE, portee par une seule societe du registre.
ALTER TABLE societe_capacites DROP CONSTRAINT ck_societe_capacites_capacite;
ALTER TABLE societe_capacites ADD CONSTRAINT ck_societe_capacites_capacite
    CHECK (capacite IN ('CLIENT', 'PARTENAIRE', 'FOURNISSEUR', 'GLOBALE'));
CREATE UNIQUE INDEX uq_societe_globale ON societe_capacites (capacite) WHERE capacite = 'GLOBALE';
