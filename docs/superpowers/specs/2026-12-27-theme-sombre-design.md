# Thèmes clair et sombre, avec le choix de chaque utilisateur

Date : 2026-12-27. Suite de `2026-12-26-navigation-espaces-design.md` (section « Apparence règle tout le site »). Cette version remplace la première rédaction
(un seul réglage de mode pour tout le site) : le propriétaire veut que **chaque utilisateur choisisse** clair ou sombre.

## Intention

Le module **Apparence** règle les couleurs et les polices de tout le site. Décisions du propriétaire (2026-12-27) :
- de **vrais thèmes sombres** (pas seulement des couleurs un peu plus foncées) ;
- un **bouton au choix de l'utilisateur** pour activer le mode sombre ;
- le choix est **mémorisé à la fois dans un cookie et dans le compte** ;
- la **palette sombre est réglable dans Apparence**, préremplie avec une palette suggérée.

Aujourd'hui le thème n'a qu'une palette, une seule couleur de fond, et les panneaux du socle (liste, fiche, menu des applications, tuiles) comme les composants de
Bootstrap (cartes, tableaux, formulaires, fenêtres, menus) sont blancs. Basculer en sombre sans palette dédiée donnerait des cartes blanches avec du texte clair illisible.

## État actuel (relevé dans le code)

- 30 clés de thème (`ThemeValeurs`), toutes obligatoires dans `theme/theme-defaut.properties` ; une valeur `ref:<clé>` hérite d'une autre clé. `theme.css` est généré par
  `ThemeService` ; son format est vérifié par une expression régulière stricte (un bloc `:root{ --socle-<clé>:<valeur>; }`, pas de `%` ni de `color-mix`).
- L'écran Apparence construit ses groupes et ses champs à partir de `ThemeValeurs.cles()` et prévisualise le thème dans un fragment `apercu` ; une nouvelle clé y apparaît d'elle-même.
- Blanc en dur dans `socle.css` : panneau, liste, fiche, menu des applications, survols `#eef2f7`, lignes paires, statuts.
- `pont-theme.css` règle seulement les variables de base de Bootstrap (texte, fond, bordure, lien, bouton principal).
- Bootstrap 5.3 a des **modes de couleur** : l'attribut `data-bs-theme="dark"` (sur `<html>` ou sur n'importe quel élément) bascule toutes ses variables vers une palette sombre.
- Aucune politique de sécurité des contenus sur les pages (seulement sur les fichiers statiques de plugins) : un petit fichier JavaScript chargé dans l'en-tête est possible.

## Objectifs

1. **Deux palettes dans le thème.** La palette claire est celle d'aujourd'hui. La palette sombre est un jeu de **douze** clés **`sombre-<clé>`** pour les clés de **couleur** qui changent d'un mode à l'autre :
   `couleur-primaire`, `couleur-secondaire`, `couleur-fond`, `couleur-surface` (nouvelle ; la palette sombre a donc `sombre-couleur-surface`), `couleur-texte`, `couleur-bordure`, `topbar-fond`, `topbar-texte`, `tuile-fond`,
   `liste-entete-fond`, `fiche-statut-actif-fond`, `bouton-primaire-fond`. Les réglages sans couleur (police, taille, arrondis, densité, style de statut) et les couleurs de tuile (`app-*`) sont partagés.
2. **Une clé `couleur-surface`** (couleur, groupe « Général », défaut `#ffffff`) : le fond de tout ce qui est posé sur la page (cartes, tableaux, formulaires, fenêtres, menus, panneaux, listes, fiches, tuiles).
3. **Une clé `mode-defaut`** (choix `clair` | `sombre` | `auto`, groupe « Général », défaut `clair`) : le mode du site quand l'utilisateur n'a rien choisi. `auto` suit le réglage de l'appareil.
4. **`theme.css` publie les deux palettes** : les variables claires dans `:root{…}`, les variables sombres (les mêmes noms `--socle-<clé>`) dans `:root[data-bs-theme=dark]{…}`. Le reste du CSS n'a rien à changer pour suivre le mode.
5. **Le choix de l'utilisateur** : trois états, **Automatique / Clair / Sombre**.
   - Un contrôle dans le **menu de compte** (personne connectée) et dans la **barre publique** (visiteur) ; il applique le choix tout de suite.
   - Mémorisé dans un **cookie** (appareil) **et**, pour une personne connectée, dans son **compte** (suit la personne d'un appareil à l'autre).
6. **Chaque document HTML complet porte `data-bs-theme`** : les composants de Bootstrap passent en sombre sans réécriture écran par écran. Pour `auto`, un petit script déjà chargé dans l'en-tête
   (avant le premier affichage, sans clignotement) pose l'attribut d'après le réglage de l'appareil et le suit s'il change.
7. **Le socle n'a plus de blanc en dur** ; son survol et ses lignes paires sont dérivés (en CSS) de la surface et du texte. **Le pont du thème** habille les composants de Bootstrap avec les couleurs du thème (voir plus bas).
8. **Compatibilité** : avec les valeurs par défaut (mode `clair`, surface blanche, rien choisi par personne), l'aspect de tout le site reste **identique** à celui d'aujourd'hui.

## Non-objectifs

- Un contrôle automatique du contraste dans Apparence (l'aperçu montre le résultat ; la palette suggérée a des contrastes documentés) : plus tard.
- Des palettes par société ou par partenaire ; un passage automatique selon l'heure ; d'autres palettes que clair et sombre.
- Réécrire les écrans à couleurs en ligne ou dans `style.css` : ils suivront à mesure qu'ils migrent vers le socle ; les restes connus sont consignés dans le rapport de fin.
- Les couleurs sémantiques (succès, danger, avertissement) restent celles de Bootstrap.

## Anti-objectifs (échec même si « ça marche »)

- Un changement visible avec le thème par défaut quand personne n'a rien choisi.
- Du texte illisible (sombre sur sombre, clair sur clair) en mode sombre, **sur le socle et sur les cinq écrans types** (public, `/intra/customers`, `/admin/sso-config`, `/espace/profile`, `/accueil`).
- Une valeur issue d'un cookie, d'un formulaire ou d'une URL reprise telle quelle dans le HTML : l'attribut `data-bs-theme` est toujours choisi par le serveur parmi des littéraux fixes.
- Un contrôle de mode qui fait entrer ou rediriger vers une adresse choisie par l'appelant, ou qui s'exécute sans jeton CSRF pour une personne connectée.
- Un clignotement de couleurs (clair puis sombre) au chargement d'une page quand un mode est mémorisé.
- Un thème enregistré avant ce chantier qui cesse de fonctionner : les anciens enregistrements, sans les nouvelles clés, prennent les valeurs par défaut.

## Conception

### Clés et valeurs par défaut

`ThemeValeurs` : ajout de `couleur-surface`, `mode-defaut` (choix) et des **douze** clés `sombre-<clé>` (couleurs), dans leur propre groupe d'écran « Palette sombre ». Le fichier de valeurs par défaut
reçoit : `couleur-surface=#ffffff`, `mode-defaut=clair`, `tuile-fond=ref:couleur-surface`, et la **palette sombre suggérée** (mêmes clés préfixées par `sombre-`, avec des `ref:` entre clés sombres là où c'est
naturel, par exemple `sombre-topbar-fond=ref:sombre-couleur-primaire`), dont les contrastes (texte sur fond et sur surface ≥ 4,5:1) sont documentés dans le commentaire d'en-tête du fichier. Le nombre de clés
passe de 30 à 44 (30 + `couleur-surface` + `mode-defaut` + 12 clés sombres) ; les tests qui le comptent sont mis à jour. Une clé absente d'un thème déjà enregistré prend sa valeur par défaut (comportement actuel, à vérifier).

### `theme.css`

`ThemeService` génère deux blocs : `:root{ … }` (palette claire, comme aujourd'hui) puis `:root[data-bs-theme=dark]{ … }` qui redéfinit, sous les **mêmes noms** `--socle-<clé>`, les variables des douze couleurs à
partir des clés `sombre-<clé>`. L'expression régulière de validation du format est étendue à ces deux blocs et reste stricte. La valeur de `mode-defaut` est publiée comme variable (inutilisée, inoffensive).

### Résolution du mode

Un bean Spring `themeMode` (méthode `valeur()`, jamais d'exception, repli sur `light`) renvoie `"light"`, `"dark"` ou `"auto"` pour la requête courante, avec cet ordre de priorité :
1. le **cookie `mode-affichage`** s'il vaut exactement `clair`, `sombre` ou `auto` (toute autre valeur est ignorée) ;
2. sinon, pour une personne connectée, la préférence **du compte** (`users.mode_affichage`) ;
3. sinon la clé du thème **`mode-defaut`**.
Chaque document complet pose `th:attr="data-bs-theme=${@themeMode.valeur() == 'auto' ? 'light' : @themeMode.valeur()}"` et, pour `auto`, `data-mode="auto"` ; l'expression fonctionne dans tous les contextes de rendu
(pages d'erreur comprises) et n'exige aucun nom d'attribut de modèle. Un fichier **`/js/mode.js`**, chargé en tête de page sans `defer` (il pèse quelques lignes), lit `data-mode="auto"` et remplace aussitôt `data-bs-theme`
d'après `matchMedia('(prefers-color-scheme: dark)')`, puis suit les changements de l'appareil. Pas de cache (voir « Décisions prises après la relecture »).
**Liste fermée des documents complets** : tout fichier de `templates/` qui contient `<html` et `<head` sans `layout:decorate` (par exemple `layout.html`, `intra-layout.html`,
`admin-layout.html`, `espace-layout.html`, `socle/layout.html`, `change-password.html`) ; un test parcourt `templates/` et exige que chacun porte `data-bs-theme` et charge `mode.js`.

### Le choix de l'utilisateur

- **Contrôle** : dans le menu de compte et dans la barre publique, trois entrées « Automatique », « Clair », « Sombre » (l'état courant est coché ; libellés en français ; boutons accessibles au clavier).
- **Écriture** : le script du contrôle écrit le **cookie** `mode-affichage` (chemin `/`, un an, `SameSite=Lax`, `Secure` quand la page est en https) puis recharge la page. Pour une personne connectée, il
  envoie aussi une requête **`POST /mon-compte/mode`** (valeur `clair` | `sombre` | `auto`, jeton CSRF joint comme les autres requêtes du socle) qui enregistre `users.mode_affichage` ; elle ne redirige nulle part et
  répond 204. Un visiteur anonyme n'a que le cookie (il n'a pas de session ni de jeton CSRF : aucune requête n'est envoyée).
- **Compte** : migration **V38** : colonne `users.mode_affichage` (`VARCHAR(8)`, nulle par défaut, contrainte sur les trois valeurs), idempotente.
- **Priorité** : le cookie, qui reflète le dernier choix fait sur cet appareil, l'emporte sur le compte ; sans cookie, le compte donne le mode ; ainsi un nouvel appareil prend le choix du compte.

### L'écran Apparence

Les clés s'affichent par groupes : « Général » (avec `couleur-surface` et `mode-defaut`), puis un groupe « Palette sombre » aux champs identiques à ceux de la palette claire. L'**aperçu** montre les deux palettes :
deux volets côte à côte, chacun avec son `data-bs-theme` et ses variables prises dans la valeur **non enregistrée** du formulaire ; une valeur invalide renvoie le fragment d'erreur existant. Les règles du pont
s'appliquent aussi au conteneur d'aperçu, car Bootstrap redéclare ses variables sur l'élément qui porte l'attribut. « Réinitialiser » remet les deux palettes à leurs valeurs par défaut.

### Le socle et le pont

`socle.css` : chaque `#ffffff` de panneau devient `var(--socle-couleur-surface, #ffffff)`, chaque survol `#eef2f7` devient `color-mix(in srgb, var(--socle-couleur-surface, #ffffff) 92%, var(--socle-couleur-texte, #000000))`
avec une déclaration de repli identique à l'ancienne valeur ; la ligne paire est dérivée de même (le réglage `liste-lignes-alternees` garde son sens, la valeur dérivée est calculée en CSS et non dans `theme.css`).
`pont-theme.css` : variables Bootstrap des composants (`--bs-card-bg`, `--bs-card-cap-bg`, `--bs-table-bg`, `--bs-table-striped-bg`, `--bs-table-hover-bg`, `--bs-modal-bg`, `--bs-dropdown-bg`, `--bs-list-group-bg`,
`--bs-secondary-color`, `--bs-border-color`, fond des champs de formulaire) et les utilitaires `.bg-white`, `.bg-light`, `.text-muted`. Les règles s'appliquent sous `body.avec-barre`, `body.socle` (le socle charge
désormais aussi `pont-theme.css`) et `.apercu-socle` ; le test de cadrage de `ThemeSocleCssTest` accepte ces trois racines. Toutes les déclarations ont un repli identique à l'ancien aspect.

## Sécurité

- `mode-defaut` et `mode-affichage` (cookie, compte) sont des choix fermés : trois littéraux ; le serveur ne reprend jamais une valeur reçue dans le HTML.
- `POST /mon-compte/mode` : authentifié, CSRF exigé, valeur validée, aucune redirection, aucun effet sur une autre personne que l'appelant (l'identité vient de la session, jamais de la requête).
- Le cookie ne contient aucune donnée sensible ; il peut être lu par le script (pas `HttpOnly`) puisque le contrôle l'écrit côté navigateur.
- `theme.css` garde un format strict, étendu au bloc sombre ; aucune expression de couleur calculée dedans.
- Aucune route existante, aucun droit ni aucune règle de sécurité ne change, hors l'ajout de `POST /mon-compte/mode` pour les comptes connectés. Dépôt public : rien de sensible.

## Tests attendus

- `ThemeValeursTest`, `ThemeParDefautFichierTest`, `ThemeServiceTest` : 44 clés ; défauts valides ; `mode-defaut` n'accepte que les trois valeurs ; une clé `sombre-*` accepte un `ref:` vers une clé sombre ; un thème enregistré
  sans les nouvelles clés reprend les défauts ; `theme.css` contient les deux blocs et respecte le format strict.
- `ApparenceControllerTest` : les nouvelles clés apparaissent, s'enregistrent, se réinitialisent ; l'aperçu a deux volets avec `data-bs-theme` ; valeur invalide : fragment d'erreur.
- Bean `themeMode` : priorité cookie > compte > défaut du site ; cookie invalide ignoré ; `auto` → `light` côté serveur plus `data-mode="auto"` ; repli `light` sur erreur .
- `POST /mon-compte/mode` : enregistre pour la personne connectée, refuse sans CSRF, refuse une valeur inconnue (4xx), répond 204 sans redirection, ne touche pas le compte d'une autre personne ; migration V38 idempotente.
- Test de parcours des gabarits : tout document complet porte `data-bs-theme` et charge `mode.js` (changer-mot-de-passe compris).
- Rendu sombre des cinq écrans types : `<html data-bs-theme="dark">` avec le cookie `sombre` ; aucun clignotement n'est testable automatiquement : à voir à l'œil.
- `ThemeSocleCssTest` : `socle.css`, `barre.css`, `pont-theme.css` n'utilisent que des clés du thème ; plus de `#ffffff` de panneau en dur dans `socle.css` hors valeur de repli.
- Non-régression : tous les tests existants ; aucun changement de rendu avec le thème par défaut et sans choix.

## Découpage proposé (pour le plan)

1. Clés (`couleur-surface`, `mode-defaut`, douze `sombre-*`), valeurs par défaut et palette suggérée, `theme.css` à deux blocs, tests de thème.
2. Écran Apparence : groupes, aperçu à deux volets.
3. Migration V38 et `POST /mon-compte/mode` ; bean `themeMode` (cookie, compte, défaut du site) ; `data-bs-theme` et `mode.js` sur tous les documents complets ; test de parcours des gabarits.
4. Contrôle du mode dans le menu de compte et dans la barre publique (script, cookie, requête, rechargement).
5. `socle.css` (surface, survols dérivés), `socle/layout.html` charge `pont-theme.css`, `pont-theme.css` (composants, utilitaires, racines).
6. Vérification des cinq écrans types en sombre (rendu automatisé, puis regard du propriétaire) et rapport des restes connus.

## À trancher plus tard / laissé au réalisateur

- Les pourcentages de dérivation (survols, lignes paires) et les couleurs exactes de la palette sombre (contrastes à documenter).
- La liste exacte des composants Bootstrap couverts par le pont, d'après ce que les anciens écrans utilisent réellement.
- La présentation exacte du contrôle de mode (menu déroulant ou boutons) et de l'aperçu à deux volets.

## Décisions prises après la relecture par un réalisateur (2026-12-27)

- **Format de `theme.css`** : le second bloc s'écrit `:root[data-bs-theme=dark]{ … }`, **sans guillemets**. La liste blanche de caractères admet `[`, `]` et `=` ; la structure admet exactement deux blocs, dans cet ordre ;
  chaque ligne de variable garde la validation stricte actuelle. En cas d'échec de la validation, le repli « valeurs par défaut » produit **aussi les deux blocs** (palette claire et palette sombre par défaut).
- **Douze clés sombres** : `sombre-couleur-surface` s'ajoute aux douze listées ; le thème compte **44 clés**. `tuile-fond` (clair) vaut `ref:couleur-surface` et `sombre-tuile-fond` vaut `ref:sombre-couleur-surface` ;
  un `ref:` ne passe jamais d'une palette à l'autre.
- **Jeton CSRF** : le fragment `socle/fragments/jeton` (CSRF + `socle.js`) est déjà inclus par les quatre anciens gabarits et le socle ; le contrôle de mode utilise `socleEntetesJeton()` de `socle.js` pour son `POST`.
  À vérifier par un test de rendu sur chaque gabarit pour une personne connectée.
- **Cookie et déconnexion** : le cookie `mode-affichage` est effacé à la déconnexion (un poste partagé ne garde pas le mode de la personne précédente) ; à la connexion, sans cookie, le compte donne le mode.
  La priorité reste : cookie, puis compte, puis `mode-defaut`.
- **Pas de cache** de `mode-defaut` : `theme.css` relit déjà la base à chaque appel ; une requête de plus par page est acceptable, et il n'y a pas d'invalidation à gérer entre instances. (Remplace la mention
  d'un cache de 30 secondes plus haut.)
- **Documents complets** : tous les fichiers de `templates/` contenant `<html` et `<head` sans `layout:decorate`, y compris les pages d'erreur, de connexion et d'inscription ; le test de parcours le garantit.
  Le bean `themeMode` ne lève jamais d'exception ; les fragments HTMX n'ont pas de balise `<html>` et héritent de la page porteuse.
- **`mode.js`** : fichier externe, bloquant, placé en tête de `<head>` de chaque document complet (pas de script en ligne).
- **Aperçu** : deux volets (clair et sombre), empilés sur petit écran, rendus par deux appels du même fragment dans une seule réponse.
- **Compte** : champ `modeAffichage` sur l'entité `User` ; mise à jour par une requête ciblée d'un dépôt, qui ne touche aucun autre champ.

**Erratum (2026-12-27, tâche 1)** : les noms de clés sombres listés étaient bien **douze** (la clé `sombre-couleur-surface` y figure déjà) ; le thème compte donc **44 clés**, non 45. Les variables dérivées dont la valeur
dépend de la couleur (la ligne paire des listes) sont redéfinies dans le bloc sombre par une constante sombre, le réglage « lignes alternées » restant unique.
