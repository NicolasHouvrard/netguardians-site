-- Plugin demandes : droits demandes.* livres avec le plugin (decision du proprietaire : option A). Rejouable.
--
-- CE QUE LA MIGRATION FAIT (uniquement des INSERT ... ON CONFLICT DO NOTHING) :
--  1. ajoute demandes.lire, demandes.creer, demandes.traiter au modele de droits des NOUVEAUX partenaires ;
--  2. cree modele_droits_client (droits de depart d'un NOUVEAU client) avec demandes.client ;
--  3. chaque societe ayant la capacite PARTENAIRE recoit les trois droits partenaire dans son plafond, et dans le
--     reglage de son SEUL role manager partenaire (ROLE_GESTIONNAIRE_PARTENAIRE si la societe est convertie, sinon
--     ROLE_GESTIONNAIRE) quand un membre de la societe detient ce role ; sans manager : plafond seulement ;
--  4. chaque societe ayant la capacite CLIENT recoit demandes.client dans son plafond, et dans le reglage du role
--     ROLE_GESTIONNAIRE quand un membre le detient. Une societe qui cumule PARTENAIRE et CLIENT recoit les deux jeux ;
--     une societe sans capacite CLIENT (partenaire pur, fournisseur, societe globale) ne recoit jamais demandes.client.
--
-- CE QU'ELLE NE FAIT PAS : aucun DELETE, UPDATE, TRUNCATE ni DROP sur les tables de droits ; aucun droit existant
-- n'est retire ni modifie, un droit volontairement absent d'un plafond reste absent (seuls demandes.* sont ajoutes).
-- Rejouer le script a la main redonne les droits demandes.* retires depuis (il n'en retire jamais, mais il les remet).
-- Chaque reglage ajoute a un role l'est en meme temps au plafond (regle : un reglage reste dans le plafond).

INSERT INTO modele_droits_partenaire (droit)
VALUES ('demandes.lire'), ('demandes.creer'), ('demandes.traiter')
ON CONFLICT DO NOTHING;

CREATE TABLE IF NOT EXISTS modele_droits_client (
    droit VARCHAR(60) PRIMARY KEY
);

INSERT INTO modele_droits_client (droit) VALUES ('demandes.client')
ON CONFLICT DO NOTHING;

-- Partenaires existants : plafond.
INSERT INTO plafonds_client (client_societe_id, droit)
SELECT c.societe_id, d.droit
FROM societe_capacites c
CROSS JOIN (VALUES ('demandes.lire'), ('demandes.creer'), ('demandes.traiter')) AS d (droit)
WHERE c.capacite = 'PARTENAIRE'
ON CONFLICT DO NOTHING;

-- Partenaires existants : reglage du SEUL role qui porte les droits partenaire de la societe. Dans une societe convertie
-- (client devenu partenaire), c'est ROLE_GESTIONNAIRE_PARTENAIRE : les anciens gestionnaires clients (ROLE_GESTIONNAIRE
-- seul) ne recoivent pas de droits partenaire. Dans un partenaire natif, c'est ROLE_GESTIONNAIRE (role utilise par
-- CreationPartenaireService pour le modele de depart). Le reglage n'est ajoute que si un membre detient ce role.
INSERT INTO reglages_manager (client_societe_id, role_nom, droit)
SELECT DISTINCT c.societe_id, r.name, d.droit
FROM societe_capacites c
JOIN appartenances a ON a.societe_id = c.societe_id
JOIN appartenances_roles ar ON ar.appartenance_id = a.id
JOIN roles r ON r.id = ar.role_id
CROSS JOIN (VALUES ('demandes.lire'), ('demandes.creer'), ('demandes.traiter')) AS d (droit)
WHERE c.capacite = 'PARTENAIRE'
  AND r.name = CASE
        WHEN EXISTS (SELECT 1 FROM appartenances a2
                     JOIN appartenances_roles ar2 ON ar2.appartenance_id = a2.id
                     JOIN roles r2 ON r2.id = ar2.role_id
                     WHERE a2.societe_id = c.societe_id AND r2.name = 'ROLE_GESTIONNAIRE_PARTENAIRE')
        THEN 'ROLE_GESTIONNAIRE_PARTENAIRE'
        ELSE 'ROLE_GESTIONNAIRE'
      END
ON CONFLICT DO NOTHING;

-- Clients existants (capacite CLIENT) : plafond.
INSERT INTO plafonds_client (client_societe_id, droit)
SELECT c.societe_id, 'demandes.client'
FROM societe_capacites c
WHERE c.capacite = 'CLIENT'
ON CONFLICT DO NOTHING;

-- Clients existants : reglage du role manager quand un membre le detient.
INSERT INTO reglages_manager (client_societe_id, role_nom, droit)
SELECT DISTINCT c.societe_id, r.name, 'demandes.client'
FROM societe_capacites c
JOIN appartenances a ON a.societe_id = c.societe_id
JOIN appartenances_roles ar ON ar.appartenance_id = a.id
JOIN roles r ON r.id = ar.role_id
WHERE c.capacite = 'CLIENT'
  AND r.name = 'ROLE_GESTIONNAIRE'
ON CONFLICT DO NOTHING;
