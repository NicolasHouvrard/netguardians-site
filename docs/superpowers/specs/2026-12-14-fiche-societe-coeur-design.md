# Fiche société du cœur : appartenance partenaire/client et contrat pour les plugins

Sous-chantier 1 sur 3 de la refonte « fiches clients par partenaire » (voir « Découpage »). Date : 2026-12-14.

## Intention

Le propriétaire veut que **le partenaire voie la fiche de SES clients**, et que l'affichage des fiches et des espaces
soit composé par les plugins, comme dans Odoo : un plugin ajoute ses indicateurs et ses widgets, le cœur garde la
donnée de référence et les droits.

Ce sous-chantier pose la **base** de cette refonte : une règle d'appartenance unique, une fiche minimale tenue par le
cœur, et un contrat de lecture pour les plugins. Il ne change pas l'apparence des écrans.

## Découpage de la refonte (décidé avec le propriétaire)

1. **Ce document** : règle d'appartenance, fiche minimale, contrat société/contact/site pour les plugins.
2. Emplacements enrichis : indicateurs déclarés par les plugins (le cœur dessine) et widgets fournis en fragments
   HTML (le plugin dessine, le plugin « apparence » garde l'homogénéité). Plugin d'essai pour le prouver.
3. Écrans recomposés : fiche client côté partenaire, tableau de bord partenaire, espace client.

Les chantiers 2 et 3 ont chacun leur conception ; ils ne sont pas dans ce document.

## Objectifs

- Une fiche de client n'est lisible et modifiable que par les sociétés qui y ont droit (voir « Règle d'appartenance »).
  La règle est posée **à un seul endroit** et appelée par tous les écrans et tous les contrats concernés.
- Le cœur est **propriétaire unique** de : identité de la société, fiscalité, adresse, contacts (avec leurs accès) et
  sites rattachés au client.
- Les plugins lisent ces données par un **contrat du SDK**, qui applique la règle lui-même (l'appelant n'a pas à y
  penser).
- Les écrans actuels de la fiche (`/intra/customers`, contacts, sites) passent par la règle sans changer d'aspect.

## Non-objectifs

- Aucun changement d'apparence, aucun emplacement de plugin, aucun tableau de bord (chantiers 2 et 3).
- Pas de fusion de `customers` dans le registre `societes_identites` : les deux restent, la fiche garde ses tables.
- Pas de restrictions détaillées pour l'admin sur les clients des partenaires secondaires : le propriétaire les a
  renvoyées « à voir plus tard » (voir « À trancher »).
- Pas de séparation ADMIN/MANAGER, pas de paiement par partenaire.

## Anti-objectifs (échec même si « ça marche »)

- Un identifiant de fiche modifié dans une adresse ne doit jamais donner accès à la fiche d'un autre partenaire.
- Un refus ne doit jamais révéler si la fiche existe : même réponse pour « inconnue » et « d'un autre partenaire ».
- Un plugin ne doit pas pouvoir lire une fiche hors de son périmètre, même s'il oublie de vérifier le droit.

## Contraintes

- Dépôt public : ni mot de passe, ni clé, ni description d'une faiblesse non corrigée dans les commits et documents.
- Modèle existant à réutiliser : `liens_clients` (un partenaire référent par client), capacités CLIENT/PARTENAIRE
  (`TypeCapacite`), `societes_identites.fiche_type/fiche_id` (lien registre → fiche `customers`), service
  `DroitsService`, `AccesEspaceClientService` (entrée tracée), contrat `AnnuaireClientsContrat` (SDK, version du SDK
  inchangée : ajouts compatibles seulement), publication des contrats du cœur (`PublicationContratsCoeur`).
- Les tables des plugins vivent dans leurs propres schémas ; le cœur ne les lit pas.
- Modulith : les paquets `clients` et `customers` ne doivent pas créer de cycle (`ModularityTests` doit rester vert).
- Machine de développement de 8 Go : une commande Maven à la fois.

## Approches envisagées

- **A. Filtrer l'écran existant** : ajouter la règle dans chaque contrôleur de `customers`. Le plus petit, mais la
  règle serait répétée, et le contrat des plugins resterait à faire.
- **B. Fusionner la fiche dans le registre** : modèle cible direct, mais clés étrangères et migrations sur les
  serveurs : trop gros pour avancer sur l'affichage, pas urgent.
- **C. Service d'accès devant l'existant** (retenu, mon choix) : un service « fiche société » applique la règle,
  est utilisé par les écrans et par le contrat SDK, et lit les tables actuelles. La source de données pourra changer
  plus tard sans toucher aux écrans ni aux plugins.

Le propriétaire a validé le découpage en trois chantiers et le départ par celui-ci ; le choix C est le mien.

## Conception

### Règle d'appartenance

Un seul point d'entrée, dans le paquet `clients` : *« l'utilisateur U, agissant pour la société active S, peut-il
{lire | modifier} la fiche de la société cliente F ? »*. La réponse est oui seulement si **toutes** ces conditions
sont réunies :

1. U a un rôle d'accès aux écrans de gestion (`ADMIN` ou `USER`, comme aujourd'hui pour `/intra/customers/**`) ;
2. F a la capacité CLIENT et son lien `liens_clients` désigne S comme partenaire référent, S étant la société active
   de U ;
3. S a la capacité PARTENAIRE.

Exception : l'`ADMIN` du serveur (partenaire principal de ce serveur) passe aussi par la règle, avec en plus les
fiches sans propriétaire (voir plus bas). Les droits fins (plafonds, réglages de manager) ne sont **pas** utilisés dans
ce chantier : ils arriveront avec la séparation ADMIN/MANAGER. Le droit `clients.entrer` est inchangé.
Le client lui-même garde l'accès à SA propre fiche par ses écrans actuels (hors périmètre).
Refus : `AccesRefuseException` existante, même message pour toute cause, échec fermé.

La règle est écrite pour accepter plus tard une extension de périmètre (clients des partenaires secondaires pour
l'admin) en un seul point.

### Fiche minimale tenue par le cœur

Identité (nom, contact principal, e-mail, téléphone, site web), adresse, **fiscalité** (SIREN, SIRET, code NAF,
forme juridique, ville RCS, zone fiscale, numéro de TVA), **contacts** avec leurs accès, **sites** rattachés. C'est
l'existant (`Customer`, `Contact`, `Site`) : aucune table nouvelle ni migration de données n'est prévue.

Passage fiche ↔ société : par `societes_identites` (`fiche_type = 'customers'`, `fiche_id`). Une fiche sans ligne de
registre n'appartient à aucun partenaire : elle n'est visible que de l'administration du serveur, et un rapport
d'écart la liste (point d'attention, pas de correction automatique).

### Écrans existants

`CustomerController`, `ContactController` et `SiteController` : chaque action qui reçoit un identifiant de fiche, de
contact ou de site vérifie d'abord la règle (le contact et le site doivent aussi appartenir à la fiche de l'adresse).
La liste et la recherche ne retournent que les fiches visibles. La création d'une fiche par un partenaire la rattache
à lui (lien + capacité CLIENT) dans la même transaction. Chaque lecture ou modification faite par un partenaire sur la
fiche d'un client est tracée dans le journal existant.

### Contrat pour les plugins

Extension compatible de `AnnuaireClientsContrat` (SDK) : lectures `ficheDetaillee(clientSocieteId)` (identité,
fiscalité, adresse), `contacts(clientSocieteId)` et `sites(clientSocieteId)`, sous forme d'enregistrements immuables.
Contrairement aux méthodes actuelles, ces nouvelles lectures **appliquent la règle elles-mêmes** à partir de
l'identité courante (jamais d'un paramètre de la requête) ; refus : `SecurityException` sans distinction de cause,
comme `entrerEspaceClient`. Le détail des noms et des types est laissé au constructeur, dans la limite : aucun champ
sensible (mot de passe, jeton) dans les enregistrements.

### Tests à écrire (la règle compte plus que l'implémentation)

- Matrice d'isolation : partenaire A / client de A, client de B, société inconnue, client sans lien, société sans
  capacité, utilisateur sans droit, session sans société active : lecture, modification, contacts, sites, création
  d'accès, suppression.
- Identifiant de contact ou de site d'une autre fiche glissé dans l'adresse : refus.
- Liste et recherche : jamais de fiche d'un autre partenaire, même par fragment de nom ou d'e-mail.
- Contrat SDK : mêmes refus, aucune donnée d'une fiche non autorisée, aucun champ sensible.
- Création : la fiche créée par un partenaire est visible de lui seul.
- `ModularityTests` vert.

## À trancher (propriétaire)

- **Périmètre de l'admin** : l'admin est le partenaire principal. Voit-il aussi les clients des partenaires
  secondaires ? Le propriétaire a dit « avec quelques restrictions, à voir plus tard ». Par défaut dans ce
  chantier : la règle ne donne que les clients directs ; l'extension est prévue en un seul point, non activée.

## Décisions prises en l'absence du propriétaire (à relire)

Issues de la relecture par un lecteur indépendant ; chacune est mon choix, à corriger si besoin :

- **Pas de nouveaux droits fins.** Les droits `DroitsService` reposent sur des plafonds posés par un partenaire sur
  une société cliente ; les semer pour tous les partenaires demanderait une migration. La règle se limite au rôle
  (`ADMIN`/`USER`) et à l'appartenance. Les droits fins viendront avec ADMIN/MANAGER.
- **Société active** : celle de la session de l'utilisateur. Sans société active, ou si elle n'a pas la capacité
  PARTENAIRE : refus (échec fermé), jamais repli sur « tout voir ».
- **Fiches sans propriétaire** (aucune ligne de registre ou aucun lien) : visibles du seul `ADMIN` du serveur. Pas de
  migration de données ; le rapport d'écart les liste. Le rattachement manuel d'une fiche existante à un partenaire est
  une action d'admin, hors de ce chantier.
- **Routes annexes** de `CustomerController` (équipe, création d'accès, réinitialisation de mot de passe, promotion,
  rétrogradation, suppression) : même règle d'appartenance, et réservées à l'`ADMIN` pour tout ce qui touche aux
  comptes de connexion tant que les droits fins n'existent pas.
- **Refus HTTP** : réponse 404 identique pour fiche inconnue et fiche d'un autre partenaire (gestion d'erreur
  existante, à vérifier par le constructeur) ; les routes HTMX renvoient le même statut.
- **Contrat SDK** : l'identité et la société active viennent de `IdentiteContrat`. Hors requête (aucune identité) :
  refus.
- **Correspondance fiche ↔ société** : `societes_identites.fiche_id` ; si plusieurs lignes ou aucune : refus et trace.
  La création d'une fiche par un partenaire doit écrire fiche, ligne de registre, capacité et lien dans une seule
  transaction (cohérent avec `creerClient` et son test existant).

## Laissé au constructeur

Nom exact des classes, des droits et des méthodes du contrat ; gabarits ; messages ; découpage en tâches ; vérification
de l'état exact des contrôles d'accès des écrans avant de les modifier.
