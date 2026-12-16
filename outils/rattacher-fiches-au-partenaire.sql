-- =============================================================================================================
-- Rattachement des fiches clients existantes (table customers) a un partenaire.
--
-- A lancer a la main avec psql, sur une copie ou apres sauvegarde :
--     psql -v partenaire_societe_id=<identifiant> -f outils/rattacher-fiches-au-partenaire.sql <base>
--
-- Ce fichier ne contient aucune donnee reelle. Il est sans effet tant que :
--   1. le parametre partenaire_societe_id n'est pas renseigne (valeur par defaut : 0, qui ne designe aucun
--      partenaire : aucune ligne n'est alors inseree), ET
--   2. la derniere instruction « ROLLBACK; » n'est pas remplacee par « COMMIT; ».
--
-- Deroulement :
--   A. REQUETES DE CONTROLE (lecture seule) : a lire AVANT toute modification. Elles comptent les fiches sans
--      proprietaire, avec proprietaire, et celles portees par deux lignes de registre ou plus (ces dernieres sont
--      invisibles de tous : a corriger a la main avant le rattachement).
--   B. RATTACHEMENT (dans une transaction ; le script s'arrete a la premiere erreur) :
--        Seules les societes « clientes » sans lien sont rattachees. Sont EXCLUES : les societes ayant la capacite
--        PARTENAIRE (dont le partenaire cible), celles d'un autre tenant que le partenaire cible (societe ou fiche), celles de capacite FOURNISSEUR, les inscriptions
--        autonomes non verifiees (origine INSCRIPTION_CLIENT sans compte a e-mail verifie).
--        1. fiches deja reliees au registre par UNE ligne mais sans lien : ajout du lien vers le partenaire ;
--        2. fiches sans ligne de registre, avec un SIREN a 9 chiffres et une TVA de 20 caracteres au plus, dont ni
--           le SIREN ni la TVA n'apparaissent deja au registre ni sur une autre fiche : creation de la ligne de
--           registre (fiche_type = 'customers'), puis du lien. Les doublons sont ecartes, jamais devines.
--        3. les fiches restantes sont LISTEES a la fin avec le MOTIF de non-rattachement : a traiter a la main.
--   C. La transaction se termine par ROLLBACK : relire le compte rendu, puis remplacer par COMMIT pour valider.
--
-- Les fiches deja reliees a un autre partenaire ne sont jamais modifiees.
-- =============================================================================================================

\set ON_ERROR_STOP on

\if :{?partenaire_societe_id}
\else
\set partenaire_societe_id 0
\endif

\echo '--- A. CONTROLES (lecture seule) ---'

\echo 'Fiches sans ligne de registre :'
SELECT count(*) AS sans_ligne
FROM customers c
WHERE NOT EXISTS (SELECT 1 FROM societes_identites s WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id);

\echo 'Fiches avec une seule ligne de registre, sans lien partenaire :'
SELECT count(*) AS une_ligne_sans_lien
FROM customers c
WHERE (SELECT count(*) FROM societes_identites s WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id) = 1
  AND NOT EXISTS (SELECT 1 FROM societes_identites s JOIN liens_clients l ON l.client_societe_id = s.id
                  WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id);

\echo 'Fiches avec propriete (une ligne et un lien) :'
SELECT count(*) AS avec_proprietaire
FROM customers c
WHERE (SELECT count(*) FROM societes_identites s WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id) = 1
  AND EXISTS (SELECT 1 FROM societes_identites s JOIN liens_clients l ON l.client_societe_id = s.id
              WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id);

\echo 'Fiches portees par DEUX LIGNES DE REGISTRE OU PLUS (invisibles de tous, a corriger a la main) :'
SELECT s.fiche_id, count(*) AS lignes
FROM societes_identites s
WHERE s.fiche_type = 'customers' AND s.fiche_id IS NOT NULL
GROUP BY s.fiche_id
HAVING count(*) > 1;

\echo 'Partenaire demande (doit avoir la capacite PARTENAIRE ; 0 ligne = aucune modification) :'
SELECT s.id AS partenaire, s.proprietaire_tenant_id AS tenant
FROM societes_identites s
JOIN societe_capacites k ON k.societe_id = s.id AND k.capacite = 'PARTENAIRE'
WHERE s.id = :partenaire_societe_id;

\echo '--- B. RATTACHEMENT (transaction) ---'
BEGIN;

-- Partenaire cible : vide (donc aucune modification) si l'identifiant n'a pas la capacite PARTENAIRE.
CREATE TEMP TABLE cible ON COMMIT DROP AS
SELECT s.id, s.proprietaire_tenant_id AS tenant
FROM societes_identites s
WHERE s.id = :partenaire_societe_id
  AND EXISTS (SELECT 1 FROM societe_capacites k WHERE k.societe_id = s.id AND k.capacite = 'PARTENAIRE');

-- Societes du registre rattachables : vraies societes clientes, portees par UNE fiche, sans lien.
CREATE TEMP VIEW eligibles AS
SELECT s.id AS societe_id, s.fiche_id
FROM societes_identites s
JOIN cible p ON TRUE
JOIN customers c ON c.id = s.fiche_id
WHERE s.fiche_type = 'customers'
  AND s.id <> p.id
  AND (SELECT count(*) FROM societes_identites t WHERE t.fiche_type = 'customers' AND t.fiche_id = s.fiche_id) = 1
  AND NOT EXISTS (SELECT 1 FROM liens_clients l WHERE l.client_societe_id = s.id)
  AND NOT EXISTS (SELECT 1 FROM societe_capacites k WHERE k.societe_id = s.id AND k.capacite <> 'CLIENT')
  AND (s.proprietaire_tenant_id IS NULL OR s.proprietaire_tenant_id = p.tenant)
  AND (c.tenant_id IS NULL OR c.tenant_id = p.tenant)
  AND NOT (COALESCE(s.origine, '') = 'INSCRIPTION_CLIENT'
           AND NOT EXISTS (SELECT 1 FROM users u WHERE u.customer_id = s.fiche_id AND u.email_verified_at IS NOT NULL));

-- B1. Fiches a une seule ligne de registre et sans lien : on relie la societe au partenaire.
INSERT INTO societe_capacites (societe_id, capacite)
SELECT e.societe_id, 'CLIENT' FROM eligibles e
ON CONFLICT (societe_id, capacite) DO NOTHING;

INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine)
SELECT e.societe_id, p.id, 'PARTENAIRE' FROM eligibles e JOIN cible p ON TRUE;

-- B2. Fiches sans ligne de registre, avec SIREN (9 chiffres) et TVA (20 caracteres au plus), inconnus du registre
-- et uniques parmi les fiches : creation de la ligne. Les doublons sont ecartes (listes plus bas).
INSERT INTO societes_identites (siren, tva, proprietaire_tenant_id, fiche_type, fiche_id)
SELECT c.siren, c.vat_number, p.tenant, 'customers', c.id
FROM customers c
JOIN cible p ON TRUE
WHERE NOT EXISTS (SELECT 1 FROM societes_identites s WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id)
  AND c.siren ~ '^[0-9]{9}$'
  AND c.vat_number IS NOT NULL AND c.vat_number <> '' AND length(c.vat_number) <= 20
  AND (c.tenant_id IS NULL OR c.tenant_id = p.tenant)
  AND NOT EXISTS (SELECT 1 FROM societes_identites s WHERE s.siren = c.siren OR s.tva = c.vat_number)
  AND NOT EXISTS (SELECT 1 FROM customers d WHERE d.id <> c.id AND (d.siren = c.siren OR d.vat_number = c.vat_number))
ON CONFLICT DO NOTHING;

INSERT INTO societe_capacites (societe_id, capacite)
SELECT e.societe_id, 'CLIENT' FROM eligibles e
ON CONFLICT (societe_id, capacite) DO NOTHING;

INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine)
SELECT e.societe_id, p.id, 'PARTENAIRE' FROM eligibles e JOIN cible p ON TRUE;

\echo 'Compte rendu : fiches du partenaire apres rattachement :'
SELECT count(*) AS fiches_du_partenaire
FROM societes_identites s
JOIN liens_clients l ON l.client_societe_id = s.id AND l.partenaire_societe_id = :partenaire_societe_id
WHERE s.fiche_type = 'customers';

\echo 'Fiches restant SANS proprietaire, avec le motif (a traiter a la main) :'
SELECT c.id AS fiche_sans_proprietaire,
       CASE
         WHEN NOT EXISTS (SELECT 1 FROM cible) THEN 'partenaire cible invalide (capacite PARTENAIRE absente)'
         WHEN (SELECT count(*) FROM societes_identites s WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id) > 1
              THEN 'portee par plusieurs lignes de registre'
         WHEN EXISTS (SELECT 1 FROM societes_identites s JOIN cible p ON p.id = s.id
                      WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id)
              THEN 'est le partenaire cible lui-meme'
         WHEN EXISTS (SELECT 1 FROM societes_identites s JOIN societe_capacites k ON k.societe_id = s.id
                      WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id AND k.capacite = 'PARTENAIRE')
              THEN 'societe ayant la capacite PARTENAIRE'
         WHEN EXISTS (SELECT 1 FROM societes_identites s JOIN societe_capacites k ON k.societe_id = s.id
                      WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id AND k.capacite = 'FOURNISSEUR')
              THEN 'societe ayant la capacite FOURNISSEUR'
         WHEN EXISTS (SELECT 1 FROM societes_identites s JOIN cible p ON TRUE
                      WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id
                        AND s.proprietaire_tenant_id IS NOT NULL AND s.proprietaire_tenant_id IS DISTINCT FROM p.tenant)
              THEN 'societe d''un autre tenant'
         WHEN c.tenant_id IS NOT NULL AND c.tenant_id IS DISTINCT FROM (SELECT tenant FROM cible)
              THEN 'fiche d''un autre tenant'
         WHEN EXISTS (SELECT 1 FROM societes_identites s
                      WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id AND COALESCE(s.origine, '') = 'INSCRIPTION_CLIENT'
                        AND NOT EXISTS (SELECT 1 FROM users u WHERE u.customer_id = s.fiche_id AND u.email_verified_at IS NOT NULL))
              THEN 'inscription autonome non verifiee'
         WHEN EXISTS (SELECT 1 FROM societes_identites s WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id)
              THEN 'autre (a examiner)'
         WHEN c.siren IS NULL OR c.siren !~ '^[0-9]{9}$' THEN 'SIREN absent ou invalide'
         WHEN c.vat_number IS NULL OR c.vat_number = '' THEN 'TVA absente'
         WHEN length(c.vat_number) > 20 THEN 'TVA de plus de 20 caracteres'
         WHEN EXISTS (SELECT 1 FROM customers d WHERE d.id <> c.id AND (d.siren = c.siren OR d.vat_number = c.vat_number))
              THEN 'SIREN ou TVA en double sur une autre fiche'
         WHEN EXISTS (SELECT 1 FROM societes_identites s WHERE s.siren = c.siren OR s.tva = c.vat_number)
              THEN 'SIREN ou TVA deja au registre sur une autre societe'
         ELSE 'autre (a examiner)'
       END AS motif
FROM customers c
WHERE NOT EXISTS (SELECT 1 FROM societes_identites s JOIN liens_clients l ON l.client_societe_id = s.id
                  WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id)
ORDER BY c.id;

-- Nettoyage explicite (la vue depend de la table temporaire : meme chemin pour ROLLBACK et COMMIT).
DROP VIEW eligibles;

-- C. Valeur par defaut : AUCUNE modification. Remplacer ROLLBACK par COMMIT une fois le compte rendu relu.
ROLLBACK;
