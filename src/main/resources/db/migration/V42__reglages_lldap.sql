-- Reglages de l'annuaire lldap du Maitre : UNE seule ligne (id = 1).
-- service_password est stocke chiffre (AES-256-GCM, jamais en clair). Une colonne vide = pas de valeur en base (l'environnement s'applique).
-- version : compteur incremente a chaque enregistrement, pour que les consommateurs se reconstruisent a chaud. Idempotent.
CREATE TABLE IF NOT EXISTS reglages_lldap (
    id               BIGINT PRIMARY KEY CHECK (id = 1),
    url              VARCHAR(300),
    service_user     VARCHAR(200),
    service_password TEXT,
    version          BIGINT NOT NULL DEFAULT 0,
    modifie_par      VARCHAR(200),
    modifie_a        TIMESTAMPTZ NOT NULL DEFAULT now()
);
