# Widgets publics de plugin : afficher et recevoir sans connexion

Chantier plateforme préalable au plugin « demandes » (formulaire web public), et utile à tout plugin qui veut se montrer
sur une page publique. Conception issue du brainstorming du 2026-12-27.

## Intention

Aujourd'hui un plugin ne peut rien offrir à un visiteur anonyme : les widgets de pages publiques sont des composants du
cœur (`WidgetRegistry`, repérés au démarrage) et toutes les routes `/p/**` exigent une connexion. Le propriétaire veut
qu'un plugin apporte « sa page publique ou son widget », inséré dans une page du site comme les widgets du cœur.
Premier usage : le formulaire web du plugin « demandes ». Le cœur garde la protection ; le plugin garde les données.

## Objectifs / non-objectifs / anti-objectifs

- Objectifs : un plugin déclare des **widgets publics** dans son manifeste ; ils apparaissent dans l'éditeur de pages
  et s'affichent sur la page publique ; ils peuvent **recevoir un envoi** (POST) d'un visiteur anonyme ; un plugin
  absent, en maintenance ou en erreur ne casse jamais la page.
- Non-objectifs : pages publiques complètes de plugin (même mécanisme, plus tard) ; identité ou compte du visiteur ;
  cache public du contenu ; remplacement des widgets du cœur (ils restent tels quels).
- Anti-objectifs : aucune route de plugin atteignable sans connexion en dehors des deux chemins déclarés par widget ;
  jamais un accès anonyme aux routes `/p/**` ni `/api/plugins/**` ; un plugin ne peut pas injecter de script ni de
  style dans la page publique.

## Contraintes

- Plateforme existante : manifeste `plugin.properties` (`entree.N`, `bloc.N`, `ext.N`, validation par `ManifestePlugin`),
  `RoutagePlugins` (contrôleurs de plugin montés sous `/p/<nom>`, `/api/plugins/<nom>`), `PluginStatiquesController`,
  blocs de pages `BlockType.WIDGET` (`content.widgetId`, `PageRenderService`), éditeur `PageEditorController`
  (`widgetRegistry.getAll()`), HTMX 1.9.10 déjà chargé par les écrans du socle (à vérifier pour les pages publiques).
- Format du manifeste : ajout d'une clé `pub.N` ; les manifestes existants (sans `pub.N`) restent valides inchangés.
- Dépôt public : aucune description de faille non corrigée dans commits/docs.
- Le filtre n'est pas une protection : le plugin contrôle lui-même ce qu'il reçoit (le visiteur est anonyme et hostile
  par défaut) ; le cœur apporte un socle de protection contre l'abus, pas la validation métier.

## Approches considérées

- **A. Chargement HTMX d'un fragment, route publique à liste blanche (CHOISIE).**
- B. Rendu côté serveur dans la page (le cœur appelle le plugin pendant le rendu) : couple l'affichage de la page à
  un plugin pouvant être en panne ou en mise à jour à chaud. Écartée.

## Conception

### 1. Manifeste

`pub.N=id|libellé|cheminAffichage|cheminEnvoi` (le 4e champ est optionnel : widget en lecture seule).
- `id` : `[a-z][a-z0-9-]{0,39}`, unique dans le plugin ; l'identifiant global est `<plugin>:<id>`.
- `libellé` : texte affiché dans l'éditeur (jamais interprété comme HTML).
- `cheminAffichage` : chemin commençant par `/`, sous le plugin, validé comme `ExtensionUi.chemin` (pas de `//`,
  `..`, `\`, blanc, contrôle, `%`, `#`, accolade) ; répond à GET.
- `cheminEnvoi` : même validation ; répond à POST ; différent de `cheminAffichage`.
`ManifestePlugin` expose `List<WidgetPublic>` (record `(id, libelle, cheminAffichage, cheminEnvoi)`) ; numérotation
continue comme les autres clés ; un `pub.N` invalide refuse le manifeste avec un message clair.

### 2. Passerelle publique `/pub/<plugin>/…`

- Nouvelle zone `/pub/<plugin>/<chemin>` en `permitAll`, réservée aux chemins déclarés : GET sur un
  `cheminAffichage`, POST sur un `cheminEnvoi`, d'un plugin ACTIF (pas en maintenance), et de ce seul plugin. Toute
  autre combinaison (méthode, chemin, plugin inconnu, plugin en maintenance) répond 404 identique (maintenance : 503
  avec `Retry-After`, comme `/p/**`). Aucun accès à `/p/**` ni `/api/plugins/**` n'est ouvert.
- La requête est exécutée par le contrôleur du plugin déjà monté (même mécanique de routage que `RoutagePlugins`),
  sans contexte de société, sans gardes de session ; le plugin reçoit une requête **anonyme** (`IdentiteContrat.courante()`
  n'a pas d'identité ; le plugin doit le gérer, jamais supposer un utilisateur).
- Réponse : fragment HTML uniquement (jamais un document complet), `Cache-Control: no-store`, en-têtes de sécurité du
  cœur ; échec du plugin ⇒ 503 sans détail.

### 3. Protection de l'envoi (POST anonyme)

Le visiteur n'a pas de session ni de jeton CSRF classique. Le cœur impose, avant d'appeler le plugin :
- un **jeton de formulaire signé** (HMAC, clé du serveur, horodatage, lié à `<plugin>:<id>`) fourni dans le fragment
  d'affichage (variable de modèle `jetonPublic` à inclure par le gabarit) ; refusé s'il manque, est falsifié, expiré
  (durée de vie : 2 h) ou posté trop vite (< 2 s après l'émission) ;
- un **champ piège** (`site_web`) : toute valeur non vide ⇒ la requête est ignorée avec la même réponse qu'un succès ;
- une **limitation de débit** par adresse source (valeur par défaut : 10 envois par heure et par widget, réglable) ;
  dépassement ⇒ 429 avec `Retry-After` ;
- une **taille de corps bornée** (16 Ko) ; au-delà ⇒ 413.
Le cœur ne valide pas le contenu métier : c'est le plugin qui le fait et qui répond (200 avec message dans le fragment ;
htmx ne remplace pas un 4xx).

### 4. Affichage dans une page publique

- L'éditeur de pages liste les widgets du cœur ET ceux des plugins actifs (`<plugin>:<id>` + libellé) ; un widget de
  plugin désinstallé ou inactif reste dans le contenu de la page mais s'affiche vide (aucune erreur).
- `PageRenderService` : pour un identifiant `<plugin>:<id>` connu, le bloc rend un conteneur
  `<div class="widget-plugin" hx-get="/pub/<plugin>/<cheminAffichage>" hx-trigger="load" hx-swap="outerHTML">`
  (attributs construits côté cœur à partir du manifeste validé, jamais de contenu du plugin) ; plugin absent ⇒
  conteneur vide discret. Un échec du chargement retire le conteneur (même écouteur d'échec que les emplacements).
- Les pages publiques chargent HTMX et l'écouteur d'échec si elles ne le font pas déjà.
- Les widgets du cœur gardent leur rendu actuel, inchangé.

### 5. Tests de preuve

Un plugin d'essai de test (jar construit dans les tests, comme `PluginManagerIT`) déclare un widget public avec
affichage et envoi ; les tests couvrent le manifeste, la passerelle (chemins non déclarés, méthodes, maintenance,
plugin inconnu), la protection d'envoi (jeton absent/falsifié/expiré/trop rapide, champ piège, débit, taille), le
rendu de la page publique et de l'éditeur, et l'absence de régression des widgets du cœur.

## Laissé au réalisateur

Mécanique exacte de la passerelle (réutiliser `RoutagePlugins`/`PluginGeneration` ou dispatch interne dédié) ;
stockage du compteur de débit (mémoire bornée par nœud suffit : un serveur) ; nom des propriétés de réglage ;
présentation du widget dans l'éditeur ; documentation (`docs/plateforme-plugins-local.md`).

## Hors périmètre / suites

Plugin « demandes » (premier usage réel) ; pages publiques complètes de plugin ; plugin « équipes » ; réception
automatique des courriels.
