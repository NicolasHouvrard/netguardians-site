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
--   B. RATTACHEMENT (dans une transaction) :
--        1. fiches deja reliees au registre par UNE ligne mais sans lien : ajout du lien vers le partenaire ;
--        2. fiches sans ligne de registre, avec un SIREN a 9 chiffres et un numero de TVA, dont ni le SIREN ni la TVA
--           n'existent deja au registre : creation de la ligne de registre (fiche_type = 'customers'), puis du lien ;
--        3. les fiches restantes (sans SIREN/TVA exploitable, ou dont le SIREN existe deja au registre) sont
--           LISTEES a la fin : a traiter a la main.
--   C. La transaction se termine par ROLLBACK : relire le compte rendu, puis remplacer par COMMIT pour valider.
--
-- Les fiches deja reliees a un autre partenaire ne sont jamais modifiees.
-- =============================================================================================================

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
SELECT s.id AS partenaire
FROM societes_identites s
JOIN societe_capacites k ON k.societe_id = s.id AND k.capacite = 'PARTENAIRE'
WHERE s.id = :partenaire_societe_id;

\echo '--- B. RATTACHEMENT (transaction) ---'
BEGIN;

-- B1. Fiches a une seule ligne de registre et sans lien : on relie la societe au partenaire.
INSERT INTO societe_capacites (societe_id, capacite)
SELECT s.id, 'CLIENT'
FROM societes_identites s
JOIN customers c ON s.fiche_type = 'customers' AND s.fiche_id = c.id
WHERE (SELECT count(*) FROM societes_identites t WHERE t.fiche_type = 'customers' AND t.fiche_id = c.id) = 1
  AND NOT EXISTS (SELECT 1 FROM liens_clients l WHERE l.client_societe_id = s.id)
  AND EXISTS (SELECT 1 FROM societe_capacites k WHERE k.societe_id = :partenaire_societe_id AND k.capacite = 'PARTENAIRE')
  AND NOT EXISTS (SELECT 1 FROM societe_capacites k WHERE k.societe_id = s.id AND k.capacite = 'CLIENT');

INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine)
SELECT s.id, :partenaire_societe_id, 'PARTENAIRE'
FROM societes_identites s
JOIN customers c ON s.fiche_type = 'customers' AND s.fiche_id = c.id
WHERE (SELECT count(*) FROM societes_identites t WHERE t.fiche_type = 'customers' AND t.fiche_id = c.id) = 1
  AND NOT EXISTS (SELECT 1 FROM liens_clients l WHERE l.client_societe_id = s.id)
  AND s.id <> :partenaire_societe_id
  AND EXISTS (SELECT 1 FROM societe_capacites k WHERE k.societe_id = :partenaire_societe_id AND k.capacite = 'PARTENAIRE');

-- B2. Fiches sans ligne de registre, avec SIREN (9 chiffres) et TVA, inconnus du registre : creation de la ligne.
INSERT INTO societes_identites (siren, tva, type, fiche_type, fiche_id)
SELECT c.siren, c.vat_number, 'CLIENT', 'customers', c.id
FROM customers c
WHERE NOT EXISTS (SELECT 1 FROM societes_identites s WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id)
  AND c.siren ~ '^[0-9]{9}$'
  AND c.vat_number IS NOT NULL AND c.vat_number <> ''
  AND NOT EXISTS (SELECT 1 FROM societes_identites s WHERE s.siren = c.siren OR s.tva = c.vat_number)
  AND EXISTS (SELECT 1 FROM societe_capacites k WHERE k.societe_id = :partenaire_societe_id AND k.capacite = 'PARTENAIRE');

INSERT INTO societe_capacites (societe_id, capacite)
SELECT s.id, 'CLIENT'
FROM societes_identites s
WHERE s.fiche_type = 'customers'
  AND NOT EXISTS (SELECT 1 FROM societe_capacites k WHERE k.societe_id = s.id AND k.capacite = 'CLIENT')
  AND NOT EXISTS (SELECT 1 FROM liens_clients l WHERE l.client_societe_id = s.id)
  AND (SELECT count(*) FROM societes_identites t WHERE t.fiche_type = 'customers' AND t.fiche_id = s.fiche_id) = 1
  AND EXISTS (SELECT 1 FROM societe_capacites k WHERE k.societe_id = :partenaire_societe_id AND k.capacite = 'PARTENAIRE');

INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine)
SELECT s.id, :partenaire_societe_id, 'PARTENAIRE'
FROM societes_identites s
WHERE s.fiche_type = 'customers'
  AND NOT EXISTS (SELECT 1 FROM liens_clients l WHERE l.client_societe_id = s.id)
  AND s.id <> :partenaire_societe_id
  AND (SELECT count(*) FROM societes_identites t WHERE t.fiche_type = 'customers' AND t.fiche_id = s.fiche_id) = 1
  AND EXISTS (SELECT 1 FROM societe_capacites k WHERE k.societe_id = :partenaire_societe_id AND k.capacite = 'PARTENAIRE');

\echo 'Compte rendu : fiches du partenaire apres rattachement :'
SELECT count(*) AS fiches_du_partenaire
FROM societes_identites s
JOIN liens_clients l ON l.client_societe_id = s.id AND l.partenaire_societe_id = :partenaire_societe_id
WHERE s.fiche_type = 'customers';

\echo 'Fiches restant SANS proprietaire (a traiter a la main) :'
SELECT c.id AS fiche_sans_proprietaire
FROM customers c
WHERE NOT EXISTS (SELECT 1 FROM societes_identites s JOIN liens_clients l ON l.client_societe_id = s.id
                  WHERE s.fiche_type = 'customers' AND s.fiche_id = c.id)
ORDER BY c.id;

-- C. Valeur par defaut : AUCUNE modification. Remplacer ROLLBACK par COMMIT une fois le compte rendu relu.
ROLLBACK;
