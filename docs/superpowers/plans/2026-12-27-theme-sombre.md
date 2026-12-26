# Thèmes clair et sombre, avec le choix de chaque utilisateur : plan d'exécution

> **Pour les agents :** SOUS-COMPÉTENCE OBLIGATOIRE : utiliser `superpowers:subagent-driven-development` (recommandé) ou
> `superpowers:executing-plans` pour exécuter ce plan tâche par tâche. Les étapes utilisent la syntaxe `- [ ]`.

**Objectif :** une palette sombre réglable dans Apparence, un mode (automatique, clair, sombre) choisi par chaque utilisateur (cookie et compte), et un site dont tous les
composants suivent le thème dans les deux modes.

**Architecture :** 44 clés de thème (palette claire + `couleur-surface` + `mode-defaut` + 12 clés `sombre-*`) ; `theme.css` à deux blocs (`:root{…}` puis
`:root[data-bs-theme=dark]{…}`) ; un bean `themeMode` qui résout le mode (cookie, compte, défaut du site) et pose `data-bs-theme` sur chaque document complet ; un petit
`mode.js` bloquant pour « Automatique » ; un contrôle de mode dans le menu de compte et la barre publique ; `socle.css` et `pont-theme.css` qui suivent la surface.

**Pile :** Spring Boot 4, Java 25, Thymeleaf + `layout-dialect` + Spring Security extras, Flyway (dernière migration V37), Spring Modulith, Bootstrap 5.3 (modes de couleur), JUnit 5, AssertJ, MockMvc.

**Spécification :** `docs/superpowers/specs/2026-12-27-theme-sombre-design.md` (à relire avant de commencer, y compris la section finale « Décisions prises après la relecture ») ; ce plan en est l'argument.

## Contraintes globales

- Tout texte affiché est en **français**, accentué ; commentaires et messages de commit en français. Chaque commit se termine par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
  **Jamais de `git push`, de fusion ni de tag** : travail sur la branche locale `theme-sombre`. Un agent ne commite que **ses propres fichiers** (jamais `git add -A` ni `commit -a`).
- **Machine à 8 Go** : une seule commande Maven à la fois ; classes de test **une par une** (`-Dtest=Classe`) ; lire le journal (Maven renvoie 0 même si la JVM de test plante). `ModularityTests` (nom en « Tests »)
  se lance à part, par son nom exact. Supprimer `hs_err_pid*.log` et `replay_pid*.log` à la racine après un plantage. **Ne tuer aucun processus.**
- Dépôt **public** : aucun commentaire, message ni document ne décrit une faille non corrigée.
- **Compatibilité visuelle** : avec les valeurs par défaut (mode `clair`, surface blanche, aucun choix d'utilisateur), l'aspect du site ne change pas. Toute déclaration nouvelle porte un **repli identique à l'ancienne valeur**.
- `data-bs-theme` est toujours choisi par le serveur parmi `light` et `dark` ; aucune valeur de cookie, de formulaire ou d'URL n'est reprise telle quelle dans le HTML.
- Aucune route ni règle de sécurité existante n'est modifiée ; seules s'ajoutent `POST /mon-compte/mode` (connecté, CSRF) et l'effacement du cookie `mode-affichage` à la déconnexion.
- Validation des clés : toute clé du thème est validée par `ThemeValeurs` (choix fermés, couleurs au format accepté) ; `ThemeSocleCssTest` impose que `socle.css`, `barre.css` et `pont-theme.css` n'emploient que des clés du thème.

## Points d'attention de la revue finale

Chacun a son test dans la tâche indiquée.

1. Priorité cookie > compte > défaut du site ; cookie invalide ignoré ; cookie effacé à la déconnexion (tâche 3).
2. Visiteur anonyme sans jeton CSRF : le contrôle n'envoie aucune requête, il écrit seulement le cookie (tâche 4).
3. Dépendances entre modules (`ModularityTests`) : le bean de thème lit la préférence du compte sans créer de dépendance interdite (tâche 3).
4. `theme.css` : deux blocs, format strict, repli sur les valeurs par défaut qui produit aussi les deux blocs ; thème enregistré avant ce chantier (tâche 1).
5. Pages d'erreur, de connexion et d'inscription : elles portent aussi `data-bs-theme` et `mode.js` (tâche 3).
6. Aucun changement de rendu avec le thème par défaut ; aucun texte illisible en sombre sur les cinq écrans types (tâche 6).

---

### Task 1: Clés du thème, valeurs par défaut et `theme.css` à deux blocs

**Files:**
- Modify: `src/main/java/com/logicielpourtous/site/features/theme/ThemeValeurs.java`, `ThemeService.java`
- Modify: `src/main/resources/theme/theme-defaut.properties`
- Test: `ThemeValeursTest`, `ThemeParDefautFichierTest`, `ThemeServiceTest`, `ThemeSocleCssTest` (même paquet de test `features/theme`)

**Interfaces:**
- Consumes : `ThemeValeurs.cles()`, `Regle.couleur(groupe)`, `Regle.choix(groupe, valeurs…)`, `validerDefauts`, `rendreCss`, `estReference`, `cibleReference` ; `ThemeService#rendu()`, `construire`, `sain`, `VIDE`.
- Produit :
  - **Clés (dans cet ordre d'affichage, groupe « Général » puis un nouveau groupe `sombre` libellé « Palette sombre »)** : `couleur-surface` (couleur, après `couleur-fond`), `mode-defaut` (`Regle.choix("general", "clair", "sombre", "auto")`),
    et les douze `sombre-couleur-primaire`, `sombre-couleur-secondaire`, `sombre-couleur-fond`, `sombre-couleur-surface`, `sombre-couleur-texte`, `sombre-couleur-bordure`, `sombre-topbar-fond`, `sombre-topbar-texte`,
    `sombre-tuile-fond`, `sombre-liste-entete-fond`, `sombre-fiche-statut-actif-fond`, `sombre-bouton-primaire-fond` (+ `sombre-couleur-surface` déjà comptée) : total **44 clés**. Vérifie le compte exact : 30 + `couleur-surface` + `mode-defaut` + 12 = 44.
  - `ThemeValeurs.clesSombres() : List<String>` (les clés `sombre-*`, dans l'ordre) et `ThemeValeurs.cleClaire(String cleSombre) : String` (retire le préfixe `sombre-` ; clé inconnue : `IllegalArgumentException`).
  - `ThemeService#modeParDefaut() : String` : valeur effective de `mode-defaut` (`"clair"`, `"sombre"` ou `"auto"`) ; repli `"clair"` si la lecture échoue ; ne lève jamais d'exception.
  - `theme.css` : `:root{…}` (toutes les clés **sauf** les `sombre-*`, comme aujourd'hui, plus les variables dérivées) puis `:root[data-bs-theme=dark]{…}` qui redéfinit sous les **mêmes noms** `--socle-<clé claire>` les valeurs des 13 couleurs sombres (`ref:` d'une clé sombre rendue `var(--socle-<clé claire correspondante>)`).

- [ ] **Step 1: Écrire les tests qui échouent.**
  - `ThemeValeursTest` : `cles_comptent44`, `clesSombres_sontLesDouzeAttendues` (noms et ordre), `cleClaire_retireLePrefixe`, `modeDefaut_n_accepteQueClairSombreAuto` (valeur `bleu` refusée), `sombre_refAutoriseVersUneCleSombre` et `sombre_refVersUneCleClaireRefusee` (un `ref:` ne passe jamais d'une palette à l'autre).
  - `ThemeParDefautFichierTest` : le fichier de défauts contient les 44 clés ; `paletteSombre_contrastesWcagAA` : calcule le rapport de contraste (formule WCAG) pour `sombre-couleur-texte` sur `sombre-couleur-fond` et sur `sombre-couleur-surface`, `topbar-texte` sur `topbar-fond` sombres, texte blanc sur `sombre-bouton-primaire-fond` et sur `sombre-fiche-statut-actif-fond` : tous **≥ 4,5**.
  - `ThemeServiceTest` : `themeCss_contientLesDeuxBlocsDansLOrdre` (`:root{` puis `:root[data-bs-theme=dark]{`), `blocClair_neContientAucuneVariableSombre` (aucun `--socle-sombre-`), `blocSombre_redefinitLes13Couleurs`, `sain_accepteLesDeuxBlocs_etRefuseUnTroisieme`, `sain_refuseUnSelecteurInattendu` (par exemple `:root[onclick=x]{`), `reglageEnregistreSansLesNouvellesCles_reprendLesDefauts` (un thème qui ne connaît que les 30 anciennes clés rend les valeurs par défaut pour les 14 nouvelles), `repliParDefaut_produitLesDeuxBlocs`, `modeParDefaut_repliClairSiLectureImpossible`.
- [ ] **Step 2: Lancer pour voir l'échec** : `-Dtest=ThemeValeursTest`, `ThemeParDefautFichierTest`, `ThemeServiceTest` (erreurs de compilation ou assertions).
- [ ] **Step 3: Implémenter** : les clés et le groupe dans `ThemeValeurs` ; `clesSombres()` et `cleClaire()` ; les valeurs par défaut dans `theme-defaut.properties` (`couleur-surface=#ffffff`, `mode-defaut=clair`, `tuile-fond=ref:couleur-surface`, la palette sombre avec `sombre-tuile-fond=ref:sombre-couleur-surface`,
  `sombre-topbar-fond=ref:sombre-couleur-primaire`, etc., et le commentaire d'en-tête qui documente les rapports de contraste mesurés) ; dans `ThemeService` : `construire` à deux blocs, `STRUCTURE` (deux blocs exactement), `CARACTERES` (ajouter `[`, `]`, `=`), `sain`, repli, `modeParDefaut()`.
  Choisis une palette sombre sobre dont le test de contraste passe ; ne touche pas à la validation des lignes de variables.
- [ ] **Step 4: Lancer** les trois classes, puis `ThemeSocleCssTest`, `ThemeCssControllerTest`, `ApparenceControllerTest` (les compteurs de clés et les listes de clés y sont à mettre à jour, sans affaiblir) et `ModularityTests`. Tous verts.
- [ ] **Step 5: Commit** : « feat: palette sombre et couleur de surface dans le thème, theme.css à deux blocs ».

---

### Task 2: Écran Apparence : palette sombre et aperçu à deux volets

**Files:**
- Modify: `src/main/java/com/logicielpourtous/site/features/theme/ApparenceController.java`, `src/main/resources/templates/admin/apparence.html`, `admin/apparence-apercu.html`, `admin/apparence-groupe.html` (si nécessaire)
- Test: `ApparenceControllerTest`

**Interfaces:**
- Consumes : les 44 clés et le groupe `sombre` (tâche 1) ; `styleApercu(effectives(), suivis(), saisies)` existant ; `remplirApercu(Model, String)`.
- Produit : le fragment `admin/apparence-apercu :: apercu(styleApercu, modeApercu)` (second paramètre `modeApercu` : `light` ou `dark`, jamais une valeur de requête) ; l'écran affiche **deux volets** : clair (variables des clés claires, `data-bs-theme="light"`) et sombre (variables des clés `sombre-*` posées sous les noms `--socle-<clé claire>`, `data-bs-theme="dark"`) ;
  `POST /admin/apparence/apercu` renvoie les deux volets dans **une seule réponse** (deux appels du fragment) ; valeur invalide : fragment `erreur` existant ; sur petit écran les volets s'empilent (CSS en grille, sans nouvelle clé de thème).

- [ ] **Step 1: Écrire les tests qui échouent** (dans `ApparenceControllerTest`) : `ecran_montreLeGroupePaletteSombreEtLesDeuxNouvellesClesGenerales` (libellés présents), `apercu_aDeuxVolets_clairEtSombre` (deux `class="apercu-socle"` avec `data-bs-theme="light"` et `"dark"`), `apercu_volerSombre_utiliseLesValeursSombresDuFormulaire` (une couleur sombre saisie apparaît dans le style du volet sombre et pas dans le clair), `apercu_valeurInvalide_renvoieLeFragmentErreur`, `enregistrerUneCleSombre_puisReinitialiser`, `toutReinitialiser_remetLesDeuxPalettes`, `modeDefaut_s_enregistreEtRefuseUneValeurInconnue`.
- [ ] **Step 2: Lancer pour voir l'échec** : `-Dtest=ApparenceControllerTest`.
- [ ] **Step 3: Implémenter** : le calcul du style du volet sombre, le second paramètre du fragment, les deux volets dans `apparence.html`, les libellés français des nouvelles clés dans `LIBELLES` (par exemple « Couleur de surface », « Mode par défaut du site », « Palette sombre : … ») ; ne touche pas aux routes ni aux droits.
- [ ] **Step 4: Lancer** `ApparenceControllerTest`, `ThemeSocleCssTest`, `SocleFragmentsTest` ; verts.
- [ ] **Step 5: Commit** : « feat: écran Apparence avec palette sombre et aperçu à deux volets ».

---

### Task 3: Résolution du mode, `data-bs-theme` partout, compte et déconnexion

**Files:**
- Create: `src/main/java/com/logicielpourtous/site/features/theme/ThemeMode.java` (bean `themeMode`), `src/main/java/com/logicielpourtous/site/features/theme/ModeAffichageController.java`, `src/main/resources/db/migration/V38__user_mode_affichage.sql`, `src/main/resources/static/js/mode.js`
- Modify: `src/main/java/com/logicielpourtous/site/features/user/User.java` (champ `modeAffichage` + accesseurs) et le dépôt des utilisateurs (méthode de mise à jour ciblée), `src/main/java/com/logicielpourtous/site/config/SecurityConfig.java` (effacement du cookie à la déconnexion **seulement**), tous les documents HTML complets sous `src/main/resources/templates/` (liste fermée établie par `grep -rl "<html" … | xargs grep -L "layout:decorate"` puis contrôle de `<head`)
- Test: `ThemeModeTest`, `ModeAffichageControllerTest`, `GabaritsThemeModeTest` (parcours des gabarits), `MigrationV38Test` (ou ajout à `FlywayMigrationTest` s'il existe un patron de test de migration)

**Interfaces:**
- Consumes : `ThemeService#modeParDefaut()` (tâche 1) ; l'identité de la requête (contexte de sécurité) ; `User` et son dépôt.
- Produit :
  - bean `themeMode` (`@Component("themeMode")`) : `String valeur()` renvoie `"light"`, `"dark"` ou `"auto"` pour la requête courante ; ne lève **jamais** d'exception (repli `"light"`). Priorité : cookie `mode-affichage` valant exactement `clair`/`sombre`/`auto` ; sinon, si la personne est connectée, `users.mode_affichage` ; sinon `modeParDefaut()`. Correspondance `clair→light`, `sombre→dark`, `auto→auto`.
  - Chaque document complet : `<html … th:attr="data-bs-theme=${@themeMode.valeur() == 'auto' ? 'light' : @themeMode.valeur()}, data-mode=${@themeMode.valeur() == 'auto' ? 'auto' : null}">` (attribut `data-mode` absent hors « auto ») et **`<script th:src="@{/js/mode.js}"></script>` en tête de `<head>`** (sans `defer`, ni `async`).
  - `mode.js` : si `document.documentElement.dataset.mode === 'auto'`, pose `data-bs-theme` d'après `matchMedia('(prefers-color-scheme: dark)')` et suit les changements (`addEventListener('change', …)`) ; sinon ne fait rien. Pas de dépendance, quelques lignes.
  - `POST /mon-compte/mode` (paramètre `valeur` : `clair`|`sombre`|`auto`) : personne connectée, CSRF exigé (la route est déjà sous la protection CSRF de `/mon-compte/**` : le vérifier), met à jour **uniquement** `users.mode_affichage` de la personne de la session, répond **204 sans redirection** ; valeur inconnue : 400.
  - Migration `V38__user_mode_affichage.sql` : `ALTER TABLE users ADD COLUMN IF NOT EXISTS mode_affichage VARCHAR(8) CHECK (mode_affichage IN ('clair','sombre','auto'));` (idempotente).
  - Déconnexion : le cookie `mode-affichage` est effacé (`deleteCookies`).
- **Modularité** : si `ThemeMode` ne peut pas lire la préférence du compte sans dépendance interdite entre modules (`ModularityTests`), crée une petite interface dans `features/commun` (même patron qu'`AdminPrincipalCourant`) implémentée dans `features/user` ; ne modifie pas la configuration de modularité pour la contourner.

- [ ] **Step 1: Écrire les tests qui échouent.**
  - `ThemeModeTest` (unitaires, requête simulée) : `cookieSombre_l_emporteSurLeCompteClair`, `cookieInvalide_estIgnore_etLeCompteDonneLeMode`, `sansCookie_personneConnecteeSansPreference_prendLeDefautDuSite`, `visiteurAnonymeSansCookie_prendLeDefautDuSite`, `defautAuto_donneAuto`, `erreurDeLecture_repliLight` (le thème ou le compte lève : `light`), `valeurDeCookieAvecCaracteresSpeciaux_estIgnoree`.
  - `ModeAffichageControllerTest` (MockMvc, contexte complet) : `connecte_enregistreSaPreference_204`, `sansJetonCsrf_estRefuse`, `valeurInconnue_400`, `anonyme_estRefuse_ouRedirigeVersLaConnexion` (même comportement que les autres routes `/mon-compte/**`), `neModifieQueLeCompteDeLaSession` (le compte d'une autre personne reste inchangé), `aucuneRedirection`.
  - `GabaritsThemeModeTest` : parcourt `src/main/resources/templates/` ; **chaque document complet** (contient `<html` et `<head`, sans `layout:decorate`) contient `data-bs-theme` et `/js/mode.js` placé **avant** toute autre balise `<script>` du `<head>` ; liste la découverte dans le message d'échec. Plus un rendu réel : `GET /` avec le cookie `mode-affichage=sombre` contient `data-bs-theme="dark"` ; avec `auto`, `data-bs-theme="light"` et `data-mode="auto"` ; une page d'erreur (`GET` d'une adresse inconnue) porte aussi l'attribut.
  - `Déconnexion` : `POST /logout` renvoie un `Set-Cookie: mode-affichage=;` expirant.
  - Migration : la colonne existe, accepte `clair`/`sombre`/`auto`/`NULL`, refuse `bleu` ; rejouer la migration ne casse rien.
- [ ] **Step 2: Lancer pour voir l'échec** (une classe à la fois).
- [ ] **Step 3: Implémenter** (dans l'ordre : migration et entité, bean, contrôleur, gabarits, `mode.js`, déconnexion).
- [ ] **Step 4: Lancer** les classes ci-dessus, puis `BarreAnciensGabaritsTest`, `BarreCommuneTest`, `CsrfGabaritsTest`, `CsrfCibleCheminsTest`, `FlywayMigrationTest`, `ModularityTests` et les tests des écrans touchés (`grep -rln "layout:decorate" src/test`) ; verts. Aucun test existant n'est affaibli.
- [ ] **Step 5: Commit** : « feat: mode clair, sombre ou automatique par utilisateur (cookie, compte), data-bs-theme sur tous les documents ».

---

### Task 4: Le contrôle de mode (menu de compte et barre publique)

**Files:**
- Create: `src/main/resources/templates/socle/fragments/mode-affichage.html`, `src/main/resources/static/js/mode-choix.js`
- Modify: `src/main/resources/templates/socle/fragments/topbar.html` (fragment `droite`), les documents complets qui doivent charger `mode-choix.js` (tous ceux qui incluent `topbar`/`topbarPublique`)
- Test: `ModeAffichageRenduTest` (contexte complet), `BarreCommuneTest`, `BarreAnciensGabaritsTest`

**Interfaces:**
- Consumes : le fragment `droite` (menu de compte, barre publique), `socle.js` (`socleEntetesJeton()`), `POST /mon-compte/mode` (tâche 3), le cookie `mode-affichage`.
- Produit : fragment `mode-affichage :: choix` rendu **dans le menu de compte** (connecté) et **dans la barre publique** (visiteur) : trois boutons « Automatique », « Clair », « Sombre » (`<button type="button" data-mode-choix="auto|clair|sombre">`, le mode courant porte `aria-pressed="true"`, libellés et `aria-label` en français) ;
  `mode-choix.js` (chargé avec `defer`) : au clic, écrit le cookie `mode-affichage=<valeur>; Path=/; Max-Age=31536000; SameSite=Lax` (+ `; Secure` si la page est en https), puis, **seulement si la page publie le jeton CSRF** (`<meta name="_csrf">` : personne connectée), envoie `POST /mon-compte/mode` avec `valeur=<valeur>` et les en-têtes de `socleEntetesJeton()`, puis `location.reload()` (le rechargement a lieu même si la requête échoue : le cookie suffit).

- [ ] **Step 1: Écrire les tests qui échouent** : `connecte_voitLeChoixDeModeDansLeMenuDeCompte` (les trois boutons, mode courant `aria-pressed="true"` d'après le cookie), `visiteur_voitLeChoixDeModeDansLaBarrePublique`, `lesBoutonsOntUnNomAccessible`, `mode-choix.js` : test de contenu (le fichier contient `mode-affichage=`, `SameSite=Lax`, `/mon-compte/mode`, `socleEntetesJeton`, `location.reload`, et **n'envoie aucune requête** sans la balise `_csrf`) ; non-régression de `BarreCommuneTest` et `BarreAnciensGabaritsTest`.
- [ ] **Step 2: Lancer pour voir l'échec**.
- [ ] **Step 3: Implémenter** le fragment, le script, l'inclusion dans `droite` et le chargement du script dans les documents concernés.
- [ ] **Step 4: Lancer** les classes ci-dessus, `ThemeSocleCssTest` (si du CSS est ajouté à `barre.css`, il reste cadré sous `.socle-topbar` et n'emploie que des clés du thème), `CsrfGabaritsTest` ; verts.
- [ ] **Step 5: Commit** : « feat: contrôle du mode clair, sombre ou automatique dans la barre ».

---

### Task 5: Le socle et le pont suivent la surface

**Files:**
- Modify: `src/main/resources/static/css/socle.css`, `src/main/resources/static/css/pont-theme.css`, `src/main/resources/templates/socle/layout.html` (charge `pont-theme.css`)
- Test: `ThemeSocleCssTest`, `SocleLayoutTest`, `BarreAnciensGabaritsTest`

**Interfaces:**
- Consumes : `--socle-couleur-surface`, `--socle-couleur-texte`, `--socle-couleur-bordure`, `--socle-couleur-secondaire`, `--socle-couleur-primaire` (publiées dans les deux modes par `theme.css`).
- Produit :
  - `socle.css` : chaque fond blanc de panneau (`#ffffff` : `.socle-liste`, `.socle-fiche`, `.socle-panneau`, `.socle-apps-menu`, etc.) devient `background: #ffffff; background: var(--socle-couleur-surface, #ffffff);` ; chaque survol `#eef2f7` et la ligne paire deviennent `color-mix(in srgb, var(--socle-couleur-surface, #ffffff) 92%, var(--socle-couleur-texte, #000000))` (repli : l'ancienne valeur déclarée juste avant) ; le fond `#e9ecef` des statuts suit de même la surface et le texte atténué.
  - `pont-theme.css` : sous `body.avec-barre`, `body.socle` **et** `.apercu-socle` (les trois racines), variables Bootstrap des composants : `--bs-card-bg`, `--bs-card-cap-bg`, `--bs-card-border-color`, `--bs-table-bg`, `--bs-table-color`, `--bs-table-border-color`, `--bs-table-striped-bg`, `--bs-table-hover-bg`, `--bs-modal-bg`, `--bs-modal-color`, `--bs-modal-border-color`, `--bs-dropdown-bg`,
    `--bs-dropdown-color`, `--bs-dropdown-border-color`, `--bs-dropdown-link-hover-bg`, `--bs-list-group-bg`, `--bs-list-group-color`, `--bs-list-group-border-color`, `--bs-secondary-color`, `--bs-secondary-bg`, `--bs-tertiary-bg`, et le fond/le texte/la bordure des champs de formulaire
    (`.form-control`, `.form-select`, `.input-group-text`, `::placeholder`) ; utilitaires `.bg-white`, `.bg-light` (fond = surface) et `.text-muted` (couleur = `--socle-couleur-secondaire`), `.text-dark` (couleur = texte) avec le minimum de `!important` nécessaire pour l'emporter sur Bootstrap ; chaque valeur a un repli égal à la valeur actuelle de Bootstrap 5.3 (blanc, #dee2e6, #212529…).
  - Le test de cadrage de `ThemeSocleCssTest` accepte les racines `body.avec-barre`, `body.socle` et `.apercu-socle` (suivies d'un descendant, d'une classe ou d'une pseudo-classe, ou seules).

- [ ] **Step 1: Écrire les tests qui échouent** : `socleCss_plusDeBlancDePanneauEnDurHorsRepli` (pour chaque `#ffffff`/`#eef2f7`/`#e9ecef` de `socle.css`, la déclaration suivante contient `var(--socle-couleur-surface`/`color-mix`, ou l'occurrence est dans un repli `var(…, #xxxxxx)`) ; `pont_racinesAutorisees` ; `pont_variablesBootstrapDeComposants_presentes` (la liste ci-dessus, par présence du nom de variable) ; `pont_utilitairesEtRepli` (les trois utilitaires y sont, chacun avec une couleur de repli) ; `socleLayout_chargePontTheme` (dans `SocleLayoutTest`, mettre à jour la liste des références) ; `variablesUtiliseesSontDesClesDuTheme` pour les trois feuilles.
- [ ] **Step 2: Lancer pour voir l'échec**.
- [ ] **Step 3: Implémenter** les deux feuilles et le chargement dans `socle/layout.html` (après `socle.css`).
- [ ] **Step 4: Lancer** `ThemeSocleCssTest`, `SocleLayoutTest`, `BarreAnciensGabaritsTest`, `ApparenceControllerTest`, `SocleFragmentsTest` ; verts. Avec le thème par défaut, aucune valeur effective ne change (repli identique).
- [ ] **Step 5: Commit** : « feat: le socle et les composants Bootstrap suivent la surface du thème ».

---

### Task 6: Vérification en sombre et restes connus

**Files:**
- Create: `src/test/java/com/logicielpourtous/site/features/theme/RenduSombreTest.java`
- Create (rapport, hors dépôt) : `.superpowers/sdd/2026-12-27-theme-sombre/task-6-report.md`

**Interfaces:**
- Consumes : tout ce qui précède. Produit : un test de rendu sur les cinq écrans types et un inventaire des couleurs en dur restantes.

- [ ] **Step 1: Écrire les tests** (contexte complet, comme `BarreAnciensGabaritsTest`) : pour chacun des cinq écrans types (une page publique `GET /`, `/intra/customers`, `/admin/sso-config`, `/espace/profile`, `/accueil`), avec le cookie `mode-affichage=sombre` et un compte du rôle voulu :
  `htmlPorteDataBsThemeDark`, `lePontEtLaBarreSontCharges` (`/css/theme.css`, `/css/barre.css`, `/css/pont-theme.css`, `/js/mode.js`), `leCssDuThemeContientLeBlocSombre` (`GET /css/theme.css` contient `:root[data-bs-theme=dark]`), et **avec le cookie `clair` ou sans cookie** `data-bs-theme="light"` et aucun changement de rendu (aucune différence structurelle avec le rendu de la version précédente : mêmes feuilles chargées).
- [ ] **Step 2: Inventaire des restes** : `grep -rn "bg-white\|bg-light\|text-dark\|background:\s*#\|color:\s*#" src/main/resources/templates` (hors fragments déjà couverts par le pont) : dresser la liste des écrans qui gardent des couleurs en dur ou des styles en ligne qui s'écartent du thème sombre ; **ne rien corriger dans ce chantier** hors défaut bloquant (texte illisible sur un des cinq écrans types : le corriger dans une tâche courte et commiter à part) ; consigner la liste dans le rapport.
- [ ] **Step 3: Lancer** `RenduSombreTest`, puis la **suite complète par groupes** (une exécution à la fois, lire les journaux) et `ModularityTests` ; tout vert.
- [ ] **Step 4: Vérification visuelle (propriétaire, après déploiement)** : consignée dans le message de fin : choisir « Sombre » dans le menu de compte sur les cinq écrans types ; passer en « Automatique » en changeant le réglage de l'appareil ; vérifier le contraste du texte, des tableaux, des formulaires, des fenêtres et des menus ; vérifier l'absence de clignotement au rechargement ; vérifier l'aperçu à deux volets dans Apparence et le bouton « Réinitialiser ».
- [ ] **Step 5: Commit** : « test: rendu en mode sombre des cinq écrans types ».

---

## Reports de la relecture de la tâche 1 (2026-12-27)

- **Tâche 2** : le style de l'aperçu (`ApparenceController#styleApercu`) émet désormais des variables `--socle-sombre-*` : le volet **clair** ne doit contenir aucune variable `--socle-sombre-*` (elles sont inutiles et trompeuses) ; le volet sombre pose les valeurs des clés `sombre-*` sous les noms `--socle-<clé claire>` ; test à ajouter : `apercu_voletClair_neContientAucuneVariableSombre`.
- **Tâche 5** : (a) la ligne paire des listes **garde** `var(--socle-liste-ligne-paire)` : cette variable est désormais publiée dans les DEUX blocs de `theme.css` (valeur sombre dédiée) ; ne la remplace PAS par un `color-mix` ; seul le survol (`#eef2f7`) devient un `color-mix` de la surface et du texte ; (b) retirer `couleur-surface` de l'exemption provisoire de `ThemeSocleCssTest` (« chaque clé est utilisée dans le CSS ») dès que `socle.css` la consomme.
