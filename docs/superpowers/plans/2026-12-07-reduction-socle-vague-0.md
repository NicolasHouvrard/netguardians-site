# Réduction du site — vague 0 « couper le socle » : plan d'implémentation

> **Pour les agents :** sous-compétence REQUISE : superpowers:subagent-driven-development (recommandé) ou
> superpowers:executing-plans, tâche par tâche. Les étapes utilisent des cases à cocher (`- [ ]`).

**But :** après cette vague, plus aucun paquet du socle n'importe un paquet candidat (ni ne le référence en JPA, en SQL de
démarrage ou par un lien de gabarit), sans qu'aucun paquet candidat ne soit supprimé : le site compile, démarre et passe
tous ses tests après chaque tâche.

**Architecture :** on supprime d'abord les consommateurs du socle qui disparaissent par décision (intranet Angular,
tableaux de bord, CMS `site`, menu `AdminModule`), puis on coupe les arêtes restantes en déplaçant le code métier vers le
paquet candidat qui partira avec lui (`mail` → `request`, `ApiType` → `customers` provisoirement) ou en déplaçant le code
du socle hors du candidat (`sync` → `licence`). `ModularityTests` verrouille chaque coupure : chaque paquet du socle coupé
reçoit un `package-info.java` avec ses dépendances exactes et entre dans la liste vérifiée.

**Pile :** Spring Boot 3 / Java, Spring Modulith (`ModularityTests`), Thymeleaf + HTMX, Flyway (`ddl-auto=validate`),
PostgreSQL, JUnit 5 + MockMvc.

**Conception (autorité) :** `docs/superpowers/specs/2026-12-07-reduction-socle-design.md` (section « Décisions »).
Aide (non autoritaire, erreurs corrigées ci-dessous) : carte d'analyse du 2026-12-07, sections 2 et 4.

## Contraintes globales

- Branche `reduction-socle` uniquement. Ne pas changer de branche. **L'implémenteur ne pousse jamais** : le contrôleur
  pousse ; la CI GitHub (`.github/workflows/tests.yml`, suite complète ≈ 5 min) tourne sur chaque poussée de branche et
  doit être verte en fin de vague.
- Aucun paquet candidat n'est supprimé dans cette vague (seulement retouché quand une coupure l'exige). Paquets du socle
  supprimés par décision : `dashboard`, `site`, `module`, le contenu métier de `intra`, `api/angular` (sauf l'authentification).
- Aucune migration Flyway versionnée n'est créée ni modifiée (la V24 est la vague 4). Les tables restent dans toutes les
  bases ; seul `beforeEachMigrate.sql` (callback non versionné) peut être modifié.
- `ddl-auto=validate` : une entité supprimée ne gêne pas (table en trop tolérée) ; une entité déplacée garde son
  `@Table` et ses colonnes à l'identique.
- Contrat réseau entre serveurs inchangé : URL `POST /api/sync/enroll`, en-tête `X-Sync-Api-Key`, rôle `SYNC_SECONDARY`,
  table `secondary_servers` (des serveurs déployés en v1.2x appellent ces routes).
- Machine de 8 Go : une seule commande Maven à la fois. Tests un par classe :
  `bash C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/run.sh <Classe>`
  (≤ 4 classes par tâche + `ModularityTests`, qui compile aussi tout le code de test). **Piège** : `run.sh` exécute
  `git checkout -- src/main/resources/static/app` ; à partir de la tâche 2 ce dossier est supprimé : committer la
  suppression avant tout `run.sh`, sinon les fichiers reviennent (le contrôleur retire ensuite cette ligne du script).
- Dépôt public : aucun secret. Messages de commit en français, préfixe `refactor:`/`test:`/`chore:`.
- Tests supprimés : **liste fermée** (tâches 2 et 6). Tout autre test rouge se corrige, il ne se supprime pas.
- Outil commun « liens morts » (tâche 11 et fin des tâches 8 à 10) — doit ne rien renvoyer hors exceptions listées :
  ```bash
  P='/intra/(tickets|accounting|invoices|orders|shop|products|suppliers|supplier-invoices|sync|interventions|marketplace|appointments|booking|esns|prospects|quotes|pipeline|commercial|social|campaigns|blog|subscriptions|devices|payment|vat-rates|integrations|stock|dashboard|widgets|customers/config|admin/reset|licence/conflits)|/espace/(tickets|orders|subscriptions|invoices|devices|config|dashboard|parc|requests|billing|sites)|/admin/(console|settings/modules|ninja|subscription|request-manager)|/boutique|"/app/?"|/public/demande'
  grep -rlE "$P" src/main/resources/templates | grep -vE "templates/(intra/(accounting|tickets|products|orders|shop|suppliers|supplier-invoices|sync|interventions|marketplace|appointments|booking|esns|prospects|quotes|pipeline|commercial|social|campaigns|blog|chat|subscriptions|devices|invoices|payment|vat-rates|integrations|stock)|boutique|feature/(requests|manager|subscription|ninja|customers/subscriptions)|espace/(chat|config)|public/(booking|demande|chat|blog))"
  ```
  Exceptions admises jusqu'à la vague 1 : le widget de discussion de `layout.html` et le bac de discussion de
  `intra-layout.html` (`/chat/…`, `/intra/chat/…`), qui partent avec `chat` et `WebSocketConfig`.

## Review Focus

1. **Base déployée (Maître NAS, VPS) :** toutes les tables candidates et les lignes `admin_modules`/`intra_widgets`
   existent encore ; aucun code de démarrage ne doit plus y écrire, et ceux qui restent (`beforeEachMigrate.sql`,
   `DataInitializer`) doivent tolérer leur absence future (V24) → test `DemarrageTablesMetierAbsentesTest` (tâche 1) +
   démarrage sur copie d'une base déployée (tâche 11).
2. **Base neuve de la CI :** V1..V23 + callback + `sync-id-backfill-migration.sql` doivent toujours produire un schéma
   que `validate` accepte ; une entité déplacée de paquet (`MailMessage`, `SecondaryServer`) ne change ni de table ni de
   colonnes → tout `@SpringBootTest` de chaque tâche le vérifie ; ne PAS retirer `sync-id-backfill-migration.sql` (voir tâche 1).
3. **Gabarits et liens morts :** une expression Thymeleaf sur une propriété supprimée (`customer.requests`,
   `team.requestTypes`, `espaceSections`, `intraDashboards`, `currentUri`) casse l'écran au rendu, pas à la compilation
   → tests d'écrans `TeamEcransTest`, `FicheClientEcransTest`, `AccueilRedirectionsTest`, `PagesPubliquesTest` + grep
   « liens morts ».
4. **Droits :** la disparition de `ModuleSecurityInterceptor` (rôles portés par `admin_modules`) ne doit ni ouvrir un écran
   d'administration à un rôle ESN ni fermer un écran du socle à son rôle actuel → `SocleDroitsIntraTest` (tâche 10).
5. **Fédération et connexion par jeton :** l'enrôlement client → partenaire (`/api/sync/enroll`, clé `X-Sync-Api-Key`),
   la découverte des serveurs et `/api/auth/login` (JWT) fonctionnent comme avant malgré les déplacements de paquets →
   `EnrollmentControllerTest`, `LicenceApiKeyAuthFilterTest`, `AuthApiAppartenanceTest` (tâches 2 et 6).

---

### Tâche 1 : scripts de démarrage tolérants et `DataInitializer` sans candidat (hors menu)

**Fichiers :**
- Modifier : `src/main/resources/db/migration/beforeEachMigrate.sql:166-176`
- Modifier : `src/main/java/com/logicielpourtous/site/config/DataInitializer.java` (lignes 3, 4, 9-10, 26, 90-103, 105-110, 545-555)
- Créer : `src/main/java/com/logicielpourtous/site/features/vatrate/VatRateInitializer.java`
- Créer : `src/test/java/com/logicielpourtous/site/config/DemarrageTablesMetierAbsentesTest.java`

**Interfaces :**
- Produit : `@Configuration public class VatRateInitializer { @Bean CommandLineRunner initVatRates(VatRateRepository repo) }`
  — les 6 taux exacts de `DataInitializer:105-110` (nom, taux, zone `Customer.FiscalZone`, défaut), même idempotence
  (`existsByName`). Il partira avec `vatrate` en vague 3.
- Le bean `initDatabase` garde son nom (`DataInitializerComptesTest` l'injecte par `@Qualifier("initDatabase")`).

- [ ] **Étape 1 : écrire le test qui échoue** — `DemarrageTablesMetierAbsentesTest` (`@SpringBootTest @Transactional`,
  `JdbcTemplate`, `@Qualifier("initDatabase") CommandLineRunner`) :
  - `beforeEachMigrate_sans_table_requests_ne_plante_pas` : `ALTER TABLE public.requests RENAME TO requests_test_absente`,
    puis `jdbc.execute(<contenu de classpath:db/migration/beforeEachMigrate.sql>)` sans exception, puis
    `to_regclass('public.requests')` est `null`.
  - `initialisation_sans_tables_candidates_ne_plante_pas` : renommer `interventions`, `shop_orders`,
    `social_network_configs`, `social_post_targets`, `payment_configs`, `vat_rates` (suffixe `_test_absente`), puis
    `initDatabase.run()` sans exception.
  - `taux_de_tva_toujours_semes` : `SELECT count(*) FROM vat_rates WHERE name = 'Taux normal'` = 1.
  Le renommage est annulé avec la transaction du test.
- [ ] **Étape 2 : lancer, constater l'échec** — `run.sh DemarrageTablesMetierAbsentesTest` : les deux premiers tests
  échouent (`relation "requests" does not exist`, puis `relation "interventions" does not exist`).
- [ ] **Étape 3 : corriger**
  - `beforeEachMigrate.sql` : les deux blocs `ALTER TABLE public.requests ADD COLUMN …` ne s'exécutent que si
    `to_regclass('public.requests') IS NOT NULL` (garde englobante unique).
  - `DataInitializer` : retirer `import …accounting.*;` (inutilisé) ; préfixer chaque `ALTER TABLE` des lignes 90-103 par
    `ALTER TABLE IF EXISTS` (garder la ligne `page_blocks`, table du socle) ; ajouter en commentaire au-dessus de chaque
    groupe le paquet qui l'emportera (intervention, shop, social, payment) ; déplacer `seedVatRate` et ses 6 appels
    dans `VatRateInitializer` ; retirer `VatRateRepository` des paramètres de `initDatabase`. Ne PAS toucher aux seeds
    `AdminModule` ni à la déduplication `admin_modules` (tâche 10).
  - **Ne pas modifier `sync-id-backfill-migration.sql` ni `spring.sql.init.schema-locations`** : V1 ne crée ni
    `requests.sync_id`, ni `requests.version`, ni `comments.sync_id` ; ce script les ajoute sur une base neuve et
    `request` en a besoin jusqu'à sa suppression (vague 3, avec `RequestSyncIdBackfillMigrationTest`). Il sera retiré
    de `schema-locations` en vague 3, donc avant la V24.
- [ ] **Étape 4 : vérifier** — `run.sh DemarrageTablesMetierAbsentesTest`, `run.sh DataInitializerComptesTest`,
  `run.sh FlywayMigrationTest`, `run.sh ModularityTests` : tous verts.
- [ ] **Étape 5 : commit** — `refactor: scripts de demarrage tolerants a l'absence des tables metier`.

---

### Tâche 2 : suppression de l'intranet Angular et des API mobiles métier

**Fichiers :**
- Supprimer : `frontend/` (142 fichiers suivis), `src/main/resources/static/app/` (62 fichiers suivis)
- Supprimer : `features/api/angular/*` **sauf** `AuthApiController`, `GoogleAuthService`, `SessionBridgeController`
- Déplacer (paquet `com.logicielpourtous.site.features.api.auth`) : ces trois classes, inchangées hors `package`/imports
- Supprimer : `features/api/mobile/MobileInterventionController.java` et `mobile/dto/{CloseInterventionRequest,InterventionDetailDto,InterventionImageDto,InterventionSummaryDto,StatusUpdateRequest}.java`
  (garder `MobileAuthController`, `LoginRequest`, `LoginResponse` : connexion, pas métier)
- Modifier : `pom.xml:292-325` (bloc `frontend-maven-plugin` supprimé)
- Modifier : `features/pages/PublicPageController.java:27-32` (redirection `/app` supprimée)
- Modifier : `config/SecurityConfig.java:182-212` (chaîne JWT) et `:369` (`/app` permitAll supprimé)
- Modifier : `templates/header/public.html:7`, `templates/header/connected.html:18` (liens `/app/` supprimés)
- Modifier : `.github/workflows/tests.yml:66` (retirer `-Dskip.installnodenpm=true -Dskip.npm=true` et le commentaire
  ligne 65), `.github/workflows/publier-image.yml:36-37` (commentaire Angular retiré)
- Tests — supprimer : `api/angular/ContactAccountEsnRolesTest` (son point d'accès disparaît) ;
  déplacer vers `src/test/java/.../features/api/auth/` et adapter : `AuthApiAppartenanceTest`,
  `AdministrateursFederesJetonsTest` ; adapter : `config/SecurityPlateformeTest`

**Interfaces :**
- Produit : `features.api.auth.{AuthApiController, GoogleAuthService, SessionBridgeController}` — mêmes routes
  (`/api/auth/login|google|societe|logout|me|providers`, `/auth/session-token`).
- Chaîne `@Order(1)` (garder le nom du bean `angularApiFilterChain`) : `securityMatcher("/api/auth/**",
  "/api/plateforme/**", "/api/plugins/**", "/api/navigation/**")` ; retirer les règles `/api/intra/admin/**`,
  `/api/intra/**`, `/api/espace/**` et la mention dans le commentaire de section. La chaîne mobile `@Order(2)` reste.
- Hors périmètre (vague 4) : cookie `_intra_jwt`, branche `oauth_origin=angular` et `app.angular.login-redirect` de
  `CustomTenantSuccessHandler`/`ChoixSocieteController` (comportement de connexion du socle, couvert par des tests).

- [ ] **Étape 1 : adapter les tests**
  - Sonde « jeton ADMIN accepté » : remplacer `get("/api/intra/admin/roles")` attendu `isOk()` par
    `get("/api/plateforme/sonde")` attendu `isNotFound()` (autorisation ADMIN franchie, aucune route : plateforme
    inactive dans ces tests ; commentaire à l'appui).
  - Sonde « refusé » : `get("/api/intra/admin/roles")` → `get("/api/plateforme/sonde")` (statut 401 ou 403 via `refuse`,
    ou `isForbidden()` là où le test l'exigeait).
  - Supprimer les lignes `refuse(get("/api/intra/admin/stats"))` et `refuse(get("/api/espace/factures"))` (routes
    disparues, hors chaîne JWT : 302 vers `/login`). Garder `refuse(get("/api/v1/mobile/interventions"))` : la chaîne
    mobile refuse avant la recherche de contrôleur.
  - `SecurityPlateformeTest.routes_existantes_sans_jeton_gardent_leur_statut` : ne garder que `/api/auth/me` → 403.
- [ ] **Étape 2 : supprimer et déplacer** les fichiers listés ; corriger les imports.
- [ ] **Étape 3 : vérifier l'absence de reste** — `grep -rn "api\.angular\|api/intra\|api/espace\|frontend/intra\|static/app" src pom.xml .github`
  ne renvoie que des commentaires de tests `@Disabled` (`EndToEnd*Test`) ; les signaler, ne pas les modifier.
- [ ] **Étape 4 : committer la suppression** (avant tout `run.sh`, voir Contraintes) puis vérifier :
  `run.sh AuthApiAppartenanceTest`, `run.sh AdministrateursFederesJetonsTest`, `run.sh SecurityPlateformeTest`,
  `run.sh ComptesSansDroitFiltreTest`, `run.sh ModularityTests` : verts. `mvnw -o -q -DskipTests package` produit le JAR
  sans Node.
- [ ] **Étape 5 : commit** — `refactor: suppression de l'intranet Angular et des API mobiles metier`.

---

### Tâche 3 : `team` sans types de demandes

**Fichiers :**
- Modifier : `features/team/Team.java:3,34,44-45`, `TeamController.java:3,41,54,99-102`, `TeamRepository.java:3,12`
- Modifier : `templates/intra/teams/form.html:69-75`, `templates/intra/teams/list.html:51-53`
- Modifier (candidat, retouche jetable) : `features/request/TicketController.java:204` → `teamRepository.findAll()`
- Créer : `features/team/package-info.java` ; modifier `src/test/.../ModularityTests.java` (ajouter `"team"`)
- Créer : `src/test/java/.../features/team/TeamEcransTest.java`

**Interfaces :**
- Supprimé : `Team.getRequestTypes()/setRequestTypes()`, `TeamRepository.findByRequestTypesContaining(RequestType)`.
- `team/package-info.java` : `@ApplicationModule(allowedDependencies = {"user"})`.
- La table `team_request_types` reste (supprimée par la V24).

- [ ] **Étape 1 : test qui échoue** — `TeamEcransTest` (`@SpringBootTest @AutoConfigureMockMvc @Transactional`, admin) :
  `liste_des_equipes_s_affiche` (GET `/intra/teams` → 200, corps sans `requestTypes`), `formulaire_s_affiche`
  (GET `/intra/teams/new` → 200), `creation_sans_type_de_demande` (POST de création avec un nom → redirection, équipe
  présente). Ajouter `"team"` à `MODULES_VERIFIES` : `ModularityTests` échoue (pas de `package-info`, dépendance `request`).
- [ ] **Étape 2 : lancer** `run.sh ModularityTests` : FAIL attendu.
- [ ] **Étape 3 : couper** — retirer le champ, ses accesseurs, la méthode du dépôt, le paramètre et l'attribut de modèle
  `requestTypes` du contrôleur, les blocs des deux gabarits ; `TicketController:204` propose toutes les équipes.
- [ ] **Étape 4 : vérifier** — `run.sh TeamEcransTest`, `run.sh TicketRoutingRuleControllerTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 5 : commit** — `refactor: equipes sans types de demandes`.

---

### Tâche 4 : `mail` ne dépend plus de `request`

Décision : `MailService` n'est **pas** utilisé pour le courriel système (seul consommateur : `request.TicketController`
:9,55,350,638 ; le socle envoie par `mail.EnvoiMailSysteme` + `GoogleMailService`/`MicrosoftMailService`). C'est la
relève IMAP qui crée des tickets : elle part avec `request`. On la déplace dans le paquet `request` (et non dans
`ticketing`, qui dépend lui-même de `request` : le cycle serait le même). Conséquence pour la vague 2 : supprimer
`ticketing` imposera de retirer l'appel `routingService.applyRules(…)` de `request.MailService:266` — ou de supprimer
`ticketing` en vague 3 avec `request` (à signaler au propriétaire).

**Fichiers :**
- Déplacer vers `features/request/` (paquet `…features.request`) : `mail/MailService.java`, `mail/MailMessage.java`,
  `mail/MailMessageRepository.java` (contenu inchangé hors `package`/imports ; `@Table(name = "mail_messages")` inchangé)
- Modifier : `features/request/TicketController.java:8-9` (imports), `features/request/package-info.java` (ajouter `"ticketing"`)
- Créer : `features/mail/package-info.java` ; modifier `ModularityTests` (ajouter `"mail"`)
- Ne PAS toucher `MailTemplateType` (voir « Corrections de la carte »).

**Interfaces :**
- `mail/package-info.java` : `@ApplicationModule(allowedDependencies = {"auth"})`.
- `request/package-info.java` : `allowedDependencies` = liste actuelle + `"ticketing"`.

- [ ] **Étape 1 :** ajouter `"mail"` à `MODULES_VERIFIES` et créer `mail/package-info.java` ; `run.sh ModularityTests` :
  FAIL (`mail` → `request`, `customers`, `ticketing`).
- [ ] **Étape 2 :** déplacer les trois fichiers ; corriger imports et visibilités jusqu'à compilation.
- [ ] **Étape 3 : vérifier** — `grep -rn "features\.\(request\|ticketing\|customers\)" src/main/java/com/logicielpourtous/site/features/mail` : vide.
  `run.sh ModularityTests`, `run.sh RequestFormVersionTest`, `run.sh RequestSyncListenerTest`, `run.sh SsoReglagesControllerTest` : verts.
- [ ] **Étape 4 : commit** — `refactor: la releve des courriels vers tickets rejoint le paquet request`.

---

### Tâche 5 : `customers` purgé de ses liens métier

**Fichiers :**
- Modifier : `features/customers/Customer.java:10-12,224-230` (supprimer `requests`, `subscriptions` et leurs imports)
- Déplacer : `features/supplier/ApiType.java` → `features/customers/ApiType.java` ; ajouter l'import dans
  `supplier/SupplierController.java` et `supplier/SupplierSyncService.java` (même paquet aujourd'hui, donc sans import)
- Supprimer : `customers/CustomerConfigController.java`, `templates/intra/customers/config.html`,
  `customers/ConfigCustomerController.java` et `customers/ManagerCustomerController.java` (classes vides)
- Modifier : `customers/CustomerController.java` — retirer `RequestRepository`, `RequestStatus`, `SubscriptionRepository`,
  `NinjaOneConfigRepository`, `NinjaOneClient`, `PartnerEsnRepository`, `TeamRepository` ; `list` sans filtres
  `prospects`/`esn` (lignes 85-99) ; `newForm`/`create` sans branche prospect ni `ticketId` (lignes 105-165 : création
  d'un client seulement, redirection `/intra/customers/{id}`) ; `detail` sans `openTickets`, `recentRequests`,
  `activeSubs` (176-181) ; `save` sans `ninjaOrganizationId` (210, 225 : ne plus écraser la colonne) ; supprimer
  `linkNinjaOrg`, `createNinjaOrg`, `toEsn` (503-590)
- Modifier : `customers/PublicCustomerController.java` — retirer NinjaOne (7-10, 31-49, 59, 174-185)
- Modifier : `templates/intra/customers/detail.html` (26 bouton ESN ; 84-97 compteurs ; 122 et 401-430 onglets
  tickets/abonnements ; 233-251 lien config et raccourcis tickets/abonnements), `templates/intra/customers/new.html`
  (champs prospect, dont `hx-get="/intra/prospects/team-members"` ligne 83), `templates/intra/customers/list.html`
  (onglets prospects/ESN), `templates/feature/customers/form.html` (53-64, 206, 214-226 et le select NinjaOne)
- Modifier (candidat, retouche jetable) : `subscription/SubscriptionController.java:46-49` ajoute l'attribut
  `subscriptions` ; `templates/feature/customers/subscriptions/_fragments.html:12,17` lit `${subscriptions}` ;
  `subscription/SubscriptionRepository` gagne `List<Subscription> findByCustomerIdOrderByActiveDescStartDateDesc(Long customerId)`
- Créer : `features/customers/package-info.java` ; modifier `ModularityTests` (ajouter `"customers"`)
- Créer : `src/test/java/.../features/customers/FicheClientEcransTest.java`

**Interfaces :**
- `customers/package-info.java` : `@ApplicationModule(allowedDependencies = {"commun", "portal", "role", "user"})`.
- Les colonnes prospect, ESN, NinjaOne et `supplier_*` de `Customer` **restent** (lues par `crm`, `esn`, `ninja`,
  `supplier`, `subscription`) ; elles partent avec leurs consommateurs (vagues 2 et 3), comme `customers.ApiType`.
- Effet assumé : supprimer une fiche qui a des demandes échoue désormais sur la clé étrangère `requests.customer_id`
  (c'était déjà le cas pour les autres tables candidates) ; sans donnée en production.

- [ ] **Étape 1 : tests qui échouent** — `FicheClientEcransTest` (admin, fiche créée par `CustomerRepository`) :
  `fiche_client_s_affiche_sans_module_metier` (GET `/intra/customers/{id}` → 200, corps sans `/intra/tickets`,
  `/intra/subscriptions`, `/intra/customers/config`, `to-esn`), `formulaire_de_creation_s_affiche` (GET
  `/intra/customers/add` → 200 et GET `/intra/customers/new` → 200), `creation_d_un_client` (POST `/intra/customers`
  avec `companyName` → redirection vers `/intra/customers/{id}`), `liste_s_affiche` (GET `/intra/customers` → 200).
  Ajouter `"customers"` à `MODULES_VERIFIES`.
- [ ] **Étape 2 : lancer** `run.sh FicheClientEcransTest` (le premier test échoue : liens présents) et `run.sh ModularityTests` (FAIL).
- [ ] **Étape 3 : couper** selon la liste de fichiers ; puis
  `grep -rnE "\.(requests|subscriptions)\b|ninjaOrgs|openTickets|recentRequests|activeSubs" src/main/resources/templates/intra/customers src/main/resources/templates/feature/customers/form.html`
  ne renvoie rien.
- [ ] **Étape 4 : vérifier** — `run.sh FicheClientEcransTest`, `run.sh MotDePasseComptesSsoWebTest`,
  `run.sh ComptesSsoSeulementWebTest`, `run.sh IngramClientTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 5 : commit** — `refactor: fiche societe du socle sans lien vers demandes, abonnements, NinjaOne et ESN`.

---

### Tâche 6 : `licence` garde le registre des serveurs et la clé d'API ; conflits de synchronisation retirés (option B)

Décision 4 de la conception, précisée : le registre **du Maître** (`LicenceServeur`, `LicenceApiKeyAuthFilter`,
`LicenceCles`) est déjà dans `licence`. Ce qui vit encore dans `sync` et sert à la chaîne de licence est le registre
**local** des serveurs enrôlés auprès de ce serveur et leur clé : `LicenceDecouverteScheduler` matérialise un
`SecondaryServer` par client découvert, `LicenceBootstrap` (côté client) appelle `POST /api/sync/enroll` du
partenaire. Ces cinq classes passent dans `licence`, mêmes noms, même table, même URL, même en-tête.

| Reste dans `licence` après la tâche | Devient mort et part en vague 3 (avec `request`) |
|---|---|
| `SecondaryServer`, `SecondaryServerRepository`, `SyncApiKeys`, `SyncApiKeyAuthFilter`, `EnrollmentController` (déplacés) ; `GestionServeursController` sans conflits (`/serveurs`, création de code, révocation, `/serveurs/jetons`) ; `LicenceDecouverteScheduler`, `LicenceBootstrap`, `EtatLicenceLocale.cleApiSync` inchangés ; table `secondary_servers` et sa création dans `beforeEachMigrate.sql` | `sync/` restant : `RequestSync*`, `SyncOutbox*`, `SyncConflict*`, `SyncVersionConnue*`, `SyncEventsController`, `SyncReceptionService`, `RestSyncClient`, `SyncClient`, `package-info` ; la règle `/api/sync/events` de `SecurityConfig` ; propriétés `app.sync.*` et `application-sync-*.properties` ; tables `sync_conflicts`, `sync_outbox_entries`, `sync_versions_connues` (V24) ; tests `sync/*` sauf `EnrollmentControllerTest` |

**Fichiers :**
- Déplacer `features/sync/{SecondaryServer,SecondaryServerRepository,SyncApiKeys,SyncApiKeyAuthFilter,EnrollmentController}.java`
  → `features/licence/` ; ajouter les imports `licence.*` aux classes de `sync` qui les utilisent
- Modifier : `licence/GestionServeursController.java` — supprimer `/conflits`, `/conflits/{id}/appliquer`,
  `/conflits/{id}/garder` (194-255) et les dépendances `SyncConflictRepository`, `RequestRepository`,
  `RequestSyncApplier`, `ObjectMapper` si devenue inutile ; imports 26-33
- Supprimer : `templates/feature/licence/conflits.html`
- Modifier : `plateforme/AppsAdvice.java:95` (tuile « Conflits » supprimée)
- Modifier : `config/SecurityConfig.java:39-40` (imports `licence.*`) ; la chaîne `/api/sync/**` reste à l'identique
- Modifier : `licence/package-info.java` (javadoc + `allowedDependencies = {"commun", "customers", "identite", "mail", "user"}`),
  `sync/package-info.java` (`{"commun", "request", "licence"}`)
- Tests — déplacer `sync/EnrollmentControllerTest` → `licence/` ; mettre à jour les imports de
  `LicenceApiKeyAuthFilterTest`, `LicenceDecouverteSchedulerTest`, `LicenceDecouverteSchedulerBorneTest`,
  `plateforme/DistributionControllerTest` et des tests `sync/*` ; `GestionServeursControllerTest` : **supprimer**
  `listConflits_showsExpectedAndReceivedVersion`, `resolveConflit_applyingReceivedPayload_callsRequestSyncApplierAndMarksConflitResolved`,
  `resolveConflit_keepingCurrentState_justMarksConflitResolvedWithoutChangingTheRequest`, `resolveConflit_alreadyResolved_isNoOp`
  et leurs aides/imports (`Request`, `RequestSyncPayload`, `SyncConflict*`) ; `AppsAdviceTest:55,85` sans « Conflits »

**Interfaces :**
- Produit : `licence.SecondaryServer` (+ `SecondaryServerStatut`), `licence.SecondaryServerRepository`
  (`findByEnrollmentCode`, `findByApiKeyHash`, `findByRoleAndStatutAndCustomerId`), `licence.SyncApiKeys.generate()/hash(String)`,
  `licence.SyncApiKeyAuthFilter` (`HEADER = "X-Sync-Api-Key"`, `ROLE = "SYNC_SECONDARY"`), `licence.EnrollmentController`
  (`POST /api/sync/enroll`).

- [ ] **Étape 1 :** modifier `licence/package-info.java` (sans `sync` ni `request`) ; `run.sh ModularityTests` : FAIL.
- [ ] **Étape 2 :** déplacer, retirer les conflits, corriger imports et tests listés.
- [ ] **Étape 3 : vérifier** — `grep -rn "features\.\(sync\|request\)\." src/main/java/com/logicielpourtous/site/features/licence` : vide ;
  `run.sh GestionServeursControllerTest`, `run.sh EnrollmentControllerTest`, `run.sh LicenceApiKeyAuthFilterTest`,
  `run.sh SyncEventsControllerTest`, `run.sh ModularityTests` : verts (puis `AppsAdviceTest` et `DistributionControllerTest`
  si le temps le permet, sinon CI).
- [ ] **Étape 4 : commit** — `refactor: registre local des serveurs et cle sync dans licence, conflits retires`.

---

### Tâche 7 : le registre des sociétés ne lit plus `partner_esns`

Décision 8 (type de fiche `esn` supprimé). Sort des fiches existantes, tranché : les lignes de `societes_identites`
avec `fiche_type = 'partner_esns'` restent telles quelles (aucune écriture en base) ; elles ne sont plus relues ni
reprises ; leur libellé retombe sur le nom du tenant propriétaire (`CreationCompteDistante.libelleSociete`). La V24
décidera de les supprimer.

**Fichiers :**
- Modifier : `features/auth/RepriseRegistreService.java:30-37,60,185,212-215`, `features/identite/RapportDoublonsService.java:65-67`,
  `features/identite/GroupeDoublon.java:11` (javadoc), `features/user/CreationCompteDistante.java:262`
- Tests : `auth/RepriseRegistreServiceTest` (retirer l'insertion `partner_esns` ligne 113, le nettoyage ligne 66 et
  l'attente `"partner_esns"` ligne 172 : un cas « une fiche `partner_esns` n'est pas reprise » la remplace),
  `identite/RapportDoublonsServiceTest` (ligne 47 et 95 : n'attendre que `customers`/`tenants`)

- [ ] **Étape 1 :** adapter les deux tests (le nouveau cas « non reprise » échoue) ; `run.sh RepriseRegistreServiceTest` : FAIL.
- [ ] **Étape 2 :** retirer les lectures SQL de `partner_esns` et la branche `WHEN 'partner_esns'` (le `CASE` garde `customers`).
- [ ] **Étape 3 : vérifier** — `grep -rn "partner_esns" src/main/java | grep -v "/features/esn/"` : vide ;
  `run.sh RepriseRegistreServiceTest`, `run.sh RapportDoublonsServiceTest`, `run.sh CreationCompteDistanteTest`,
  `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: le registre des societes ignore les fiches partner_esns`.

---

### Tâche 8 : tableaux de bord intra et espace remplacés par l'accueil à tuiles

**Fichiers :**
- Supprimer `features/intra/` sauf `IntraController`, `IntraNavAdvice`, `IntraModulesAdvice` (ce dernier part en tâche 10) :
  `DashboardModuleLink*`, `DashboardWidgetLayout*`, `IntraDashboard*` (entité, dépôt, contrôleurs, 2 initialiseurs),
  `IntraWidget*` (entité, dépôt, service, type, initialiseur), `widget/` entier (dont les 31 fournisseurs)
- Supprimer `features/dashboard/` entier
- Supprimer `features/espace/{EspaceTicketController,EspaceOrderController,EspaceSubscriptionController}.java`
- Supprimer gabarits : `intra/dashboards/`, `intra/manage/`, `intra/widgets/`, `intra/dashboard.html`,
  `intra/dashboard-dynamic.html`, `espace/dashboard-banner.html`, `espace/dashboard-client.html`,
  `espace/dashboard-gestionnaire.html`, `espace/ticket-new.html`, `espace/ticket-detail.html`, `espace/tickets.html`,
  `espace/orders.html`, `espace/order-detail.html`, `espace/subscriptions.html`, `espace/invoices.html`
- Modifier : `intra/IntraController.java` (redirections seules), `intra/IntraNavAdvice.java` (garder `currentTenant`,
  `tenantCustomer`, `currentUri` ; retirer onglets et groupes de modules ; ajouter le compteur), `espace/EspaceController.java`
  (GET `/espace` → `redirect:/accueil` ; supprimer `/invoices` ; `switch-client`/`exit-client` → `redirect:/accueil`),
  `espace/EspaceModulesAdvice.java:58` (`redirect:/accueil`), `templates/intra-layout.html` (onglets 159-160, lien
  « Plan comptable » 179, compteur), `templates/espace-layout.html:58,89` (bannière), `plateforme/AppsAdvice.java`
- Tests : adapter `auth/InscriptionFormulaireTest.accueilIntra_lienEtCompteurDesDemandesNonTraitees`,
  `plateforme/AppsAdviceTest`, `plateforme/AccueilControllerTest:121-129`, `plateforme/PluginSocleIT:296` ;
  créer `src/test/java/.../features/intra/AccueilRedirectionsTest.java`

**Interfaces :**
- `IntraController` : `@GetMapping({"/intra", "/intra/", "/intra/dashboard", "/intra/dashboard/**"})` → `"redirect:/accueil"`.
- `IntraNavAdvice` : attribut de modèle `demandesSocieteConnueNonTraitees` (`long`, `DemandesSocieteConnueService.compter(tenant)`)
  posé seulement pour `ROLE_ADMIN` ; `intra-layout.html` affiche, quand il est présent, un lien
  `href="/intra/demandes-societe-connue"` libellé « Demandes de société connue » portant
  `data-compteur-demandes="${demandesSocieteConnueNonTraitees}"` (badge).
- `AppsAdvice.Apps.tuiles()` : supprimer `TUILE_CONSOLE_ADMIN`, `TUILE_ESPACE_ESN`, `TUILE_MON_ESPACE` ; ajouter, après
  les tuiles d'administration existantes, les tuiles du socle filtrées par rôle (un administrateur voit toutes les
  tuiles intra et aucune tuile espace) — `TuileApp(libellé, icône, "primaire", url)` :

  | Libellé | Icône | URL | Rôles |
  |---|---|---|---|
  | Fiches clients | `bi-people` | `/intra/customers` | ADMIN, USER |
  | Utilisateurs | `bi-person-gear` | `/intra/users` | ADMIN |
  | Rôles | `bi-shield-lock` | `/intra/roles` | ADMIN |
  | Équipes | `bi-diagram-2` | `/intra/teams` | ADMIN |
  | Messagerie | `bi-envelope` | `/intra/mail/accounts` | ADMIN |
  | Paramètres du site | `bi-sliders` | `/intra/settings/site` | ADMIN |
  | Société | `bi-building-gear` | `/intra/settings/company` | ADMIN |
  | Demandes de société connue | `bi-inbox` | `/intra/demandes-societe-connue` | ADMIN |
  | Pages du site | `bi-file-earmark-richtext` | `/intra/pages` | ADMIN, MARKETING |
  | Menu du site | `bi-list` | `/intra/menu` | ADMIN, MARKETING |
  | Médiathèque | `bi-images` | `/intra/images` | ADMIN, MARKETING |
  | Mon profil | `bi-person-circle` | `/espace/profile` | CLIENT, GESTIONNAIRE |
  | Mes comptes | `bi-person-lines-fill` | `/espace/accounts` | CLIENT, GESTIONNAIRE |
  | Ma société | `bi-building` | `/espace/company` | GESTIONNAIRE |
  | Mes collaborateurs | `bi-people-fill` | `/espace/team` | GESTIONNAIRE |

  (rôle « X » = autorité `ROLE_X`). Les candidats n'ont plus d'entrée : ils sont sans menu jusqu'à leur suppression.
- Prérequis d'exploitation (à rappeler au propriétaire) : `/accueil` n'existe qu'avec `app.plateforme.actif=true` ;
  c'est déjà la destination de connexion (`CustomTenantSuccessHandler:191`), rien ne change de ce côté.

- [ ] **Étape 1 : tests qui échouent** — `AccueilRedirectionsTest` : GET `/intra` (TECHNICIEN), `/intra/dashboard/commercial`
  (ADMIN), `/espace` (CLIENT) → `redirectedUrl("/accueil")`. `InscriptionFormulaireTest` : remplacer GET `/intra` par
  GET `/intra/users` (ADMIN de `partenaireA`) et garder les assertions (lien, libellé, `data-compteur-demandes="2"`).
  `AppsAdviceTest` : réécrire les listes attendues selon le tableau (ex. admin du Maître avec un plugin « Clients » :
  « Clients », « Apparence », « Plugins », « Serveurs », « Comptes licence », « Fédération », « Doublons sociétés », puis
  les 11 tuiles intra dans l'ordre du tableau) ; remplacer les cas « Espace ESN »/« Mon espace »/« Console admin » par :
  un TECHNICIEN ne reçoit aucune tuile du socle, un USER reçoit « Fiches clients », un GESTIONNAIRE reçoit les quatre
  tuiles espace, un CLIENT « Mon profil » et « Mes comptes ». `AccueilControllerTest`/`PluginSocleIT` : remplacer
  l'attente « Espace ESN »/« Mon espace » par une tuile du tableau adaptée au compte du test.
- [ ] **Étape 2 : lancer** `run.sh AccueilRedirectionsTest` : FAIL.
- [ ] **Étape 3 : supprimer et modifier** selon la liste de fichiers.
- [ ] **Étape 4 : vérifier** — `grep -rnE "intraDashboards|currentDashboard|dashboardWidgets|intraWidgets|dashboard-banner" src/main/resources/templates` : vide ;
  `run.sh AccueilRedirectionsTest`, `run.sh InscriptionFormulaireTest`, `run.sh AppsAdviceTest`,
  `run.sh ChoixSocieteControllerTest`, `run.sh ModularityTests` : verts (`AccueilControllerTest`, `PluginSocleIT` : CI).
- [ ] **Étape 5 : commit** — `refactor: tableaux de bord intra et espace remplaces par l'accueil a tuiles`.

---

### Tâche 9 : `site` supprimé, `pages` seul CMS public

**Fichiers :**
- Déplacer dans `features/pages/PublicPageController.java` : la page d'accueil `GET /` (logique de
  `site/PageController.home`, sans le repli « ancien système » : page d'accueil publiée → `public/page`, sinon `public/no-home`)
- Déplacer : `site/SitemapController.java` → `features/pages/SitemapController.java`, sans `ShopProductRepository`
  (le plan du site ne liste plus les produits de la boutique)
- Créer : `features/ui/UriCouranteAdvice.java` (remplace l'attribut global `currentUri` de `site/GlobalControllerAdvice`
  et de `site/AdminController`)
- Supprimer `features/site/` entier (`AdminController` = console `/admin/console`, `AdminResetController`,
  `DashboardController`, `Page`, `Category`, dépôts, `EditorJsRenderer`, `MenuService`, `Navigable`, `GlobalControllerAdvice`)
- Supprimer gabarits : `feature/site/`, `admin/console.html`, `intra/admin/reset.html` ; ressource `src/main/resources/reset-prod-data.sql`
- Supprimer : `pages/widget/{RequestFormWidget,RequestStatsWidget,EsnCountWidget}.java`,
  `templates/widgets/{request-form,request-stats,esn-count}.html` (un bloc de page qui les cite affiche déjà
  « Widget introuvable », `PageRenderService.renderWidget:73-77`)
- Modifier les liens `/admin/console` → `/accueil` : `templates/header/connected.html:10,57`, `templates/mon-compte.html:94` ;
  `templates/admin-layout.html` : retirer les entrées console (43-44), NinjaOne (92-93), plans et catégories
  d'abonnement (103-112), `/intra/dashboard` (123) ; `templates/header/all.html:47-48` (lien boutique retiré)
- Créer : `features/pages/package-info.java` ; `ModularityTests` (ajouter `"pages"`)
- Créer : `src/test/java/.../features/pages/PagesPubliquesTest.java`

**Interfaces :**
- `public class UriCouranteAdvice` (`@ControllerAdvice`) : `@ModelAttribute("currentUri") public String currentUri(HttpServletRequest requete)` → `requete.getRequestURI()`.
- `pages/package-info.java` : `allowedDependencies = {"auth", "customers", "user"}`.
- `module` (`AdminModuleController`) importe `site.PageRepository` : retirer cet usage ici (le paquet `module` disparaît en tâche 10).
- Tables `pages` et `category` : restent jusqu'à la V24.

- [ ] **Étape 1 : tests qui échouent** — `PagesPubliquesTest` : `accueil_public_repond` (GET `/` anonyme → 200),
  `plan_du_site` (GET `/sitemap.xml` → 200, `Content-Type` XML, sans `/boutique`), `robots` (GET `/robots.txt` → 200,
  contient `Sitemap:`), `console_admin_disparue` (GET `/admin/console` ADMIN → 404). Ajouter `"pages"` à `MODULES_VERIFIES`.
- [ ] **Étape 2 : lancer** `run.sh PagesPubliquesTest` : FAIL (`console_admin_disparue`, `/boutique`).
- [ ] **Étape 3 : déplacer, créer, supprimer** selon la liste.
- [ ] **Étape 4 : vérifier** — `grep -rn "features\.site\." src` : vide ; grep « liens morts » sans `/admin/console` ;
  `run.sh PagesPubliquesTest`, `run.sh ChoixSocieteControllerTest`, `run.sh SocleLayoutTest`, `run.sh ApparenceControllerTest`,
  `run.sh ModularityTests` : verts.
- [ ] **Étape 5 : commit** — `refactor: suppression du CMS site, pages seul CMS public`.

---

### Tâche 10 : un seul menu — suppression de `AdminModule` et des seeds de modules

**Fichiers :**
- Supprimer `features/module/` entier, `config/ModuleSecurityInterceptor.java`, `features/intra/IntraModulesAdvice.java`,
  gabarits `templates/feature/module/`, `src/main/resources/admin-modules-migration.sql`
- Modifier : `config/WebConfig.java:16,57,103-104` (intercepteur retiré) ;
  `config/DataInitializer.java` : supprimer ligne 30 (`/admin/pages`), la déduplication `admin_modules`/`dashboard_module_links`
  (58-86), tous les `seedModule` (121-459), les beans `initAccounting`, `initQonto`, `initStripe`, `initPayfit` (464-543),
  la méthode `seedModule` et `AdminModuleRepository` ; garder la normalisation des comptes et `seedRole` (8 rôles, 112-119)
- Modifier : `src/main/resources/application.properties:89` et `application.properties.example` (même ligne) :
  `spring.sql.init.schema-locations=classpath:sync-id-backfill-migration.sql`
- Modifier : `features/espace/EspaceModulesAdvice.java` (garder `addAdminContext` et `handleNotLinked` ; supprimer
  `prepareEspaceData`, `ModuleSection`, `currentUri`, `AdminModuleRepository`) ; `features/intra/IntraNavAdvice.java`
  (retirer `currentUri`, désormais fourni par `UriCouranteAdvice`)
- Modifier : `features/role/AdminRoleController.java:17,26,72-79`, `features/role/IntraRoleController.java:3,16-23,54-56`
  (blocage de suppression par les seuls utilisateurs ; message sans « module(s) »)
- Modifier : `templates/intra-layout.html` (bande 2 « méga-menu modules », à partir de la ligne 186, remplacée par un lien
  « Accueil » vers `/accueil`), `templates/espace/nav.html` (sections remplacées par les liens statiques du tableau de
  la tâche 8, filtrés par `sec:authorize`), `templates/admin-layout.html:62-63` (entrée « Modules »)
- Modifier : `config/SecurityConfig.java` chaîne web (`:386` et `:394`) — voir Interfaces
- Créer : `features/intra/package-info.java`, `features/espace/package-info.java` ; `ModularityTests` (ajouter `"intra"`, `"espace"`)
- Tests : adapter `registration/SubscriptionRequestSecuriteTest:26,52-71` (retirer la neutralisation des modules et
  `clearCache`) ; créer `src/test/java/.../config/SocleDroitsIntraTest.java`

**Interfaces :**
- Règles de la chaîne web, à la place de la ligne 386 et avant la règle générique `/intra/**` (les rôles que
  `admin_modules` imposait aux écrans du socle deviennent du code ; les écrans candidats, désormais sans menu, sont
  réservés à ADMIN jusqu'à leur suppression ; `/intra/settings/company` et `/intra/mail/templates`, jusqu'ici ouverts à
  tout rôle ESN, deviennent ADMIN) :
  1. `"/intra", "/intra/"` → `hasAnyRole("ADMIN","USER","COMMERCIAL","TECHNICIEN","MARKETING","COMPTABLE")` (redirection vers l'accueil)
  2. `"/intra/customers", "/intra/customers/**"` → `hasAnyRole("ADMIN","USER")`
  3. `"/intra/pages/**", "/intra/menu/**", "/intra/images/**"` → `hasAnyRole("ADMIN","MARKETING")`
  4. `"/intra/mail/personal/**", "/intra/mail/oauth/**"` → mêmes rôles que la règle 1 (boîte personnelle, inchangé)
  5. `"/intra/**"` → `hasRole("ADMIN")` (remplace la ligne 394)
- `intra/package-info.java` : `allowedDependencies = {"auth", "commun", "customers"}` ;
  `espace/package-info.java` : `allowedDependencies = {"auth", "customers", "portal", "user"}`.
- La table `admin_modules` et ses lignes restent (nettoyage par la V24, vague 4).

- [ ] **Étape 1 : test qui échoue** — `SocleDroitsIntraTest` (`@SpringBootTest @AutoConfigureMockMvc @Transactional`) :
  `technicien_refuse_sur_les_ecrans_d_administration` (GET `/intra/users`, `/intra/roles`, `/intra/teams`,
  `/intra/mail/accounts`, `/intra/settings/site`, `/intra/settings/company`, `/intra/customers`, `/intra/tickets` → 403) ;
  `utilisateur_accede_aux_fiches_clients` (USER, GET `/intra/customers` → 200) ;
  `marketing_accede_aux_pages` (MARKETING, GET `/intra/pages` → 200 ; COMPTABLE → 403) ;
  `admin_accede_a_tout` (ADMIN, GET `/intra/users` et `/intra/tickets` → 200) ;
  `tout_role_esn_est_redirige_vers_l_accueil` (TECHNICIEN, GET `/intra` → `/accueil`).
  Ajouter `"intra"`, `"espace"` à `MODULES_VERIFIES`.
- [ ] **Étape 2 : lancer** `run.sh SocleDroitsIntraTest` : FAIL (`/intra/settings/company`, `/intra/tickets` ouverts au TECHNICIEN).
- [ ] **Étape 3 : supprimer et modifier** selon la liste.
- [ ] **Étape 4 : vérifier** — `grep -rnE "AdminModule|ModuleSecurityInterceptor|RouteService|intraSections|espaceSections|admin_modules" src/main src/test`
  ne renvoie que `beforeEachMigrate.sql`/`V1__baseline.sql` (s'il y figure) ; grep « liens morts » vide hors exceptions ;
  `run.sh SocleDroitsIntraTest`, `run.sh SubscriptionRequestSecuriteTest`, `run.sh DataInitializerComptesTest`,
  `run.sh CsrfCibleTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 5 : commit** — `refactor: un seul menu, suppression des modules historiques et de leurs seeds`.

---

### Tâche 11 : contrôle de fin de vague (sans code nouveau)

- [ ] **Étape 1 : imports** — pour chaque paquet du socle (`auth sso identite user role clients registration portal licence
  deploiement plateforme theme ui commun error audit settings customers team mail intra espace pages api`) et `config` :
  `grep -rn "import com.logicielpourtous.site.features.\(accounting\|appointment\|blog\|booking\|campaign\|chat\|commercial\|connector\|crm\|esn\|integration\|intervention\|invoice\|ninja\|order\|payment\|product\|purchase\|request\|ticketing\|shop\|social\|stock\|subscription\|supplier\|vatrate\|sync\)\."`
  → seules lignes admises : `registration` (vague 3) et `config/WebSocketConfig.java`/chat (vague 1) ; toute autre ligne
  est un oubli à corriger dans la tâche concernée. Les références par nom complet (`com.logicielpourtous…esn.PartnerEsn`)
  se cherchent aussi : `grep -rn "site\.features\.\(esn\|request\|ninja\)\.[A-Z]" src/main/java`.
- [ ] **Étape 2 : liens morts** — commande commune (Contraintes globales) : vide hors exceptions.
- [ ] **Étape 3 :** `run.sh ModularityTests` vert ; le contrôleur pousse la branche ; CI GitHub verte (suite complète).
- [ ] **Étape 4 : base déployée** — démarrer le JAR sur une copie de la base du Maître (profil local, `ddl-auto=validate`) :
  démarrage sans erreur, `/accueil`, `/intra/customers`, `/intra/licence/serveurs`, `/admin/apparence` répondent 200 pour
  un administrateur. Consigner le résultat dans le compte rendu de la vague.

---

## Corrections et précisions apportées à la carte

1. `sync-id-backfill-migration.sql` ne peut **pas** sortir de `schema-locations` en vague 0 : il crée sur une base neuve
   les colonnes `requests.sync_id`, `requests.version`, `comments.sync_id` absentes de V1 (exigées par `validate` tant que
   `request` existe). Il part en vague 3 ; c'est `admin-modules-migration.sql` qui sort ici (tâche 10).
2. `MailTemplateType` ne doit **pas** être nettoyé en vague 0 : `BOOKING_*` est encore utilisé par `booking`, et
   `MailTemplateController` charge toutes les lignes `mail_templates` (`findAllByOrderByTypeAsc`) — une valeur d'énumération
   retirée alors que la ligne existe en base ferait échouer l'écran. À faire en vague 4 avec un `DELETE` dans la V24.
3. `Customer.supplierApiType` est lu et écrit par `supplier` (et les gabarits `intra/suppliers/*`) : le champ ne peut pas
   être supprimé avant la vague 3 ; on déplace l'énumération dans `customers`. De même, les champs prospect/ESN/NinjaOne
   sont lus par `crm`, `esn`, `ninja`, `subscription` : seule l'interface du socle qui les manipule part en vague 0.
4. Le « registre des serveurs et la clé d'API » de l'option B existe déjà dans `licence` pour le Maître
   (`LicenceServeur`, `LicenceApiKeyAuthFilter`) ; ce qui se déplace est le registre local `SecondaryServer` et
   l'enrôlement `/api/sync/enroll`, utilisés par `LicenceDecouverteScheduler` et `LicenceBootstrap`.
5. Déplacer `MailService` dans `request` crée une arête `request` → `ticketing` : la vague 2 (suppression de `ticketing`)
   doit d'abord retirer l'appel à `TicketRoutingService` ou être fusionnée à la vague 3.
6. La suppression du menu `AdminModule` retire aussi le contrôle de rôles de `ModuleSecurityInterceptor` : les écrans
   `/intra/settings/company`, `/intra/mail/templates` (jusqu'ici ouverts à tout rôle ESN) et tous les écrans candidats
   deviennent réservés à ADMIN.
7. `SecurityConfig:382-389` (`/boutique`, `/booking`, `/blog`, `/chat`, `/ws`, `/api/v1/shop`, `/api/stripe/webhook`) et
   `WebSocketConfig` restent en vague 0 : leurs contrôleurs existent encore ; chaque règle part avec son paquet (vague 1 :
   booking, blog, chat + WebSocket ; vague 3 : shop, accounting). `/sitemap.xml` et `/robots.txt` (ligne 382) restent.
8. La carte ne mentionne pas que la page d'accueil publique `/`, `/sitemap.xml`, `/robots.txt` et l'attribut global
   `currentUri` vivent dans `site` : ils sont déplacés (tâche 9) avant la suppression du paquet.
9. Le compteur des « demandes de société connue » (fonction du socle) n'existait que sur le tableau de bord `/intra` :
   il passe dans `intra-layout.html` (tâche 8).
