# Page d'accueil choisie Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Chaque utilisateur peut marquer une tuile de l'accueil comme « ma page d'accueil » (étoile) et y arrive directement juste après la connexion.

**Architecture:** Colonne `users.page_accueil` (migration V39) derrière une interface `commun.PageAccueilCompte` (même schéma que `ModeAffichageCompte`). `POST /mon-compte/page-accueil` enregistre l'adresse d'une tuile visible. Le gestionnaire de connexion pose un drapeau de session ; `AccueilController` le consomme une seule fois et redirige si le choix figure toujours parmi les tuiles visibles.

**Tech Stack:** Spring Boot 4, Java 25, Spring Data JPA, Flyway, Thymeleaf + HTMX 1.9, JUnit 5/AssertJ/MockMvc.

**Spec:** `docs/superpowers/specs/2026-12-27-page-accueil-choisie-design.md`

## Global Constraints

- Textes et commentaires en français (rapports des sous-agents compris). Aucun `th:utext`, aucune couleur codée en dur hors valeurs de repli `var(--x, repli)` ; styles corrects en clair ET en sombre.
- Colonne : `users.page_accueil VARCHAR(255)` nullable, migration `V39__user_page_accueil.sql`, `ADD COLUMN IF NOT EXISTS`.
- Une adresse n'est stockée QUE si elle est EXACTEMENT l'`url()` d'une tuile visible de l'utilisateur (`apps.tuiles()` ∪ `apps.tuilesClient()`), commence par `/`, ne commence pas par `//`, ne contient ni antislash, ni blanc, ni caractère de contrôle, et n'est pas `/accueil` ni une adresse commençant par `/accueil`.
- Même vérification à CHAQUE redirection (adresse relue de la base). Jamais d'identifiant d'utilisateur lu de la requête. POST sous `/mon-compte/**` (authentification + CSRF déjà exigés par la chaîne web).
- Redirection seulement après connexion (drapeau de session `ACCUEIL_APRES_CONNEXION`, consommé dans tous les cas à la première visite de `/accueil`) ; jamais pour une requête HTMX, ni avec `?q=` ni `?espace=`.
- Une seule commande Maven à la fois (machine 8 Go) ; lire les journaux ; Maven 3.9.9 de `~/.m2/wrapper` avec le JDK temurin25 de scoop (`mvn` absent du PATH) ; scripts `run-petit.sh <Classe>` du scratchpad. Postgres local : `pg_ctl start -D C:\Users\nicolas\scoop\persist\postgresql\data`.
- Les tests ne doivent PAS supposer que la base contient déjà un tenant (la CI part d'une base neuve) : lire une liste (`queryForList`) et créer le tenant s'il manque.
- Un agent ne commite que SES fichiers (jamais `git add -A` ni `commit -a`), commits terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. Ne jamais pousser, fusionner, taguer ni déployer.

## Review Focus

- Valeur stockée falsifiée en base (`//autre.site`, `/\autre.site`, `/accueil`, adresse d'une tuile disparue) : la redirection est refusée et la grille s'affiche.
- Le drapeau est consommé dès la première visite de `/accueil` même sans redirection (une visite ultérieure du lien « Accueil » n'est jamais redirigée).
- `POST` avec une adresse de tuile non visible, vide (= retirer), ou avec un paramètre `id` d'un autre utilisateur : 400 / retrait / aucun effet sur l'autre compte.
- Utilisateur sans aucune tuile, ou erreur de lecture des tuiles : la grille s'affiche, jamais une erreur serveur.
- Étoile utilisable au clavier et au lecteur d'écran, dans une tuile qui reste un lien (pas de bouton à l'intérieur d'un `<a>`).

---

### Task 1: Donnée et contrat `PageAccueilCompte`

**Files:**
- Create: `src/main/resources/db/migration/V39__user_page_accueil.sql`
- Create: `src/main/java/com/logicielpourtous/site/features/commun/PageAccueilCompte.java`
- Create: `src/main/java/com/logicielpourtous/site/features/user/PageAccueilCompteImpl.java`
- Modify: `src/main/java/com/logicielpourtous/site/features/user/User.java` (champ `pageAccueil`, colonne `page_accueil`, comme `modeAffichage`), `.../user/UserRepository.java`
- Test: `src/test/java/com/logicielpourtous/site/features/user/PageAccueilCompteImplTest.java`, `src/test/java/com/logicielpourtous/site/features/user/MigrationV39Test.java` (modèle : `features/theme/MigrationV38Test.java`, version corrigée sans tenant préexistant)

**Interfaces:**
- Produces:
  - `interface PageAccueilCompte { String pageDuCompteCourant(); void enregistrer(Long utilisateurId, String url); }` ; `pageDuCompteCourant()` renvoie l'adresse du compte de la requête courante, ou `null` (personne connecté / aucun choix) ; `enregistrer(id, null)` retire le choix ; refuse (`IllegalArgumentException`) un `id` nul ou une adresse de plus de 255 caractères. La validation « tuile visible » n'est PAS ici (voir tâche 2).
  - `UserRepository` : `String findPageAccueilById(Long id)` et `int mettreAJourPageAccueil(Long id, String url)` (requêtes `@Query`/`@Modifying` comme `findModeAffichageById` / `mettreAJourModeAffichage`).

- [ ] **Step 1: Write the failing tests** : `MigrationV39Test` (colonne présente, nulle par défaut, accepte une adresse, rejouer le script deux fois ne casse pas) ; `PageAccueilCompteImplTest` : `pageDuCompteCourant()` nul sans authentification et sans choix, renvoie la valeur du compte courant seulement ; `enregistrer(id,"/p/x/y")` puis relecture ; `enregistrer(id,null)` retire ; 256 caractères ⇒ `IllegalArgumentException` ; `id` nul ⇒ `IllegalArgumentException` ; n'écrit que la colonne `page_accueil` (le reste du compte inchangé).
- [ ] **Step 2: Run to see them fail** (`run-petit.sh MigrationV39Test`, puis `PageAccueilCompteImplTest`). Expected: FAIL (colonne/classe absentes).
- [ ] **Step 3: Implement** la migration, le champ, les deux méthodes de dépôt, l'interface et son implémentation (calquer `ModeAffichageCompteImpl`).
- [ ] **Step 4: Run** les deux classes + `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(user): colonne page_accueil et contrat PageAccueilCompte`.

---

### Task 2: Route de choix `POST /mon-compte/page-accueil`

**Files:**
- Create: `src/main/java/com/logicielpourtous/site/features/plateforme/PageAccueilController.java`
- Modify: `src/main/java/com/logicielpourtous/site/features/plateforme/AccueilController.java` (extraire la construction de la grille en méthode partagée, sans changer son comportement)
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/PageAccueilControllerTest.java` (modèle : `AccueilControllerTest` pour le contexte plateforme active + `NavigationService` simulé, et `ModeAffichageControllerTest` pour CSRF/authentification)

**Interfaces:**
- Consumes: `PageAccueilCompte.enregistrer`, `AppsAdvice.Apps` (`tuiles()`, `tuilesClient()`, record `TuileApp(libelle, icone, couleur, url)`).
- Produces:
  - `static boolean PageAccueilController.adresseAutorisee(String url, Apps apps)` (package-private, réutilisée par la tâche 4) : applique TOUTES les règles de la contrainte « adresse stockée » ci-dessus (exacte parmi les deux grilles, forme sûre, pas `/accueil…`).
  - `POST /mon-compte/page-accueil`, paramètres `url` (vide ou absent = retirer) et `espace` (optionnel, même sémantique que `AccueilController`) ; identité = `@AuthenticationPrincipal CustomUserDetails` ; 403 sans identité ; 400 si l'adresse n'est pas autorisée ; sinon enregistre et renvoie le fragment `socle/accueil :: grille` (modèle : `tuilesGrille`, `espaceClient`, `pageAccueil` = adresse choisie ou `null`, `q` vide).
  - `AccueilController` renseigne aussi l'attribut `pageAccueil` (adresse du compte, `null` si erreur de lecture) pour la grille et la page complète.

- [ ] **Step 1: Write the failing tests** : adresse d'une tuile visible ⇒ 200, fragment avec la tuile marquée, valeur lue ensuite par `PageAccueilCompte` ; adresse inconnue / `//x.org` / `/\x.org` / `/accueil` / `/accueil?x=1` / adresse avec espace ⇒ 400 et rien d'enregistré ; `url` vide ⇒ retire ; sans CSRF ⇒ 403 ; non connecté ⇒ refus ; paramètre `id` d'un autre compte ignoré (l'autre compte inchangé) ; une adresse de la grille CLIENT est acceptée même depuis la grille partenaire (union).
- [ ] **Step 2: Run** `run-petit.sh PageAccueilControllerTest`. Expected: FAIL.
- [ ] **Step 3: Implement** le contrôleur et l'extraction dans `AccueilController` (comportement existant inchangé : `AccueilControllerTest` doit rester vert).
- [ ] **Step 4: Run** `PageAccueilControllerTest`, `AccueilControllerTest`, `AccueilSansPlateformeTest`. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(accueil): enregistrement de la page d'accueil choisie`.

---

### Task 3: Étoile sur les tuiles

**Files:**
- Modify: `src/main/resources/templates/socle/accueil.html` (fragment `grille`), `src/main/resources/static/css/socle.css`
- Test: `src/test/java/com/logicielpourtous/site/features/ui/AccueilEtoileTest.java` (moteur autonome comme `AccueilWidgetsTest`) ; adapter `ThemeSocleCssTest` seulement s'il l'exige

**Interfaces:**
- Consumes: modèle `tuilesGrille`, `pageAccueil` (adresse choisie ou nulle), `espaceClient`.
- Produces: pour chaque tuile, un cadre `.socle-tuile-cadre` contenant le lien existant (`a.socle-tuile-grande`, inchangé) ET, en SŒUR du lien (jamais à l'intérieur), un `<button type="button" class="socle-tuile-etoile">` : `hx-post="/mon-compte/page-accueil"`, `hx-vals` JSON `{"url": <url de la tuile>, "espace": "client"|""}` posé par `th:attr` (valeurs échappées), `hx-target="#grille-apps"`, `hx-swap="outerHTML"` ; icône `bi-star` (non choisie) ou `bi-star-fill` (choisie, bouton envoie `url` vide pour retirer) ; `aria-pressed`, `aria-label` « Définir comme ma page d'accueil : <libellé> » / « Retirer ma page d'accueil : <libellé> » (texte échappé).

- [ ] **Step 1: Write the failing tests** : une étoile par tuile, hors du `<a>` ; tuile choisie ⇒ `bi-star-fill`, `aria-pressed="true"`, `url` vide dans `hx-vals` ; libellé hostile `<script>x</script>` échappé dans `aria-label` et `hx-vals` ; sans `pageAccueil` aucune étoile pleine ; la grille vide affiche toujours « Aucune application disponible ».
- [ ] **Step 2: Run** `run-petit.sh AccueilEtoileTest` + `AccueilWidgetsTest`. Expected: FAIL.
- [ ] **Step 3: Implement** le gabarit et le CSS (étoile discrète, visible au survol/focus, contraste suffisant en clair et en sombre via variables du thème).
- [ ] **Step 4: Run** `AccueilEtoileTest`, `AccueilWidgetsTest`, `SocleFragmentsTest`, `ThemeSocleCssTest`. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(accueil): étoile « ma page d'accueil » sur les tuiles`.

---

### Task 4: Redirection après la connexion

**Files:**
- Modify: `src/main/java/com/logicielpourtous/site/features/auth/CustomTenantSuccessHandler.java`, `src/main/java/com/logicielpourtous/site/features/auth/ChoixSocieteController.java`, `src/main/java/com/logicielpourtous/site/features/plateforme/AccueilController.java`
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/AccueilRedirectionConnexionTest.java`, adapter `CustomTenantSuccessHandlerSelectionTest` si besoin

**Interfaces:**
- Consumes: `PageAccueilCompte.pageDuCompteCourant()`, `PageAccueilController.adresseAutorisee(url, apps)`.
- Produces: constante publique `CustomTenantSuccessHandler.ACCUEIL_APRES_CONNEXION = "ACCUEIL_APRES_CONNEXION"` ; méthode `void marquerAccueilApresConnexion(HttpServletRequest requete)` qui pose ce drapeau (`Boolean.TRUE`) en session, appelée par `onAuthenticationSuccess` et par `ChoixSocieteController` avant la redirection (tous les chemins de connexion, SSO compris, passent par l'un des deux ; le vérifier dans le code et le dire dans le rapport). `AccueilController.accueil(...)` reçoit la session : lit ET retire toujours le drapeau ; si le drapeau était posé, requête non HTMX, `q` vide, `espace` absent, et que `pageDuCompteCourant()` renvoie une adresse pour laquelle `adresseAutorisee(...)` est vrai ⇒ `redirect:` vers cette adresse ; toute exception de lecture ⇒ grille.

- [ ] **Step 1: Write the failing tests** (MockMvc sur la vraie chaîne, comme `AccueilControllerTest`) : drapeau + page choisie valide ⇒ 302 vers la tuile ; deuxième visite de `/accueil` (drapeau déjà consommé) ⇒ 200 grille ; sans drapeau ⇒ grille même avec page choisie ; drapeau + `?q=a` ou `?espace=client` ou en-tête `HX-Request: true` ⇒ pas de redirection, drapeau consommé ; adresse stockée falsifiée en base (`//autre.site`, `/\autre.site`, `/accueil`, tuile non visible) ⇒ grille ; aucune page choisie ⇒ grille ; erreur de `PageAccueilCompte` simulée ⇒ grille ; test du gestionnaire : après `onAuthenticationSuccess` le drapeau est en session.
- [ ] **Step 2: Run** `run-petit.sh AccueilRedirectionConnexionTest`. Expected: FAIL.
- [ ] **Step 3: Implement** le drapeau et la consommation.
- [ ] **Step 4: Run** `AccueilRedirectionConnexionTest`, `AccueilControllerTest`, `AccueilSansPlateformeTest`, `AccueilRedirectionsTest`, `CustomTenantSuccessHandlerSelectionTest`, `MarqueurCompteUniqueTest`, `JetonAiguillageConnexionLocaleTest`, `ChoixSocieteControllerTest`. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(accueil): arrivée directe sur la page d'accueil choisie après la connexion`.
