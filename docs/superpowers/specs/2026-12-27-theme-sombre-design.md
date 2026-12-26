# Thèmes sombres complets dans Apparence

Date : 2026-12-27. Suite de `2026-12-26-navigation-espaces-design.md` (section « Apparence règle tout le site »).

## Intention

Le propriétaire veut que le module **Apparence** règle les couleurs et les polices de **tout** le site, y compris avec un **thème sombre**
(décision du 2026-12-27 : « thèmes sombres complets »). Aujourd'hui un thème sombre serait incomplet : le thème n'a qu'une couleur de fond
(la page), alors que les panneaux du socle (liste, fiche, panneau de contrôle, menu des applications, tuiles) sont en blanc écrit en dur, et que
les composants de Bootstrap (cartes, tableaux, formulaires, fenêtres, menus) sont blancs par défaut. Des cartes blanches sur fond sombre, avec du
texte clair illisible dessus, seraient pire que pas de thème sombre.

## État actuel (relevé dans le code)

- 30 clés de thème, validées au démarrage (`ThemeValeurs`, fichier de valeurs par défaut `theme/theme-defaut.properties`, toutes obligatoires ; une valeur
  `ref:<clé>` hérite d'une autre clé). `theme.css` est généré par `ThemeService` : un bloc `:root{ --socle-<clé>:<valeur>; }` dont le format est vérifié par
  une expression régulière stricte (pas de `%` ni de `color-mix` dans ce fichier).
- Les groupes de l'écran Apparence et leurs champs sont construits à partir de `ThemeValeurs.cles()` : une nouvelle clé apparaît d'elle-même, avec son aperçu.
- Blanc en dur dans `socle.css` : panneau, liste, fiche, menu des applications, survols `#eef2f7`, lignes paires, statuts `#e9ecef`.
- `pont-theme.css` (tâche 5 du chantier précédent) règle seulement les variables de base de Bootstrap : texte, fond, bordure, lien, bouton principal.
- Bootstrap 5.3 fournit des **modes de couleur** : l'attribut `data-bs-theme="dark"` (sur `<html>`, ou sur n'importe quel élément) bascule d'un coup toutes ses
  variables (cartes, tableaux, formulaires, fenêtres, menus, alertes, badges…) vers une palette sombre cohérente.

## Objectifs

1. Une nouvelle clé de thème **`mode-affichage`** (choix `clair` | `sombre`, groupe « Général », défaut `clair`) : elle décide du mode Bootstrap.
2. Une nouvelle clé **`couleur-surface`** (couleur, groupe « Général », défaut `#ffffff`) : le fond de tout ce qui est « posé sur la page » (cartes, tableaux,
   formulaires, fenêtres, menus déroulants, panneaux, listes, fiches, tuiles). Réglable dans Apparence, avec l'aperçu existant.
3. Le **socle** n'a plus de blanc en dur : ses panneaux utilisent `couleur-surface`, les survols et lignes paires sont **dérivés** (calculés en CSS à partir
   de la surface et du texte), les statuts utilisent les couleurs du thème.
4. Tous les gabarits (public, intranet, administration, espace client, socle, aperçu) portent `data-bs-theme="<mode>"` : les composants de Bootstrap passent en
   sombre sans réécriture écran par écran.
5. **Le pont du thème** (`pont-theme.css`) pose, au-dessus du mode Bootstrap, les couleurs du thème sur les composants : fond de carte, de tableau, de
   formulaire, de fenêtre, de menu déroulant et de liste ; bordures ; texte atténué (`couleur-secondaire`) ; classes utilitaires courantes `.bg-white`, `.bg-light`
   et `.text-muted` (sous `body.avec-barre` uniquement).
6. Un bouton de **préréglage sombre** dans Apparence (voir « Le préréglage sombre »).
7. Compatibilité : avec les valeurs par défaut (mode clair, surface blanche), l'aspect de tout le site reste **identique** à celui d'aujourd'hui.

## Non-objectifs

- Un préréglage « Clair » et d'autres palettes : le chantier ne livre que **le préréglage sombre** (voir « Le préréglage sombre »).
- Un contrôle automatique du contraste dans Apparence (l'aperçu montre le résultat) : plus tard.
- Réécrire les écrans qui ont des couleurs en ligne ou dans `style.css` : ils suivront à mesure qu'ils migrent vers le socle ; la liste des restes connus
  est consignée dans le rapport de fin.
- Les couleurs sémantiques (succès, danger, avertissement) restent celles de Bootstrap.

## Anti-objectifs (échec même si « ça marche »)

- Un changement visible du thème par défaut (mode clair) : toute modification de rendu sans réglage de l'administrateur est un défaut.
- Du texte illisible (sombre sur sombre ou clair sur clair) dans un écran à thème sombre, **sur les écrans du socle et sur les cinq écrans types** (public,
  `/intra/customers`, `/admin/sso-config`, `/espace/profile`, `/accueil`).
- Une valeur de thème qui échappe à la validation : `mode-affichage` n'admet que `clair` et `sombre` ; la valeur n'est **jamais** reprise telle quelle dans le HTML
  (l'attribut est choisi par le serveur parmi deux littéraux).
- Un thème enregistré avant ce chantier qui cesse de fonctionner : les anciens enregistrements (sans les nouvelles clés) prennent les valeurs par défaut.

## Conception

### Clés et valeurs par défaut

`ThemeValeurs` : `mode-affichage` = `Regle.choix("general", "clair", "sombre")` et `couleur-surface` = `Regle.couleur("general")`, placées dans l'ordre d'affichage après
`couleur-fond`. Fichier de défauts : `mode-affichage=clair`, `couleur-surface=#ffffff`, et **`tuile-fond=ref:couleur-surface`** (la tuile suit la surface ; sa valeur
affichée par défaut reste `#ffffff`). Les clés dépendantes qui valent aujourd'hui un blanc ou un gris clair en dur restent des clés indépendantes réglables
(`liste-entete-fond`, `fiche-statut-actif-fond`) : un thème sombre les règle. Le nombre de clés passe de 30 à 32 (les tests qui le comptent sont mis à jour).
Compatibilité des enregistrements existants : comme aujourd'hui, une clé absente prend la valeur par défaut (à vérifier dans `ThemeService`).

### Le mode Bootstrap

**Décision après relecture** : pas de `@ControllerAdvice` (il ne couvre pas les pages d'erreur ni les réponses hors contrôleur) mais un bean `themeMode` (Spring, nom `themeMode`)
avec une méthode `valeur()` qui renvoie `"light"` ou `"dark"` d'après la valeur effective de `mode-affichage`, lue par le service de thème. Elle ne lève **jamais** d'exception
(repli `light`). Chaque gabarit de page complet met `th:attr="data-bs-theme=${@themeMode.valeur()}"` sur `<html>` : l'expression fonctionne dans tous les contextes de rendu
(pages d'erreur comprises) et aucun nom d'attribut de modèle n'est réservé. **Cache** : la lecture du mode est mémorisée 30 secondes et invalidée à l'enregistrement ou à la
réinitialisation du thème (une requête de moins par page). **Liste fermée des gabarits** : tout fichier de `templates/` qui est un document complet (contient `<html` et `<head`, sans
`layout:decorate`) ; le plan la fixe par `grep` (par exemple `layout.html`, `intra-layout.html`, `admin-layout.html`, `espace-layout.html`, `socle/layout.html`, `change-password.html`) ;
un test parcourt `templates/` et exige que chaque document complet porte `data-bs-theme`. Les fragments (HTMX, `socle/fragments/*`) héritent de la page qui les porte.

**L'aperçu d'Apparence** : le fragment `apercu` prend un second paramètre (`modeApercu`) et pose `data-bs-theme` sur son conteneur, avec la valeur **non enregistrée** du
formulaire ; une valeur invalide renvoie le fragment d'erreur existant. Comme Bootstrap redéclare ses variables sur l'élément qui porte l'attribut, les règles du pont
s'appliquent aussi au conteneur d'aperçu (voir « Le socle et le pont »).

### Le socle et le pont

`socle.css` : chaque `#ffffff` de panneau devient `var(--socle-couleur-surface, #ffffff)`, chaque survol `#eef2f7` devient `color-mix(in srgb, var(--socle-couleur-surface, #ffffff) 92%, var(--socle-couleur-texte, #000000))`
avec une déclaration de repli identique à l'ancienne valeur. Ligne paire : même dérivation (le réglage `liste-lignes-alternees` garde son sens oui/non, la valeur dérivée
est calculée en CSS et non dans `theme.css`, dont le format n'admet pas `color-mix`). `pont-theme.css` : variables Bootstrap des composants (`--bs-card-bg`, `--bs-card-cap-bg`,
`--bs-table-bg`, `--bs-table-striped-bg`, `--bs-table-hover-bg`, `--bs-modal-bg`, `--bs-dropdown-bg`, `--bs-list-group-bg`, `--bs-body-bg` pour les formulaires,
`--bs-secondary-color`, `--bs-border-color`) et les trois utilitaires. **Décision après relecture** : les règles s'appliquent sous `body.avec-barre`, sous `body.socle` (les pages du socle
chargent désormais aussi `pont-theme.css`, sinon leurs composants Bootstrap seraient sombres sans prendre `couleur-surface`) et sous `.apercu-socle` ; le test de cadrage de
`ThemeSocleCssTest` accepte ces trois racines. Toutes les déclarations ont un repli identique à l'ancien aspect. `theme.css` garde la variable `--socle-mode-affichage` (inutilisée, inoffensive).

### Le préréglage sombre

Décision du propriétaire (2026-12-27) : un bouton **« Appliquer la palette sombre suggérée »** dans l'écran Apparence **préremplit le formulaire** (mode `sombre`, fond, surface, texte, texte atténué,
bordure, barre, fond d'en-tête de liste, fond des tuiles, bouton principal, couleur principale ajustée) avec une palette sombre dont les contrastes sont documentés dans le fichier de valeurs
(texte sur fond et sur surface ≥ 4,5:1). Rien n'est enregistré avant « Enregistrer » ; l'aperçu se met à jour comme pour toute autre modification. La palette est une constante validée
par `ThemeValeurs.validerDefauts` (comme les valeurs par défaut) et jamais issue d'une saisie. Un second bouton « Revenir aux valeurs par défaut » existe déjà (réinitialisation).

### Les écrans à couleurs propres

Les trois gabarits qui ont des barres secondaires (intranet, administration, espace client) ont déjà été passés aux variables du thème. Les textes sur couleur principale
(pastille « PRO », items actifs) restent blancs : aucune clé n'existe ; hors périmètre.

## Sécurité

- `mode-affichage` est un choix fermé validé comme les autres clés ; l'attribut `data-bs-theme` est posé à partir de deux littéraux, jamais d'une chaîne issue d'une saisie.
- `theme.css` garde son format strict (aucune expression de couleur calculée dedans).
- Aucune route, aucun droit ni aucune règle de sécurité ne change. Dépôt public : rien de sensible.

## Tests attendus

- `ThemeValeursTest` / `ThemeParDefautFichierTest` / `ThemeServiceTest` : 32 clés, valeurs par défaut valides, `mode-affichage` n'accepte que `clair` / `sombre`, un thème
  enregistré sans les nouvelles clés reprend les défauts ; `theme.css` respecte toujours son format.
- `ApparenceControllerTest` : les deux nouvelles clés apparaissent dans l'écran, s'enregistrent, se réinitialisent, et l'aperçu porte `data-bs-theme` selon la valeur du formulaire.
- `ThemeSocleCssTest` : `socle.css`, `barre.css`, `pont-theme.css` n'utilisent que des clés du thème ; plus aucun `#ffffff` de panneau en dur dans `socle.css` hors valeur de repli.
- Un test de rendu par gabarit : `<html>` porte `data-bs-theme="light"` par défaut et `"dark"` quand le thème est sombre (les cinq écrans types).
- Non-régression : tous les tests existants ; aucun changement de rendu avec le thème par défaut.

## Découpage proposé (pour le plan)

1. Clés `mode-affichage` et `couleur-surface` (ThemeValeurs, défauts, tests), aperçu et écran Apparence.
2. Bean `themeMode` (avec cache invalidé à l'enregistrement) et `data-bs-theme` sur tous les documents complets, aperçu compris ; test de parcours de `templates/`.
3. `socle.css` : blanc et survols dérivés de la surface ; `socle/layout.html` charge `pont-theme.css`.
4. `pont-theme.css` : composants et utilitaires, racines `body.avec-barre`, `body.socle`, `.apercu-socle` ; vérification des cinq écrans types en thème sombre (contrôles de rendu automatisés, puis regard du propriétaire).
5. Préréglage sombre : constante validée, bouton et préremplissage du formulaire, tests.

## À trancher plus tard / laissé au réalisateur

- Les valeurs exactes de dérivation (pourcentages des survols et des lignes paires) et les couleurs exactes de la palette sombre (contrastes à documenter).
- La liste exacte des composants Bootstrap couverts par le pont, d'après ce que les anciens écrans utilisent réellement.
- Un préréglage « Clair » et d'autres palettes (chantier suivant).
