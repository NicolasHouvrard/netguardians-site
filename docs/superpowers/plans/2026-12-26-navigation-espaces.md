# Navigation entre les espaces et barre commune : plan d'exécution

> **Pour les agents :** SOUS-COMPÉTENCE OBLIGATOIRE : utiliser `superpowers:subagent-driven-development` (recommandé) ou
> `superpowers:executing-plans` pour exécuter ce plan tâche par tâche. Les étapes utilisent la syntaxe `- [ ]`.

**Objectif :** une barre commune à tous les écrans (publics et connectés), avec un menu « Espaces » et un menu de compte, greffée sur les
quatre anciens gabarits sans migrer leurs écrans.

**Architecture :** un calcul serveur des espaces accessibles (`EspacesAdvice`, même patron paresseux qu'`AppsAdvice`), un filtre `?espace=client`
sur `/accueil`, une feuille de style propre à la barre (`barre.css`, règles cadrées sous `.socle-topbar`, variables du thème seulement), un
fragment `topbar` étendu (et `topbarPublique` pour les pages publiques), puis le remplacement de `header/all :: navbar` dans `layout.html`,
`intra-layout.html`, `admin-layout.html` et `espace-layout.html`.

**Pile :** Spring Boot 4, Java 25, Thymeleaf + `layout-dialect` + Spring Security extras, HTMX, Bootstrap 5.3 (CDN dans les anciens gabarits, feuilles
locales dans le socle), JUnit 5, AssertJ, MockMvc.

**Spécification :** `docs/superpowers/specs/2026-12-26-navigation-espaces-design.md` (à relire avant de commencer ; ce plan en est l'argument).

## Contraintes globales

- Tout texte affiché à l'utilisateur est en **français**, accentué. Commentaires et messages de commit en français.
- Chaque commit se termine par la ligne `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. **Jamais de `git push`, de fusion ni de tag** : travail sur la branche locale `navigation-espaces`.
- **Machine à 8 Go** : une seule commande Maven à la fois ; lancer les classes de test **une par une** (`-Dtest=Classe`) ; lire le journal (Maven renvoie 0 même
  si la JVM de test plante). `ModularityTests` (nom en « Tests ») se lance à part, par son nom exact. Supprimer `hs_err_pid*.log` et `replay_pid*.log` à la racine après un plantage.
- Le dépôt est **public** : aucun commentaire, message ni document ne décrit une faille non corrigée.
- Le menu n'est **jamais** un contrôle d'accès : aucune route n'est modifiée ni ouverte ; `SecurityConfig` n'est pas touché.
- Échec fermé : toute erreur de calcul des espaces donne une liste vide, jamais une erreur HTTP.
- La barre n'utilise que des variables du thème (`--socle-*`) : `ThemeSocleCssTest` l'impose pour `socle.css` et doit l'imposer aussi pour `barre.css`.
- Décision prise en préparant ce plan (reportée dans la spec) : `theme.css` ne contient que `:root{ --socle-… }` (voir `ThemeService`) : le
  charger dans les anciens gabarits n'a **aucun effet** sur leur contenu, et la barre y est ainsi aux couleurs du thème réglé par l'administrateur. La spec
  disait de ne pas le charger : cette précision la corrige.
- Constat qui précise la spec : `/espace` redirige vers `/accueil` (il n'y a plus de tableau de bord de l'espace client). « Mon espace client » mène donc à
  `/accueil?espace=client`, qui n'affiche que les applications de la zone CLIENT (tâche 2).

## Points d'attention de la revue finale

Chacun a son test dans la tâche indiquée.

1. Personne en sélection de société (autorité `ROLE_SELECTION_SOCIETE`) : ni « Espaces », ni grille d'applications (tâches 1 et 3).
2. Principal sans `fullName` (connexion par la connexion unique, compte sans nom) : la barre ne fait pas d'erreur 500 (tâche 3).
3. Plugin `clients` en maintenance, absent, ou `NavigationService` en panne : barre affichée sans l'entrée, pas d'erreur (tâche 1).
4. Page publique vue par un connecté : menu du site **et** menu « Espaces » ensemble, un seul chargement de Bootstrap, menus déroulants fonctionnels (tâche 4).
5. Paramètre `espace` forgé sur `/accueil` (valeur inconnue, balise) : ignoré, jamais renvoyé dans la page (tâche 2).

---

### Task 1: Calcul des espaces accessibles

**Files:**
- Create: `src/main/java/com/logicielpourtous/site/features/plateforme/EspacesAdvice.java`
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/EspacesAdviceTest.java`

**Interfaces:**
- Consumes : `NavigationService#tuilesAutorisees(Long societeId) : List<Tuile>` (appelé avec `null`), `NavigationService.Tuile(plugin, libelle, icone, chemin, zone, version, couleur)` avec `url()` ;
  `ZoneNavigation` ; le contexte de sécurité Spring (`SecurityContextHolder`). Même construction que `AppsAdvice` : constructeur public `@Autowired` avec
  `ObjectProvider<NavigationService>`, constructeur package-private avec `NavigationService` nul pour la plateforme désactivée.
- Produit (consommé par les tâches 3 et 4, attribut de modèle `espaces`) :
  - `@ModelAttribute("espaces") public Espaces espaces()`
  - `public static final class Espaces { public synchronized List<EspaceAcces> liste(); }`
  - `public record EspaceAcces(String cle, String libelle, String icone, String url)` ; clés : `"public"`, `"client"`, `"clients-du-partenaire"`.

**Règles** (dans cet ordre dans la liste ; la liste est calculée **une seule fois par requête**, au premier appel de `liste()`) :
1. Aucune autorité authentifiée (anonyme, jeton anonyme), ou autorité `ROLE_SELECTION_SOCIETE` : **liste vide**.
2. `public` : `("public", "Site public", "bi-globe", "/")`, toujours pour un connecté.
3. `client` : `("client", "Mon espace client", "bi-person-badge", "/accueil?espace=client")` si les autorités contiennent `ROLE_CLIENT` ou `ROLE_GESTIONNAIRE` **et pas** `ROLE_ADMIN`
   (même condition que la présentation des tuiles de l'espace client dans `AppsAdvice`).
4. `clients-du-partenaire` : `("clients-du-partenaire", "Espace de mes clients", "bi-people", <url>)` si `navigation.tuilesAutorisees(null)` contient une tuile dont `plugin()` vaut `"clients"`,
   `zone()` vaut `ZoneNavigation.PARTENAIRE` et `url()` n'est pas nul ; `<url>` est cette `url()` (le service de navigation a déjà appliqué les droits : aucune règle de droit n'est dupliquée ici).
5. Toute `RuntimeException` pendant le calcul : liste **vide** et un `log.warn` sans donnée personnelle. Navigation nulle (plateforme désactivée) : pas d'entrée `clients-du-partenaire`.

- [ ] **Step 1: Écrire les tests qui échouent** dans `EspacesAdviceTest` (tests purs, sans contexte Spring, comme `AppsAdviceTest` : `MockEnvironment`, `SecurityContextHolder`, `mock(NavigationService.class)`, `@AfterEach` qui vide le contexte).
  Noms et assertions :
  - `visiteurAnonyme_listeVide` : aucune authentification ; `liste()` est vide.
  - `selectionDeSociete_listeVide` : autorité `ROLE_SELECTION_SOCIETE` ; liste vide, et `navigation.tuilesAutorisees` jamais appelé (`verify(navigation, never())`).
  - `client_voitPublicEtEspaceClient` : autorité `ROLE_CLIENT` ; les clés sont exactement `["public", "client"]`.
  - `gestionnaire_voitEspaceClient` : `ROLE_GESTIONNAIRE` ; contient la clé `client`.
  - `administrateur_neVoitPasEspaceClient` : `ROLE_ADMIN` ; contient `public`, ne contient pas `client`.
  - `administrateurAvecRoleClient_neVoitPasEspaceClient` : `ROLE_ADMIN` + `ROLE_CLIENT` ; ne contient pas `client`.
  - `partenaireAvecPluginClients_voitEspaceDeSesClients` : `ROLE_USER` ; navigation renvoie une tuile `("clients", "Clients", "people", "/liste", PARTENAIRE, "1.1.0")` dont `url()` est `/p/clients/liste` ; la liste contient `clients-du-partenaire` avec cette `url`.
  - `tuileClientsDUneAutreZone_pasEntree` : même tuile mais zone `CLIENT` ; pas d'entrée.
  - `autrePlugin_pasEntree` : tuile du plugin `"factures"` en zone PARTENAIRE ; pas d'entrée.
  - `navigationEnPanne_listeVide` : `tuilesAutorisees` lève `IllegalStateException` ; liste **vide** (échec fermé, pas d'exception propagée).
  - `sansPlateforme_pasEntreeClientsDuPartenaire` : navigation nulle, `ROLE_USER` ; liste = `["public"]`.
  - `listeCalculeeUneSeuleFois` : deux appels à `liste()` ; `verify(navigation, times(1)).tuilesAutorisees(null)`.
- [ ] **Step 2: Lancer pour voir l'échec** : `-Dtest=EspacesAdviceTest` ; attendu : erreur de compilation (classe absente).
- [ ] **Step 3: Implémenter `EspacesAdvice`** dans `features/plateforme` (`@ControllerAdvice`, comme `AppsAdvice`) avec les signatures ci-dessus ; lire les autorités comme `Apps.rolesCourants()` (anonyme exclu).
  Réutiliser le patron de verrou paresseux d'`Apps` ; ne pas dupliquer de code utilitaire si une méthode d'`Apps` peut être rendue package-private et partagée sans changer son comportement.
- [ ] **Step 4: Lancer `-Dtest=EspacesAdviceTest`** : tous les tests passent ; lancer ensuite `-Dtest=AppsAdviceTest` (non-régression), puis `ModularityTests` à part.
- [ ] **Step 5: Commit** : `git add` des deux fichiers ; message « feat: calcul des espaces accessibles pour la barre commune ».

---

### Task 2: Filtre d'espace client sur `/accueil`

**Files:**
- Modify: `src/main/java/com/logicielpourtous/site/features/plateforme/AppsAdvice.java` (classe interne `Apps`)
- Modify: `src/main/java/com/logicielpourtous/site/features/plateforme/AccueilController.java`
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/AppsAdviceTest.java`, `AccueilControllerTest.java`

**Interfaces:**
- Consumes : `Apps#tuiles()` existant (inchangé), `TUILES_ESPACE`, `NavigationService.Tuile#zone()`.
- Produit (consommé par la tâche 3) : `Apps#tuilesClient() : List<TuileApp>` = les tuiles de l'espace client du socle filtrées par rôle (`TUILES_ESPACE`, jamais pour un administrateur) **plus** les tuiles de plugins dont la zone est `CLIENT`,
  dans cet ordre ; `AccueilController` : paramètre facultatif `espace` ; seule la valeur exacte `client` filtre ; toute autre valeur est **ignorée** (comportement actuel), jamais renvoyée dans la page ; le titre du module actif vaut alors `Mon espace client`.

- [ ] **Step 1: Écrire les tests qui échouent.**
  Dans `AppsAdviceTest` :
  - `tuilesClient_clientVoitSesApplicationsEtLesTuilesDePluginsDeZoneClient` : `ROLE_CLIENT` ; navigation renvoie deux tuiles de plugins (zone CLIENT et zone PARTENAIRE) ; `tuilesClient()` = les 2 tuiles du socle pour CLIENT (« Mon profil », « Mes comptes ») puis la tuile de zone CLIENT ; la tuile PARTENAIRE n'y est pas.
  - `tuilesClient_gestionnaireVoitAussiMaSocieteEtMesCollaborateurs` : `ROLE_GESTIONNAIRE` ; contient « Ma société » et « Mes collaborateurs ».
  - `tuilesClient_administrateurNAPasDEspaceClient` : `ROLE_ADMIN` ; liste vide (même si un plugin a une tuile de zone CLIENT : elle reste proposée seulement aux non-administrateurs — vérifier le comportement de `NavigationService` et s'y aligner, ne pas inventer de règle).
  - `tuiles_inchangee` : une assertion de non-régression qui compare `tuiles()` avant/après sur un jeu de rôles (ou s'appuyer sur les tests existants, qui doivent tous rester verts).
  Dans `AccueilControllerTest` (contexte complet, comme les tests voisins) :
  - `espaceClient_neMontreQueLesApplicationsDeLEspaceClient` : utilisateur `ROLE_CLIENT`, `GET /accueil?espace=client` : la page contient « Mon profil » et le titre « Mon espace client » ; ne contient aucune tuile de zone PARTENAIRE.
  - `espaceInconnu_estIgnore` : `GET /accueil?espace=<script>alert(1)</script>` : statut 200, grille complète, et le corps **ne contient pas** `<script>alert(1)</script>` ni la valeur du paramètre.
  - `espaceClientSansFragmentHtmx_etAvecFragment` : `GET /accueil?espace=client` avec l'en-tête `HX-Request: true` renvoie seulement le fragment `grille` filtré (même filtre).
  - `rechercheEtFiltreSeCombinent` : `?espace=client&q=profil` ne montre que « Mon profil ».
- [ ] **Step 2: Lancer pour voir l'échec** (`-Dtest=AppsAdviceTest`, puis `-Dtest=AccueilControllerTest`).
- [ ] **Step 3: Implémenter** `Apps#tuilesClient()` (sans modifier `tuiles()`), puis le paramètre `espace` dans `AccueilController#accueil` (l'argument est comparé par `"client".equals(espace)` ; aucune réflexion de la valeur dans le modèle).
- [ ] **Step 4: Relancer** `AppsAdviceTest` et `AccueilControllerTest`, puis `AccueilSansPlateformeTest` ; tous verts.
- [ ] **Step 5: Commit** : « feat: filtre d'espace client sur l'accueil ».

---

### Task 3: Barre commune (feuille de style, fragment, menu de compte)

**Files:**
- Create: `src/main/resources/static/css/barre.css`
- Modify: `src/main/resources/static/css/socle.css` (retrait des règles de la barre)
- Modify: `src/main/resources/templates/socle/fragments/topbar.html`
- Modify: `src/main/resources/templates/socle/layout.html` (charge `barre.css` avant `socle.css`)
- Modify: `src/main/resources/templates/socle/accueil.html` (retrait des deux liens du bas)
- Test: `src/test/java/com/logicielpourtous/site/features/ui/BarreCommuneTest.java` (nouveau, contexte complet MockMvc), `src/test/java/com/logicielpourtous/site/features/theme/ThemeSocleCssTest.java`, `src/test/java/com/logicielpourtous/site/features/auth/EnteteConnecteTest.java`

**Interfaces:**
- Consumes : attributs de modèle `espaces` (tâche 1), `apps` (`AppsAdvice`), `moduleActif`, `menuModule`, `siteSettings`, `mainMenuItems` (chaque élément : `label`, `children`, `resolvedUrl`, `target`, `active`), `currentUri`.
- Produit (consommé par la tâche 4) : deux fragments dans `socle/fragments/topbar.html` :
  - `topbar` : barre des écrans connectés (grille d'applications, marque = `moduleActif` ou « Accueil » vers `/accueil`, menu du module, droite) ;
  - `topbarPublique` : barre des pages publiques (marque = nom du site vers `/`, menu du site avec sous-menus et lien actif, droite) ;
  - fragment commun `droite` : visiteur anonyme → lien « Se connecter » vers `/login` ; connecté **hors** sélection de société → menu déroulant **« Espaces »** (une ligne par `espaces.liste()`, icône + libellé + lien ; masqué si la liste est vide)
    puis menu de compte (nom, « Mon compte » `/mon-compte`, « Changer de société » `/choisir-societe` si `principal.plusieursSocietes()`, « Déconnexion » en `<form th:action="@{/logout}" method="post">` avec jeton CSRF) ;
    connecté **en** sélection de société → seulement le menu de compte (sans « Mon compte » ni « Changer de société » qui n'ont pas de sens avant le choix : garder « Déconnexion »).
  - Le bouton de la grille d'applications n'est affiché qu'aux connectés **hors** sélection de société.
  - `barre.css` : classes `.socle-topbar`, `.socle-topbar-btn`, `.socle-marque`, `.socle-menu-module`, `.socle-topbar-fin`, `.socle-apps-menu`, `.socle-apps-grid`, `.socle-tuile`, plus nouvelles `.socle-espaces`, `.socle-compte` ; **toutes** cadrées sous `.socle-topbar` (ou préfixées `.socle-topbar`) ;
    uniquement des variables `--socle-*` avec valeur de repli ; `body.avec-barre { padding-top: var(--socle-topbar-hauteur, 46px); }` pour les écrans des anciens gabarits ; `body.socle` garde son propre remplissage.

- [ ] **Step 1: Écrire les tests qui échouent** dans `BarreCommuneTest` (MockMvc, `@SpringBootTest @AutoConfigureMockMvc @Transactional` comme `AccueilControllerTest`) :
  - `connecte_voitLeMenuEspacesEtLeMenuDeCompte` : utilisateur `ROLE_CLIENT`, `GET /accueil` ; le corps contient « Espaces », « Site public », « Mon espace client », « Mon compte », « Déconnexion », et **ne contient plus** les deux liens du bas de l'ancienne page (`class="d-flex justify-content-end align-items-center gap-3 mt-4"`).
  - `administrateur_neVoitPasMonEspaceClient` : `ROLE_ADMIN` ; contient « Site public », pas « Mon espace client ».
  - `deconnexion_estUnPostAvecJetonCsrf` : le corps contient `<form action="/logout" method="post"` et un champ `_csrf` ; **un test de gabarit CSRF** : `CsrfGabaritsTest` doit rester vert.
  - `selectionDeSociete_pasDeGrilleNiEspaces` : utilisateur avec `ROLE_SELECTION_SOCIETE` sur la page du sélecteur de société (`/choisir-societe`, utiliser le gabarit qui utilise la barre ; si elle ne l'utilise pas encore, tester le fragment par un écran du socle) : pas de « Espaces », pas de bouton `bi-grid-3x3-gap-fill`.
  - `principalSansFullName_pasDErreur` : authentification dont le principal n'a pas de `fullName` (par exemple un `OidcUser` ou un `UsernamePasswordAuthenticationToken` à principal chaîne) : statut 200, nom affiché = l'identifiant.
  - `espacesEnPanne_barreSansMenuEspaces` : `EspacesAdvice` simulé en échec (ou navigation en panne) : statut 200, pas de « Espaces », le menu de compte est présent.
  Dans `ThemeSocleCssTest` : étendre le test pour qu'il vérifie aussi `barre.css` (chaque `var(--socle-…)` y est une clé du thème ou une variable dérivée) ; ajouter `barre_toutesLesReglesSontCadreesSousLaBarre` : chaque sélecteur de `barre.css` commence par `.socle-topbar` ou est `body.avec-barre`.
  Dans `EnteteConnecteTest` : adapter `marqueDeLaBarreDuSocle_pointeVersAccueil` pour lire `socle/fragments/topbar.html` (la marque `fragment topbar` pointe toujours vers `/accueil`) ; les deux autres tests restent valables tant que `header/connected.html` existe (ils sont adaptés dans la tâche 4).
- [ ] **Step 2: Lancer pour voir l'échec** : `-Dtest=BarreCommuneTest`, `-Dtest=ThemeSocleCssTest`, `-Dtest=EnteteConnecteTest`.
- [ ] **Step 3: Implémenter** : créer `barre.css` en y **déplaçant** (pas dupliquant) les règles de la barre de `socle.css` en les cadrant ; étendre le fragment ; charger `barre.css` dans `socle/layout.html` avant `socle.css` ; retirer les deux liens du bas de `socle/accueil.html`. Utiliser `sec:authorize="isAuthenticated()"`, `sec:authorize="hasRole('SELECTION_SOCIETE')"` et l'expression de `header/connected.html` pour `plusieursSocietes()`.
- [ ] **Step 4: Relancer** `BarreCommuneTest`, `ThemeSocleCssTest`, `EnteteConnecteTest`, `CsrfGabaritsTest`, `CsrfCibleCheminsTest`, `AccueilControllerTest`, puis les tests de la classe `SocleStyleguide*` si elle existe ; tous verts.
- [ ] **Step 5: Commit** : « feat: barre commune avec menu Espaces et menu de compte ».

---

### Task 4: Greffe de la barre sur les anciens gabarits et nettoyage

**Files:**
- Modify: `src/main/resources/templates/layout.html`, `intra-layout.html`, `admin-layout.html`, `espace-layout.html`
- Delete: `src/main/resources/templates/header/all.html`, `header/connected.html`, `header/public.html` (seulement après avoir vérifié par `grep -rn "header/" src/main` qu'aucun autre gabarit ne les utilise ; sinon, les laisser et le consigner)
- Modify: `docs/superpowers/specs/2026-12-26-navigation-espaces-design.md` (précision `theme.css`, voir « Contraintes globales »)
- Test: `src/test/java/com/logicielpourtous/site/features/ui/BarreAnciensGabaritsTest.java` (nouveau), `EnteteConnecteTest.java`

**Interfaces:**
- Consumes : fragments `topbar` et `topbarPublique` (tâche 3), attributs `espaces`, `apps`.
- Produit : plus d'ancienne navbar nulle part ; chaque ancien gabarit charge `/css/theme.css` (variables seulement) puis `/css/barre.css` et la feuille locale `bootstrap-icons` (`/css/vendor/bootstrap-icons.min.css`) **sans** `socle.css` ; son `<body>` porte la classe `avec-barre` (en conservant ses classes existantes).

- [ ] **Step 1: Écrire les tests qui échouent** dans `BarreAnciensGabaritsTest` (MockMvc, contexte complet), un écran représentatif par gabarit :
  - `public_visiteurVoitLeMenuDuSiteEtSeConnecter` : `GET /` anonyme ; contient `socle-topbar`, « Se connecter », et au moins une entrée du menu du site si la base de test en a une ; ne contient pas `navbar-dark`.
  - `public_connecteVoitMenuDuSiteEtEspaces` : `GET /blog` (ou toute page publique) en `ROLE_CLIENT` ; contient à la fois un lien du menu du site et « Espaces » ; **un seul** `bootstrap.bundle` chargé dans la page (`countMatches == 1`) (point d'attention 4).
  - `intra_afficheLaBarre` : `GET /intra/customers` en `ROLE_ADMIN` ; contient `socle-topbar` et `class="avec-barre"`/classe `avec-barre` sur le corps, ne contient pas `navbar-dark`, ne contient **pas** `/css/socle.css`, contient `/css/barre.css` et `/css/theme.css`.
  - `admin_afficheLaBarre` : `GET /admin/apparence` en `ROLE_ADMIN` ; mêmes assertions.
  - `espace_afficheLaBarre` : `GET /espace/profile` en `ROLE_CLIENT` ; mêmes assertions ; le menu latéral `espace/nav` est toujours présent.
  - `uneBarreParPage` : sur chacun, exactement une occurrence de `class="socle-topbar"`.
  Dans `EnteteConnecteTest` : supprimer ou réécrire les deux tests qui lisent `header/connected.html` pour qu'ils vérifient `socle/fragments/topbar.html` (un seul lien « Mon Espace » n'existe plus : le test devient « la marque d'un connecté mène à `/accueil`, aucun lien vers `/intra` ni `/espace` en dur dans la barre »).
- [ ] **Step 2: Lancer pour voir l'échec** : `-Dtest=BarreAnciensGabaritsTest`.
- [ ] **Step 3: Implémenter** : dans chaque ancien gabarit, remplacer la ligne `<div th:replace="~{header/all :: navbar}"></div>` par `<div th:replace="~{socle/fragments/topbar :: topbar}"></div>` (`topbarPublique` pour `layout.html`) ; ajouter dans le `<head>` les liens `theme.css`, `barre.css`, `bootstrap-icons` locaux (pas de second Bootstrap : les anciens gabarits gardent le leur) ; ajouter la classe `avec-barre` au `<body>`.
  Vérifier visuellement l'absence de collision de styles **sans modifier** le contenu des écrans ; la barre secondaire `intra-topnav` d'`intra-layout.html` reste en place (son écran n'est pas migré).
- [ ] **Step 4: Supprimer** les trois fichiers `header/*.html` si plus aucun gabarit ne les utilise ; relancer `EnteteConnecteTest`, `BarreAnciensGabaritsTest`, `BarreCommuneTest`, `CsrfGabaritsTest`, `CsrfCibleCheminsTest`, `ThymeleafConfigTest`, `AppsAdviceTest`, `AccueilControllerTest`, puis les tests des écrans touchés (`-Dtest=` sur les contrôleurs de l'intranet, de l'espace et de l'administration qui rendent ces gabarits : repérer par `grep -rln "layout:decorate" src/test`) ; tous verts.
- [ ] **Step 5: Suite complète par groupes** (`groupes.sh` : une exécution à la fois, lire les journaux, plus `ModularityTests` à part) pour s'assurer qu'aucun écran n'est cassé ; aucune modification d'un test existant sans raison documentée.
- [ ] **Step 6: Vérification visuelle (à faire par le propriétaire après déploiement, consignée dans le message de fin)** : ouvrir cinq écrans types (un public, `/intra/customers`, `/admin/apparence`, `/espace/profile`, `/accueil`), constater que le contenu n'a pas changé, que la barre est aux couleurs du thème, et que le menu « Espaces » mène à `/` (site public), à `/accueil?espace=client` et, pour un partenaire, à la liste des clients.
- [ ] **Step 7: Commit** : « feat: barre commune sur les anciens gabarits, suppression de l'ancienne navbar ».

---

### Task 5: Pont du thème vers les anciens écrans (Apparence règle tout le site)

Décision du propriétaire (2026-12-26) : le module **Apparence** règle les couleurs et les polices de **tout** le site. Après la tâche 4, la barre suit le thème,
mais le contenu des anciens écrans garde l'allure de Bootstrap. Cette tâche fait reprendre au contenu des anciens gabarits les réglages **de base** du thème
(police, taille, couleurs de texte, de fond, de bordure et principale, arrondis, bouton principal) en réglant les variables CSS de Bootstrap 5.3
(`--bs-*`). Les mises en page ne changent pas. **Limites assumées** : les couleurs écrites en dur dans `style.css` ou dans des styles en ligne (par exemple le
fond de la barre secondaire `intra-topnav`) et les utilitaires Bootstrap fondés sur des triplets RGB (`text-primary`, `bg-primary`, `btn-outline-primary`) ne
suivent pas le thème ; ils le suivront à mesure que les écrans migrent vers `socle/layout.html`.

**Files:**
- Create: `src/main/resources/static/css/polices.css` (les six `@font-face` — Inter, Roboto, Source Sans 3 en 400 et 700 — **déplacés** de `socle.css`, adresses relatives des fichiers de police inchangées ou corrigées)
- Create: `src/main/resources/static/css/pont-theme.css`
- Modify: `src/main/resources/static/css/socle.css` (retrait des `@font-face`), `src/main/resources/templates/socle/layout.html` (charge `polices.css`), les quatre anciens gabarits (chargent `polices.css` puis `pont-theme.css`, **après** `style.css`)
- Test: `src/test/java/com/logicielpourtous/site/features/theme/ThemeSocleCssTest.java`, `src/test/java/com/logicielpourtous/site/features/ui/BarreAnciensGabaritsTest.java`

**Interfaces:**
- Consumes : les clés du thème `couleur-primaire`, `couleur-fond`, `couleur-texte`, `couleur-bordure`, `police`, `taille-texte`, `arrondi`, `bouton-arrondi`, `bouton-primaire-fond` (variables `--socle-<clé>` définies par `theme.css`) ; la classe `avec-barre` du corps (tâche 4).
- Produit : `pont-theme.css` dont **toutes** les règles sont sous `body.avec-barre` ; il règle au minimum `--bs-body-font-family`, `--bs-body-font-size`, `--bs-body-color`, `--bs-body-bg`, `--bs-border-color`,
  `--bs-border-radius`, `--bs-link-color`, et, pour `.btn-primary`, `--bs-btn-bg`, `--bs-btn-border-color`, `--bs-btn-hover-bg`, `--bs-btn-hover-border-color`, `--bs-btn-active-bg`, `--bs-btn-border-radius`, chacun avec une valeur de repli identique à la valeur actuelle de Bootstrap
  (`var(--socle-couleur-texte, #212529)` etc.), de sorte que **sans thème posé** l'aspect des anciens écrans ne bouge pas de façon notable.

- [ ] **Step 1: Écrire les tests qui échouent.**
  Dans `ThemeSocleCssTest` : `pontTheme_variablesDuThemeSeulement` (chaque `var(--socle-…)` de `pont-theme.css` est une clé du thème ou une variable dérivée) ; `pontTheme_toutesLesReglesSousLeCorpsAvecBarre` (chaque sélecteur commence par `body.avec-barre`) ; `polices_lesSixFontFaceSontDansPolicesCss_etPlusDansSocleCss` (six `@font-face` dans `polices.css`, aucun dans `socle.css`, et chaque fichier de police référencé existe sous `static/css/fonts/`).
  Dans `BarreAnciensGabaritsTest` : pour chacun des quatre écrans types, la page contient `/css/polices.css` et `/css/pont-theme.css`, et `pont-theme.css` est chargé **après** `/css/style.css` ; la page de l'écran Apparence (socle) contient `/css/polices.css`.
- [ ] **Step 2: Lancer pour voir l'échec** : `-Dtest=ThemeSocleCssTest`, `-Dtest=BarreAnciensGabaritsTest`.
- [ ] **Step 3: Implémenter** les deux feuilles et les chargements. Ne **pas** surcharger de règles de mise en page (marges, tailles de composants) : seulement des variables Bootstrap et la police/taille du corps.
- [ ] **Step 4: Relancer** les classes ci-dessus, puis `ApparenceControllerTest`, `ThemeCssControllerTest` (s'il existe) et les tests des écrans touchés, une classe à la fois ; vérifier qu'aucune sortie de `theme.css` n'est modifiée (le pont ne lit que ce que le thème publie déjà).
- [ ] **Step 5: Commit** : « feat: les anciens écrans reprennent les réglages de base du thème (police, couleurs, boutons) ».
- [ ] **Step 6: Vérification visuelle (propriétaire)** : sur les cinq écrans types, changer la police et la couleur principale dans Apparence ; la police, la taille, le fond, le texte, les bordures et le bouton principal des écrans doivent suivre ; noter les éléments qui ne suivent pas (couleurs en dur) pour une migration ultérieure.

---

### Task 6: Adresses du menu du site restreintes aux formes attendues

Durcissement d'un code existant (le menu du site, géré par `/intra/menu`, ADMIN et MARKETING), repéré en relisant la tâche 3 : l'adresse et la cible d'un
élément du menu sont reprises telles quelles dans les liens de la barre publique. À faire **après** la tâche 4, dans un commit séparé.

**Files:**
- Modify: `src/main/java/com/logicielpourtous/site/features/pages/MenuItem.java`
- Test: `src/test/java/com/logicielpourtous/site/features/pages/MenuItemTest.java` (nouveau, test pur)

**Interfaces:**
- Consumes : `MenuItem#getUrl()`, `getTarget()`, `getLinkedPage()` (inchangés).
- Produit : `MenuItem#getResolvedUrl()` ne renvoie une adresse explicite que si elle a l'une des formes attendues ; sinon elle renvoie `"#"`. Formes acceptées : chemin du site commençant par un seul `/` (pas `//`), ancre commençant par `#`,
  `http://…`, `https://…`, `mailto:…`, `tel:…` ; **aucun** caractère de contrôle ni espace dans l'adresse. `getTarget()` ne renvoie que `_self` ou `_blank` (toute autre valeur, y compris nulle, donne `_self`).
  Le comportement existant pour une adresse vide (repli sur la page liée, puis `"#"`) est inchangé.

- [ ] **Step 1: Écrire les tests qui échouent** dans `MenuItemTest` : `cheminDuSite_accepte` (`/blog`), `ancre_acceptee` (`#contact`), `httpEtHttps_acceptes`, `mailtoEtTel_acceptes`, `schemaNonAttendu_donneDiese` (une adresse commençant par un schéma de script, avec majuscules et variantes d'espacement), `adresseAvecEspaceOuControle_donneDiese`, `deuxBarresInitiales_donneDiese` (`//hote`), `adresseVide_replieSurLaPageLiee_puisDiese` (non-régression), `cibleInconnue_donneSelf`, `cibleBlank_conservee`.
- [ ] **Step 2: Lancer pour voir l'échec** : `-Dtest=MenuItemTest`.
- [ ] **Step 3: Implémenter** dans `MenuItem` (une méthode privée de validation, sans dépendance nouvelle). Ne pas modifier les contrôleurs d'édition du menu dans ce commit.
- [ ] **Step 4: Relancer** `MenuItemTest`, puis les tests existants du module `pages` qui rendent le menu (`grep -rln "MenuItem" src/test`), une classe à la fois.
- [ ] **Step 5: Commit** : « fix: adresses du menu du site restreintes aux formes attendues » (le message ne détaille pas d'exploitation).
