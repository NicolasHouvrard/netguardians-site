-- Partenaire principal par serveur (designe par SIREN depuis le Maitre) et role ADMIN Serveur. Idempotent.

-- Cote Maitre : SIREN du partenaire principal de chaque serveur, et date de derniere lecture par ce serveur.
ALTER TABLE licence_serveurs ADD COLUMN IF NOT EXISTS partenaire_principal_siren VARCHAR(9);
ALTER TABLE licence_serveurs ADD COLUMN IF NOT EXISTS partenaire_principal_lu_a TIMESTAMPTZ;

-- Cote serveur : valeur recue du Maitre, UNE seule ligne (id = 1).
CREATE TABLE IF NOT EXISTS reglages_serveur (
    id                        BIGINT PRIMARY KEY CHECK (id = 1),
    partenaire_principal_siren VARCHAR(9),
    recu_a                    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Role ADMIN Serveur (normalement amorce par DataInitializer ; ici pour les bases neuves).
INSERT INTO roles (name, label, type)
VALUES ('ROLE_ADMIN_SERVEUR', 'ADMIN Serveur', 'ESN')
ON CONFLICT (name) DO NOTHING;

-- Reprise : tout compte actif ayant ROLE_ADMIN et ouvert par mot de passe local (pas SSO seulement) recoit le role.
INSERT INTO users_roles (user_id, role_id)
SELECT u.id, rs.id
FROM users u
JOIN users_roles ur ON ur.user_id = u.id
JOIN roles ra ON ra.id = ur.role_id AND ra.name = 'ROLE_ADMIN'
CROSS JOIN roles rs
WHERE rs.name = 'ROLE_ADMIN_SERVEUR'
  AND u.active = TRUE
  AND u.sso_seulement = FALSE
ON CONFLICT DO NOTHING;

-- Meme attribution sur chaque appartenance qui porte deja ROLE_ADMIN (comptes eligibles seulement).
INSERT INTO appartenances_roles (appartenance_id, role_id)
SELECT a.id, rs.id
FROM appartenances a
JOIN users u ON u.id = a.user_id
JOIN appartenances_roles ar ON ar.appartenance_id = a.id
JOIN roles ra ON ra.id = ar.role_id AND ra.name = 'ROLE_ADMIN'
CROSS JOIN roles rs
WHERE rs.name = 'ROLE_ADMIN_SERVEUR'
  AND u.active = TRUE
  AND u.sso_seulement = FALSE
ON CONFLICT DO NOTHING;
