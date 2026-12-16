# Le Maître indique à chaque serveur son partenaire principal — conception

Date : 2026-12-16. Suite de la règle d'appartenance des fiches clients (v1.39 / v1.39.1).

## Intention

Aujourd'hui, le « partenaire principal » d'un serveur (la société qui bénéficie des droits « admin principal » : fiches sans propriétaire, comptes intranet, réglages du serveur, et à terme la partie publique du serveur — pages web, rendez-vous publics) n'est connu que par un réglage local `app.clients.partenaire-defaut-societe-id`, ou déduit s'il n'y a qu'un seul partenaire sur le serveur. Poser ce réglage à la main sur chaque serveur n'est pas praticable : c'est le Maître qui attribue les serveurs, c'est donc à lui de dire qui est le partenaire principal de chacun.

## Objectifs

- Le Maître désigne, pour chaque serveur, le partenaire principal ; **par défaut c'est le partenaire du Maître lui-même (celui de l'utilisateur)**, remplaçable serveur par serveur depuis l'écran de fédération.
- Le serveur apprend cette désignation tout seul, par son canal de licence habituel (il tire, le Maître ne pousse jamais), sans réglage manuel.
- Aucune synchronisation d'identifiants locaux : les identifiants de tenant et de société sont propres à chaque base (constaté en lecture du code). Le partenaire est désigné par son **SIREN**, qui est unique par société et déjà porté par les tenants et par le registre des sociétés.

## Non-objectifs

- Le transfert de partenaires d'un serveur à l'autre (autre chantier ; il ne devra pas déplacer le partenaire principal sans redésignation).
- La distribution des réglages SSO par le Maître (autre chantier ; ce canal pourra plus tard être généralisé en « réglages versionnés »).
- Les droits de gestion de la partie publique (pages web, rendez-vous publics) : le partenaire principal y aura droit, mais ce chantier ne les crée pas.
- Séparation ADMIN/MANAGER, droits fins : chantier à part.

## Anti-objectifs (échec même si « ça marche »)

- Un serveur ne doit jamais devenir « principal » par simple supposition : une valeur reçue mais sans société correspondante localement donne « pas de partenaire principal » (échec fermé), jamais un repli silencieux sur une autre société.
- Un échec de lecture du canal ne doit jamais effacer ni élargir les droits : la dernière valeur bien reçue est conservée.

## Contraintes

- Protocole existant : le serveur tire, authentifié par sa clé de licence (le principal est déduit de la clé, jamais du corps de la requête) ; toute nouvelle route `/api/licence/**` doit être déclarée dans `SecurityConfig`, sinon refusée.
- Déploiement : Maître d'abord. Un serveur pas à jour ignore la route et garde son comportement actuel.
- Une migration Flyway (la prochaine libre ; même schéma sur tous les serveurs).
- Le dépôt est public : aucune faiblesse non corrigée décrite dans les commits ou la documentation.
- Machine 8 Go : une seule commande Maven à la fois.

## Approches envisagées

- **A (retenue)** : petit canal dédié, le serveur tire le SIREN du partenaire principal ; il retrouve sa société locale par ce SIREN.
- B : canal générique « réglages versionnés par le Maître ». Plus long ; le partenaire principal n'en serait que la première clé. Écartée pour l'instant, A est écrite pour pouvoir y être portée plus tard.
- C : saisir à la main l'identifiant local de société de chaque serveur sur le Maître. Fragile (identifiants locaux). Écartée.
- Variante écartée de A : envoyer l'identifiant de tenant. Les identifiants de tenant sont locaux à chaque base, rien ne les synchronise.

## Conception

**Sur le Maître**
- Nouvelle colonne nullable `licence_serveurs.partenaire_principal_siren` (9 chiffres). Absente = « le partenaire par défaut du Maître ».
- Partenaire par défaut du Maître = la société que `PartenaireReferentService.partenaireDefaut()` désigne sur le Maître ; son SIREN est celui du registre des sociétés. Si le Maître n'en a pas (aucun SIREN) : aucune valeur n'est envoyée (échec fermé côté serveur).
- Écran `FederationAdminController` (déjà réservé ADMIN et Maître seulement) : par serveur, choisir le partenaire principal parmi les partenaires connus du Maître ayant un SIREN, ou « par défaut » ; le changement est journalisé.
- Nouvelle route `GET /api/licence/partenaire-principal`, même modèle que `/api/licence/administrateurs` : principal = id du `LicenceServeur` déduit de la clé, `Cache-Control: no-store`, réponse `{ "siren": "123456789" }` (ou `{ "siren": null }`). Déclarée dans `SecurityConfig`.

**Sur un serveur (non Maître)**
- Un planificateur, sur le modèle de `SynchronisationAdministrateursScheduler` (au démarrage puis toutes les 10 minutes, seulement hors Maître), tire la route. La valeur reçue est validée (9 chiffres), puis enregistrée dans une table locale à ligne unique `reglages_serveur` (`partenaire_principal_siren`, `maj_a`). Échec réseau ou réponse invalide : l'ancienne valeur reste. Une valeur `null` reçue ne vaut pas « effacer » : elle est ignorée tant que le Maître répond « pas de valeur » (la valeur déjà reçue reste ; la retirer demande une désignation explicite d'un autre partenaire).
- `PartenaireReferentService.partenaireDefaut()` résout dans cet ordre : (1) le réglage local explicite `app.clients.partenaire-defaut-societe-id` s'il est présent (inchangé) ; (2) le SIREN reçu du Maître : la société qui porte la capacité PARTENAIRE et ce SIREN ; zéro ou plusieurs correspondances → `PartenaireDefautAbsentException`, sans repli ; (3) sinon, et seulement si aucun SIREN n'a jamais été reçu, le repli sur l'unique partenaire (v1.39.1).
- Relecture à chaud : la valeur est relue à chaque appel avec un cache court, pas figée au démarrage.
- Journal : tout changement de la valeur reçue est écrit dans le journal du serveur (ancien et nouveau SIREN, sans autre donnée).

## Ce qui reste au constructeur

- Détail de la liste déroulante des partenaires et de l'affichage du serveur concerné sur l'écran de fédération.
- Normalisation du SIREN (espaces, tirets) et durée du cache.
- Nom exact de la table locale et de la migration, tests, et ordre des commits.

## Questions ouvertes pour le propriétaire

- Sur le VPS, la société de l'utilisateur doit exister avec la capacité PARTENAIRE et le même SIREN que sur le Maître ; sinon le serveur reste sans partenaire principal. À vérifier au déploiement.
- Un partenaire sans SIREN ne peut pas être principal (il faudrait la TVA ou un autre identifiant).

## Précisions après relecture par un constructeur indépendant (mes décisions, à corriger si besoin)

- **Bascule d'un serveur qui marche déjà par le repli « unique partenaire »** : la bascule est stricte (échec fermé), mais jamais silencieuse : le serveur écrit un avertissement dans son journal et affiche sur l'écran des serveurs de l'admin principal « partenaire principal non résolu (SIREN attendu : …) ». Le Maître, lui, affiche pour chaque serveur le SIREN désigné et la date de la dernière lecture par le serveur. Ordre de déploiement : Maître, puis vérifier que la société du partenaire existe sur le serveur avec le même SIREN, puis seulement désigner.
- **Fiabilité du SIREN** : la source qui fait foi est le registre des sociétés du serveur (unicité du SIREN imposée en base), pas le tenant. Le constructeur vérifie que la capacité PARTENAIRE ne s'obtient que par des chemins réservés à un administrateur ; sinon il l'ajoute au plan comme prérequis. Plusieurs correspondances : refus.
- **Le Maître ne parvient pas à résoudre son partenaire par défaut** (aucun, plusieurs sans réglage explicite, pas de SIREN) : la route répond `{ "siren": null }` et le Maître journalise un avertissement ; les serveurs conservent leur dernière valeur. Un Maître qui héberge plusieurs partenaires doit avoir son réglage local explicite.
- **« Par défaut » suit le Maître en continu** : si le partenaire du Maître change, tous les serveurs « par défaut » suivent à la prochaine lecture. Voulu. Le Maître affiche un avertissement si son propre défaut devient irrésolu.
- **Refus** : une exception de résolution devient un refus d'accès comme aujourd'hui (le comportement actuel de la règle d'appartenance reste). Délai maximal d'une redésignation : intervalle de lecture (10 min) plus un cache de 1 min au plus.
- **Clé de licence** : une clé correspond à un seul serveur enrôlé ; deux serveurs distincts ont deux clés.
- **Journal côté Maître** : journal applicatif (et le journal d'audit existant s'il y en a un sur cet écran) ; au choix du constructeur.

## Décisions prises en l'absence du propriétaire

- Le réglage local explicite garde la priorité sur le Maître (utile en dépannage).
- Une valeur `null` du Maître n'efface pas une valeur déjà reçue.
- Un SIREN reçu sans société correspondante ne retombe jamais sur le repli « unique partenaire ».
