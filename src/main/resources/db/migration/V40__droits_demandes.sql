-- Plugin demandes : droits demandes.* livres avec le plugin (decision du proprietaire : option A). Rejouable.
--
-- CE QUE LA MIGRATION FAIT (uniquement des INSERT ... ON CONFLICT DO NOTHING) :
--  1. ajoute demandes.lire, demandes.creer, demandes.traiter au modele de droits des NOUVEAUX partenaires ;
--  2. cree modele_droits_client (droits de depart d'un NOUVEAU client) avec demandes.client ;
--  3. chaque societe ayant la capacite PARTENAIRE recoit les trois droits partenaire dans son plafond, et dans le
--     reglage de son SEUL role manager partenaire (ROLE_GESTIONNAIRE_PARTENAIRE si la societe est convertie,
--     ROLE_GESTIONNAIRE si elle est reconnue native, voir ci-dessous) quand un membre detient ce role ; sans manager
--     ou origine indecidable : plafond seulement ;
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

-- Partenaires existants : reglage du SEUL role qui porte les droits partenaire de la societe, en echec FERME.
--  * societe CONVERTIE (client devenu partenaire) = l'un de ces marqueurs durables, qui survivent au depart de la
--    designee : un reglage deja pose pour ROLE_GESTIONNAIRE_PARTENAIRE (ecrit par la conversion), un membre qui detient
--    ce role, ou un membre dont le tenant n'est pas le tenant proprietaire de la societe (ancien gestionnaire client,
--    ou proprietaire inconnu). Reglage sur ROLE_GESTIONNAIRE_PARTENAIRE seulement, si un membre le detient ; jamais sur
--    ROLE_GESTIONNAIRE (les anciens gestionnaires clients n'ont aucun droit partenaire) ;
--  * societe NATIVE = aucun marqueur de conversion ET un reglage de depart deja pose pour ROLE_GESTIONNAIRE (ecrit par
--    CreationPartenaireService, hors demandes.*). Reglage sur ROLE_GESTIONNAIRE, si un membre le detient ;
--  * origine indecidable : plafond seulement, aucun reglage.
WITH partenaires AS (
    SELECT c.societe_id,
           (EXISTS (SELECT 1 FROM reglages_manager g
                    WHERE g.client_societe_id = c.societe_id AND g.role_nom = 'ROLE_GESTIONNAIRE_PARTENAIRE')
            OR EXISTS (SELECT 1 FROM appartenances a
                       JOIN appartenances_roles ar ON ar.appartenance_id = a.id
                       JOIN roles r ON r.id = ar.role_id
                       WHERE a.societe_id = c.societe_id AND r.name = 'ROLE_GESTIONNAIRE_PARTENAIRE')
            OR EXISTS (SELECT 1 FROM appartenances a
                       WHERE a.societe_id = c.societe_id AND a.tenant_id IS DISTINCT FROM s.proprietaire_tenant_id)
           ) AS convertie,
           EXISTS (SELECT 1 FROM reglages_manager g
                   WHERE g.client_societe_id = c.societe_id AND g.role_nom = 'ROLE_GESTIONNAIRE'
                     AND g.droit NOT LIKE 'demandes.%') AS depart_natif
    FROM societe_capacites c
    JOIN societes_identites s ON s.id = c.societe_id
    WHERE c.capacite = 'PARTENAIRE'
), cibles AS (
    SELECT societe_id,
           CASE WHEN convertie THEN 'ROLE_GESTIONNAIRE_PARTENAIRE'
                WHEN depart_natif THEN 'ROLE_GESTIONNAIRE' END AS role_cible
    FROM partenaires
)
INSERT INTO reglages_manager (client_societe_id, role_nom, droit)
SELECT DISTINCT t.societe_id, t.role_cible, d.droit
FROM cibles t
JOIN appartenances a ON a.societe_id = t.societe_id
JOIN appartenances_roles ar ON ar.appartenance_id = a.id
JOIN roles r ON r.id = ar.role_id AND r.name = t.role_cible
CROSS JOIN (VALUES ('demandes.lire'), ('demandes.creer'), ('demandes.traiter')) AS d (droit)
WHERE t.role_cible IS NOT NULL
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
