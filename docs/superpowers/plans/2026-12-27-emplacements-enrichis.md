# Emplacements enrichis (sous-projet 2/3) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Un plugin peut insérer un bandeau, des onglets, des boutons (fiche client) et des widgets (accueil) dans les écrans du cœur, avec des composants communs, un test de conformité partagé et un plugin d'essai `notes`.

**Architecture:** Le type de contribution est le dernier segment du nom d'emplacement (`<page>.<type>`), format `ext.N` inchangé. Le cœur fournit les fragments d'insertion HTMX (`slots.html`), les composants visuels (`composants.html`) et le CSS ; le plugin répond par un fragment qu'il compose avec ces composants. Échec fermé : une réponse en erreur retire (bandeau, widgets) ou neutralise (boutons, onglets) le conteneur, sans `eval` (un seul écouteur dans `socle.js`).

**Tech Stack:** Spring Boot 4, Java 25, Thymeleaf + layout dialect, HTMX 1.9.10, Bootstrap 5.3, JUnit 5/AssertJ. Plugins = modules Maven autonomes (`plugins-*/pom.xml`, hors module racine).

**Spec:** `docs/superpowers/specs/2026-12-27-emplacements-enrichis-design.md` (section « Décisions du concepteur » incluse).

## Global Constraints

- Tout texte et commentaire lus par l'utilisateur sont en français (rapports des sous-agents compris).
- Aucun `th:utext`, aucun `<script>`, aucun `<style>`, aucun `style=` dans un gabarit de plugin ; aucune couleur codée en dur (`#hex`, `rgb(`, `hsl(`) dans les fragments de plugin.
- `ext.N=emplacement|libellé|chemin|droit|ordre` et sa validation (`ManifestePlugin`) restent inchangés : aucun manifeste n'est refusé.
- Emplacements neufs : `client.fiche.bandeau`, `client.fiche.onglets`, `client.fiche.boutons`, `accueil.widgets`. États d'indicateur : `neutre`, `succes`, `attention`, `danger` (tout autre ⇒ `neutre`).
- Une seule commande Maven à la fois (machine 8 Go) ; lire le journal, pas seulement le code retour. Après toute modif du SDK : `mvn -q -f plugins-sdk/pom.xml install` avant de tester un plugin.
- Postgres local : `pg_ctl start -D C:\Users\nicolas\scoop\persist\postgresql\data` avant les tests du cœur qui montent un contexte.
- Un agent ne commite que SES fichiers (jamais `git add -A` ni `commit -a`). Commits terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. Ne jamais pousser, fusionner, taguer ni déployer.
- Dépôt public : aucune description de faille non corrigée.
- Le filtre par droit à l'affichage n'est pas une protection : chaque route de plugin re-contrôle droit et appartenance.

## Review Focus

- Réponse en erreur d'une contribution (403/404/500) : le conteneur disparaît (bandeau, widgets) ou affiche « Indisponible » (boutons, onglets) ; jamais de trace ni de message technique.
- `lien` d'indicateur hostile (`javascript:`, `//autre.site`) : aucun lien rendu.
- Libellé, valeur ou note contenant `<script>` : rendu échappé partout.
- Aucun widget/bandeau contribué : pas de cadre ni de titre vide sur l'écran hôte.
- Plugin `notes` : identifiant de société d'un autre partenaire dans l'adresse ⇒ 404 identique ; note trop longue ou file pleine ⇒ refus propre ; POST sans droit ⇒ 403.

---

### Task 1: SDK — référence des emplacements et vérificateur de conformité

**Files:**
- Create: `src/sdk/java/com/logicielpourtous/site/sdk/Emplacements.java`
- Create: `src/sdk/java/com/logicielpourtous/site/sdk/ConformiteContribution.java`
- Test: `src/test/java/com/logicielpourtous/site/sdk/EmplacementsSdkTest.java`

**Interfaces:**
- Produces:
  - `Emplacements.Type` (enum : `BANDEAU("bandeau")`, `ONGLETS("onglets")`, `BOUTONS("boutons")`, `WIDGETS("widgets")`, accesseur `suffixe()`).
  - Constantes `String` : `CLIENT_FICHE_BANDEAU`, `CLIENT_FICHE_ONGLETS`, `CLIENT_FICHE_BOUTONS`, `ACCUEIL_WIDGETS` (valeurs ci-dessus), `List<String> CONNUS` (les quatre).
  - `static Optional<Type> Emplacements.typeDe(String emplacement)` : type d'après le dernier segment, vide si `null`/inconnu.
  - `static List<String> ConformiteContribution.violations(String gabarit, Emplacements.Type type)` : liste de messages (français) ; vide = conforme.
- Javadoc de `Emplacements` : le contrat de chaque type (ce que la route du plugin renvoie : fragment HTML sans document complet ; réponse non 2xx = élément retiré/neutralisé ; la route re-contrôle droit et appartenance).

- [ ] **Step 1: Write the failing test** `EmplacementsSdkTest` : `typeDe("client.fiche.bandeau")` = BANDEAU, `typeDe("accueil.widgets")` = WIDGETS, `typeDe("a.b")` et `typeDe(null)` vides ; `CONNUS` contient exactement les 4 constantes. `violations` : gabarit propre avec `~{socle/fragments/composants :: bandeau-element(...)}` pour BANDEAU ⇒ vide ; chacun de `<html`, `<body`, `<style`, `<script`, `th:utext`, `style="x"`, `#ff0000`, `rgb(1,2,3)`, `hsl(` ⇒ une violation ; BANDEAU sans appel `composants :: bandeau-element` ⇒ violation ; WIDGETS sans `composants :: carte-widget` ⇒ violation ; ONGLETS/BOUTONS sans composant ⇒ vide ; `&#160;` et `href="#"` ne sont PAS des violations.
- [ ] **Step 2: Run it to see it fail** (classes absentes) : `mvn -q test -Dtest=EmplacementsSdkTest`. Expected: échec de compilation.
- [ ] **Step 3: Implement** les deux classes (sans dépendance JUnit ; motif couleur `(?<![\w&])#[0-9a-fA-F]{3,8}\b`, insensible à la casse pour les balises).
- [ ] **Step 4: Run the test** — Expected: PASS. Puis `mvn -q -f plugins-sdk/pom.xml install` (le SDK est compilé depuis `src/sdk/java`).
- [ ] **Step 5: Commit** (`git add` des 3 fichiers) : `feat(sdk): référence des emplacements et vérificateur de conformité des contributions`.

---

### Task 2: Composants du cœur et CSS

**Files:**
- Create: `src/main/resources/templates/socle/fragments/composants.html`
- Modify: `src/main/resources/static/css/socle.css`
- Test: `src/test/java/com/logicielpourtous/site/features/ui/ComposantsFragmentsTest.java` (même moteur de rendu que `SocleFragmentsTest`, en s'en inspirant ; relire aussi `ThemeSocleCssTest`).

**Interfaces:**
- Produces (fragments Thymeleaf, appelés par `th:replace="~{socle/fragments/composants :: …}"`) :
  - `bandeau-element(libelle, valeur, etat, lien)` : `<span class="ext-indicateur ext-etat-<etat>">` avec le libellé en texte, la valeur en `<strong>` ; `etat` hors liste blanche ⇒ `neutre` ; si `lien` commence par `/` et pas par `//` (adresse du site), le contenu est enveloppé d'un `<a>` ; sinon pas de lien.
  - `carte-widget(titre, corps)` : `<section class="ext-widget">` avec `<h2 class="h6">` titre (texte) et le fragment `corps` inséré (`th:replace="${corps}"`).
  - `etat-vide(texte)` : `<p class="text-muted mb-0 ext-vide">`.
- CSS produit : `.ext-bandeau`, `.ext-contribution`, `.ext-indicateur`, `.ext-etat-{neutre,succes,attention,danger}`, `.ext-widgets` (grille de cartes), `.ext-widget`, `.ext-vide`. `.ext-bandeau:not(:has(*))` et `.ext-widgets:not(:has(*))` ⇒ `display:none`. Couleurs via variables du thème (`--socle-couleur-surface`, `--socle-couleur-bordure`, `--socle-couleur-texte`) et variables Bootstrap 5.3 (`--bs-success-text-emphasis`, `-bg-subtle`, `-border-subtle`, etc.) qui s'inversent en sombre ; correct en clair ET en sombre.

- [ ] **Step 1: Write the failing test** `ComposantsFragmentsTest` : rendu de `bandeau-element("Factures", "3", "attention", "/p/x/y")` contient `ext-etat-attention`, `href="/p/x/y"` ; état `"pirate"` ⇒ `ext-etat-neutre` ; liens `javascript:alert(1)`, `//autre.site/x`, `null` ⇒ aucun `<a ` ; libellé `<script>x</script>` ⇒ `&lt;script&gt;` ; `carte-widget` rend le titre échappé et le corps passé ; `etat-vide` rend le texte. Lecture de `socle.css` : contient les classes ci-dessus et un bloc `data-bs-theme` ou des variables `--bs-*-subtle` pour les états.
- [ ] **Step 2: Run it** : `mvn -q test -Dtest=ComposantsFragmentsTest`. Expected: FAIL (fragment absent).
- [ ] **Step 3: Implement** `composants.html` et le CSS (suivre le style de `socle.css`).
- [ ] **Step 4: Run** `ComposantsFragmentsTest` et `ThemeSocleCssTest`. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(socle): composants et CSS des contributions de plugins`.

---

### Task 3: Fragments d'insertion `bandeau` et `widgets`, échec fermé

**Files:**
- Modify: `src/main/resources/templates/socle/fragments/slots.html`
- Modify: `src/main/resources/static/js/socle.js` (écouteur d'échec)
- Test: `src/test/java/com/logicielpourtous/site/features/ui/SocleFragmentsTest.java` (cas à ajouter) ; test JS : suivre la méthode des tests existants de `socle.js` (chercher `socle.js` dans `src/test`).

**Interfaces:**
- Consumes: `uiSlots.elements(emplacement, idEntite)` (existant, `ElementAffiche(libelle,url,plugin,ordre)`).
- Produces:
  - `slots :: bandeau(emplacement, idEntite)` : `<div class="ext-bandeau">` contenant un `<span class="ext-contribution" hx-get="<url>" hx-trigger="load" hx-swap="outerHTML" aria-busy="true" data-ext-echec="retirer">` par élément ; rien si aucun élément ou `uiSlots` absent.
  - `slots :: widgets(emplacement)` : même principe dans `<div class="ext-widgets">` (idEntite absent) ; `data-ext-echec="retirer"`.
  - `boutons` : ajout de `data-ext-echec="indisponible"` sur chaque élément ; `onglets` : sur chaque `<button>`, `data-ext-echec="indisponible"` (le panneau ciblé reçoit le texte).
  - `socle.js` : écouteur `htmx:responseError` (et `htmx:sendError`) sur `document` ; lit `data-ext-echec` de `event.detail.elt` : `retirer` ⇒ `elt.remove()` ; `indisponible` ⇒ remplace par le texte `Indisponible` via `textContent` (pour un onglet : le panneau `hx-target`). Aucun `eval`, aucun `innerHTML`.

- [ ] **Step 1: Write the failing tests** : `bandeau` rend un conteneur par élément avec `hx-trigger="load"`, `data-ext-echec="retirer"`, `ext-bandeau`, libellé échappé ; sans élément ⇒ aucun `ext-bandeau` ; `widgets` idem avec `ext-widgets` ; `boutons`/`onglets` contiennent `data-ext-echec="indisponible"` ; test de `socle.js` : simulation d'un `htmx:responseError` sur un élément `retirer` (retiré) et `indisponible` (texte posé).
- [ ] **Step 2: Run** `mvn -q test -Dtest=SocleFragmentsTest`. Expected: FAIL.
- [ ] **Step 3: Implement** fragments et écouteur.
- [ ] **Step 4: Run** `SocleFragmentsTest` + test JS. Expected: PASS (les anciens cas boutons/onglets restent verts).
- [ ] **Step 5: Commit** : `feat(socle): fragments bandeau et widgets, échec fermé côté navigateur`.

---

### Task 4: Hôtes réels — fiche client et accueil

**Files:**
- Modify: `plugins-clients/src/main/resources/templates/plugins/clients/fiche.html`
- Modify: `plugins-clients/pom.xml` (`<testResources>` : copier `../src/main/resources/templates/socle/fragments/{slots,composants}.html` vers `gabarits-test/socle/fragments/` pour que le test utilise les VRAIS fragments)
- Modify: `src/main/resources/templates/socle/accueil.html`
- Modify: `plugins-clients/src/test/java/.../GabaritsClientsTest.java`, `plugins-clients/src/main/resources/plugin.properties` (version `1.2.0`) + `ManifesteClientsTest` (version) + `pom.xml` (version)
- Test: `src/test/java/com/logicielpourtous/site/features/socle/` (chercher le test de la page d'accueil, p. ex. dans `SocleLayoutTest`/`EspaceController*Test`) pour l'accueil.

**Interfaces:**
- Consumes: `slots :: bandeau(CLIENT_FICHE_BANDEAU, id)`, `slots :: onglets('client.fiche.onglets', id)`, `slots :: boutons('client.fiche.boutons', id)`, `slots :: widgets('accueil.widgets')`, avec `id = ${fiche.resume().societeId()}`.
- Produces: fiche client avec bandeau sous le titre, boutons à côté de « Entrer dans l'espace », onglets sous la liste `dl` ; accueil avec une section widgets sous la grille d'applications (aucune balise ni titre si aucun widget).

- [ ] **Step 1: Write the failing tests** : `GabaritsClientsTest` — la fiche rendue avec `uiSlots` factice (objet à méthode `elements(String,String)`) contient `ext-bandeau`, `nav-tabs` ; sans `uiSlots` rend la page sans erreur ; l'accueil rendu avec `uiSlots` factice contient `ext-widgets`, et sans widget aucune trace de `ext-widgets`.
- [ ] **Step 2: Run** `mvn -q -f plugins-clients/pom.xml test` puis le test du cœur. Expected: FAIL.
- [ ] **Step 3: Implement** les gabarits et le `pom.xml` (testResources). Incrémenter la version du plugin `clients` en `1.2.0` (manifeste, pom, test de manifeste).
- [ ] **Step 4: Run** `mvn -q -f plugins-clients/pom.xml test` et le test du cœur. Expected: PASS.
- [ ] **Step 5: Commit** : `feat: branche les emplacements sur la fiche client et l'accueil`.

---

### Task 5: Plugin d'essai `notes`

**Files:**
- Create: `plugins-notes/pom.xml` (modèle : `plugins-clients/pom.xml`, `artifactId` `site-plugin-notes`, version `1.0.0`, même `testResources` que la tâche 4), `plugins-notes/README.md`
- Create: `plugins-notes/src/main/resources/plugin.properties`, `.../templates/plugins/notes/{bandeau,onglet,widget}.html`
- Create: `plugins-notes/src/main/java/com/logicielpourtous/site/plugins/notes/{NotesConfiguration,NotesController,NotesStockage}.java`
- Test: `plugins-notes/src/test/java/com/logicielpourtous/site/plugins/notes/{ManifesteNotesTest,NotesControllerTest,GabaritsNotesTest}.java` (+ `src/test/resources/gabarits-test/socle/layout.html` copié de clients)

**Interfaces:**
- Consumes: `IdentiteContrat.courante()` (`userId`, `societeId`), `AnnuaireClientsContrat.fiche(long)` et `autorise(userId, societeId, droit)` (comme `ClientsPagesController`), `Emplacements.*`, `ConformiteContribution.violations`.
- Manifeste (`nom=notes`, `version=1.0.0`, `mise-a-jour=chaud`, `coeur-min=0.0.0`, `paquet`/`configuration` comme les autres) :
  - `ext.1=client.fiche.bandeau|Notes|/bandeau/{id}|notes.lire|10`
  - `ext.2=client.fiche.onglets|Notes|/onglet/{id}|notes.lire|10`
  - `ext.3=accueil.widgets|Mes notes|/widget|notes.lire|10`
- `NotesStockage` : mémoire de processus bornée (clé `userId:societeClientId`) : 50 notes par clé, 500 caractères par note, 1000 clés au plus ; `List<String> lister(long user, long client)`, `boolean ajouter(long user, long client, String texte)` (faux si vide/trop long/plein), `int total(long user)`. Données de démonstration : perdues à la mise à jour à chaud (le README le dit).
- Routes sous `/p/notes` (toutes : droit `notes.lire` vérifié ; réponse seulement à une requête HTMX ordinaire — `HX-Request` présent, `HX-Boosted` et `HX-History-Restore-Request` absents — sinon 404 ; fiche client rattachée au partenaire courant, sinon la MÊME page 404 ; 403 sans droit) :
  - `GET /bandeau/{id}` → fragment `plugins/notes/bandeau :: contenu` : un `bandeau-element("Notes", N, "neutre", "/p/notes/…")`.
  - `GET /onglet/{id}` → panneau : liste échappée + formulaire `hx-post` ; `POST /onglet/{id}` (champ `texte`) → ajoute puis renvoie le panneau (400 + message neutre si refus).
  - `GET /widget` → `carte-widget("Mes notes", …)` avec les 5 dernières notes de l'utilisateur toutes sociétés confondues, ou `etat-vide("Aucune note")`.

- [ ] **Step 1: Write the failing tests** : `ManifesteNotesTest` (manifeste lu par `ManifestePlugin.depuis`, 3 extensions, chacune `Emplacements.typeDe(...)` présent) ; `NotesControllerTest` (MockMvc autonome comme `ClientsPagesControllerTest`) : sans droit 403 ; client d'un autre partenaire 404 identique à client inconnu ; requête non HTMX 404 ; POST valide ajoute ; texte de 501 caractères refusé ; 51e note refusée ; note `<script>` rendue échappée ; `GabaritsNotesTest` : `ConformiteContribution.violations` vide pour `bandeau` (BANDEAU), `widget` (WIDGETS), `onglet` (ONGLETS) ; rendu avec texte hostile échappé.
- [ ] **Step 2: Run** `mvn -q -f plugins-notes/pom.xml test`. Expected: FAIL.
- [ ] **Step 3: Implement** le plugin ; README : à quoi sert le plugin, qu'il sert de modèle, qu'il n'est PAS publié, limites du stockage.
- [ ] **Step 4: Run** `mvn -q -f plugins-notes/pom.xml test` puis `mvn -q -f plugins-clients/pom.xml test`. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(plugins): plugin d'essai notes (bandeau, onglet, widget)`.

---

### Task 6: Documentation et vérification de bout en bout

**Files:**
- Modify: `docs/plateforme-plugins-local.md` (section « Contributions aux écrans des autres » : les quatre types, la convention de nom, les composants, `ConformiteContribution`, l'exemple `notes`, l'échec fermé, le rappel sécurité)
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/EmplacementsServiceTest.java` (cas : les trois emplacements du manifeste `notes` sont servis avec `{id}` numérique et omis sans droit) — ajouter sans modifier les cas existants.

- [ ] **Step 1: Write the failing test** (cas `notes` dans `EmplacementsServiceTest`, en suivant les fabriques déjà présentes).
- [ ] **Step 2: Run** `mvn -q test -Dtest=EmplacementsServiceTest`. Expected: FAIL tant que le cas n'est pas câblé.
- [ ] **Step 3: Implement** le cas et rédiger la section de documentation.
- [ ] **Step 4: Run** `EmplacementsServiceTest`, `SocleFragmentsTest`, `ComposantsFragmentsTest`, `ManifestePluginTest`, et la modularité (`ModularityTests` à part). Expected: PASS.
- [ ] **Step 5: Commit** : `docs: contributions de plugins aux écrans hôtes`.
