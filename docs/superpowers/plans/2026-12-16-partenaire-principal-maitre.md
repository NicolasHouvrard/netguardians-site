# Partenaire principal fourni par le Maître — plan d'implémentation

> **Pour les agents :** sous-compétence requise : superpowers:subagent-driven-development (recommandé) ou superpowers:executing-plans. Les étapes utilisent des cases `- [ ]`.

**Objectif :** le Maître désigne, par serveur, le SIREN du partenaire principal ; chaque serveur le tire avec sa clé de licence et en déduit sa société principale. Un rôle `ROLE_ADMIN_SERVEUR` protège l'écran de désignation.

**Architecture :** une colonne par serveur sur le Maître, une route `GET /api/licence/partenaire-principal` (modèle `AdministrateursController`), un planificateur serveur (modèle `SynchronisationAdministrateursScheduler`) qui range la valeur dans une table locale à ligne unique, et une résolution dans `PartenaireReferentService.partenaireDefaut()`.

**Pile :** Spring Boot 4, Java 25, Flyway (prochaine migration V25), Thymeleaf, JUnit 5 + MockMvc, PostgreSQL.

**Spec :** `docs/superpowers/specs/2026-12-16-partenaire-principal-maitre-design.md` (autorité).

## Contraintes globales

- Chemins : `J/` = `src/main/java/com/logicielpourtous/site/`, `R/` = `src/main/resources/`, `T/` = `src/test/java/com/logicielpourtous/site/`.
- Protocole existant : le serveur tire, jamais de poussée ; l'appelant est déduit de la clé de licence (principal `Long` = id du `LicenceServeur`), jamais du corps. Toute route `/api/licence/**` non déclarée dans `J/config/SecurityConfig.java` est refusée (`denyAll`, ~l.172).
- Échec fermé : une valeur reçue sans société locale correspondante donne « pas de partenaire principal » (`PartenaireDefautAbsentException`), jamais un repli sur une autre société ; un échec de lecture conserve la dernière valeur ; une valeur `null` du Maître n'efface pas une valeur déjà reçue.
- SIREN : normalisation `NumerosSociete.chiffres(brut)` (J/features/identite/NumerosSociete.java) ; le Maître exige `NumerosSociete.sirenValide` (9 chiffres + Luhn) ; le serveur exige `\d{9}`. Recherche par `SocieteIdentiteRepository.findBySiren` (jamais `RegistreSocietes.trouver`, qui retombe sur la TVA).
- Déploiement : Maître d'abord ; un serveur non à jour ignore la route (404 → journal, valeur inchangée).
- Dépôt PUBLIC : aucun commit, commentaire ou document ne décrit une faiblesse non corrigée. Messages de commit en français, terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
- Une seule commande Maven à la fois (machine 8 Go). Test d'une classe : `bash C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/run-correctif.sh Classe[,Classe]` (~2 min). Suite complète : le même script sans argument, une fois en fin de chantier ; le jar `plugins-clients` doit déjà être construit.
- Ne jamais tuer `java.exe`. Ne jamais ajouter de fichier de `.superpowers` à git.

## Revue : points de vigilance

- Une valeur reçue ne doit jamais donner les droits « admin principal » à une société qui n'a pas la capacité PARTENAIRE ni ce SIREN exact (test : société avec SIREN mais sans capacité → refus ; SIREN absent du registre → refus ; pas de repli sur « l'unique partenaire » quand un SIREN a été reçu).
- Le serveur n'accepte aucun SIREN venant d'ailleurs que de la réponse authentifiée du Maître (pas d'endpoint d'écriture local).
- Le rôle `ROLE_ADMIN_SERVEUR` donne l'écran de fédération sur le Maître et rien sur un serveur non Maître ; un `ROLE_ADMIN` sans ce rôle perd cet écran ; le rôle ne s'accorde pas par un simple `ROLE_ADMIN` (test sur `IntraUserController`).
- Réponse `{ "siren": null }` (jamais 500) quand aucun SIREN n'est désigné ; 403 pour un serveur révoqué ou inconnu.
- La lecture à chaque appel de `partenaireDefaut()` ne doit pas casser `FicheAcces` ni les rattachements existants quand aucun SIREN n'a été reçu (comportement v1.39.1 conservé).
- Migration idempotente (`IF NOT EXISTS`, `ON CONFLICT DO NOTHING`) ; le rôle est posé dans `users_roles` ET `appartenances_roles`.

---

### Task 1: migration V25, rôle ADMIN_SERVEUR et entités

**Files:**
- Create: `R/db/migration/V25__partenaire_principal_et_admin_serveur.sql`
- Create: `J/features/licence/ReglageServeur.java`, `J/features/licence/ReglageServeurRepository.java`
- Modify: `J/features/licence/LicenceServeur.java` (champs après `urlPublique`), `J/config/DataInitializer.java` (semence du rôle)
- Test: `T/features/licence/MigrationPartenairePrincipalTest.java`

**Interfaces:**
- Produit : `LicenceServeur.getPartenairePrincipalSiren()/setPartenairePrincipalSiren(String)` et `getPartenairePrincipalLuA()/setPartenairePrincipalLuA(java.time.Instant)` (Lombok, colonnes `partenaire_principal_siren VARCHAR(9)` nullable, `partenaire_principal_lu_a TIMESTAMPTZ` nullable) ; entité `ReglageServeur` (table `reglages_serveur`, `id` = 1 fixe, `partenairePrincipalSiren` `VARCHAR(9)` nullable, `recuA` `Instant` non nul) ; `ReglageServeurRepository extends JpaRepository<ReglageServeur, Long>` ; rôle `roles(name='ROLE_ADMIN_SERVEUR', label='ADMIN Serveur', type='ESN')`.

- [ ] **Step 1 : test qui échoue** `MigrationPartenairePrincipalTest` (`@SpringBootTest @Transactional`, `JdbcTemplate`) : `leRoleAdminServeurExisteDeType Esn` (une ligne `roles` ; `type = 'ESN'`) ; `lesAdminsActifsNonSsoRecoiventLeRole` (insère via les entités un `User` actif avec `ROLE_ADMIN` et `sso_seulement = FALSE`, relance l'instruction d'attribution de la migration extraite en méthode utilitaire de test ou rejoue le SQL, puis vérifie `users_roles` ET `appartenances_roles` ; un admin `sso_seulement = TRUE` ne reçoit rien ; l'attribution est idempotente) ; `laTableReglagesServeurRefuseUneSecondeLigne` (insert `id = 2` → violation de contrainte).
- [ ] **Step 2 : constater l'échec** (script de test, classe `MigrationPartenairePrincipalTest`) : échec de compilation ou de schéma.
- [ ] **Step 3 : écrire `V25__...sql`** sur le modèle de V19/V20 : `ALTER TABLE licence_serveurs ADD COLUMN IF NOT EXISTS partenaire_principal_siren VARCHAR(9)` et `partenaire_principal_lu_a TIMESTAMPTZ` ; `CREATE TABLE IF NOT EXISTS reglages_serveur (id BIGINT PRIMARY KEY CHECK (id = 1), partenaire_principal_siren VARCHAR(9), recu_a TIMESTAMPTZ NOT NULL DEFAULT now())` ; `INSERT INTO roles (name, label, type) VALUES ('ROLE_ADMIN_SERVEUR','ADMIN Serveur','ESN') ON CONFLICT (name) DO NOTHING` ; attribution du rôle à tout compte `users` actif ayant `ROLE_ADMIN` et `sso_seulement = FALSE` dans `users_roles`, et dans `appartenances_roles` pour chaque appartenance qui porte déjà `ROLE_ADMIN` (`ON CONFLICT DO NOTHING`). Commentaire d'en-tête en français sans accents. Ajouter les champs à `LicenceServeur` (modèle `oidcClientId`, l.115-122), l'entité et le dépôt, et la semence `seedRole(repo, "ROLE_ADMIN_SERVEUR", "ADMIN Serveur", "ESN")` dans `DataInitializer`.
- [ ] **Step 4 : test passe** (même commande) ; vérifier aussi `ModularityTests`.
- [ ] **Step 5 : commit** — « feat: migration du partenaire principal par serveur et du role ADMIN Serveur ».

---

### Task 2: le rôle ADMIN_SERVEUR protège l'écran de fédération

**Files:**
- Modify: `J/config/SecurityConfig.java` (règle avant `/intra/**` → ADMIN, ~l.409), `J/features/licence/FederationAdminController.java` (l.29), `J/features/user/IntraUserController.java` (`list` l.77-123, `resolveRoles` l.299-309), gabarit `R/templates/intra/users/list.html` si la liste des rôles ESN le filtre
- Test: `T/features/licence/FederationAdminControllerTest.java` (adapter), `T/features/user/IntraUserControllerAdminServeurTest.java` (créer)

**Interfaces:**
- Consomme : rôle `ROLE_ADMIN_SERVEUR` (Task 1).
- Produit : `/intra/licence/federation/**` exige `hasRole('ADMIN_SERVEUR')` (et `requireMaster()` inchangé) ; `resolveRoles` n'accorde `ROLE_ADMIN_SERVEUR` qu'à un appelant qui le détient lui-même et seulement si `ServerRoleProperties` = MASTER.

- [ ] **Step 1 : tests qui échouent** : dans `FederationAdminControllerTest` : `unAdminSansRoleAdminServeurEstRefuse403` (principal `ADMIN`), `unAdminServeurAccedeALaPage200` (principal `ADMIN_SERVEUR` avec `ROLE_ADMIN` aussi), ancien cas non Maître toujours 404 ; dans `IntraUserControllerAdminServeurTest` : `unAdminSansLeRoleNePeutPasLAccorder` (POST `/{id}/roles` avec l'id du rôle → rôle absent après), `lAdminServeurPeutLAccorderSurLeMaitre`, `surUnServeurNonMaitreLeRoleNEstPasOffertNiAccorde` (`@Nested @TestPropertySource(properties = "app.role=partner")`).
- [ ] **Step 2 : constater l'échec.**
- [ ] **Step 3 : implémenter** : règle `.requestMatchers("/intra/licence/federation/**").hasRole("ADMIN_SERVEUR")` insérée AVANT `.requestMatchers("/intra/**").hasRole("ADMIN")` ; `@PreAuthorize("hasRole('ADMIN_SERVEUR')")` sur `FederationAdminController` ; dans `IntraUserController` : retirer `ROLE_ADMIN_SERVEUR` de `esnRoles` sauf pour un détenteur sur MASTER, et le refuser dans `resolveRoles` selon la même règle (garde existante pour `ROLE_ADMIN` conservée). `updateRoles` remplace tout l'ensemble : ne pas faire perdre `ROLE_ADMIN_SERVEUR` à un compte qui l'a quand l'appelant ne l'a pas (le conserver tel quel).
- [ ] **Step 4 : tests passent** + `FederationAdminControllerTest`, `IntraUserControllerAdminServeurTest`, `ModularityTests`.
- [ ] **Step 5 : commit** — « feat: l'ecran de federation est reserve au role ADMIN Serveur ».

---

### Task 3: désignation du partenaire principal sur l'écran de fédération

**Files:**
- Modify: `J/features/licence/FederationAdminController.java` (nouveau handler + attributs de page), `R/templates/feature/licence/federation.html` (colonne l.66 et cellule modèle l.82-89)
- Create: `J/features/licence/PartenairePrincipalMaitreService.java`
- Test: `T/features/licence/FederationAdminControllerTest.java` (compléter), `T/features/licence/PartenairePrincipalMaitreServiceTest.java`

**Interfaces:**
- Consomme : `LicenceServeur.partenairePrincipalSiren` (Task 1), `NumerosSociete.chiffres/sirenValide`.
- Produit : `@PostMapping("/serveurs/{id}/partenaire-principal") String definirPartenairePrincipal(@PathVariable Long id, @RequestParam(required = false) String siren, RedirectAttributes ra)` (même squelette que `definirOidcClientId` l.95-121) ; `PartenairePrincipalMaitreService` : `void definir(Long serveurId, String sirenBrut, String auteur)` (valide, normalise, `null` ou vide = effacer, `IllegalArgumentException("SIREN invalide.")` sinon, `log.info("Partenaire principal : auteur={} serveur={} ancien={} nouveau={}")`) et `List<PartenaireConnu> partenairesConnus()` (`record PartenaireConnu(String siren, String libelle)` : sociétés du registre avec capacité PARTENAIRE et SIREN non nul ; libellé = nom du tenant propriétaire s'il y en a un, sinon le SIREN).

- [ ] **Step 1 : tests qui échouent** : `definirEnregistreLeSirenNormalise` (« 732 829 320 » → `732829320`), `unSirenInvalideEstRefuseEtRienNEstEcrit`, `videEfface`, `serveurInconnu404Ou message d'erreur`, `lEcranAfficheLeSirenEtLaDateDeDerniereLecture`, `surUnServeurNonMaitre404`, `parametrageNeFonctionneQuAvecLeRoleAdminServeur`, `partenairesConnusExclutSansCapaciteOuSansSiren`.
- [ ] **Step 2 : constater l'échec.**
- [ ] **Step 3 : implémenter** service, handler (appelle `requireMaster()` en premier, `authentication.getName()` comme auteur), colonne « Partenaire principal (SIREN) » avec liste de choix issue de `partenairesConnus()` plus saisie libre contrôlée et affichage de `partenairePrincipalLuA`.
- [ ] **Step 4 : tests passent** (+ `FederationAdminControllerTest`).
- [ ] **Step 5 : commit** — « feat: designation du partenaire principal de chaque serveur ».

---

### Task 4: route du Maître `GET /api/licence/partenaire-principal`

**Files:**
- Create: `J/features/licence/PartenairePrincipalController.java`
- Modify: `J/config/SecurityConfig.java` (avant le `denyAll`, ~l.172)
- Test: `T/features/licence/PartenairePrincipalControllerTest.java`

**Interfaces:**
- Consomme : `LicenceServeur.partenairePrincipalSiren`, `partenairePrincipalLuA` (Task 1).
- Produit : `ResponseEntity<Map<String,Object>> partenairePrincipal()` ; corps `{ "siren": "732829320" }` ou `{ "siren": null }` (utiliser `java.util.Collections.singletonMap`, pas `Map.of`) ; `Cache-Control: no-store` ; met à jour `partenairePrincipalLuA` du serveur appelant.

- [ ] **Step 1 : tests qui échouent** (modèle `AdministrateursControllerTest`, `@SpringBootTest @AutoConfigureMockMvc @Transactional`, principal `Long` via `authentication(...)`) : `renvoieLeSirenDuServeurAppelant`, `renvoieNullQuandRienNEstDesigne`, `enregistreLaDateDeLecture`, `unServeurNeVoitPasLeSirenDUnAutre` (deux serveurs, deux SIREN), `serveurRevoque403`, `serveurInconnu403`, `sansAuthentification401`, `reponseSansCache` (`Cache-Control` contient `no-store`).
- [ ] **Step 2 : constater l'échec.**
- [ ] **Step 3 : implémenter** sur le modèle `AdministrateursController` (principal `Long`, statut ACTIF exigé, `CacheControl.noStore()`), `@Transactional` pour la date de lecture ; règle `.requestMatchers(HttpMethod.GET, "/api/licence/partenaire-principal").hasRole(LicenceApiKeyAuthFilter.ROLE)` avant le `denyAll`.
- [ ] **Step 4 : tests passent** (+ tests existants de sécurité de l'API licence, cherche `SecurityConfig*Licence*Test`).
- [ ] **Step 5 : commit** — « feat: route du partenaire principal fournie aux serveurs ».

---

### Task 5: lecture côté serveur (client, service, planificateur)

**Files:**
- Modify: `J/features/licence/LicenceClient.java` (constante de chemin l.53-58, record, méthode)
- Create: `J/features/licence/SynchronisationPartenairePrincipal.java`, `J/features/licence/SynchronisationPartenairePrincipalScheduler.java`
- Test: `T/features/licence/LicenceClientPartenairePrincipalTest.java`, `T/features/licence/SynchronisationPartenairePrincipalTest.java`, `T/features/licence/SynchronisationPartenairePrincipalSchedulerTest.java`

**Interfaces:**
- Consomme : `ReglageServeur`/`ReglageServeurRepository` (Task 1), route Task 4.
- Produit : `LicenceClient.lirePartenairePrincipal() : Optional<PartenairePrincipalLu>` avec `public record PartenairePrincipalLu(String siren)` (clé `siren` obligatoire, valeur texte ou `null`, jamais d'exception) ; `SynchronisationPartenairePrincipal.synchroniser() : void` (`@Service @ConditionalOnProperty("app.licence.master-url")`, verrou `ReentrantLock` comme `SynchronisationAdministrateurs`) ; scheduler `@Conditional(SurServeurNonMaitre.class)`, `INTERVALLE_MS = 10 * 60 * 1000L`, `DELAI_INITIAL_MS = 20_000L`.
- Règles : lecture indisponible (vide) → aucun changement ; SIREN reçu `null` → aucun changement ; SIREN reçu non valide (`\d{9}` après normalisation) → ignoré avec avertissement ; SIREN reçu différent du stocké → mise à jour de la ligne `id = 1` (`recuA = now`) et `log.info("Partenaire principal du serveur : ancien={} nouveau={}")` ; identique → rien.

- [ ] **Step 1 : tests qui échouent** : client (modèle `LicenceClientAdministrateursTest`, vrai `HttpServer` local) : `litLeSiren`, `litNull`, `statutsEnEchecDonnentVide` (204/401/403/404/500/503), `contenuInvalideDonneVide` (pas d'objet, `siren` absent, `siren` nombre) ; service : `premiereValeurEstEnregistree`, `uneValeurNulleNEffacePas`, `unEchecDeLectureConserve`, `unSirenInvalideEstIgnore`, `unChangementMetAJourEtJournalise` ; scheduler (modèle `ApplicationContextRunner`) : présent hors Maître avec `app.licence.master-url` + `app.role=CLIENT`, absent sur Maître/vide, exception avalée, `@Scheduled(fixedDelay = INTERVALLE_MS, initialDelay entre 1 et 60000)`.
- [ ] **Step 2 : constater l'échec.**
- [ ] **Step 3 : implémenter** en imitant `lireAdministrateurs` (l.198-220) et `SynchronisationAdministrateurs` ; la ligne unique se lit/écrit via `ReglageServeurRepository` (`findById(1L)`, création si absente).
- [ ] **Step 4 : tests passent** (+ `ModularityTests`).
- [ ] **Step 5 : commit** — « feat: les serveurs tirent leur partenaire principal aupres du Maitre ».

---

### Task 6: résolution du partenaire principal et avertissements

**Files:**
- Modify: `J/features/clients/PartenaireReferentService.java` (constructeur, `partenaireDefaut()`), `J/features/licence/GestionServeursController.java` (l.92-98), `R/templates/feature/licence/serveurs.html` (après l.20)
- Modify (constructeur) : `T/features/clients/PartenaireReferentServiceTest.java:35`, `T/features/clients/FicheAccesTest.java:270`, `T/features/clients/ChangementPartenaireServiceTest.java:50`, `T/features/licence/GestionServeursControllerTest.java`
- Test: `T/features/clients/PartenaireReferentServicePrincipalTest.java`

**Interfaces:**
- Consomme : `ReglageServeurRepository` (Task 1), `SocieteIdentiteRepository.findBySiren`, `CapaciteSocieteRepository.existsBySocieteIdAndCapacite`.
- Produit : constructeur `PartenaireReferentService(LienClientRepository liens, CapaciteSocieteRepository capacites, SocieteIdentiteRepository registre, ReglageServeurRepository reglages, @Value("${app.clients.partenaire-defaut-societe-id:}") String partenaireDefautConfigure)` ; `Long partenaireDefaut()` résout dans l'ordre : (1) réglage local présent (comportement inchangé, y compris l'erreur s'il est invalide) ; (2) si `reglages` porte un SIREN : la société du registre (`findBySiren`) qui a la capacité PARTENAIRE, sinon `PartenaireDefautAbsentException` (message : SIREN attendu), sans repli ; (3) sinon le repli « unique partenaire » (v1.39.1). Nouvelle méthode `Optional<String> sirenAttenduNonResolu()` : le SIREN reçu quand l'étape (2) échoue, vide sinon (utilisée par l'écran des serveurs).

- [ ] **Step 1 : tests qui échouent** (`PartenaireReferentServicePrincipalTest`, `@SpringBootTest @Transactional` + `JdbcTemplate`) : `leSirenRecuDesigneLaSocieteAvecCapacitePartenaire`, `unSirenSansSocieteLocaleLeveUneExceptionSansRepli` (même s'il n'y a qu'un seul partenaire), `unSirenSurUneSocieteSansCapacitePartenaireLeveUneException`, `leReglageLocalEstPrioritaire`, `sansSirenRecuLeRepliUniquePartenaireSubsiste`, `sirenAttenduNonResolu` (présent seulement quand non résolu) ; écran des serveurs : `l'avertissement s'affiche quand le SIREN reçu n'est pas résolu` et `n'apparaît pas sinon` ; `FicheAccesTest` : un admin dont la société est celle désignée par le SIREN reçu est admin principal (avec un vrai `PartenaireReferentService` ou mock cohérent).
- [ ] **Step 2 : constater l'échec.**
- [ ] **Step 3 : implémenter** ; mettre à jour les 4 appelants de test ; `FicheAcces` n'est pas modifié (il attrape déjà `PartenaireDefautAbsentException`) ; dans `GestionServeursController.serveurs` ajouter l'attribut `partenairePrincipalNonResolu` (valeur de `sirenAttenduNonResolu()`) et dans `serveurs.html` : `<div th:if="${partenairePrincipalNonResolu != null}" class="alert alert-warning">Partenaire principal non résolu (SIREN attendu : <span th:text="..."></span>).</div>`.
- [ ] **Step 4 : tests passent** ; puis **suite complète** (script sans argument), attendu : `BUILD SUCCESS`, 0 échec, `ModularityTests` vert ; noter le décompte.
- [ ] **Step 5 : commit** — « feat: le serveur deduit son partenaire principal du SIREN fourni par le Maitre ».
