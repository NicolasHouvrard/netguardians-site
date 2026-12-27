# Emplacements enrichis : ce qu'un plugin apporte aux pages des autres (sous-projet 2/3)

Sous-projet 2 de la refonte « fiches clients par partenaire » (voir `2026-12-14-fiche-societe-coeur-design.md` :
SP1 fait, SP3 écrans recomposés ensuite). Conception issue du brainstorming du 2026-12-27.

## Intention

Un plugin doit pouvoir apporter au site, sans toucher au cœur :

1. **Ses propres pages** (déjà possible, `entree.N`) : page partenaire + tuile, page cliente, page publique ou widget.
2. **Des contributions insérées dans les pages des autres**, rattachées à un type de page (fiche client, accueil,
   plus tard produit…) : un **bandeau** (mini-widget, ex. « Factures en cours : 3 · 4 200 € »), un **onglet**
   (ex. « Factures » sur la fiche client), des **boutons**, des **widgets d'accueil**. Elles n'apparaissent que si le
   plugin est installé, actif, et que l'utilisateur a le droit voulu.

Pourquoi : les écrans du cœur (fiche client, tableau de bord) doivent se recomposer tout seuls selon les plugins
présents (SP3), sans que le cœur connaisse chaque plugin.

## Objectifs / non-objectifs / anti-objectifs

- Objectifs : bandeau, onglet, bouton, widget d'accueil fonctionnels de bout en bout ; hôtes réels branchés ; un
  plugin d'essai « notes » qui les prouve ; homogénéité visuelle et de code entre plugins.
- Non-objectifs : vrai plugin « demandes » ou « factures » ; écrans recomposés de SP3 ; emplacement « produit »
  (il viendra avec le plugin catalogue) ; correction des restes du thème sombre.
- Anti-objectifs : un plugin absent, en panne, sans droit ou mal écrit ne doit jamais casser l'écran hôte (échec
  fermé) ; un plugin ne doit jamais injecter de style, de script ou de document complet dans la page.

## Contraintes

- Plateforme existante : manifeste `plugin.properties`, `ext.N=emplacement|libellé|chemin|droit|ordre`,
  `EmplacementsService` (filtre par droit, échec fermé, pas de cache, URL validée `/p/<plugin>/…`, id numérique
  `{id}`), `EmplacementsAdvice` (attribut `uiSlots`), fragments `socle/fragments/slots.html`. Format `ext.N`
  inchangé (compatibilité des manifestes existants).
- Dépôt public : aucune description de faille non corrigée dans commits/docs.
- Sécurité : le filtre par droit à l'affichage n'est qu'un confort. La route du plugin derrière chaque adresse
  contrôle elle-même droit et appartenance de l'entité (déjà posé dans `ExtensionUi`).

## Approches considérées

- **A. Bibliothèque de composants du cœur + test commun (CHOISIE).** Le plugin renvoie un fragment HTMX qu'il
  compose avec des fragments Thymeleaf fournis par le cœur ; un test partagé vérifie la conformité.
- B. Gabarit libre + convention écrite : dérive dès le deuxième plugin. Écartée.
- C. Indicateurs structurés renvoyés par un contrat Java et dessinés par le cœur : plus homogène mais l'utilisateur
  a préféré le HTMX pour le bandeau (cohérence du code avec onglets et widgets). Écartée.

Décision utilisateur : bandeau en HTMX comme le reste ; « il va falloir être homogène sur le code » ; plugin d'essai
plutôt que le vrai plugin.

## Conception

### 1. Types de contribution = un contrat par type

Le type est porté par le dernier segment du nom d'emplacement (`<page>.<type>`), le format `ext.N` ne change pas.

| Type | Emplacement exemple | La route du plugin renvoie | Hôte qui l'insère |
|---|---|---|---|
| `bandeau` | `client.fiche.bandeau` | fragment : un ou plusieurs indicateurs | fragment `bandeau(emplacement, idEntite)` |
| `onglets` | `client.fiche.onglets` | fragment : contenu du panneau | fragment `onglets` (existant) |
| `boutons` | `client.fiche.boutons` | fragment : un bouton/lien | fragment `boutons` (existant) |
| `widgets` | `accueil.widgets` | fragment : une carte | fragment `widgets(emplacement)` |

Ces contrats sont documentés dans le SDK (classe `Emplacements` : constantes des emplacements connus et du type de
chacun, javadoc du contrat de chaque type)
`<page>.<type>` (voir « Décisions du concepteur » : aucun refus de manifeste, convention de nom).

### 2. Composants du cœur (homogénéité)

Nouveau fichier `socle/fragments/composants.html`, que les plugins appellent par
`th:replace="~{socle/fragments/composants :: …}"` :

- `bandeau-element(libelle, valeur, etat, lien)` : un indicateur ; `etat` ∈ neutre/succes/attention/danger (classes
  du thème, rendu sombre inclus) ; `lien` optionnel.
- `carte-widget(titre)` (corps fourni par le plugin) : cadre standard d'un widget d'accueil.
- `etat-vide(texte)` : message « rien à afficher ».

Le cœur fournit aussi le cadre d'insertion : le conteneur HTMX (`hx-get`, `hx-trigger="load"`, `aria-busy`, gabarit
de chargement) et la classe CSS du bandeau (`.ext-bandeau`, dans `socle.css`, couleurs via variables du thème).
Le plugin n'écrit aucun CSS.

### 3. Test de conformité commun

Une classe de test réutilisable (dans le SDK de test du dépôt, copiée/héritée par chaque plugin comme
`GabaritsClientsTest`) vérifie pour chaque fragment de contribution : pas de `<html>`, `<body>`, `<style>`,
`<script>`, `th:utext`, `style=` en ligne ni couleur codée en dur ; appel des composants du cœur pour bandeau et
widget ; rendu avec un texte hostile (`<script>x</script>`) échappé.

### 4. Hôtes de départ

- **Fiche client** (`plugins-clients`, `templates/plugins/clients/fiche.html`) : bandeau `client.fiche.bandeau`
  sous le titre ; onglets `client.fiche.onglets` ; boutons `client.fiche.boutons` ; `idEntite` = société du client.
- **Accueil** (`socle/accueil.html`) : section `accueil.widgets` ; absente s'il n'y a aucun widget (pas de titre
  vide). Le widget existant `widgets/client-count.html` reste tel quel.

### 5. Plugin d'essai `notes`

Nouveau module `plugins-notes` (sur le modèle de `plugins-bonjour` : README, tests de manifeste). Stockage minimal
en mémoire de processus ou table dédiée au choix du réalisateur, **à condition d'être borné et sans donnée réelle**
(c'est un plugin de démonstration, livré désactivé par défaut dans le dépôt de plugins). Contributions : bandeau
« N notes », onglet « Notes » (liste + ajout, formulaire POST avec CSRF), widget d'accueil « Mes dernières notes ».
Sert aussi de modèle documenté pour les plugins suivants (`docs/plateforme-plugins-local.md` mis à jour).

### 6. Droits et échecs

- Droit déclaré par contribution (`ext.N`), filtré par `EmplacementsService` ; la route re-contrôle (voir
  Contraintes).
- Échec fermé : plugin absent/en maintenance/manifeste illisible/réponse en erreur → l'emplacement n'affiche rien
  (le conteneur HTMX se retire sur erreur : `hx-on::response-error` ou statut non 2xx traité côté `slots.html`).

## Décisions du concepteur (suite à la relecture)

Marquées « mon choix » : l'utilisateur peut les corriger.

1. **Hôtes et `uiSlots`** : les gabarits des plugins reçoivent déjà l'attribut `uiSlots` (nom réservé du socle,
   `RoutagePlugins`) : `plugins-clients` peut appeler les fragments sans mécanisme de plus. `idEntite` = identifiant
   de la société du client (`fiche.resume().societeId()`). Les noms `client.fiche.*` et `accueil.widgets` sont
   NEUFS ; l'ancien `clients.fiche.onglets` n'existe que dans des tests de démonstration.
2. **Validation du manifeste (mon choix, remplace « manifeste refusé »)** : pas de refus. Le format `ext.N` et sa
   validation actuelle restent identiques, donc aucun manifeste déployé ni test existant ne casse. Le type est une
   convention de nom : un emplacement que aucun hôte n'appelle (ou de type inconnu) n'est jamais affiché. La classe
   `Emplacements` du SDK sert de référence (constantes + contrat de chaque type) ; un test du plugin `notes` vérifie
   que ses emplacements en font partie.
3. **Plusieurs éléments** : un conteneur HTMX par contribution (comme `boutons` aujourd'hui, un `hx-get` par
   élément) ; le bandeau les place côte à côte, les widgets d'accueil forment une grille de cartes (une par
   contribution).
4. **Échec fermé côté navigateur (mon choix)** : pour `bandeau` et `widgets`, une réponse non 2xx retire le
   conteneur (aucun texte d'erreur). Pour `boutons` et `onglets` (déjà livrés), le comportement actuel est conservé
   (libellé « Chargement… » / onglet) ; seule une réponse en erreur y affiche un message neutre « Indisponible »,
   sans détail technique. `SocleFragmentsTest` est complété en conséquence.
5. **Test commun** : il vit dans le SDK (`ConformiteContribution.violations(gabarit, type)`, sans dépendance JUnit,
   que chaque plugin appelle depuis son propre test, plus simple qu'un `test-jar`) ; « couleur en dur » = motif `#[0-9a-fA-F]{3,8}`, `rgb(`, `hsl(`,
   `style=`.
6. **Plugin `notes`** : module `plugins-notes`, construit et testé comme les autres. Stockage : table dédiée dans le
   schéma du plugin si le modèle des plugins le permet, sinon mémoire de processus bornée ; notes rattachées à
   (utilisateur, société du client) ; la route vérifie le droit ET que la société demandée est accessible à
   l'utilisateur. « Livré désactivé » = non publié dans le dépôt de plugins du Maître tant que l'utilisateur ne le
   décide pas ; aucune publication dans ce chantier.
7. **CSS** : les nouvelles classes (`.ext-bandeau`, états, carte-widget) sont correctes en clair ET en sombre dès le
   départ ; les restes G1-G3 des anciens écrans restent hors périmètre.

## Laissé au réalisateur

Nom exact des variables CSS, structure interne de la classe de test commun, stockage du plugin notes, tests du
rendu `bandeau`/`widgets`, emplacement précis du widget sur `/accueil`, documentation.

## Hors périmètre / suites

SP3 (fiche client côté partenaire recomposée, tableau de bord partenaire, espace client) ; plugin « demandes » ;
emplacement produit ; correction des restes du thème sombre au fil de la migration.
