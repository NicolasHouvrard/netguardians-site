# Réglage de l'annuaire lldap depuis l'écran d'administration — Plan d'implémentation

> **Pour les agents :** SOUS-COMPÉTENCE OBLIGATOIRE : superpowers:subagent-driven-development. Les étapes utilisent des cases `- [ ]`.

**Objectif :** régler l'adresse, l'identifiant et le mot de passe du compte de service lldap du Maître depuis l'écran d'administration, sans éditer le fichier d'environnement ni redémarrer.

**Architecture :** une table à ligne unique `reglages_lldap` (modèle : `reglages_compte_unique` / `ConfigurationCompteUniqueImpl`), mot de passe chiffré par `ChiffrementSecrets`, base prioritaire sur l'environnement (`app.lldap.*`), compteur de version. `LldapClient` n'est plus un bean figé au démarrage : un bean `AnnuaireLldap` (Maître seulement) le reconstruit quand la version change et répond « indisponible » quand rien n'est configuré. Nouvel écran `/admin/lldap-config` calqué sur `/admin/sso-config`.

**Stack :** Spring Boot 4, Java 25, PostgreSQL 18, Flyway, Thymeleaf, Spring Modulith (module `licence`).

**Spec :** `docs/superpowers/specs/2026-12-31-reglage-lldap-ecran-admin-design.md`

## Contraintes globales

- Dépôt PUBLIC : ni description de faille non corrigée, ni mot de passe, dans commits, commentaires, docs ou tests (valeurs factices obligatoires).
- Le mot de passe ne ressort JAMAIS : ni formulaire, ni réponse HTTP, ni journal, ni message d'exception, ni `toString`, ni flash.
- Messages d'erreur de validation fixes (jamais la valeur saisie).
- Équivalence à conserver : « annuaire non configuré » = « annuaire indisponible » exactement comme aujourd'hui (`CreationCompteService` → `CreationCompteIndisponibleException`/503, `CreationIdentiteInviteeMaitre.assurer` → `false`), sans aucun travail en base avant ce refus.
- Les variables d'environnement `LLDAP_URL`, `LLDAP_SERVICE_USER`, `LLDAP_SERVICE_PASSWORD` restent valables (valeurs par défaut). Un Maître déjà configuré par variables ne doit rien perdre.
- Machine 8 Go : UNE seule commande Maven à la fois. Tests sans tenant préexistant (base neuve en CI) : helpers `support/TenantsDeTest`, `ComptesDeTest.persister`. Tout principal `ROLE_ADMIN` de test doit passer par `ComptesDeTest.persister`.
- Migration : prendre le numéro libre suivant (V42 à la date du plan ; le plan 3 des membres prendra les suivants).
- Commits terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>` ; un agent ne commite que SES fichiers.

## Revue ciblée (cas non couverts par les tâches elles-mêmes)

- Clé de chiffrement changée : valeur illisible → traitée comme « mot de passe absent » (non configuré), avertissement sans valeur.
- Adresse avec identifiants intégrés (`http://u:p@hote`), fragment ou requête : refusée (elle apparaît dans `LldapProperties.toString`).
- Deux enregistrements simultanés : version strictement croissante, le client reconstruit n'est jamais celui d'une version périmée.
- Utilisateur `ROLE_ADMIN` sans ADMIN Serveur sur le Maître : lecture éventuelle, écriture refusée (403), comme `/admin/sso-config`.
- Serveur non Maître : la page n'existe pas (404) ; la table existe mais n'est jamais lue.

## Structure des fichiers

- Créer : migration `V42__reglages_lldap.sql`, `licence/ReglagesLldap.java` (entité), `licence/ReglagesLldapRepository.java`, `licence/ConfigurationLldap.java`, `licence/AnnuaireLldap.java`, `licence/LldapConfigController.java`, `templates/admin/lldap-config.html`.
- Modifier : `licence/LldapClient.java` (plus de `@Component`/`@Conditional`, constructeur direct, `tester()`), `commun/AnnuaireIdentites.java` (méthode `disponible()`), `licence/CreationCompteService.java`, `licence/CreationIdentiteInviteeMaitre.java`, `config/SecurityConfig.java` (CSRF), `licence/package-info.java` (dépendances Modulith si nécessaire), `application.properties.example`, `docs/connexion-authelia.md`.
- Supprimer : `licence/LldapConfigure.java`.

---

### Task 1 : Persistance et service de réglages `ConfigurationLldap`

**Files:**
- Create: `src/main/resources/db/migration/V42__reglages_lldap.sql`, `src/main/java/com/logicielpourtous/site/features/licence/ReglagesLldap.java`, `ReglagesLldapRepository.java`, `ConfigurationLldap.java`
- Test: `src/test/java/com/logicielpourtous/site/features/licence/ConfigurationLldapTest.java`

**Interfaces:**
- Produces (package `licence`, visibilité package sauf mention) :
  - `record Effectif(String url, String utilisateur, String motDePasse)` avec `toString()` neutre (jamais le mot de passe) ;
  - `Optional<Effectif> effectif()` : valeurs résolues (base prime, sinon `app.lldap.url` / `app.lldap.service-user` / `app.lldap.service-password`, sinon absent) ; présent seulement si les trois sont non vides ;
  - `long version()` ; `ReglagesEnBase lireReglagesEnBase()` avec `record ReglagesEnBase(String url, String utilisateur, boolean motDePasseDefini, long version, String modifiePar, Instant modifieA)` ;
  - `void enregistrer(ReglagesModifies m, String auteur)` avec `record ReglagesModifies(String url, String utilisateur, String nouveauMotDePasse)` (`toString()` neutre) ; `void effacerMotDePasse(String auteur)` ;
  - `void invalider()`.

- [ ] **Step 1 : tests rouges** (`ConfigurationLldapTest`, `@SpringBootTest`, valeurs factices) :
  - `baseVide_retombeSurLEnvironnement` : sans ligne en base et avec les trois propriétés `app.lldap.*` renseignées (`@DynamicPropertySource` ou `Environment` surchargé), `effectif()` rend ces valeurs ; sans propriétés, `effectif()` est vide.
  - `laBasePrimeSurLEnvironnement` ; `champVideEnBase_retombeSurLEnvironnement` (chaîne vide enregistrée = efface la valeur en base).
  - `motDePasseChiffreEnBase` : après `enregistrer`, la colonne `service_password` ne contient pas le clair et `effectif()` le rend déchiffré.
  - `motDePasseIllisible_estTraiteCommeAbsent` : colonne remplie d'un texte altéré → `effectif()` vide (ou retombée sur l'environnement), journal sans valeur.
  - `versionCroitAChaqueEcriture` ; `deuxEcrituresSimultanees_versionStrictementCroissante` (2 threads).
  - Validation, messages fixes : `url` non absolue, schéma ni http ni https, sans hôte, avec identifiants intégrés (`http://u:p@h`), avec fragment ou requête, plus de 300 caractères → `IllegalArgumentException` sans la valeur ; identifiant plus de 200 ; mot de passe plus de 500.
  - `toStringsNeFuitentPas` : `Effectif`, `ReglagesModifies`, et le message de chaque exception ne contiennent ni le mot de passe ni l'URL saisis.
- [ ] **Step 2 : lancer** `mvn -Dtest=ConfigurationLldapTest test` : échec de compilation/rouge attendu.
- [ ] **Step 3 : migration `V42`** : table `reglages_lldap` (`id BIGINT PRIMARY KEY CHECK (id = 1)`, `url VARCHAR(300)`, `service_user VARCHAR(200)`, `service_password TEXT`, `version BIGINT NOT NULL DEFAULT 0`, `modifie_par VARCHAR(200)`, `modifie_a TIMESTAMPTZ NOT NULL DEFAULT now()`), idempotente (`IF NOT EXISTS`), même commentaire d'en-tête que `V20__reglages_compte_unique.sql`.
- [ ] **Step 4 : entité, dépôt, service** : copier la structure de `ReglagesCompteUnique`, `ReglagesCompteUniqueRepository` (`creerSiAbsente`, `verrouiller` pessimiste) et `ConfigurationCompteUniqueImpl` (instantané en cache, compteur de génération, invalidation après commit, écriture sous verrou, chiffrement par `ChiffrementSecrets`). Sémantique par champ identique : `null` = inchangé, vide = efface, mot de passe vide ou `null` = inchangé. Validation de l'URL : réutiliser la règle de `LldapClient.validerUrl` (rendue package-private et statique, message fixe sans la valeur) plus refus d'identifiants intégrés, fragment et requête. Le bean est `@Service` et conditionné `@Conditional(SurMaitre.class)`.
- [ ] **Step 5 : relancer** le test : vert. **Step 6 : commit** `feat(lldap): réglages de l'annuaire en base` (fichiers de la tâche seulement).

---

### Task 2 : Client rechargeable `AnnuaireLldap` et équivalence « non configuré = indisponible »

**Files:**
- Create: `licence/AnnuaireLldap.java`
- Modify: `licence/LldapClient.java`, `commun/AnnuaireIdentites.java`, `licence/CreationCompteService.java`, `licence/CreationIdentiteInviteeMaitre.java`
- Delete: `licence/LldapConfigure.java`
- Test: `AnnuaireLldapTest.java` (nouveau) ; adapter `LldapClientTest`, `CreationCompteServiceTest`, `CreationIdentiteInviteeMaitreTest`

**Interfaces:**
- Consumes: `ConfigurationLldap.effectif()`, `ConfigurationLldap.version()` (tâche 1).
- Produces:
  - `AnnuaireIdentites` : ajouter `default boolean disponible() { return true; }`.
  - `AnnuaireLldap` : `@Component @Conditional(SurMaitre.class)`, `@EnableConfigurationProperties(LldapProperties.class)` (délais de connexion et de lecture restent lus de `app.lldap.delai-*`) ; implémente `AnnuaireIdentites` ; `disponible()` vrai seulement si `effectif()` est présent ET que le client se construit ; les trois opérations déléguent au client courant ou lèvent `AnnuaireIndisponibleException` (message fixe « Annuaire non configure ») quand il est indisponible ; reconstruction du client quand `version()` change (jamais à chaque appel) ; une URL invalide à la reconstruction = indisponible, avertissement SANS la valeur, jamais un échec de démarrage.
  - `LldapClient` : constructeur `LldapClient(String url, String utilisateur, String motDePasse, int delaiConnexionMs, int delaiLectureMs)` (l'ancien constructeur sur `LldapProperties` reste pour les tests existants) ; la classe n'est plus un composant.
  - Dans `CreationCompteService` (≈ l.175) et `CreationIdentiteInviteeMaitre.assurer` (≈ l.88) : l'annuaire est considéré absent si `annuaire == null || !annuaire.disponible()`.

- [ ] **Step 1 : tests rouges** :
  - `AnnuaireLldapTest` : non configuré → `disponible()` faux et `chercher/creer/envoyerInvitation` lèvent `AnnuaireIndisponibleException` ; configuré (serveur HTTP local factice comme dans `LldapClientTest`) → délègue ; après changement de version (nouvelle URL), le NOUVEAU serveur reçoit les appels sans redémarrage ; URL invalide → indisponible sans exception de démarrage et sans valeur dans le journal.
  - `CreationCompteServiceTest` / `CreationIdentiteInviteeMaitreTest` : un annuaire dont `disponible()` est faux donne exactement les résultats actuels de « annuaire absent » (503 / `false`), et AUCUNE écriture en base n'a eu lieu (compter les lignes avant/après).
- [ ] **Step 2 : lancer** ces tests : rouge attendu.
- [ ] **Step 3 : implémenter** comme décrit ; retirer `@Component`, `@Conditional` et `@EnableConfigurationProperties` de `LldapClient` (ils passent à `AnnuaireLldap`) ; supprimer `LldapConfigure` et toute référence. Vérifier par `grep -rn "LldapConfigure" src` qu'il n'en reste aucune.
- [ ] **Step 4 : relancer** `mvn -Dtest='AnnuaireLldapTest,LldapClientTest,CreationCompteServiceTest,CreationIdentiteInviteeMaitreTest' test` : vert ; puis `ModularityTests` (le module `licence` ne gagne aucune dépendance interdite).
- [ ] **Step 5 : commit** `feat(lldap): annuaire rechargeable à chaud`.

---

### Task 3 : Test de connexion

**Files:**
- Modify: `licence/LldapClient.java`, `licence/AnnuaireLldap.java`
- Test: `LldapClientTest` (cas ajoutés), `AnnuaireLldapTest`

**Interfaces:**
- Produces : `enum ResultatTest { OK, IDENTIFIANTS_REFUSES, INJOIGNABLE, NON_CONFIGURE }` (package `licence`) ; `LldapClient.tester() : ResultatTest` (obtient un jeton avec les identifiants de service, rien d'autre ; distingue un refus d'authentification (HTTP 4xx de `/auth/simple/login`) d'une panne réseau/délai/réponse inattendue) ; `AnnuaireLldap.tester() : ResultatTest` (sur la configuration ENREGISTRÉE ; `NON_CONFIGURE` si indisponible).

- [ ] **Step 1 : tests rouges** avec le serveur factice : 200 + jeton → `OK` ; 401 → `IDENTIFIANTS_REFUSES` ; connexion refusée/délai → `INJOIGNABLE` ; corps sans jeton → `INJOIGNABLE` ; non configuré → `NON_CONFIGURE` ; aucune valeur sensible (mot de passe, URL, jeton) dans le `toString`/message/journal de aucun de ces cas.
- [ ] **Step 2 : implémenter**, **Step 3 : vert**, **Step 4 : commit** `feat(lldap): test de connexion`.

---

### Task 4 : Écran `/admin/lldap-config`

**Files:**
- Create: `licence/LldapConfigController.java`, `src/main/resources/templates/admin/lldap-config.html`
- Modify: `config/SecurityConfig.java` (ajouter `chemins.matcher("/admin/lldap-config/**")` à la liste CSRF, à côté de `/admin/sso-config/**`), `licence/package-info.java` si `ModularityTests` l'exige (par exemple pour `AdminServeur` du module `role` ; s'il y a un cycle, tester le rôle ADMIN Serveur par les autorités du principal avec la constante déjà exposée par `AdminServeur`)
- Test: `LldapConfigControllerTest.java`

**Interfaces:**
- Consumes : `ConfigurationLldap` (tâche 1), `AnnuaireLldap.tester()` (tâche 3), `AdminServeur.peutEcrireLesReglagesDeConnexion(auth.getAuthorities(), serverRole.getRole())`.
- Produces : `@Controller @Conditional(SurMaitre.class) @RequestMapping("/admin/lldap-config")` : `GET` (page), `POST /reglages` (url, utilisateur, nouveauMotDePasse), `POST /effacer-mot-de-passe`, `POST /tester`. Redirections PRG avec messages flash fixes ; échec de validation → réaffichage de la page avec le message fixe et SANS le mot de passe. Journal d'audit à l'enregistrement : auteur et noms des champs modifiés seulement (jamais une valeur). En-têtes `no-store` sur la page.

- [ ] **Step 1 : tests rouges** (modèle : `SsoReglagesControllerTest`, MockMvc, CSRF) :
  - GET : 200, contient l'URL et l'identifiant enregistrés, indique « mot de passe défini : oui/non », ne contient JAMAIS le mot de passe (clair ou chiffré), en-têtes `no-store`.
  - POST `/reglages` valide : enregistré, redirection, version incrémentée ; champ mot de passe vide = inchangé ; valeur invalide → page avec le message fixe, le mot de passe saisi absent de la réponse.
  - Sans jeton CSRF : 403 (pour les trois POST) ; hors `ROLE_ADMIN` : refus ; `ROLE_ADMIN` sans ADMIN Serveur : écriture refusée (403) ; serveur non Maître : 404.
  - `/effacer-mot-de-passe` efface seulement le mot de passe ; `/tester` : un message par `ResultatTest`, sans détail sensible.
  - Journal : capturer avec `ListAppender` ; ni le mot de passe ni l'URL ne s'y trouvent.
- [ ] **Step 2 : lancer** : rouge. **Step 3 : implémenter** le contrôleur et la vue (champ mot de passe `type=password`, `autocomplete=new-password`, jamais pré-rempli, `th:action` pour le jeton) ; retrouver comment `/admin/sso-config` est atteint (`grep -rn "sso-config" src/main`) et ajouter l'entrée équivalente vers `/admin/lldap-config` pour le Maître.
- [ ] **Step 4 : vert** (`mvn -Dtest=LldapConfigControllerTest test`) puis `ModularityTests` ; **Step 5 : commit** `feat(lldap): écran de réglage de l'annuaire`.

---

### Task 5 : Documentation, exemple de propriétés, passe finale

**Files:**
- Modify: `docs/connexion-authelia.md` (section « Annuaire lldap : création et invitation des identités (Maître) » : réglage par l'écran, variables comme valeurs par défaut, priorité de la base, effacement = retour à l'environnement, compte de service DÉDIÉ au Maître dans `lldap_admin` et distinct de celui d'Authelia, clé de chiffrement changée = ressaisir le mot de passe), `src/main/resources/application.properties.example` (commentaire des lignes `app.lldap.*` : valeurs par défaut, réglables à l'écran)
- Test : suite complète

- [ ] **Step 1 : documentation** ; formulation neutre (dépôt public) ; mentionner que l'administrateur qui règle l'adresse doit être de confiance au même titre que l'accès au fichier d'environnement.
- [ ] **Step 2 : suite complète** : `groupes.sh` (9 groupes) puis `ModularityTests`, une commande Maven à la fois ; tout vert.
- [ ] **Step 3 : commit** `docs: réglage lldap depuis l'écran d'administration`.
