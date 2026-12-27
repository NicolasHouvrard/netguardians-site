# Widgets publics de plugin Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Un plugin déclare des widgets publics (`pub.N`) qui s'insèrent dans les pages publiques et reçoivent des envois anonymes, par une passerelle `/pub/<plugin>/…` limitée aux chemins déclarés et protégée par le cœur.

**Architecture:** Manifeste `pub.N` + annotation SDK `@WidgetPublic` (contrôleur monté sous `/pub/<nom>`, jamais sous `/p/`). Le cœur applique la liste blanche (méthode + chemin exact), n'ouvre aucun contexte de société, et protège les POST (jeton HMAC, champ piège, débit, taille). Les pages publiques insèrent un conteneur HTMX construit par le cœur ; l'éditeur de pages liste aussi les widgets des plugins actifs.

**Tech Stack:** Spring Boot 4, Java 25, Spring MVC/Security, Thymeleaf, HTMX 1.9.10, JUnit 5/AssertJ/MockMvc, Spring Modulith.

**Spec:** `docs/superpowers/specs/2026-12-27-widgets-publics-plugins-design.md` (section « Décisions du concepteur » comprise).

## Global Constraints

- Textes et commentaires en français (rapports des sous-agents compris).
- Manifeste : `pub.N=id|libellé|cheminAffichage|cheminEnvoi` (4e champ optionnel) ; `id` = `[a-z][a-z0-9-]{0,39}`, unique par plugin, identifiant global `<plugin>:<id>` ; chemins validés comme `ExtensionUi.chemin` (commencent par `/`, ni `//`, `..`, `\`, blanc, contrôle, `%`, `#`, accolade ni `?`), `cheminEnvoi` ≠ `cheminAffichage` ; manifestes sans `pub.N` valides et inchangés.
- Passerelle : `/pub/<plugin>/<chemin>` en `permitAll`, seulement GET sur un `cheminAffichage` et POST sur un `cheminEnvoi` d'un plugin ACTIF ; sinon 404 identique ; maintenance ⇒ 503 + `Retry-After` ; aucun contexte de tenant, aucune garde de session, aucune identité ; un contrôleur `@WidgetPublic` n'est JAMAIS monté sous `/p/` ni `/api/plugins/` et réciproquement.
- Protection des POST : jeton HMAC (clé dérivée d'un secret serveur existant, séparateur `widget-public`, lié à `<plugin>:<id>`, valide 2 h, refusé s'il a moins de 2 s) ; champ piège `site_web` ; 10 envois/heure/adresse/widget (réglable) ; corps ≤ 16 Ko. Tous les refus du cœur répondent 200 avec un fragment neutre + en-tête `X-Widget-Refus: <code>` (débit : + `Retry-After`) ; champ piège rempli ⇒ 200 fragment vide. Champs du formulaire : `_jeton` et `site_web` (fragment du cœur `socle/fragments/widget-public :: champs`) ; variables de modèle `jetonPublic` et `urlEnvoiPublic`.
- Réponses de la passerelle : fragment HTML uniquement, `Cache-Control: no-store` ; erreur du plugin ⇒ 503 sans détail.
- Éditeur et rendu : manifestes lus à chaque besoin (aucun registre ni cache) ; plugin inactif ⇒ bloc vide discret ; HTMX et écouteur d'échec chargés sur les pages publiques seulement si la page contient un widget de plugin ; attributs du conteneur construits par le cœur (jamais de HTML du plugin).
- Widgets du cœur (`WidgetRegistry`, `widgets/client-count`) : comportement inchangé.
- Une seule commande Maven à la fois (machine 8 Go) ; Maven 3.9.9 de `~/.m2/wrapper` avec le JDK temurin25 de scoop (`mvn` absent du PATH) ; scripts `run-petit.sh <Classe>` du scratchpad ; lire les journaux ; après toute modif du SDK : `mvn -q -f plugins-sdk/pom.xml install`. Postgres local si besoin : `pg_ctl start -D C:\Users\nicolas\scoop\persist\postgresql\data`.
- Les tests ne supposent JAMAIS qu'un tenant existe en base (la CI part d'une base neuve) : lire une liste et créer ce qui manque.
- Un agent ne commite que SES fichiers (jamais `git add -A` ni `commit -a`), commits terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. Ne jamais pousser, fusionner, taguer ni déployer. Dépôt public : aucune faille non corrigée décrite.

## Review Focus

- Chemin `/pub/x/../p/x/liste`, `/pub/x//y`, `/pub/x/%2e%2e/…`, casse, `;`, suffixe `.html` : jamais d'accès à autre chose qu'un chemin déclaré ; un chemin déclaré n'ouvre jamais une route `/p/**`.
- Un contrôleur non annoté `@WidgetPublic` n'est jamais joignable sous `/pub/` ; un contrôleur annoté ne l'est jamais sous `/p/`.
- POST sans `_jeton`, jeton d'un autre widget, falsifié, expiré, émis il y a < 2 s, champ piège rempli, corps > 16 Ko, 11e envoi de l'heure : refus 200 neutre, le plugin n'est PAS appelé.
- Plugin en maintenance ou désinstallé pendant qu'une page publique est affichée : la page s'affiche, le conteneur disparaît, aucune erreur serveur.
- Libellé de widget hostile (`<script>`) dans le manifeste : échappé dans l'éditeur ; identifiant de bloc de page forgé (`pirate:x`, `a:b:c`, `../x`) : traité comme inconnu.

---

### Task 1: SDK — manifeste `pub.N` et annotation `@WidgetPublic`

**Files:**
- Create: `src/sdk/java/com/logicielpourtous/site/sdk/WidgetPublic.java` (annotation `@Retention(RUNTIME) @Target(TYPE)`), `src/sdk/java/com/logicielpourtous/site/sdk/WidgetPublicDeclare.java` (record)
- Modify: `src/sdk/java/com/logicielpourtous/site/sdk/ManifestePlugin.java` (clé `pub.N`, accesseur `widgetsPublics()`)
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/ManifestePluginWidgetsPublicsTest.java` (modèle : `ManifestePluginTest`)

**Interfaces:**
- Produces:
  - `record WidgetPublicDeclare(String id, String libelle, String cheminAffichage, String cheminEnvoi)` ; `cheminEnvoi` vaut `null` pour un widget en lecture seule.
  - `ManifestePlugin.widgetsPublics(): List<WidgetPublicDeclare>` (liste vide si aucun `pub.N`) ; l'ajout du composant au record ne casse aucun appelant (adapter les constructions existantes).
  - Annotation `@WidgetPublic` : marque un contrôleur de plugin dont toutes les routes sont publiques (montées sous `/pub/<nom>`).

- [ ] **Step 1: Write the failing tests** : `pub.1=formulaire|Formulaire de contact|/formulaire|/envoyer` ⇒ un widget ; sans 4e champ ⇒ `cheminEnvoi` nul ; id `A`, `1x`, 41 caractères, doublon ⇒ `IllegalArgumentException` ; libellé vide ou `<` interdit comme les libellés d'`ext.N` ; chemins `x`, `//x`, `/a/../b`, `/a b`, `/a\b`, `/a%2f`, `/a#b`, `/a?x=1`, `/{id}` ⇒ refusés ; `cheminEnvoi == cheminAffichage` ⇒ refusé ; trou de numérotation (`pub.1`, `pub.3`) ⇒ refusé ; manifeste sans `pub.N` ⇒ liste vide ; manifestes existants (`ManifestePluginTest`) inchangés.
- [ ] **Step 2: Run to see failures** : `run-petit.sh ManifestePluginWidgetsPublicsTest`. Expected: échec de compilation.
- [ ] **Step 3: Implement** l'annotation, le record, la lecture `pub.N` (calquer `blocs`/`extensions`, réutiliser `verifierLibelle`/`verifierChemin*`).
- [ ] **Step 4: Run** la nouvelle classe + `ManifestePluginTest` + `EmplacementsSdkTest`, puis `mvn -q -f plugins-sdk/pom.xml install`, puis `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(sdk): widgets publics de plugin (pub.N, @WidgetPublic)`.

---

### Task 2: Liste des widgets publics des plugins actifs

**Files:**
- Create: `src/main/java/com/logicielpourtous/site/features/commun/WidgetsPublicsPlugins.java` (interface), `src/main/java/com/logicielpourtous/site/features/plateforme/WidgetsPublicsPluginsImpl.java`
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/WidgetsPublicsPluginsImplTest.java` (modèle : `EmplacementsServiceTest`, mêmes doublures de `PluginManager`/manifeste)

**Interfaces:**
- Consumes: `ManifestePlugin.widgetsPublics()`.
- Produces: dans `commun` : `interface WidgetsPublicsPlugins { List<WidgetPublicActif> actifs(); Optional<WidgetPublicActif> trouver(String idGlobal); }` et `record WidgetPublicActif(String idGlobal, String plugin, String id, String libelle, String urlAffichage, boolean envoi)` où `urlAffichage` = `/pub/<plugin><cheminAffichage>` (validée, sûre) ; l'implémentation (dans `plateforme`, conditionnée comme `EmplacementsService` par `app.plateforme.actif`) ne retient que les plugins ACTIFS et non en maintenance ; échec fermé (manifeste illisible ⇒ plugin ignoré) ; `trouver` n'accepte que la forme exacte `^[a-z][a-z0-9_]{0,39}:[a-z][a-z0-9-]{0,39}$`. Sans plateforme active, un bean de repli (dans `commun` ou `pages`) renvoie une liste vide : les pages publiques fonctionnent sans plateforme.

- [ ] **Step 1: Write the failing tests** : plugin actif avec 2 widgets ⇒ 2 éléments triés par plugin puis id ; plugin en maintenance/inactif ⇒ rien ; manifeste qui lève ⇒ ignoré ; `trouver("p:w")` ok, `trouver("pirate")`, `trouver("a:b:c")`, `trouver("../x:y")`, `null`, vide ⇒ `Optional.empty()` ; `envoi` vrai seulement avec un `cheminEnvoi` ; libellé conservé tel quel (échappement à l'affichage) ; sans plateforme ⇒ liste vide.
- [ ] **Step 2: Run** `run-petit.sh WidgetsPublicsPluginsImplTest`. Expected: FAIL.
- [ ] **Step 3: Implement** l'interface, le record, l'implémentation et le repli sans plateforme.
- [ ] **Step 4: Run** la classe + `EmplacementsServiceTest` + `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(plateforme): liste des widgets publics des plugins actifs`.

---

### Task 3: Passerelle `/pub/<plugin>/…`

**Files:**
- Modify: `src/main/java/com/logicielpourtous/site/features/plateforme/RoutagePlugins.java` (troisième préfixe, `nomDuPlugin`, `getHandler`), `src/main/java/com/logicielpourtous/site/features/plateforme/FiltreEnVol.java` (couvre `/pub/`), `src/main/java/com/logicielpourtous/site/config/SecurityConfig.java` (`permitAll` GET/POST `/pub/**`, exclusion CSRF des POST `/pub/**`)
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/PasserelleWidgetsPublicsTest.java` (+ un plugin d'essai de test : classes `@Controller @WidgetPublic` dans les sources de test, monté comme le font les tests de `RoutagePlugins`/`PluginManagerIT` — suivre la méthode existante la plus légère qui évite un vrai jar si possible)

**Interfaces:**
- Consumes: `PluginGeneration.manifeste()`, `ManifestePlugin.widgetsPublics()`, annotation `@WidgetPublic`.
- Produces: `RoutagePlugins.PREFIXE_PUB = "/pub/"` ; `creerMapping` ajoute le préfixe `/pub/<nom>` pour les classes annotées `@WidgetPublic` (prédicats DISJOINTS : une classe annotée n'est ni page ni API) ; `getHandler` pour `/pub/` : applique la maintenance (503), vérifie (méthode, chemin exact) dans les widgets du manifeste de la génération annoncée, sinon `null` (404), n'ajoute AUCUNE garde de pages ; en-têtes `Cache-Control: no-store`, `X-Plugin` comme pour `/p/` ; toute réponse d'erreur du plugin ⇒ 503 sans détail. Le chemin de montage vu par le contrôleur est son chemin déclaré sous `/pub/<nom>`.

- [ ] **Step 1: Write the failing tests** (chaîne de sécurité réelle, plugin d'essai monté) : GET du chemin d'affichage déclaré, anonyme ⇒ 200 fragment ; POST sur le chemin d'envoi sans CSRF mais avec le jeton qui sera exigé en tâche 4 (ici : l'envoi est joignable anonymement) ; chemin non déclaré (`/pub/x/autre`) ⇒ 404 ; méthode non déclarée (POST sur l'affichage, GET sur l'envoi) ⇒ 404 ; plugin inconnu ⇒ 404 identique ; maintenance ⇒ 503 + `Retry-After` ; `/p/x/…` d'un contrôleur `@WidgetPublic` ⇒ 404 (ou refus) et `/pub/x/…` d'un contrôleur NON annoté ⇒ 404 ; `/pub/x/../p/x/liste`, `/pub/x//formulaire`, `/pub/x/%2e%2e/…`, `;` ⇒ 404 ; `/api/plugins/x/…` et `/p/x/…` sans connexion restent refusés ; réponse sans `Set-Cookie` de session ; `Cache-Control: no-store` ; exception du plugin ⇒ 503 sans trace.
- [ ] **Step 2: Run** `run-petit.sh PasserelleWidgetsPublicsTest`. Expected: FAIL.
- [ ] **Step 3: Implement** le préfixe, `getHandler`, la liste blanche, `FiltreEnVol` et la sécurité (`/pub/**` permitAll, CSRF exclu pour POST `/pub/**` — le jeton HMAC de la tâche 4 le remplace ; sans lui, l'envoi est refusé par la tâche 4, donc ne livre PAS cette tâche seule en production : elle n'est pas poussée avant la tâche 4).
- [ ] **Step 4: Run** `PasserelleWidgetsPublicsTest`, `RoutagePluginsTest`/`FiltreEnVolTest` s'ils existent (grep), `PluginClientsIT`, `AccueilControllerTest`, `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(plateforme): passerelle publique /pub/<plugin> à liste blanche`.

---

### Task 4: Protection de l'envoi anonyme et fragment `champs`

**Files:**
- Create: `src/main/java/com/logicielpourtous/site/features/plateforme/ProtectionWidgetPublic.java` (jeton HMAC, débit, taille, champ piège ; intercepteur de la chaîne `/pub/`), `src/main/resources/templates/socle/fragments/widget-public.html`
- Modify: `RoutagePlugins` (brancher l'intercepteur sur `/pub/`), `src/main/resources/application.properties` (valeurs par défaut des réglages `app.plateforme.widget-public.*`), `src/sdk/java/com/logicielpourtous/site/sdk/ConformiteContribution.java` (nouvelle méthode)
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/ProtectionWidgetPublicTest.java` (unitaire), complément dans `PasserelleWidgetsPublicsTest`, `src/test/java/com/logicielpourtous/site/features/ui/WidgetPublicFragmentTest.java`

**Interfaces:**
- Consumes: la passerelle (tâche 3), un secret serveur existant (le réalisateur en choisit un : voir `JwtTokenProvider`/propriétés de signature ; dérivation HMAC-SHA256 avec séparateur `widget-public`).
- Produces: pour toute réponse GET d'affichage : variables de modèle `jetonPublic` (jeton lié à `<plugin>:<id>`, horodaté) et `urlEnvoiPublic` (`/pub/<plugin><cheminEnvoi>` ou nul) ; pour tout POST : refus 200 + fragment neutre + `X-Widget-Refus` dans {`jeton-absent`,`jeton-invalide`,`jeton-expire`,`trop-rapide`,`debit`,`taille`} avant d'appeler le plugin ; `site_web` non vide ⇒ 200 fragment vide sans appeler le plugin ; limite par défaut 10 envois/heure/adresse/widget (`app.plateforme.widget-public.limite-par-heure`), jeton valide 2 h, âge minimal 2 s, corps ≤ 16 Ko (`Content-Length` ET lecture bornée) ; adresse source = `request.getRemoteAddr()` après la configuration de proxy du serveur (le réalisateur vérifie `server.forward-headers-strategy` et le documente) ; compteur en mémoire borné (nettoyage des entrées anciennes, plafond d'entrées) ; fragment `widget-public :: champs` : `<input type="hidden" name="_jeton" th:value="${jetonPublic}">` + champ piège `site_web` masqué (classe CSS, `tabindex=-1`, `autocomplete=off`, `aria-hidden`) ; `ConformiteContribution.violationsWidgetPublic(String gabarit)` : même interdits que `violations` + exige `widget-public :: champs` et l'usage de `urlEnvoiPublic` quand le gabarit contient un `<form`.

- [ ] **Step 1: Write the failing tests** : jeton valide ⇒ le plugin d'essai est appelé ; absent/falsifié/autre widget/expiré/trop récent ⇒ refus 200 neutre et plugin NON appelé (compteur d'appels de l'essai) ; champ piège rempli ⇒ 200 vide, plugin non appelé ; 11e envoi de l'heure ⇒ refus `debit` + `Retry-After`, autre adresse non bloquée, autre widget non bloqué ; corps > 16 Ko ⇒ `taille` ; jeton réutilisable dans sa validité ; chaque GET émet un jeton neuf ; horloge injectable (aucun `sleep` dans les tests) ; fragment `champs` rendu avec les deux champs et le jeton échappé ; `ConformiteContribution` : gabarit avec `<form` sans le fragment ⇒ violation, avec ⇒ conforme.
- [ ] **Step 2: Run** `run-petit.sh ProtectionWidgetPublicTest`. Expected: FAIL.
- [ ] **Step 3: Implement** la protection, le fragment, les réglages et la méthode de conformité ; recompiler et réinstaller le SDK.
- [ ] **Step 4: Run** `ProtectionWidgetPublicTest`, `PasserelleWidgetsPublicsTest`, `WidgetPublicFragmentTest`, `EmplacementsSdkTest`, `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(plateforme): protection de l'envoi anonyme des widgets publics`.

---

### Task 5: Éditeur de pages et rendu public

**Files:**
- Modify: `src/main/java/com/logicielpourtous/site/features/pages/PageEditorController.java`, `src/main/java/com/logicielpourtous/site/features/pages/PageRenderService.java`, le gabarit de l'éditeur (trouver par `grep widgets` dans `templates/`), `src/main/resources/templates/public/page.html` (HTMX + écouteur d'échec conditionnels), `src/main/resources/static/js/` (écouteur si absent des pages publiques)
- Test: `src/test/java/com/logicielpourtous/site/features/pages/WidgetsPluginsPagesTest.java`

**Interfaces:**
- Consumes: `WidgetsPublicsPlugins.actifs()/trouver(...)` (commun).
- Produces: l'éditeur reçoit en plus `widgetsPlugins` (liste de `WidgetPublicActif`) et propose chaque widget sous la valeur `<plugin>:<id>` (libellé échappé) ; `PageRenderService.renderWidget(widgetId, …)` : si `widgetId` contient `:` et `trouver` renvoie un widget ⇒ HTML `<div class="widget-plugin" data-ext-echec="retirer" hx-get="<urlAffichage>" hx-trigger="load" hx-swap="outerHTML" aria-busy="true"></div>` (attributs construits par le cœur, valeurs échappées) ; inconnu/inactif ⇒ `<div class="widget-plugin-vide" hidden></div>` (aucune erreur, aucun message technique) ; les identifiants du cœur gardent leur rendu actuel ; `public/page.html` charge HTMX et l'écouteur d'échec seulement si la page contient un widget de plugin (variable de modèle posée par le rendu).

- [ ] **Step 1: Write the failing tests** : éditeur : widgets du cœur + widgets de plugins présents, libellé `<script>` échappé ; rendu : `p:w` actif ⇒ conteneur attendu avec `hx-get="/pub/p/…"` ; plugin inactif ⇒ conteneur vide caché, pas d'erreur ; `pirate`, `a:b:c`, `../x:y`, `p:../x` ⇒ traités comme inconnus (jamais d'URL construite) ; widget du cœur `client-count` inchangé ; page sans widget de plugin ⇒ HTMX non chargé ; page avec ⇒ HTMX et écouteur chargés ; sans plateforme ⇒ le rendu des widgets du cœur et des pages fonctionne.
- [ ] **Step 2: Run** `run-petit.sh WidgetsPluginsPagesTest`. Expected: FAIL.
- [ ] **Step 3: Implement** l'éditeur, le rendu et le gabarit public ; si le comportement d'échec nécessite un petit JS public, le factoriser avec l'écouteur de `socle.js` plutôt que le dupliquer.
- [ ] **Step 4: Run** `WidgetsPluginsPagesTest`, les tests existants des pages publiques et de l'éditeur (`grep -rl "PageEditor\|PageRenderService\|PublicPage" src/test`), `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(pages): widgets publics de plugin dans l'éditeur et le rendu des pages`.

---

### Task 6: Documentation et vérification de bout en bout

**Files:**
- Modify: `docs/plateforme-plugins-local.md` (section « Widgets publics »)
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/WidgetsPublicsBoutEnBoutTest.java`

**Interfaces:**
- Consumes: tout ce qui précède.

- [ ] **Step 1: Write the failing test** : scénario de bout en bout sur la vraie chaîne avec le plugin d'essai : une page publique contenant le bloc `essai:formulaire` est rendue (conteneur HTMX) → GET du fragment (jeton émis, champs présents) → POST valide (200, plugin appelé une fois) → POST rejoué trop vite ou sans jeton (refus neutre, plugin non rappelé) → plugin mis en maintenance : page toujours rendue, fragment 503.
- [ ] **Step 2: Run** `run-petit.sh WidgetsPublicsBoutEnBoutTest`. Expected: FAIL.
- [ ] **Step 3: Implement** ce qui manque s'il y a lieu ; rédiger la section de documentation : déclaration `pub.N`, annotation `@WidgetPublic`, contrat du plugin (anonyme, valider soi-même, répondre 200 avec message dans le fragment, utiliser `widget-public :: champs` et `urlEnvoiPublic`), réponses de refus du cœur, réglages, adresse source derrière le proxy, ce que le cœur ne fait PAS (pas de validation métier, pas de société), sécurité (liste blanche, jamais `/p/`).
- [ ] **Step 4: Run** le scénario, `PasserelleWidgetsPublicsTest`, `ProtectionWidgetPublicTest`, `WidgetsPluginsPagesTest`, `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `docs: widgets publics de plugin, test de bout en bout`.
