# Réduction du site à un socle (avant la réécriture en plugins)

Date : 2026-12-07. Suite de la v1.26. Demande du propriétaire : « minimiser le site pour attaquer les plugins ensuite sans
tout retester » ; le serveur VPS (8 Go) ne doit pas consacrer plus d'environ 2 Go à l'application ; le NAS reste le Maître.

## Intention
Le site contient aujourd'hui 27 modules métier (comptabilité, boutique, commandes, tickets, abonnements, CRM, etc.) qui n'ont
aucun client en production et qui seront réécrits comme plugins signés. On les retire du cœur maintenant, tant qu'il n'y a ni
données à préserver ni utilisateurs à ménager. Le cœur ne garde que ce dont la plateforme a besoin pour porter des plugins :
identités et connexion unique, utilisateurs, rôles et équipes, sociétés et partenaires, licence et fédération, plateforme de
plugins, thème et pages publiques, mails système.

## Données de départ (carte d'analyse du 2026-12-07)
744 fichiers Java (≈ 73 500 lignes), 115 entités, 122 tables, 284 gabarits, 208 fichiers de test. Les 27 modules candidats
pèsent ≈ 44 % du code et 57 % des entités mais seulement 6 fichiers de test. Treize d'entre eux forment un cycle de
dépendances unique (demandes, abonnements, NinjaOne, factures, comptabilité, achats, fournisseurs, connecteurs, produits,
boutique, commandes, interventions, rendez-vous). 192 imports vont du socle vers des candidats ; seules deux entités du socle
ont une relation vers un candidat (`Customer`, `MailMessage`).

## Décisions du propriétaire (2026-12-07)
1. Fiche société du socle : `customers.Customer`, purgée de ses champs prospect, fournisseur, ESN, NinjaOne ; des fonctions
   s'y ajouteront ensuite.
2. `team` reste au socle : équipes des partenaires, générique (sans types de demandes).
3. L'intranet Angular (`frontend/intra`, `api/angular`, `/app`) est supprimé, ainsi que les contrôleurs de `api/mobile`
   liés aux modules retirés. L'application mobile sera refaite à neuf (Angular/Ionic, Flutter, React Native… à choisir plus
   tard). On garde la connexion par identifiant et jeton (`/api/auth/login`, JWT) ; les points d'accès métier reviendront
   avec les plugins.
4. `sync` quitte le cœur ; le registre des serveurs et la clé d'API restent dans `licence`. La synchronisation de tickets
   reviendra comme plugin.
5. Les tableaux de bord de l'intranet et de l'espace client sont remplacés par la page d'accueil à tuiles (`/accueil`).
6. Un seul menu : celui des manifestes de plugins ; `module.AdminModule` et les seeds de `DataInitializer` disparaissent.
7. Pages publiques : on garde `pages` (`PublicPage`), on supprime `site` (`Page`, `Category`).
8. `registration` (inscription d'un partenaire ESN) et le type de fiche `esn` sont supprimés.
9. Les tables partent par une migration V24 avec `DROP … IF EXISTS` (pas de remise à zéro des bases déployées).
10. Le chat devient un plugin.
11. Avant de réécrire les plugins : contrat « fiche société / contact » dans le SDK.
12. Architecture : le NAS reste le Maître (licences, plugins, utilisateurs, lldap) ; le VPS garde son fonctionnement et
    dialogue avec le Maître au besoin.

## Buts, non-buts, anti-buts
- Buts : le cœur démarre et passe tous ses tests sans les modules retirés ; moins de mémoire et de temps de démarrage ; code
  mort supprimé plutôt que désactivé ; une base neuve et une base déployée migrent sans erreur ; l'application sur le VPS
  tient dans environ 2 Go.
- Non-buts : réécrire les modules en plugins (chantier suivant) ; changer le fonctionnement du socle ; conserver des données
  des modules retirés ; séparer admin et manager (chantier distinct, après la réduction).
- Anti-buts : casser une base déployée au démarrage (Maître, VPS, NAS) ; laisser des liens de menu ou des widgets morts ;
  retirer du socle ce dont licence, auth, clients, plateforme ou la création de comptes dépendent ; perdre le code retiré
  (il reste dans l'historique git et sous l'étiquette v1.26).

## Contraintes
- Dépôt public ; aucun secret ; validation par la CI GitHub (suite complète ≈ 5 min) après chaque vague.
- `ModularityTests` vert à chaque vague. Machine locale de 8 Go : une commande Maven à la fois.
- Les bases déployées gardent leurs tables jusqu'à la V24 ; les scripts de démarrage qui touchent des tables retirées
  (`beforeEachMigrate.sql`, `sync-id-backfill-migration.sql`, `DataInitializer`) doivent tolérer leur absence.
- Une base neuve (CI) doit continuer à se construire de bout en bout.
- Un plugin ne peut pas référencer `Customer`, `User` ou `Team` du cœur par relation JPA : il passera par des identifiants et
  par des contrats du SDK.

## Approches considérées
1. **Suppression par vagues, avec le cycle de 13 d'un seul bloc (retenue).** Vague 0 : couper les liens du socle vers les
   candidats ; vague 1 : feuilles ; vague 2 : seconds niveaux ; vague 3 : le bloc cyclique ; vague 4 : migration V24 et
   nettoyage. Chaque vague est un ensemble de commits vérifié par la CI.
2. Désactiver les modules par configuration sans supprimer le code : écartée (le code reste à compiler, tester, maintenir ;
   la mémoire n'est pas réduite autant).
3. Tout supprimer en un seul commit : écartée (trop de fichiers du socle touchés d'un coup pour être relu ou corrigé).

## Les vagues
- **Vague 0 – couper le socle** (le site compile et fonctionne, rien n'est supprimé) : purger `Customer` (relations vers
  demandes et abonnements, enum de fournisseur) ; `team` sans types de demandes ; `mail` : déplacer ce qui dépend des demandes ;
  `intra` : vider les fournisseurs de widgets candidats, remplacer les tableaux de bord par l'accueil ; `espace`, `dashboard`,
  `site`, `pages` ; `licence` : retirer la partie conflits de synchronisation ; `config` (`DataInitializer`, `SecurityConfig`) ;
  protéger les trois scripts SQL de démarrage par des tests d'existence de tables ; `api` : suppression d'Angular.
- **Vague 1 – feuilles** : blog, booking, campaign, social, stock, commercial, chat, integration (+ WebSocket si le chat part).
- **Vague 2** : crm, ticketing.
- **Vague 3 – bloc cyclique** : request, subscription, ninja, invoice, accounting, purchase, supplier, connector, product,
  shop, order, intervention, appointment, esn, vatrate, payment, partie tickets de sync, registration. Dépendances Maven
  libérées : Stripe, Mindee, et celles qu'entraînent WebSocket et Angular.
- **Vague 4** : migration V24 (`DROP TABLE … IF EXISTS … CASCADE`, nettoyage de `admin_modules`, `intra_widgets`,
  `dashboard_module_links`), suppression des scripts SQL et propriétés orphelins.
- **Mesure** : mémoire et temps de démarrage avant (v1.26) et après, sur le même profil ; réglage JVM pour tenir dans
  ≈ 2 Go sur le VPS (tas, métaspace, initialisation paresseuse si utile). Le contrôle de métaspace de la plateforme de
  plugins existe déjà.

## Vérification à chaque vague
CI complète verte ; `ModularityTests` ; démarrage sur base neuve (CI) ; démarrage sur une copie d'une base déployée ;
recherche des références mortes (menus, liens, gabarits, propriétés) ; pour la vague 4, V24 rejouée deux fois sans erreur.

## Laissé au constructeur
Découpage exact des commits dans chaque vague ; choix de l'interface pour les widgets d'accueil que des plugins pourront
fournir (`IntraWidgetProvider` ou emplacements d'interface) ; sort des fiches `partner_esns` existantes dans le registre ;
mesures et réglages mémoire.
