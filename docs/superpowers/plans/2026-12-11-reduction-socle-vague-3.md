# Réduction du site — vague 3 « bloc cyclique » : plan d'implémentation

> **Pour les agents :** sous-compétence REQUISE : superpowers:subagent-driven-development (recommandé) ou
> superpowers:executing-plans, tâche par tâche. Les étapes utilisent des cases à cocher (`- [ ]`).

**But :** supprimer du code les 18 paquets métier qui restent : `request`, `subscription`, `ninja`, `invoice`,
`accounting`, `purchase`, `supplier`, `connector`, `product`, `shop`, `order`, `intervention`, `appointment`
(le cycle de 13), `esn`, `vatrate`, `payment`, la partie « tickets » de `sync` et `registration` (décisions 8 et 9 :
inscription des ESN, type de fiche `esn`). Ensuite, purger la fiche société `customers.Customer` des champs que seuls
ces paquets lisaient, et retirer les dépendances Maven devenues inutiles (Stripe, Mindee, Gson, Google Auth). Après
chaque tâche, le site compile, démarre et passe ses tests. **Les tables restent en base** (V24, vague 4).

**Périmètre vérifié (recherche dans le code au 2026-12-11, branche `reduction-vague-3` = `main` b96f241 = v1.36) :**
567 fichiers Java suivis sous `src/main/java`, 192 gabarits, 221 fichiers de test.

| Paquet | Java (lignes) | Gabarits | Tests du paquet | Liens entrants depuis ce qui reste (coupés dans la tâche indiquée) |
|---|---|---|---|---|
| `sync` (tickets) | 16 (1 765) | 0 | 9 (`features/sync/*`) | Aucun import. `SecurityConfig` (règle `/api/sync/events`), `ModularityTests` (`"sync"`), `SecondaryServerRepository.findByRoleAndStatutAndCustomerId` (seul appelant : `RequestSyncListener`), `application-sync-client.properties`, `application-sync-partner.properties`, `EndToEndLicenceTest` (une méthode `@Disabled`) : **tâche 2** |
| `registration` | 3 (327) | `intra/registrations/list.html` + `feature/auth/register-confirm.html` | `registration/SubscriptionRequestSecuriteTest` | **Seul import Java du socle vers le bloc** : `auth/AuthController.java:14-15,55,66,77,113-114,191-254` (branche « Je suis une ESN » de `/register`). `SecurityConfig` (`csrfCible` `/intra/registrations/**`, `permitAll` `/register/confirm`), `feature/auth/register.html` (carte et formulaire ESN), `InscriptionSocieteService.controlerIdentitePartenaire` (seul appelant : la branche ESN), `auth/InscriptionEsnTest`, `auth/DemandeSocieteConnueTest.demandeEsn_conserveSirenEtTva` : **tâche 3** |
| les 13 du cycle + `esn`, `vatrate`, `payment` | 186 (20 655) | 93 | `request/*` (3), `supplier/ingram/IngramClientTest` | **Aucun import** depuis le socle, `config`, `plugins-*`, le SDK ni `agent`. Liens non Java : `SecurityConfig` (`/boutique`, `/api/v1/shop/**`, `/api/stripe/webhook/**`, `modulesHorsSocle`, `csrfCible` `/intra/esns/**`), `DataInitializer:47-61` (`ALTER TABLE IF EXISTS` sur `interventions`, `shop_orders`, `payment_configs`), `ModularityTests` (`"request"`), `sync-id-backfill-migration.sql` + `spring.sql.init.schema-locations`, et 7 tests du socle (liste en tâche 4) : **tâche 4** |

Recherches faites et **vides** : gabarits du socle (aucun lien, aucune inclusion `~{…}`, aucune référence `${@bean}`
ni `T(…)` vers le bloc), `WebConfig`, `SelectionSocieteFilter`, `ComptesSansDroitFiltre`, `plateforme.AppsAdvice`
(tuiles), `IntraNavAdvice`, `IntraController`, `EspaceController`, `EspaceModulesAdvice`, layouts et en-têtes,
`static/js`, `OpenApiConfig`, `MultiTenantJpaConfiguration`, `plugins-*`, contrats du SDK, `agent`, `nas-package`,
`Dockerfile`, `.github`, `docs/*.md`. **Aucune entité restante n'a de relation JPA vers une entité du bloc** et **aucune
table restante n'a de clé étrangère vers une table du bloc** (V1 ; seule exception : `stock_items.product_id` →
`products`, deux tables qui restent toutes deux en base jusqu'à la V24). **Aucun module n'est repoussé.**

**Architecture et stratégie (voir la justification plus bas) :** le cycle n'existe qu'entre paquets du bloc. Depuis la
vague 0, le socle ne dépend plus du bloc que par **une** arête Java (`auth` → `registration`) et par des liens non Java.
On supprime donc d'abord les deux sous-ensembles que personne d'autre n'importe (`sync`, `registration`), puis le
reste du bloc **en un seul commit mécanique**, découpé pour la relecture en tranches vérifiables par commande. Les
nettoyages du socle qui ne sont pas nécessaires à la compilation viennent après, dans des tâches courtes :
1. préparation des tests du socle (ils ne doivent plus viser une route du bloc) et mesure de départ ;
2. suppression de la synchronisation des tickets (`sync`) ;
3. suppression de l'inscription des ESN (`registration`) ;
4. suppression du bloc (16 paquets), avec le strict nécessaire dans le socle et la sortie de
   `sync-id-backfill-migration.sql` ;
5. fiche société purgée de ses champs fournisseur, NinjaOne, ESN et prospect ; code du socle devenu mort ;
6. dépendances Maven et propriétés orphelines ;
7. contrôle de fin de vague.

Une classe de test commune, `ModulesRetiresVague3Test`, est créée en tâche 2 et enrichie en tâches 3 et 4 (rendu
HTTP : routes disparues, routes voisines du socle intactes). `ModularityTests` sert de test rouge aux tâches 2 et 4. Il
n'y a pas de test de « non-existence de classe ».

**Pile :** Spring Boot 4 / Java 25, Spring Modulith (`ModularityTests`), Thymeleaf + HTMX, Flyway (`ddl-auto=update`
réel, forcé par `MultiTenantJpaConfiguration:61`), PostgreSQL, JUnit 5 + MockMvc.

**Conception (autorité) :** `docs/superpowers/specs/2026-12-07-reduction-socle-design.md` (décisions 1, 4, 8, 9, 10 ;
vague 3). Modèle et pièges : plans et comptes rendus des vagues 0 à 2 (`docs/superpowers/plans/2026-12-0[79]-…`,
`2026-12-10-…`, `.superpowers/sdd/2026-12-{07,09,10}-reduction-socle-vague-*/`).

## Stratégie : pourquoi deux petites suppressions puis un bloc

| Option | Fichiers touchés | Risque de compilation | Relecture | États intermédiaires |
|---|---|---|---|---|
| **A. Tout le bloc + `sync` + `registration` en un commit** | ≈ 205 Java, 95 gabarits, 15 tests supprimés ; ≈ 20 fichiers du socle modifiés | faible (aucun import entrant hors `auth`) | un seul diff énorme : le relecteur doit séparer suppressions et modifications à la main | aucun, mais un échec de CI se cherche dans 330 fichiers |
| B. Sous-vagues de la carte (3a terrain, 3b support, 3c commerce) | idem + 8 à 12 coupures jetables dans des entités (`Invoice.ticket`, `Order.ticket`, `Intervention.linkedInvoice`, `Request.subscription`, `TicketController`…) | moyen : on modifie des correspondances JPA de tables qui restent en base | chaque coupure est relue pour du code supprimé au commit suivant | états intermédiaires où des écrans encore présents écrivent autrement |
| **C. Retenue : `sync`, puis `registration`, puis le bloc en un commit, puis nettoyages** | même total que A, réparti en 4 commits de suppression ; aucune coupure jetable | faible ; chaque commit compile seul (vérifié par le graphe ci-dessous) | les commits 2 et 3 sont petits ; le commit 4 se relit par tranches (suppressions pures vérifiées par commande, modifications en liste fermée de 13 fichiers) | aucun : chaque commit démarre et passe ses tests |

Graphe réel des imports entre paquets du bloc (2026-12-11) : `sync` → `request` seulement, et personne n'importe
`sync` ; `registration` n'importe rien du bloc, et seul `auth` l'importe ; les 13 autres forment une seule composante
fortement connexe (par exemple `order` → `invoice` → `request` → `order`, `accounting` ↔ `invoice`, `supplier` ↔
`connector`, `product` ↔ `shop`, `ninja` ↔ `subscription`) ; `esn` et `vatrate` ne sont importés que par
`intervention`, `invoice` et `order`, et `payment` par `accounting` et `shop` : ils ne peuvent partir qu'avec le cycle ou
après lui. On les met dans le même commit, en tranches distinctes.

**Découpage de la relecture de la tâche 4 (suppression massive).** Le contrôleur prépare deux diffs au lieu d'un :
`git diff <base>..<tête> --diff-filter=M` (les 13 fichiers modifiés, à lire ligne à ligne) et la liste des
suppressions, contrôlée par commande (tâche 4, étape 4) : pour chaque dossier supprimé, nombre de fichiers supprimés =
nombre de fichiers suivis avant, dossier absent après, et aucune suppression hors de la liste. Le relecteur ne lit pas
le contenu des 280 fichiers supprimés : il vérifie que la liste est exacte et complète, puis lit les modifications.

## Contraintes globales

- Branche `reduction-vague-3` uniquement. Ne pas changer de branche. **L'implémenteur ne pousse jamais** : le
  contrôleur pousse, et la CI GitHub (`.github/workflows/tests.yml`, suite complète d'environ 5 min) doit être verte en
  fin de vague.
- **Le code part, les tables restent.** Aucune migration Flyway n'est créée ni modifiée (pas de V24 ici).
  `beforeEachMigrate.sql` n'est pas modifié (il crée encore `sync_*` sur une base neuve : vague 4). `ddl-auto=update`
  (mode réel, forcé) ne supprime ni table ni colonne sans entité.
- Seul script de démarrage retiré : `sync-id-backfill-migration.sql` (tâche 4, voir Hypothèses).
- Machine de 8 Go : **une seule commande Maven à la fois**, jamais pendant qu'une application tourne. Tests classe par
  classe : `bash C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/run.sh <Classe>`
  (au plus 4 ou 5 classes par tâche, plus `ModularityTests`, qui compile aussi tout le code de test). La CI lance la
  suite complète. Vérifier la **sortie** (`Tests run:`, `BUILD SUCCESS`), pas seulement le code retour.
- Dépôt public : aucun secret, aucune faiblesse non corrigée décrite. Messages de commit en français, préfixe
  `refactor:`/`test:`/`chore:`. Ne jamais afficher `application.properties` ni `application-local.properties` (fichiers
  locaux non suivis) : on n'y fait que des comptes (`grep -c`) et une retouche ciblée (tâche 4).
- Tests supprimés, **liste fermée** : les 9 fichiers de `src/test/java/com/logicielpourtous/site/features/sync/`
  (tâche 2) ; `features/registration/SubscriptionRequestSecuriteTest.java` et `features/auth/InscriptionEsnTest.java`
  (tâche 3) ; les 3 fichiers de `features/request/` et `features/supplier/ingram/IngramClientTest.java` (tâche 4).
  Méthodes supprimées, liste fermée : `EndToEndLicenceTest.uneRequestCreeeCoteClientApparaitCotePartenaireAvecLeBonCustomerId`
  (tâche 2), `DemandeSocieteConnueTest.demandeEsn_conserveSirenEtTva` (tâche 3),
  `CsrfCibleTest.postGestionDesEsnSansJeton_estRefuse`, `DemarrageTablesMetierAbsentesTest.taux_de_tva_toujours_semes`,
  `ModulesRetiresVague2Test.liste_des_tickets_sans_regles_de_routage` (tâche 4). Tout autre test rouge se corrige ; il ne
  se supprime pas.
- Rôles : `ROLE_COMMERCIAL`, `ROLE_TECHNICIEN`, `ROLE_MARKETING`, `ROLE_COMPTABLE` **restent**, avec leurs seeds de
  `DataInitializer` : `SecurityConfig:415,419` (`/intra`, boîte mail personnelle) et `:417` (pages, MARKETING) les
  lisent. Le type de rôle `"ESN"` (personnel interne) et `Tenant.isEsn` n'ont rien à voir avec le paquet `esn` : non
  touchés.
- Outil commun « liens morts », à lancer en fin de tâche (seules comptent les lignes des paquets déjà supprimés) et en
  tâche 7 (doit être vide en entier) :
  ```bash
  P='/intra/(tickets|accounting|invoices|orders|shop|products|suppliers|supplier-invoices|sync|interventions|marketplace|appointments|esns|subscriptions|devices|payment|vat-rates|registrations)\b|/espace/devices\b|/admin/(ninja|subscription-categories|subscription-plans|request-manager)\b|/boutique\b|/public/demande\b|/api/v1/shop\b|/api/stripe\b|/api/sync/events\b|/register/confirm\b|customers/[^"/]*/(requests|subscriptions)\b'
  grep -rnE "$P" src/main/java src/main/resources/templates src/main/resources/static
  ```
  Les outils des vagues 1 et 2 (plans correspondants, Contraintes globales) doivent rester vides ; l'exception
  `NinjaOneClient` de l'outil de la vague 1 disparaît avec `ninja` (tâche 4).

## Hypothèses vérifiées : données et types partagés encore lus par le socle

| Élément | Constat | Traitement |
|---|---|---|
| `sync-id-backfill-migration.sql` et `spring.sql.init.schema-locations` | Le script ajoute `requests.sync_id`, `requests.version`, `comments.sync_id` et fait des `UPDATE requests/comments` **sans `IF EXISTS`** : il planterait au démarrage dès que la V24 aura supprimé ces tables. Seule l'entité `Request`/`Comment` (via `commun.Syncable`) a besoin de ces colonnes. Spring Boot refuse de démarrer si un emplacement **explicite** de `schema-locations` n'existe pas. L'image Docker (`publier-image.yml:30`) et la CI (`tests.yml:49`) recopient `application.properties.example` ; le fichier local `application.properties` (non suivi) contient la ligne (compté : 1 occurrence) ; `application-local.properties` ne la contient pas (0). | **Tâche 4**, avec `request` : supprimer le fichier, la ligne 97 de `application.properties.example` (réécrire le commentaire 89-96), la ligne du fichier local (retouche du contrôleur, jamais affichée) et `RequestSyncIdBackfillMigrationTest`. Sans `schema-locations`, `spring.sql.init.mode=always` cherche des `schema.sql`/`data.sql` **facultatifs**, absents : sans effet. Les colonnes restent en base (V24). À vérifier sur les serveurs : aucune variable d'environnement ne redéfinit ces propriétés (requête/commande S-1). |
| `mail.MailTemplateType` (`TICKET_CREATED`, `TICKET_REPLY`, `INVOICE_SENT`, `QUOTE_SENT`, `BOOKING_*`) | Après la vague, aucune valeur métier n'a d'émetteur. La contrainte CHECK de V23 les liste ; `MailTemplateController` charge toutes les lignes `mail_templates` : retirer une valeur alors qu'une ligne existe ferait échouer l'écran. | **Conservés** avec leurs corps par défaut (`MailTemplateService`), comme en vagues 1 et 2. Nettoyage en vague 4 (`DELETE` dans la V24 puis retrait de l'enum). |
| Relève des courriels (`request.MailService`, `@Scheduled` toutes les 120 s) | Elle part avec `request`. `mail.MailAccount`, `GoogleMailService`, `MicrosoftMailService`, `EnvoiMailSysteme`, `MailOAuthController` restent (envoi des courriels système, connexion sociale, boîte personnelle). Aucune méthode de `MailAccountRepository` ne devient morte (vérifié). | Plus aucun courriel entrant n'est lu ni transformé en ticket. Les comptes de messagerie restent configurables et servent à l'envoi. À consigner (Conséquences) et à mesurer (requête S-3). |
| `licence.SyncApiKeyAuthFilter`, `SecondaryServer`, `EnrollmentController` (`POST /api/sync/enroll`), `EtatLicenceLocale.cleApiSync` | Décision 4 : registre des serveurs et clé d'API restent dans `licence`. Après la tâche 2, la chaîne `syncApiFilterChain` ne sert plus que `/api/sync/enroll` (`permitAll`). | Conservés. La ligne `.requestMatchers("/api/sync/events").hasRole(SyncApiKeyAuthFilter.ROLE)` part (tâche 2) : la route tombe sur `anyRequest().denyAll()`. Sans clé valide : 401, comme aujourd'hui (`LicenceApiKeyAuthFilterTest:95`, `DistributionControllerTest:421-424` restent verts sans changement). Avec une clé valide : 403 au lieu d'un contrôleur. Un ancien serveur dont l'outbox pousse encore des événements reçoit 403 (requête S-5). |
| `commun.Syncable` | Seules `Request` et `Comment` l'étendent ; `SecondaryServer` ne le cite qu'en javadoc. | Supprimé en tâche 5. |
| Champs de `customers.Customer` lus seulement par le bloc | `ninjaOrganizationId` ; `isSupplier` et les 7 champs `supplier*` (+ enum `ApiType`) ; `isEsn` ; `defaultHourlyRate` ; `isVatExempt()`, `getDefaultVatMention()` (factures) ; `isProspect` et `prospectStatus` (+ enum `ProspectStatus`), écrits seulement par `request.PublicRequestController` et lus par `CustomerRepository.findAllContacts`/`searchAllContacts` et une assertion de `FicheClientEcransTest:106`. Toutes les colonnes correspondantes de `customers` sont **nullables, sans défaut requis** (V1 l. 657-693) ; les CHECK `customers_prospect_status_check` et `customers_supplier_api_type_check` acceptent NULL. | **Tâche 5**, selon la décision D1. `isCustomer` (lu par `findCustomers`, liste de rattachement d'un serveur, `GestionServeursController:72`) et `fiscalZone`/`FiscalZone` (formulaire de la fiche, `CustomerController:106-131`) **restent**. |
| Méthodes du socle sans appelant après la vague | `CustomerRepository.findByCompanyNameContainingIgnoreCase` (seul `RequestManagerController`), `findByNinjaOrganizationIdIsNotNull` (`ninja`), `findSuppliers` (`supplier`, `connector`, `product`) ; `SiteRepository.findByCustomerIdAndNameContainingIgnoreCase` (`request`) ; `UserRepository.findByRoleNameIn` (`TicketController`, `InterventionController`) ; `SecondaryServerRepository.findByRoleAndStatutAndCustomerId` (`RequestSyncListener`) ; `InscriptionSocieteService.controlerIdentitePartenaire` (branche ESN). Vérifié aussi dans `src/test` et `plugins-*`. | Retirées : la dernière en tâche 3, `findByRoleAndStatutAndCustomerId` en tâche 2, les autres en tâche 5. |
| Tests du socle qui écrivent en SQL brut dans des tables du bloc | `InscriptionNonVerifieeTest:164,578` (`requests`), `RepriseRegistreServiceTest:66,113,175`, `RapportDoublonsServiceTest:47`, `CreationCompteDistanteTest:182-184` (`partner_esns`), `DemarrageTablesMetierAbsentesTest` (masque `requests`, `interventions`, `shop_orders`, `payment_configs`, `vat_rates`). Aucun ne dépend d'une classe du bloc. | **Gardés** tels quels (sauf `taux_de_tva_toujours_semes`, tâche 4) : ils restent valides tant que les tables existent. **À adapter avant la V24** (plan de la vague 4). |
| Clés étrangères du bloc vers le socle | `customers` (13 colonnes : `requests`, `orders`, `invoices`, `subscriptions`, `interventions`, `appointments`, `shop_orders`, `shop_vendors`, `shop_products.vendor_id`, `platform_connectors`, `supplier_products.supplier_id`…), `users` (9), `teams` (`requests.assigned_team_id`, `orders.team_id`), `contacts`, `sites`, `tenants` (11 tables de compta), `mail_accounts` (`mail_messages.account_id`). Aucune `ON DELETE`. | Inchangé : elles continuent de bloquer la suppression d'une fiche, d'un utilisateur, d'une équipe, d'un contact, d'un site, d'un tenant ou d'un compte de messagerie référencés, et **plus aucun écran ne peut retirer ces lignes** jusqu'à la V24 (requête S-6). `auth.InscriptionSocieteService.liberer` et `plateforme.ReferencesEntrantes` lisent le catalogue PostgreSQL : comportement inchangé. |
| Données semées par le bloc | `VatRateInitializer` (6 taux), `SubscriptionCategoryInitializer`, `PricingRuleInitializer` ; `DataInitializer:47-61` retouche des contraintes de `interventions`, `shop_orders`, `payment_configs`. | Les initialiseurs partent avec leurs paquets ; les lignes déjà semées restent (V24). Les `ALTER` de `DataInitializer` partent en tâche 4 (la ligne `page_blocks`, du socle, reste). |
| Tâches planifiées qui disparaissent | `request.MailService` (relève), `accounting.QontoSyncScheduler`, `connector.SyncSchedulerService`, `ninja.NinjaOneSyncService`, `appointment.CalendarSyncService`, `sync.SyncOutboxScheduler`. | Aucune autre tâche `@Scheduled` du socle ne change ; le planificateur `taskScheduler` d'`AppConfig` reste seul. |
| `shop.base-url` | Lue aussi par `pages.SitemapController:16` (socle). | **Conservée** (renommage hors périmètre). `shop.name` (seul `shop`) part en tâche 6. |
| `/{slug}` après le retrait de `permitAll("/boutique")` | `/boutique` (un segment) tombe dans `/{slug}` (`permitAll`) → `PublicPageController` → 404, **ou la page publique de slug `boutique` si elle existe** (masquée jusqu'ici). `/boutique/**`, `/api/v1/shop/**`, `/api/stripe/webhook/**` tombent dans `anyRequest().authenticated()` : redirection `/login` pour un anonyme. `/public/demande` reste sous `/public/**` (`permitAll`) → 404. | Accepté (aucun client en production). Requête S-8 pour la page de slug `boutique`. |

## Review Focus

Les 5 risques les plus probables :
1. **Démarrage sur une base déployée et sur le poste local (tâche 4).** Retirer `sync-id-backfill-migration.sql` sans
   retirer la propriété qui le cite fait échouer le démarrage (« No schema scripts found »). Vérifier le fichier
   exemple, le fichier local (compte `grep -c` = 0 après), et l'absence de surcharge sur les serveurs (S-1). Le
   démarrage deux fois sur `site_essai_maj` semée (tâche 7) le prouve.
2. **Sécurité de la chaîne web et CSRF (tâches 2, 3, 4).** Chaque règle retirée (`/boutique`, `/api/v1/shop/**`,
   `/api/stripe/webhook/**`, `/api/sync/events`, `/register/confirm`, `csrfCible` `/intra/esns/**` et
   `/intra/registrations/**`, `modulesHorsSocle`) ne doit rien ouvrir : seuls des `permitAll` et des exclusions
   partent, aucune règle n'est ajoutée ni déplacée. Les chemins sortis de `modulesHorsSocle` exigent désormais le jeton
   (preuve : `CsrfCibleCheminsTest`). Un anonyme ne doit plus recevoir 2xx sur aucune route du bloc
   (`ModulesRetiresVague3Test`).
3. **Exhaustivité de la suppression massive (tâche 4).** Liste exacte des dossiers supprimés, rien d'autre supprimé,
   liste fermée des 13 fichiers modifiés ; outil « liens morts » vide ; aucun gabarit du socle n'inclut un fragment
   supprimé ; le jar construit **avec `clean`** n'embarque plus aucun gabarit du bloc.
4. **Fiche société (tâche 5).** Une fiche existante dont les colonnes fournisseur, NinjaOne, ESN ou prospect sont
   remplies se charge, s'enregistre par l'écran et garde ses valeurs (Hibernate n'écrit que les colonnes mappées) ; la
   liste `/intra/customers` suit la décision D1 ; la liste de rattachement des serveurs (`findCustomers`) ne change pas.
5. **Pertes de fonction non annoncées.** La relève des courriels entrants, l'inscription en ligne des ESN, la boutique
   publique et son paiement Stripe, le formulaire public de demande et l'API vendeurs disparaissent : ils doivent
   figurer dans « Ce qui disparaît » et « Conséquences », et les requêtes serveur S-2 à S-9 doivent être passées
   **avant** le déploiement.

## Pré-vol : fichiers partagés entre tâches (exécution séquentielle obligatoire)

| Fichier | Tâches | Zones (repérer par contenu : les numéros de ligne glissent) |
|---|---|---|
| `config/SecurityConfig.java` | 2, 3, 4 | 2 : ligne `/api/sync/events` de `syncApiFilterChain` ; 3 : `csrfCible` `/intra/registrations/**` + son commentaire, `"/register/confirm"` de la ligne `permitAll` ; 4 : `csrfCible` `/intra/esns/**`, `modulesHorsSocle`, lignes `/boutique`, `/api/v1/shop/**`, `/api/stripe/webhook/**`, javadoc de `csrfCible` |
| `ModularityTests.java` | 2, 4 | `"sync"` en 2, `"request"` en 4 (liste et javadoc) |
| `config/ModulesRetiresVague3Test.java` | 2 (création), 3, 4 | chaque tâche ajoute ses méthodes |
| `config/CsrfCibleTest.java`, `CsrfCibleCheminsTest.java`, `CsrfGabaritsTest.java` | 4 | — |
| `customers/Customer.java`, `CustomerRepository.java`, `SiteRepository.java`, `user/UserRepository.java` | 5 seulement | exige que le bloc soit parti |
| `pom.xml`, `application.properties.example` | 4 (ligne `schema-locations`), 6 (propriétés et dépendances) | zones disjointes |

Ordre imposé : 1 → 2 → 3 → 4 → 5 → 6 → 7. Les tâches 2 et 3 sont indépendantes l'une de l'autre, mais toutes deux
touchent `SecurityConfig` et `ModulesRetiresVague3Test` : on garde l'ordre.

---

### Task 1: mesure de départ ; les tests du socle ne visent plus aucune route du bloc

Trois tests du socle utilisent une route du bloc comme simple « route d'exemple ». On les fait viser une route du socle
**avant** toute suppression : ils restent verts avant et après, et les tâches suivantes n'ont plus à y toucher.

**Fichiers :**
- Modifier : `src/test/java/com/logicielpourtous/site/config/SocleDroitsIntraTest.java` :
  `admin_accede_a_tout` (l. 114) : remplacer `get("/intra/tickets")` par `get("/intra/teams")` (attendu 200).
  `technicien_refuse_sur_les_ecrans_d_administration` (l. 58) : retirer `"/intra/tickets"` de la liste (les sept autres
  écrans restent).
- Modifier : `src/test/java/com/logicielpourtous/site/features/auth/ChoixSocieteControllerTest.java:126` : remplacer
  `get("/api/v1/shop/produits")` par `get("/api/v1/sonde")` (route inexistante hors de toute chaîne d'API : c'est le
  filtre de sélection qui refuse les `/api/**`, avant toute recherche de contrôleur ; attendu 403 inchangé). Mettre à
  jour le commentaire si besoin.
- Ne pas toucher : `FicheClientEcransTest:75` (assertions d'absence de liens, toujours vraies) ; `PagesPubliquesTest:48,75`
  (absence de `/boutique`, toujours vraie) ; `ConnexionParDefautAutheliaTest:86` (paramètre `redirect=/boutique/commande`
  qui teste le refus d'une redirection, sans dépendre du module) ; `AuthApiAppartenanceTest` (`/api/v1/mobile/interventions`,
  chaîne mobile).

- [ ] **Étape 1 : mesure de départ** (HEAD de la branche, avant toute modification ; consigner les chiffres, ils
  servent à la tâche 7). **Avec `clean`** :
  ```bash
  cd C:/Users/nicolas/Desktop/springboot/site-depot-neuf
  git ls-files src/main/java | wc -l; git ls-files src/main/resources/templates | wc -l; git ls-files src/test/java | wc -l
  export JAVA_HOME="C:\Users\nicolas\scoop\apps\temurin25-jdk\current"; export MAVEN_OPTS=-Xmx512m
  ~/.m2/wrapper/dists/apache-maven-3.9.9/3477a4f1/bin/mvn -B -o -q -Dskip.npm=true -DskipTests clean package
  ls -l target/site-0.0.1-SNAPSHOT.jar
  unzip -l target/site-0.0.1-SNAPSHOT.jar | grep -c 'BOOT-INF/classes/.*\.class$'
  unzip -l target/site-0.0.1-SNAPSHOT.jar | grep 'BOOT-INF/lib/.*\.jar$' | awk '{print $4}' | sort > <scratchpad>/v3-libs-depart.txt; wc -l < <scratchpad>/v3-libs-depart.txt
  cp target/site-0.0.1-SNAPSHOT.jar <scratchpad>/essai-maj/site-v136.jar
  ```
  Valeurs attendues pour les fichiers suivis : **567 Java, 192 gabarits, 221 tests**. Référence de la vague 2 : jar
  141 857 209 o, 844 classes, 204 bibliothèques (v1.35 et v1.36 ont pu changer légèrement ces chiffres : mesurer).
  **Vérifier la sortie elle-même** (taille et date du jar). Le jar copié sert de témoin à la tâche 7.
- [ ] **Étape 2 : modifier** les deux tests.
- [ ] **Étape 3 : vérifier** — `run.sh SocleDroitsIntraTest`, `run.sh ChoixSocieteControllerTest` : verts.
  `grep -rnE "/intra/tickets|/api/v1/shop" src/test/java/com/logicielpourtous/site/config/SocleDroitsIntraTest.java src/test/java/com/logicielpourtous/site/features/auth/ChoixSocieteControllerTest.java` : vide.
- [ ] **Étape 4 : commit** — `test: les tests du socle ne visent plus de route des modules metier`.

---

### Task 2: suppression de la synchronisation des tickets (`sync`)

Décision 4 : le registre des serveurs et la clé d'API sont déjà dans `licence` (vague 0) ; il ne reste dans `sync` que
le moteur qui transporte des tickets (outbox, conflits, versions connues, réception `/api/sync/events`, client REST).
Personne ne l'importe. `request` continue de publier `RequestChangedEvent`/`CommentAddedEvent`, sans écouteur jusqu'à
la tâche 4 : sans effet.

**Fichiers :**
- Supprimer : `src/main/java/com/logicielpourtous/site/features/sync/` (16 fichiers : `RequestSyncApplier`,
  `RequestSyncListener`, `RequestSyncPayload`, `RequestSyncPayloadMapper`, `RestSyncClient`, `SyncClient`,
  `SyncConflict`, `SyncConflictRepository`, `SyncEventsController`, `SyncOutboxEntry`, `SyncOutboxEntryRepository`,
  `SyncOutboxScheduler`, `SyncReceptionService`, `SyncVersionConnue`, `SyncVersionConnueRepository`, `package-info`)
- Supprimer : `src/test/java/com/logicielpourtous/site/features/sync/` (9 fichiers : `ConflictDetectionTest`,
  `EndToEndTwoInstancesTest`, `RequestSyncListenerTest`, `RequestSyncPayloadMapperTest`,
  `RestSyncClientIntegrationTest`, `RestSyncClientRetryAfterTest`, `SyncEntitiesPersistenceTest`,
  `SyncEventsControllerTest`, `SyncOutboxSchedulerTest`)
- Supprimer : `src/main/resources/application-sync-client.properties`, `src/main/resources/application-sync-partner.properties`
  (profils propres au moteur ; vérifier d'abord `grep -rn "sync-client\|sync-partner" src .github nas-package docs/*.md` :
  seules leurs propres lignes doivent répondre)
- Modifier : `src/main/java/com/logicielpourtous/site/config/SecurityConfig.java`, `syncApiFilterChain` : supprimer la
  ligne `.requestMatchers("/api/sync/events").hasRole(SyncApiKeyAuthFilter.ROLE)`. Garder la chaîne, son
  `securityMatcher`, le `permitAll` de `POST /api/sync/enroll`, `anyRequest().denyAll()` et le filtre (décision 4).
  Ajuster le commentaire de section : la chaîne ne sert plus que l'enrôlement.
- Modifier : `src/main/java/com/logicielpourtous/site/features/licence/SecondaryServerRepository.java:29-30` : supprimer
  `findByRoleAndStatutAndCustomerId` (seul appelant : `RequestSyncListener`) et les imports devenus inutiles.
- Modifier : `src/test/java/com/logicielpourtous/site/ModularityTests.java:41` : retirer `"sync"` de
  `MODULES_VERIFIES` ; javadoc l. 13 sans `sync`.
- Modifier : `src/test/java/com/logicielpourtous/site/features/licence/EndToEndLicenceTest.java` (`@Disabled`) :
  supprimer la méthode `uneRequestCreeeCoteClientApparaitCotePartenaireAvecLeBonCustomerId` (l. 227-245, elle appelle
  `/api/intra/tickets`, disparu en vague 0) et son paragraphe de mode d'emploi (l. 88-90) ; les `{@link …sync.…}` de la
  javadoc deviennent `{@code …}`.
- Créer : `src/test/java/com/logicielpourtous/site/config/ModulesRetiresVague3Test.java`
- Ne pas toucher : `licence/{SecondaryServer, SyncApiKeys, SyncApiKeyAuthFilter, EnrollmentController,
  LicenceBootstrap, LicenceDecouverteScheduler, EtatLicenceLocale}` (javadoc qui cite `RestSyncClient` : texte
  historique, laissé), `LicenceApiKeyAuthFilterTest`, `DistributionControllerTest` (voir Hypothèses : 401 inchangé),
  `beforeEachMigrate.sql` (vague 4), `application-licence-*.properties` (commentaires sur `app.sync.*` : vague 4).

**Interfaces :**
- `ModulesRetiresVague3Test` : `@SpringBootTest @AutoConfigureMockMvc @Transactional`. Aide `compte(String role)`
  recopiée de `ModulesRetiresVague2Test` (tenant persisté, `CustomUserDetails`, rôle de type `ESN`, adresse
  `modules-retires-v3-…`). Javadoc : « Routes des modules retirés en vague 3 : absentes ou fermées, routes voisines du
  socle intactes. »
- Après la tâche : `GET`/`POST /api/sync/events` sans clé → 401 (inchangé) ; `POST /api/sync/enroll` répond comme avant.

- [ ] **Étape 1 : test qui échoue** — (retirer `"sync"` de `MODULES_VERIFIES` ne fait rien échouer : ce n'est pas le
  test rouge.) Le test rouge est `ModulesRetiresVague3Test.synchronisation_des_tickets_retiree` : POST `/api/sync/events` avec
  l'en-tête `X-Sync-Api-Key` d'un `SecondaryServer` **actif** persisté dans le test (`SyncApiKeys.generate()`/`hash`)
  et un corps JSON vide → attendu `403` (aujourd'hui le contrôleur répond, 2xx ou 400). Et `enrolement_intact` :
  POST `/api/sync/enroll` avec un code inconnu → même statut qu'aujourd'hui (consigner le statut réel avant la
  suppression et l'attendre ensuite). Lancer `run.sh ModulesRetiresVague3Test` : le premier échoue.
- [ ] **Étape 2 : supprimer et modifier** selon la liste.
- [ ] **Étape 3 : vérifier**
  - `grep -rnE "features\.sync\b|RequestSync|SyncOutbox|SyncConflict|SyncVersionConnue|SyncReception|RestSyncClient|SyncEventsController|findByRoleAndStatutAndCustomerId|/api/sync/events" src/main/java src/test/java plugins-*/src` :
    seules répondent les javadocs historiques de `licence` (texte, sans `{@link}`) et les deux tests qui prouvent le 401
    sur `/api/sync/events`. Consigner chaque ligne.
  - `ls src/main/java/com/logicielpourtous/site/features/sync src/test/java/com/logicielpourtous/site/features/sync` : absents.
  - Lancer `run.sh ModulesRetiresVague3Test`, `run.sh EnrollmentControllerTest`, `run.sh LicenceApiKeyAuthFilterTest`,
    `run.sh LicenceDecouverteSchedulerTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: suppression de la synchronisation des tickets entre serveurs`.

---

### Task 3: suppression de l'inscription des ESN (`registration`)

Décisions 8 et 9. Le seul import Java du socle vers le bloc est coupé ici. Les partenaires ne se créent plus que par
le cadre `clients` (création des partenaires du lot B, `clients.CreationPartenaireService`, exposée aux plugins par
`GestionPartenairesContratImpl`). L'inscription des clients (`/register`, onglet client) ne change pas.

**Fichiers :**
- Supprimer : `src/main/java/com/logicielpourtous/site/features/registration/` (3 fichiers : `SubscriptionRequest`,
  `SubscriptionRequestController`, `SubscriptionRequestRepository`)
- Supprimer : `src/main/resources/templates/intra/registrations/list.html`, `src/main/resources/templates/feature/auth/register-confirm.html`
- Supprimer : `src/test/java/com/logicielpourtous/site/features/registration/SubscriptionRequestSecuriteTest.java` (le
  dossier disparaît), `src/test/java/com/logicielpourtous/site/features/auth/InscriptionEsnTest.java`
- Modifier : `src/main/java/com/logicielpourtous/site/features/auth/AuthController.java` : retirer les imports l. 14-15,
  le champ, le paramètre et l'affectation `subscriptionRequestRepository` (constructeur explicite : la virgule de fin
  du paramètre précédent suit), la méthode `registerEsn` et son commentaire de section (l. 191-254), le
  `@GetMapping("/register/confirm")` (l. 92-95). Dans `register(...)` : retirer `accountType`, `phone`, `plan` et le
  `if ("ESN"…)` ; la méthode appelle directement `registerClient`. Un ancien formulaire qui enverrait encore
  `accountType=ESN` tombe dans l'inscription client (Spring ignore les paramètres inconnus) et reçoit « Tous les champs
  sont obligatoires » faute de mot de passe : accepté.
- Modifier : `src/main/java/com/logicielpourtous/site/features/auth/InscriptionSocieteService.java:263-276` : supprimer
  `controlerIdentitePartenaire` (plus d'appelant). **Garder** `refuserSiSocieteConnue` (appelé par
  `clients.AnnuaireClientsContratImpl:164,175`).
- Modifier : `src/main/resources/templates/feature/auth/register.html` : supprimer la carte « Je suis une ESN »
  (`#cardEsn`), le bloc « Formulaire ESN » (`#formEsn`, `#esnForm`, choix du plan), les styles `.selected-esn` et
  `.plan-card`, et dans le script `selectPlan`, `validateEsn` et les branches `'ESN'` de `selectType`. Si seule la
  carte client reste, supprimer le sélecteur de type et afficher directement le formulaire client ; garder
  `activeType`/`champErreur` tels que `registerClient` les pose (les conditions `activeType != 'ESN'` deviennent
  inutiles : les simplifier). Garder intacts le captcha, le jeton CSRF (`th:action`) et l'en-tête.
- Modifier : `src/main/java/com/logicielpourtous/site/config/SecurityConfig.java` : retirer
  `chemins.matcher("/intra/registrations/**")` et son commentaire de `csrfCible` ; retirer `"/register/confirm"` de la
  ligne `permitAll` des pages publiques (l. 400).
- Modifier : `src/test/java/com/logicielpourtous/site/features/auth/DemandeSocieteConnueTest.java` : supprimer
  `demandeEsn_conserveSirenEtTva`, le champ `subscriptionRequests` et les imports `registration.*` ; javadoc de la
  classe : « Données de l'inscription autonome : demande « société connue ». »
- Ne pas toucher : `InscriptionFormulaireTest:121`, `InscriptionClientControllerTest:45` (ils envoient
  `accountType=CLIENT`, paramètre désormais ignoré : toujours verts) ; `V6__inscription_autonome.sql` (colonnes de
  `subscription_requests`, table conservée) ; `RepriseRegistreServiceTest`, `RapportDoublonsServiceTest`,
  `CreationCompteDistanteTest` (SQL brut `partner_esns`, voir Hypothèses).

- [ ] **Étape 1 : test qui échoue** — dans `ModulesRetiresVague3Test` :
  - `inscription_esn_retiree` : ADMIN, GET `/intra/registrations` → 404 (aujourd'hui 200 sur un Maître, 404 ailleurs :
    vérifier le rôle de serveur du contexte de test ; si le contexte n'est pas Maître, tester plutôt que le corps de
    GET `/register` ne contient ni `Je suis une ESN` ni `name="plan"`, qui discrimine dans tous les cas).
  - `inscription_client_intacte` : anonyme, GET `/register` → 200 et le corps contient `name="password"`.
  - Lancer `run.sh ModulesRetiresVague3Test` : `inscription_esn_retiree` échoue.
- [ ] **Étape 2 : supprimer et modifier** selon la liste.
- [ ] **Étape 3 : vérifier**
  - `grep -rnE "features\.registration\b|SubscriptionRequest|subscriptionRequest|registerEsn|controlerIdentitePartenaire|register-confirm|/register/confirm|/intra/registrations|esnForm|cardEsn|selectPlan" src plugins-*/src` :
    seules répondent les lignes `subscription_requests` de `V1__baseline.sql` et `V6__inscription_autonome.sql`.
  - Lancer `run.sh ModulesRetiresVague3Test`, `run.sh InscriptionFormulaireTest`, `run.sh InscriptionClientControllerTest`,
    `run.sh DemandeSocieteConnueTest`, `run.sh CsrfCibleTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: suppression de l'inscription en ligne des ESN`.

---

### Task 4: suppression du bloc (13 paquets du cycle, `esn`, `vatrate`, `payment`)

Un seul commit, mécanique : on supprime les 16 paquets et tout ce qui n'appartient qu'à eux, et on modifie dans le socle
**seulement** ce qui est nécessaire pour compiler, démarrer, passer les tests et ne laisser ni règle ni script morts.
Rien d'autre (la purge de `Customer` est la tâche 5, les dépendances Maven la tâche 6).

**Fichiers — suppressions (tranches de relecture) :**

| Tranche | Dossiers / fichiers supprimés | Java | Gabarits |
|---|---|---|---|
| T4-a Support | `features/request/` (24), `features/subscription/` (13), `features/ninja/` (9) ; gabarits `intra/tickets/` (3), `feature/requests/` (3), `feature/manager/` (2), `intra/subscriptions/` (1), `feature/subscription/` (3), `feature/customers/subscriptions/` (1), `feature/ninja/` (1), `intra/devices/` (1), `espace/devices.html`, `public/demande.html`, `public/demande-confirm.html` | 46 | 18 |
| T4-b Terrain | `features/intervention/` (9), `features/appointment/` (4), `features/esn/` (3) ; `intra/interventions/` (3), `intra/marketplace/` (1), `intra/appointments/` (1), `intra/esns/` (1) | 16 | 6 |
| T4-c Compta | `features/accounting/` (46), `features/invoice/` (7), `features/purchase/` (6), `features/vatrate/` (4), `features/payment/` (3) ; `intra/accounting/` (28), `intra/invoices/` (4), `intra/supplier-invoices/` (4), `intra/vat-rates/` (1), `intra/payment/` (2) | 66 | 39 |
| T4-d Commerce | `features/shop/` (22), `features/order/` (5), `features/product/` (6), `features/supplier/` (16), `features/connector/` (9) ; `boutique-layout.html`, `boutique/` (6), `intra/shop/` (6), `intra/orders/` (6), `intra/products/` (4), `intra/suppliers/` (5), `intra/sync/` (2) | 58 | 30 |
| T4-e Tests et scripts | `src/test/.../features/request/` (3 : `RequestFormVersionTest`, `RequestSyncIdBackfillMigrationTest`, `RequestSyncIdTest`), `src/test/.../features/supplier/` (1 : `ingram/IngramClientTest`) ; `src/main/resources/sync-id-backfill-migration.sql` | — | — |
| **Total** | | **186** | **93** |

(Chemins Java sous `src/main/java/com/logicielpourtous/site/`, gabarits sous `src/main/resources/templates/`.
`intra/sync/` est l'écran des connecteurs de catalogue du paquet `connector`, sans rapport avec le paquet `sync`.)

**Fichiers — modifications, liste fermée (10 fichiers suivis, n° 1 à 10 ; `Syncable.java` seulement si sa javadoc
devient fausse ; plus le fichier local non suivi n° 13) :**
1. `config/SecurityConfig.java` : dans `csrfCible`, retirer `chemins.matcher("/intra/esns/**")` et « la gestion des
   ESN/tenants » de la javadoc ; supprimer la méthode `modulesHorsSocle` et sa javadoc, et retourner
   `new AndRequestMatcher(methodeModifiante, ecransSensibles)` (retirer l'import `NegatedRequestMatcher` s'il devient
   inutile) ; chaîne web : la ligne `"/boutique", "/boutique/**", "/sitemap.xml", "/robots.txt"` devient
   `"/sitemap.xml", "/robots.txt"` ; supprimer les lignes `/api/v1/shop/**` et `/api/stripe/webhook/**`.
2. `config/DataInitializer.java:45-61` : supprimer les `ALTER TABLE` de `interventions` (4), `shop_orders` (1),
   `payment_configs` (5) et leurs commentaires de paquet ; **garder** la ligne `page_blocks` (socle) et le commentaire
   général au-dessus ; retirer le commentaire « Les taux de TVA sont semés par VatRateInitializer ».
3. `src/main/resources/application.properties.example` : supprimer la ligne 97
   (`spring.sql.init.schema-locations=…`) et réécrire le commentaire l. 89-96 (le schéma vient de Flyway et du callback
   `beforeEachMigrate.sql` ; aucun script `spring.sql.init` n'est plus livré).
4. `src/test/java/com/logicielpourtous/site/ModularityTests.java` : retirer `"request"` de `MODULES_VERIFIES` ; javadoc
   sans `request` (les modules vérifiés : `commun`, `licence`, `plateforme`, `team`, `mail`, `customers`, `pages`,
   `intra`, `espace`) et sans l'exemple de cycle `request <-> …`.
5. `src/test/java/com/logicielpourtous/site/config/CsrfCibleTest.java` : supprimer `postGestionDesEsnSansJeton_estRefuse` ;
   retirer `"/intra/esns"` du tableau de `pagesCibleesDonnentUnJetonAChaqueFormulairePost` (l. 85).
6. `src/test/java/com/logicielpourtous/site/config/CsrfCibleCheminsTest.java:80-83` : retirer de `NON_EXIGES` les
   cinq entrées `/intra/customers/1/requests…`, `…/subscriptions…` et `"POST /espace/devices"`, et **les ajouter à
   `MODIFIANTS`** : sans `modulesHorsSocle`, ces chemins tombent sous `/intra/customers/**` et `/espace/**`, donc
   exigent le jeton (preuve qu'aucune exclusion ne subsiste). Javadoc de `NON_EXIGES` sans « modules hors socle ».
7. `src/test/java/com/logicielpourtous/site/config/CsrfGabaritsTest.java:36-45` : `ECRANS_EXCLUS` et `CHEMIN_EXCLU`
   n'ont plus d'objet : supprimer les deux constantes et leurs usages (l. 97, 126, 145, 279) en gardant la logique
   (`vise` = `CHEMIN_COUVERT` seul ; `ECRANS_COUVERTS` seul).
8. `src/test/java/com/logicielpourtous/site/config/DemarrageTablesMetierAbsentesTest.java` : supprimer
   `taux_de_tva_toujours_semes` ; garder les deux autres tests tels quels (les tables existent encore ; ils prouvent que
   `beforeEachMigrate.sql` et `initDatabase` tolèrent leur absence, utile avant la V24).
9. `src/test/java/com/logicielpourtous/site/config/ModulesRetiresVague2Test.java` : supprimer
   `liste_des_tickets_sans_regles_de_routage` (l'écran des tickets disparaît ; repris par la vague 3). Garder
   `routage_des_tickets_retire` (`is4xxClientError()` : 404 désormais, toujours vrai).
10. `src/test/java/com/logicielpourtous/site/config/ModulesRetiresVague3Test.java` : méthodes de l'étape 1.
11. `src/test/java/com/logicielpourtous/site/features/customers/FicheClientEcransTest.java` : rien à changer (ses
    assertions d'absence restent vraies). **Ne pas le modifier** ; il est listé pour être lancé.
12. `src/main/java/com/logicielpourtous/site/features/commun/Syncable.java` : **ne pas supprimer ici** (tâche 5) ;
    retirer seulement la mention de `sync-id-backfill-migration.sql` de la javadoc l. 50 si elle devient fausse.
13. Fichier local non suivi `src/main/resources/application.properties` : **retouche faite par le contrôleur**, jamais
    affichée : supprimer l'unique ligne `spring.sql.init.schema-locations=classpath:sync-id-backfill-migration.sql`
    (par exemple `sed -i '/^spring\.sql\.init\.schema-locations=classpath:sync-id-backfill-migration\.sql$/d'`), puis
    contrôler `grep -c "sync-id-backfill" src/main/resources/application.properties` = 0. Sans cette retouche, tout
    démarrage local (tests compris) échoue après la suppression du script.

(Le n° 11 n'est pas modifié, il est seulement lancé.)

**Interfaces / comportements après la tâche :**
- ADMIN : `/intra/tickets`, `/intra/subscriptions`, `/intra/accounting/plan`, `/intra/invoices`, `/intra/orders`,
  `/intra/shop/orders`, `/intra/products`, `/intra/suppliers`, `/intra/supplier-invoices`, `/intra/sync`,
  `/intra/interventions`, `/intra/marketplace`, `/intra/appointments`, `/intra/devices`, `/intra/esns`,
  `/intra/payment`, `/intra/vat-rates`, `/admin/ninja`, `/admin/subscription-plans`, `/admin/subscription-categories`,
  `/admin/request-manager` → 404. `/intra/customers/{id}/requests` et `/intra/customers/{id}/subscriptions` → 404.
  Non-ADMIN sur `/intra/**` : 403, comme avant.
- `/espace/devices` (CLIENT, GESTIONNAIRE) → 404.
- Anonyme : `/boutique` → 404 (sauf page publique de slug `boutique`), `/boutique/panier`, `/api/v1/shop/products`,
  `POST /api/stripe/webhook/1` → redirection `/login` (jamais 2xx) ; `/public/demande` → 404.

- [ ] **Étape 1 : test qui échoue** — dans `ModulesRetiresVague3Test` :
  - `ecrans_intra_du_bloc_retires` : ADMIN, GET sur chaque URL `/intra/…` et `/admin/…` de la liste ci-dessus → 404
    (aujourd'hui 200 ou 3xx selon l'écran).
  - `onglets_de_la_fiche_client_retires` : ADMIN, fiche persistée, GET `/intra/customers/{id}/requests` et
    `/intra/customers/{id}/subscriptions` → 404.
  - `espace_materiel_retire` : GESTIONNAIRE, GET `/espace/devices` → 404 (ou 4xx : consigner le code réel ; le contexte
    d'espace peut exiger une fiche liée).
  - `routes_publiques_du_bloc_fermees` : anonyme, GET `/boutique` → 404 ; GET `/boutique/panier`,
    GET `/api/v1/shop/products`, POST `/api/stripe/webhook/1` → `3xx` vers `/login` ; GET `/public/demande` → 404.
  - `socle_intact` : ADMIN, GET `/intra/customers`, `/intra/teams`, `/intra/mail/templates`, `/intra/users` → 200 ;
    anonyme GET `/`, `/sitemap.xml`, `/register` → 200.
  - Lancer `run.sh ModulesRetiresVague3Test` : les quatre premiers échouent, `socle_intact` passe.
  - Retirer aussi `"request"` de `MODULES_VERIFIES` puis lancer `run.sh ModularityTests` : vert (le module existe
    encore mais n'est plus vérifié) — ce n'est pas un test rouge, seulement une préparation.
- [ ] **Étape 2 : supprimer** les dossiers et fichiers du tableau (par exemple `git rm -r -q` dossier par dossier),
  **modifier** la liste fermée, puis faire faire au contrôleur la retouche n° 13.
- [ ] **Étape 3 : vérifier**
  - Imports et noms complets :
    `grep -rnE "site\.features\.(request|subscription|ninja|invoice|accounting|purchase|supplier|connector|product|shop|order|intervention|appointment|esn|vatrate|payment)\b" src plugins-sdk plugins-bonjour plugins-clients plugins-partenaires agent --include=*.java --include=*.html --include=*.xml --include=*.properties` :
    vide.
  - Outil « liens morts » : vide en entier (tâches 2, 3 et 4 faites).
  - Inclusions : `grep -rnE "~\{ *(intra/(tickets|accounting|invoices|orders|shop|products|suppliers|supplier-invoices|sync|interventions|marketplace|appointments|esns|subscriptions|devices|payment|vat-rates)|boutique|feature/(requests|manager|subscription|ninja|customers/subscriptions)|espace/devices|public/demande)" src/main/resources/templates` : vide.
  - Script : `grep -rn "sync-id-backfill" src .github nas-package Dockerfile` : vide (hors `docs/superpowers`) ;
    `grep -c "sync-id-backfill" src/main/resources/application.properties` = 0.
  - Sécurité : `git diff HEAD -- src/main/java/com/logicielpourtous/site/config/SecurityConfig.java | grep '^+' | grep -v '^+++'`
    ne contient aucune ligne `requestMatchers`/`permitAll`/`hasRole` nouvelle (seule la ligne `/sitemap.xml`,
    `/robots.txt` réécrite et le `return` de `csrfCible`).
  - Lancer `run.sh ModulesRetiresVague3Test`, `run.sh CsrfCibleCheminsTest`, `run.sh CsrfGabaritsTest`,
    `run.sh CsrfCibleTest`, `run.sh DemarrageTablesMetierAbsentesTest`, `run.sh ModularityTests` : verts. Puis, si le
    temps le permet, `run.sh FicheClientEcransTest` et `run.sh ModulesRetiresVague2Test` (sinon CI).
- [ ] **Étape 4 : contrôle de la tranche de suppression (à joindre au compte rendu, sert à la relecture)** — sur le
  commit fait :
  ```bash
  B=HEAD~1; H=HEAD; J=src/main/java/com/logicielpourtous/site/features; G=src/main/resources/templates
  # 1) rien d'autre que les 10 fichiers listés n'est modifié ou ajouté
  git diff --name-status $B $H | awk '$1!="D"'
  # 2) chaque dossier supprimé l'est en entier, et n'existe plus
  for d in $J/{request,subscription,ninja,intervention,appointment,esn,accounting,invoice,purchase,vatrate,payment,shop,order,product,supplier,connector} \
           $G/{intra/tickets,feature/requests,feature/manager,intra/subscriptions,feature/subscription,feature/customers/subscriptions,feature/ninja,intra/devices,intra/interventions,intra/marketplace,intra/appointments,intra/esns,intra/accounting,intra/invoices,intra/supplier-invoices,intra/vat-rates,intra/payment,boutique,intra/shop,intra/orders,intra/products,intra/suppliers,intra/sync} \
           src/test/java/com/logicielpourtous/site/features/{request,supplier}; do
    echo "$d avant=$(git ls-tree -r --name-only $B -- $d | wc -l) supprimes=$(git diff --name-only --diff-filter=D $B $H -- $d | wc -l) apres=$(git ls-tree -r --name-only $H -- $d | wc -l)"
  done
  # 3) aucune suppression hors inventaire
  git diff --name-only --diff-filter=D $B $H | grep -vE "^($J/(request|subscription|ninja|intervention|appointment|esn|accounting|invoice|purchase|vatrate|payment|shop|order|product|supplier|connector)/|$G/(intra/(tickets|subscriptions|devices|interventions|marketplace|appointments|esns|accounting|invoices|supplier-invoices|vat-rates|payment|shop|orders|products|suppliers|sync)/|feature/(requests|manager|subscription|ninja|customers/subscriptions)/|boutique/|boutique-layout\.html|espace/devices\.html|public/demande(-confirm)?\.html)|src/test/java/com/logicielpourtous/site/features/(request|supplier)/|src/main/resources/sync-id-backfill-migration\.sql)"
  git diff --name-only --diff-filter=D $B $H | wc -l   # attendu : 186 + 93 + 4 + 1 = 284
  ```
  Attendu : (1) les 10 fichiers de la liste fermée en statut `M` (11 si `Syncable.java`), rien d'autre ;
  (2) `avant` = `supprimes` et `apres=0` sur chaque ligne ; (3) aucune ligne, puis 284.
- [ ] **Étape 5 : commit** — `refactor: suppression des modules metier du bloc (support, terrain, compta, commerce)`.

---

### Task 5: fiche société purgée ; code du socle devenu mort

Décision 1 de la conception, suite de la vague 2. Tâche de nettoyage sans comportement nouveau, **sauf** la liste des
fiches (décision D1). Les colonnes restent en base (V24).

**Fichiers :**
- Modifier : `src/main/java/com/logicielpourtous/site/features/customers/Customer.java` : supprimer
  `isSupplier` (avec `isSupplier()`/`setSupplier`), `ninjaOrganizationId`, `supplierApiType`, `supplierApiKey`,
  `supplierApiUrl`, `supplierApiClientId`, `supplierCustomerNumber`, `supplierCountryCode`, `supplierLastSyncAt`,
  `isEsn` (avec `isEsn()`/`setEsn`), `defaultHourlyRate`, `isVatExempt()`, `getDefaultVatMention()` et, **selon D1**,
  `isProspect` (avec `isProspect()`/`setProspect`) et `prospectStatus`. Garder `isCustomer`, `fiscalZone`,
  `FiscalZone`, `vatNumber` et l'identité légale. Retirer les imports devenus inutiles (`BigDecimal`, `LocalDateTime`,
  `AccessLevel` si plus utilisé — `isCustomer` l'utilise encore). Mettre à jour le commentaire « Dualité client /
  fournisseur » (il ne reste que `isCustomer`).
- Supprimer : `customers/ApiType.java` ; selon D1, `customers/ProspectStatus.java`.
- Modifier : `customers/CustomerRepository.java` : supprimer `findByCompanyNameContainingIgnoreCase`,
  `findByNinjaOrganizationIdIsNotNull`, `findSuppliers`. Selon D1 (option recommandée « toutes les fiches ») :
  `findAllContacts` devient `SELECT c FROM Customer c ORDER BY c.companyName ASC` et `searchAllContacts` perd sa
  condition de type (garder la recherche sur nom, contact, e-mail). Garder `findCustomers` et `findByEmail`.
- Modifier : `customers/SiteRepository.java:17` : supprimer `findByCustomerIdAndNameContainingIgnoreCase`.
- Modifier : `user/UserRepository.java:46-47` : supprimer `findByRoleNameIn` (et `@Param` s'il devient inutile).
- Modifier : `customers/package-info.java` : la phrase sur les colonnes candidates devient « Plus aucun lien vers des
  modules métier ; les colonnes fournisseur, NinjaOne, ESN et prospect de la table `customers` ne sont plus mappées
  (supprimées par la V24). »
- Supprimer : `commun/Syncable.java` ; retirer la mention `{@code Syncable}` de la javadoc de
  `licence/SecondaryServer.java:23` (phrase à reformuler sans la classe).
- Modifier : `src/test/java/com/logicielpourtous/site/features/customers/FicheClientEcransTest.java:106` : selon D1,
  supprimer `assertThat(cree.isProspect()).isFalse();` (garder `isCustomer()`).
- Ne pas toucher : `customers/PublicCustomerController.java:29` (`setDisallowedFields(... "requests*",
  "subscriptions*")` : protection inoffensive, laissée), `InscriptionSocieteService:498-512` (noms de colonnes du
  catalogue, voulu), `CustomerController` (ne lit aucun champ retiré).

**Interfaces :**
- Une nouvelle fiche laisse `NULL` dans les 13 colonnes retirées (toutes nullables). Une fiche existante garde ses
  valeurs, qui ne sont plus affichées ni modifiées ; l'enregistrer par l'écran ne les efface pas.
- Avec D1 « toutes les fiches » : `/intra/customers` liste aussi les anciennes fiches fournisseurs et prospects non
  clientes (aujourd'hui masquées si `is_customer = false` et ni prospect ni ESN). La liste de rattachement des
  serveurs (`findCustomers`, `is_customer = true`) ne change pas.

- [ ] **Étape 1 : test qui échoue (seulement si D1 = « toutes les fiches »)** — dans `FicheClientEcransTest`, ajouter
  `liste_montre_aussi_une_fiche_non_cliente` : persister une fiche, puis la passer en `is_customer = false` par
  `JdbcTemplate` (`UPDATE customers SET is_customer = false, is_supplier = true WHERE id = ?`) ; GET `/intra/customers`
  (ADMIN) → 200 et le corps contient son nom. `run.sh FicheClientEcransTest` : FAIL. (Avec l'autre option de D1, pas de
  test rouge : tâche de nettoyage pure.)
- [ ] **Étape 2 : modifier** selon la liste.
- [ ] **Étape 3 : vérifier**
  - `grep -rnE "isSupplier|setSupplier|findSuppliers|supplierApi|supplierCustomerNumber|supplierCountryCode|supplierLastSyncAt|ApiType|ninjaOrganizationId|NinjaOrganization|isEsn\(\)|setEsn|defaultHourlyRate|isVatExempt|DefaultVatMention|findByRoleNameIn|findByCompanyNameContainingIgnoreCase|findByCustomerIdAndNameContainingIgnoreCase|Syncable" src plugins-*/src` :
    vide, hors `commun/Tenant.java` (`isEsn` du tenant, sans rapport) et, si D1 garde le prospect, `isProspect`.
  - Lancer `run.sh FicheClientEcransTest`, `run.sh ComptesGeresDepuisLesEcransClientsWebTest`,
    `run.sh GestionServeursControllerTest`, `run.sh DataInitializerComptesTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: fiche societe sans champs fournisseur, NinjaOne, ESN ni prospect`.

---

### Task 6: dépendances Maven et propriétés orphelines

**Fichiers :**
- Modifier : `pom.xml:182-203` : supprimer `stripe-java` (seul `accounting` l'importait), `gson` (seul
  `supplier/ingram`), `mindee-api-java` et `google-auth-library-oauth2-http` (seul `purchase`). Vérifié le
  2026-12-11 : aucun import `com.stripe`, `com.google.gson`, `com.mindee`, `com.google.auth`, `com.google.common`,
  `okhttp3`, `org.apache.http`, `org.apache.pdfbox`, `io.opencensus` dans `src/main`, `src/test`, `plugins-*`.
- Modifier : `src/main/resources/application.properties.example` : supprimer `mindee.api-key` (l. 64-65),
  le bloc `google.document-ai.*` (l. 67-73), `shop.name` (l. 122) et `ingram.base-url` avec son commentaire
  (l. 125-128). **Garder** `shop.base-url` (lu par `pages.SitemapController`) et reformuler son commentaire (« URL
  publique du site, utilisée par le plan du site ») ; garder `app.angular.login-redirect` (vague 4).
- Ne pas toucher : `spring-boot-starter-webflux` (`WebClient` : `CaptchaService`, `AuditLogService`, `mail`),
  `springdoc` (`OpenApiConfig`, `MobileAuthController`), `htmx-spring-boot` et `spring-boot-starter-webflux-test`
  (remarques préexistantes de la vague 1, hors périmètre), `migration-reconciliation.sql` et
  `migration-fix-duplicates.sql` (scripts manuels, vague 4).

- [ ] **Étape 1 : arbre avant** — `mvn -B -o -q dependency:tree -DoutputFile=<scratchpad>/v3-arbre-avant.txt`
  (une seule commande Maven ; consigner quelles bibliothèques ne sont tirées que par les quatre dépendances retirées).
- [ ] **Étape 2 : modifier** `pom.xml` et l'exemple de propriétés.
- [ ] **Étape 3 : vérifier** — `grep -nE "stripe|gson|mindee|google-auth" pom.xml` : vide ;
  `grep -nE "^(mindee|google\.document-ai|shop\.name|ingram)" src/main/resources/*.example` : vide ;
  `mvn … dependency:tree -DoutputFile=<scratchpad>/v3-arbre-apres.txt` puis comparer. Lancer `run.sh ModularityTests`
  (compile tout), `run.sh PagesPubliquesTest` (plan du site, `shop.base-url`) : verts.
  Les propriétés retirées et encore présentes dans le fichier local (`grep -cE "^(mindee|shop\.name|ingram|google\.document-ai)"` :
  ne rien afficher d'autre que le compte) ou dans un `app.env` sont inconnues donc ignorées : sans effet.
- [ ] **Étape 4 : commit** — `chore: dependances Stripe, Mindee, Gson et Google Auth retirees`.

---

### Task 7: contrôle de fin de vague (sans code nouveau)

- [ ] **Étape 1 : imports et noms complets** — la commande de la tâche 4 (étape 3), étendue à `sync` et `registration`,
  ne renvoie rien :
  `grep -rnE "site\.features\.(sync|registration|request|subscription|ninja|invoice|accounting|purchase|supplier|connector|product|shop|order|intervention|appointment|esn|vatrate|payment)\b" src plugins-sdk plugins-bonjour plugins-clients plugins-partenaires agent --include=*.java --include=*.html --include=*.xml --include=*.properties`.
  `ls src/main/java/com/logicielpourtous/site/features` ne contient plus que les paquets du socle : `api audit auth
  clients commun customers deploiement error espace identite intra licence mail pages plateforme portal role settings
  sso team theme ui user`.
- [ ] **Étape 2 : liens morts** — l'outil commun de cette vague, puis ceux des vagues 1 et 2 : vides. Recherche
  élargie qui voit `hx-get`, `th:href`, `redirect:` : `grep -rnE "(tickets|accounting|invoices|orders|boutique|products|suppliers|interventions|appointments|esns|subscriptions|devices|vat-rates|registrations|demande)" src/main/resources/templates src/main/java | grep -iE "href|hx-|redirect:|action"` ;
  consigner chaque ligne restante et sa raison (aucune ne doit désigner une route supprimée).
- [ ] **Étape 3 : dépendances et propriétés** — pour chaque `groupId` restant du `pom.xml`, au moins un import dans
  `src/main/java` ou `src/test/java` (ou rôle connu : pilote, démarreur, outil de build). Consigner.
- [ ] **Étape 4 : mesure d'arrivée** — rejouer les commandes de la tâche 1, étape 1 (avec `clean`), liste des
  bibliothèques dans `<scratchpad>/v3-libs-arrivee.txt`, puis `diff <scratchpad>/v3-libs-depart.txt <scratchpad>/v3-libs-arrivee.txt`.
  Valeurs attendues pour les fichiers suivis : **359 Java** (567 − 16 `sync` − 3 `registration` − 186 bloc −
  `Syncable`, `ApiType`, `ProspectStatus` ; 360 si D1 garde `ProspectStatus`), **97 gabarits** (192 − 2 − 93),
  **207 tests** (221 + 1 − 9 − 2 − 4). Classes de `BOOT-INF/classes` : baisse d'au moins 210. Bibliothèques :
  disparition au moins de `stripe-java`, `gson`, `mindee-api-java`, `google-auth-library-oauth2-http`,
  `google-auth-library-credentials` ; probablement aussi `google-http-client`, `google-http-client-gson`,
  `grpc-api`, `grpc-context`, `opencensus-*`, `guava`, `failureaccess`, `listenablefuture`, `j2objc-annotations`,
  `pdfbox` et leurs dépendances (à confirmer par le `diff`, ne rien supposer). Vérifier dans le jar l'absence de
  `templates/boutique/`, `templates/intra/accounting/`, `sync-id-backfill-migration.sql`. Consigner avant/après :
  taille du jar, classes, bibliothèques, liste des bibliothèques disparues.
- [ ] **Étape 5 :** `run.sh ModularityTests` vert. Le contrôleur pousse la branche ; la CI GitHub doit être verte
  (suite complète).
- [ ] **Étape 6 : base existante** — sur la base d'essai locale `site_essai_maj` (données synthétiques, V23), avec le
  lanceur `essai-maj/lancer.ps1` du scratchpad (profil local, `APP_ROLE=MASTER`, port 8197, plateforme désactivée ;
  voir `.superpowers/sdd/2026-12-10-reduction-socle-vague-2/task-5-report.md`). **Uniquement sur cette base locale,
  jamais sur un serveur.** Le jar doit avoir été construit **après** la retouche n° 13 de la tâche 4 (il embarque le
  fichier local `application.properties`).
  1. Avant de démarrer, semer (`essai-maj/v3t7-semis.sql`, une transaction, données synthétiques, colonnes adaptées aux
     contraintes réelles : CHECK d'énumérations, clés étrangères vers `customers`, `users`, `teams`, `contacts`,
     `sites`, `tenants`, `mail_accounts`) **une ligne dans chacune des 48 tables** dont l'entité disparaît :
     `accounting_accounts`, `accounting_batches`, `accounting_entries`, `accounting_entry_lines`, `accounting_journals`,
     `fiscal_years`, `qonto_accounting_mappings`, `qonto_config`, `qonto_transactions`, `stripe_accounting_mappings`,
     `stripe_transactions`, `appointments`, `platform_connectors`, `sync_logs`, `partner_esns`, `interventions`,
     `intervention_applications`, `intervention_images`, `invoices`, `invoice_lines`, `ninja_one_config`, `orders`,
     `order_lines`, `payment_configs`, `products`, `product_categories`, `supplier_invoices`, `subscription_requests`,
     `comments`, `mail_messages`, `requests` (avec `sync_id` et `version` remplis), `ticket_attachments`,
     `time_entries`, `shop_pricing_rules`, `shop_configs`, `shop_orders`, `shop_order_lines`, `shop_price_history`,
     `shop_products`, `shop_vendors`, `subscriptions`, `subscription_categories`, `subscription_plans`,
     `supplier_products`, `sync_conflicts`, `sync_outbox_entries` (statut `EN_ATTENTE`), `sync_versions_connues`,
     `vat_rates` (s'ajoute aux 6 taux déjà semés). Les colonnes de secrets reçoivent des valeurs factices évidentes.
     Plus une fiche `customers` avec `is_customer = false`, `is_supplier = true`, `supplier_api_type` `INGRAM_MICRO`,
     `supplier_country_code`, `ninja_organization_id`, `is_esn`, `default_hourly_rate`, `is_prospect` et
     `prospect_status` remplis. Relever les comptes des 48 tables (`essai-maj/v3t7-comptes-avant.txt`) et les valeurs de
     la fiche.
  2. `pg_dump -s` avant ; démarrer **deux fois** le jar de la branche ; `pg_dump -s` après : identiques (hors jeton
     `\restrict`). Journal sans exception ; seuls les WARN/ERROR connus des vagues 1-2 sont admis (`HHH000247`,
     contrainte de `licence_serveurs`, `open-in-view`, `GitHubReleaseClient` sans dépôt). Plus aucune ligne de journal
     des tâches planifiées disparues (relève, Qonto, connecteurs, NinjaOne, calendrier, outbox).
  3. Écrans (administrateur connecté par le formulaire) : `/accueil`, `/intra/users`, `/intra/teams`,
     `/intra/mail/templates` (les 9 modèles y figurent encore), `/intra/mail/accounts`, `/intra/customers` (la fiche
     semée y figure si D1 = « toutes les fiches »), sa fiche `/intra/customers/{id}` → 200 ; l'enregistrer sans
     changement par son formulaire, puis vérifier en SQL que les colonnes fournisseur, NinjaOne, ESN et prospect ont
     gardé leurs valeurs. `/intra/licence/serveurs` → 200. Anonyme : `/`, `/register` (sans « Je suis une ESN »),
     `/sitemap.xml` → 200 ; `/boutique` → 404 ; `/public/demande` → 404. ADMIN : les URL `/intra/…` et `/admin/…` de la
     tâche 4 → 404.
  4. Comptes des 48 tables inchangés après les deux démarrages (`v3t7-comptes-apres.txt`).
  5. Témoin : le jar `essai-maj/site-v136.jar` (tâche 1) sur la même base, après les essais : `/intra/tickets`,
     `/intra/accounting/plan`, `/boutique` → 200, et la fiche semée s'affiche : le contrôle discrimine et le semis est
     lisible par l'ancien code. (Le témoin démarre avec `sync-id-backfill-migration.sql` embarqué : sans danger, les
     tables existent.)
  6. Passer les requêtes S-2 à S-9 de la section suivante sur `site_essai_maj` en lecture seule : aucune erreur.
  Arrêter chaque JVM par son PID. Une seule JVM lourde à la fois. Pas de Maven pendant qu'une application tourne.
  Mesurer au passage le RSS au repos (60 s après « Started »), sans conclure si l'écart est sous la dispersion connue
  (≈ 100 Mo). Consigner le tout dans le compte rendu.

---

## À vérifier sur les serveurs avant déploiement (Maître, VPS, chaque NAS)

Requêtes en **lecture seule**, à passer avant de déployer. Noms de tables et de colonnes vérifiés contre
`V1__baseline.sql` (aucune migration V2-V23 ne touche ces tables, sauf V6 qui ajoute `siren`/`vat_number` à
`subscription_requests` ; `sync_outbox_entries` vient de `beforeEachMigrate.sql`). En PostgreSQL, `\y` est la borne de
mot ; `\b` n'y existe pas. **Aucune colonne de secret n'est sélectionnée** (ni clé d'API, ni secret, ni IBAN/BIC, ni
jeton : `qonto_config`, `payment_configs`, `ninja_one_config`, `platform_connectors`, `shop_vendors`, `mail_accounts`
sont interrogées sur des colonnes neutres seulement). Sur un serveur ancien, une table peut ne jamais avoir existé :
la requête correspondante échoue alors sans risque (S-0 pour le vérifier d'abord).

- **S-0 (facultatif) — tables présentes et volume de chacune :**
  ```sql
  SELECT t, (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM public.%I', t), false, true, '')))[1]::text::bigint AS lignes
  FROM unnest(ARRAY['requests','comments','time_entries','ticket_attachments','mail_messages','subscriptions','subscription_plans',
    'subscription_categories','ninja_one_config','interventions','intervention_applications','intervention_images','appointments',
    'partner_esns','accounting_accounts','accounting_batches','accounting_entries','accounting_entry_lines','accounting_journals',
    'fiscal_years','qonto_accounting_mappings','qonto_config','qonto_transactions','stripe_accounting_mappings','stripe_transactions',
    'invoices','invoice_lines','supplier_invoices','vat_rates','payment_configs','shop_pricing_rules','shop_configs','shop_orders',
    'shop_order_lines','shop_price_history','shop_products','shop_vendors','orders','order_lines','products','product_categories',
    'supplier_products','platform_connectors','sync_logs','subscription_requests','sync_conflicts','sync_outbox_entries',
    'sync_versions_connues']) t
  WHERE to_regclass('public.' || t) IS NOT NULL ORDER BY 2 DESC, 1;
  ```
- **S-1 — configuration : aucune surcharge des propriétés retirées.** Sur chaque serveur, dans le fichier
  d'environnement du conteneur (`app.env` ou équivalent) et l'environnement du conteneur, n'afficher que des **noms**
  de variables : `grep -oE '^(SPRING_SQL_INIT[A-Z_]*|SPRING_APPLICATION_JSON|APP_SYNC_[A-Z_]+|SYNC_[A-Z_]+|MINDEE_API_KEY|SHOP_[A-Z_]+|INGRAM_[A-Z_]+|GOOGLE_DOCAI_[A-Z_]+)=' app.env`.
  Regarder aussi l'environnement réel du conteneur (le `-o` du `grep` n'affiche que le nom suivi de `=`, jamais la valeur) :
  `docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' <conteneur> | grep -oE '^(SPRING_SQL_INIT[A-Z_]*|SPRING_APPLICATION_JSON)='`,
  et, sur le NAS, la ligne `APP_AGENT_DOCKER_RUNOPTIONS` du complément systemd de l'Agent (où des `-e` ont pu être
  ajoutés), en n'en relevant que les noms de variables. Une variable `SPRING_APPLICATION_JSON` peut contenir la
  propriété : la signaler aussi.
  Une variable `SPRING_SQL_INIT_SCHEMA_LOCATIONS` qui citerait `sync-id-backfill-migration.sql` empêcherait le
  démarrage : à retirer **avant** de déployer. Les autres noms (anciennes clés Mindee, Stripe, synchronisation) sont
  ignorés après la vague ; à retirer quand on veut, sans urgence.
- **S-2 — demandes (tickets) qui ne seront plus consultables** (les données restent jusqu'à la V24) :
  `SELECT status, count(*), max(createdat) FROM requests GROUP BY status ORDER BY status;`
- **S-3 — comptes de messagerie relevés aujourd'hui** (la relève s'arrête : leurs nouveaux messages ne seront plus
  lus) et volume récent :
  `SELECT id, name, provider, auth_type, user_id, last_checked FROM mail_accounts WHERE active ORDER BY name;`
  `SELECT count(*) FROM mail_messages WHERE direction = 'INBOUND' AND processed_at > now() - interval '30 days';`
  Expéditeur effectif des courriels système (le premier compte actif par nom, voir `EnvoiMailSysteme`) et son type de
  connexion (aucune colonne de secret) :
  `SELECT name, auth_type FROM mail_accounts WHERE active ORDER BY name LIMIT 1;`
  Si `auth_type` vaut `GOOGLE_OAUTH2` ou `MICROSOFT_OAUTH2`, voir D3 : prévoir un compte SMTP ou une reconnexion. Ne
  désactiver aucun compte pour « arrêter la relève ».
- **S-4 — inscriptions d'ESN en attente** (plus aucun écran pour les approuver) :
  `SELECT status, count(*), max(requested_at) FROM subscription_requests GROUP BY status;`
- **S-5 — synchronisation des tickets encore active** (entrées d'outbox non envoyées ; sur un serveur PARTNER ou
  CLIENT qui pousse encore vers ce serveur, les envois recevront 403) :
  `SELECT statut, count(*) FROM sync_outbox_entries GROUP BY statut;`
  `SELECT count(*) FROM sync_conflicts WHERE NOT resolu;`
- **S-6 — suppressions qui resteront bloquées** par des lignes que plus aucun écran ne gère (clés étrangères sans
  `ON DELETE`) :
  ```sql
  SELECT 'fiches' AS cible, count(DISTINCT x) FROM (
      SELECT customer_id AS x FROM requests UNION ALL SELECT customer_id FROM orders UNION ALL SELECT customer_id FROM invoices
      UNION ALL SELECT customer_id FROM subscriptions UNION ALL SELECT customer_id FROM interventions
      UNION ALL SELECT customer_id FROM appointments UNION ALL SELECT customer_id FROM shop_orders
      UNION ALL SELECT customer_id FROM shop_vendors UNION ALL SELECT vendor_id FROM shop_products
      UNION ALL SELECT customer_id FROM platform_connectors UNION ALL SELECT supplier_id FROM supplier_products) a WHERE x IS NOT NULL
  UNION ALL
  SELECT 'utilisateurs', count(DISTINCT x) FROM (
      SELECT created_by_user_id AS x FROM requests UNION ALL SELECT assigned_to_user_id FROM requests
      UNION ALL SELECT author_id FROM comments UNION ALL SELECT author_id FROM time_entries
      UNION ALL SELECT uploaded_by_user_id FROM ticket_attachments UNION ALL SELECT assigned_to_id FROM orders
      UNION ALL SELECT created_by_id FROM invoices UNION ALL SELECT technician_id FROM interventions
      UNION ALL SELECT assigned_to_id FROM appointments) b WHERE x IS NOT NULL
  UNION ALL
  SELECT 'equipes', count(DISTINCT x) FROM (SELECT assigned_team_id AS x FROM requests UNION ALL SELECT team_id FROM orders) c WHERE x IS NOT NULL
  UNION ALL
  SELECT 'contacts', count(DISTINCT x) FROM (SELECT contact_id AS x FROM requests UNION ALL SELECT contact_id FROM appointments) d WHERE x IS NOT NULL
  UNION ALL
  SELECT 'sites', count(DISTINCT site_id) FROM requests WHERE site_id IS NOT NULL
  UNION ALL
  SELECT 'comptes de messagerie', count(DISTINCT account_id) FROM mail_messages WHERE account_id IS NOT NULL;
  ```
- **S-7 — activité commerciale et comptable en cours** (rien ne la traitera plus) :
  `SELECT status, count(*) FROM shop_orders GROUP BY status;`
  `SELECT status, count(*) FROM orders GROUP BY status;`
  `SELECT status, count(*), max(due_date) FROM invoices GROUP BY status;`
  `SELECT status, count(*) FROM supplier_invoices GROUP BY status;`
  `SELECT count(*) FILTER (WHERE active) AS actifs, count(*) FILTER (WHERE active AND (enddate IS NULL OR enddate >= current_date)) AS en_cours FROM subscriptions;`
  `SELECT status, count(*) FROM interventions WHERE scheduled_start >= now() GROUP BY status;`
  `SELECT status, count(*) FROM appointments WHERE start_at >= now() GROUP BY status;`
  `SELECT count(*) FILTER (WHERE active) AS qonto_actifs, count(*) FILTER (WHERE sync_enabled) AS qonto_synchro FROM qonto_config;`
  `SELECT type, active FROM payment_configs ORDER BY type;`
  `SELECT name, active, scheduling_enabled FROM platform_connectors ORDER BY name;`
  `SELECT vendor_name, active FROM shop_vendors ORDER BY vendor_name;`
  `SELECT enabled FROM ninja_one_config;`
  Une ligne `payment_configs` de type Stripe active signale un **point d'accès de notification configuré chez Stripe**
  (`/api/stripe/webhook/{tenantId}`) : le désactiver dans le tableau de bord Stripe, sinon Stripe recevra des
  redirections et réessaiera. Un vendeur `shop_vendors` actif signale un tiers qui appelle `/api/v1/shop/**` avec sa
  clé : le prévenir.
- **S-8 — liens et pages publiques** (y compris brouillons et URL absolues ; une page de slug `boutique` était masquée
  par l'ancienne route et **deviendrait visible**) :
  `SELECT id, label, url FROM menu_items WHERE url ~ '/(boutique|public/demande|register/confirm)(/|$|\?)' OR url ~ '/intra/(tickets|accounting|invoices|orders|shop|products|suppliers|supplier-invoices|sync|interventions|marketplace|appointments|esns|subscriptions|devices|payment|vat-rates|registrations)(/|$|\?)' OR url ~ '/espace/devices(/|$|\?)';`
  `SELECT p.slug, p.published, b.id FROM page_blocks b JOIN public_pages p ON p.id = b.page_id WHERE b.content ~* '(/(boutique|public/demande|register/confirm|api/stripe|api/v1/shop|espace/devices)\y|/intra/(tickets|accounting|invoices|orders|shop|products|suppliers|supplier-invoices|sync|interventions|marketplace|appointments|esns|subscriptions|devices|payment|vat-rates|registrations)\y)';`
  `SELECT slug, published FROM public_pages WHERE slug IN ('boutique', 'demande');`
- **S-9 — fiches société concernées par la purge (tâche 5, décision D1)** :
  `SELECT count(*) FILTER (WHERE is_supplier) AS fournisseurs, count(*) FILTER (WHERE is_prospect) AS prospects, count(*) FILTER (WHERE is_esn) AS esn, count(*) FILTER (WHERE ninja_organization_id IS NOT NULL) AS liees_ninjaone, count(*) FILTER (WHERE is_customer = false) AS non_clientes, count(*) FILTER (WHERE is_customer = false AND NOT coalesce(is_prospect, false) AND NOT coalesce(is_esn, false)) AS masquees_aujourd_hui FROM customers;`
  (`masquees_aujourd_hui` : fiches absentes de `/intra/customers` aujourd'hui, qui y apparaîtront avec D1 « toutes les
  fiches ».)

Toute ligne renvoyée par S-1 (variable `SPRING_SQL_INIT…`), S-4, S-5, S-7 (Stripe actif, vendeurs actifs, commandes
ou factures ouvertes) ou S-8 (page `boutique`) est à signaler au propriétaire **avant** le déploiement. Les lignes de
S-8 `menu_items`/`page_blocks` sont des liens à retirer dans l'éditeur. Un lien enregistré (favori, courriel, site
tiers) vers `/boutique/…`, `/public/demande` ou un écran retiré mènera à « page introuvable » ou à la connexion.

## Décisions à valider par le propriétaire avant l'exécution

- **D1 — liste des fiches société** (tâche 5). Plus rien n'écrit `is_prospect`, `is_supplier`, `is_esn`. Option
  recommandée : `/intra/customers` liste **toutes** les fiches ; on retire `isProspect`, `prospectStatus` et
  `ProspectStatus` ; les fiches masquées aujourd'hui (non clientes, ni prospect ni ESN : anciens fournisseurs, S-9)
  apparaissent. Autre option : garder `isProspect` en lecture seule dans les deux requêtes de liste (aucune fiche ne
  change de visibilité, mais un champ sans écrivain reste dans la fiche du socle).
- **D2 — inscription des partenaires** (tâche 3) : plus d'auto-inscription d'une ESN ; les partenaires ne se créent
  que par le cadre `clients` (plugin « partenaires », plateforme active). Les demandes en attente (S-4) sont perdues.
- **D3 — courriels entrants** (tâche 4) : la relève s'arrête complètement ; les comptes de messagerie ne servent plus
  qu'à l'envoi et à la connexion. Aucun remplaçant avant le plugin support. **Effet de bord à connaître :** la relève
  supprimée (toutes les 2 minutes, sur chaque compte actif) renouvelait aussi les jetons OAuth des comptes de
  messagerie. L'expéditeur des courriels système (premier compte actif par nom, voir `EnvoiMailSysteme`) ne les
  renouvelle plus qu'au moment d'un envoi : sur un serveur qui n'envoie aucun courriel pendant très longtemps, le jeton
  peut expirer (durées exactes à vérifier auprès de Microsoft et de Google, non affirmées ici) et l'envoi suivant
  échoue sans bruit (inscription enregistrée, courriel de vérification jamais parti). Ne **pas** désactiver les comptes
  de messagerie pour « arrêter la relève » : ils servent à l'envoi. Pour l'expéditeur système, prévoir un compte SMTP
  ou, si c'est un compte OAuth, une reconnexion (S-3).
- **D4 — `/api/sync/events`** (tâche 2) : la règle part (refus 401/403 par la chaîne), la chaîne, l'enrôlement et la
  clé restent (décision 4). Autre option : garder la règle (réponse 404 au lieu de 403 pour une clé valide).
- **D5 — boutique et Stripe** (tâche 4) : la boutique publique, son paiement et l'API vendeurs disparaissent ; si
  Stripe ou un vendeur est actif (S-7), le prévenir ou désactiver le point d'accès avant le déploiement.

## Ce qui disparaît côté utilisateur (à valider par le propriétaire)

- **Intranet (administrateurs)** : tickets et support (`/intra/tickets`, onglet « Demandes » de la fiche client,
  gestionnaire de demandes `/admin/request-manager`) ; abonnements et contrats (`/intra/subscriptions`, onglet de la
  fiche client, plans et catégories `/admin/subscription-plans`, `/admin/subscription-categories`) ; parc NinjaOne
  (`/intra/devices`, `/admin/ninja`) ; interventions, facturation des interventions et place de marché
  (`/intra/interventions`, `/intra/marketplace`) ; calendrier des rendez-vous (`/intra/appointments`) ; ESN partenaires
  (`/intra/esns`) ; comptabilité complète (`/intra/accounting/**` : plan comptable, journaux, exercices, saisie,
  balance, grand livre, rapports, lots, facturation électronique, import Qonto, import Stripe, import Payfit/FEC,
  paramétrage) ; factures clients et leur impression (`/intra/invoices`) ; factures fournisseurs avec lecture
  automatique Mindee / Google Document AI (`/intra/supplier-invoices`) ; commandes et commandes Ingram
  (`/intra/orders`) ; catalogue produits (`/intra/products`) ; administration de la boutique, règles de prix et
  vendeurs (`/intra/shop`) ; fournisseurs (`/intra/suppliers`) ; connecteurs de catalogues (`/intra/sync`) ; moyens de
  paiement (`/intra/payment`) ; taux de TVA (`/intra/vat-rates`) ; demandes d'inscription des ESN
  (`/intra/registrations`).
- **Espace client** : « Mon matériel » (`/espace/devices`).
- **Pages publiques** : la boutique (`/boutique`, fiche produit, panier, commande, paiement Stripe, virement,
  confirmation) ; le formulaire public de demande (`/public/demande` et sa confirmation) ; l'onglet « Je suis une ESN »
  de `/register` et la page `/register/confirm`. L'inscription des clients reste.
- **API** : API vendeurs de la boutique (`/api/v1/shop/**`, par clé) ; notifications Stripe
  (`/api/stripe/webhook/{tenantId}`) ; réception de la synchronisation des tickets (`/api/sync/events`). L'enrôlement
  `/api/sync/enroll` et toute l'API de licence restent.
- **Traitements automatiques** : relève des boîtes de messagerie (IMAP, Google, Microsoft) qui créait des tickets ;
  synchronisation des tickets entre serveurs ; synchronisation Qonto ; mises à jour planifiées des catalogues
  fournisseurs ; synchronisation NinjaOne ; synchronisation des agendas (rendez-vous, interventions) ; semis des taux de
  TVA, des catégories d'abonnement et des règles de prix (les lignes déjà semées restent).
- **Documents et courriels** : impression des factures, états comptables ; plus aucun courriel de ticket, de facture
  ou de devis n'est envoyé (les modèles restent visibles dans `/intra/mail/templates` jusqu'à la vague 4).
- **Fiche société** : plus aucun champ fournisseur (connexion Ingram/Tech Data), NinjaOne, ESN, taux horaire ni statut
  prospect ; avec D1, `/intra/customers` liste toutes les fiches.

## Conséquences à consigner

- **Fonctions qui disparaissent définitivement du cœur** (elles reviendront, si besoin, comme plugins signés) :
  support et tickets, relève des courriels, synchronisation des tickets entre serveurs, abonnements, NinjaOne,
  interventions et place de marché, rendez-vous, comptabilité, Qonto, Stripe, Payfit, facturation, factures
  fournisseurs et OCR, commandes, Ingram Micro, catalogue, boutique, fournisseurs et connecteurs, moyens de paiement,
  TVA, ESN partenaires, inscription en ligne des ESN, formulaire public de demande.
- **Création des partenaires** : seulement par le cadre `clients` (création des partenaires du lot B, exposée au plugin
  « partenaires » quand la plateforme est active). Plus aucune auto-inscription d'un partenaire. Les demandes
  `subscription_requests` en attente ne peuvent plus être approuvées (S-4).
- **Plus de conversion prospect → client ni de statut prospect** (suite de la vague 2) ; selon D1, les anciennes
  fiches non clientes apparaissent dans `/intra/customers`, mais restent absentes de la liste de rattachement des
  serveurs (`is_customer = false`). Rendre une fiche cliente demande encore une requête SQL : à prévoir dans le
  chantier « fiches clients par partenaire ».
- **Rôles sans écran propre** : `TECHNICIEN` et `COMPTABLE` n'ouvrent plus que l'accueil, la boîte mail personnelle et
  leur compte ; `COMMERCIAL` idem ; `MARKETING` garde les pages publiques. Les rôles restent pour les plugins.
- **Clés étrangères bloquantes jusqu'à la V24** : voir S-6 (fiches, utilisateurs, équipes, contacts, sites, tenants,
  comptes de messagerie).
- **Courriels : jetons OAuth** : voir D3. La relève supprimée renouvelait aussi les jetons de tous les comptes actifs ;
  l'expéditeur système ne se renouvelle plus qu'à l'envoi. Ne pas désactiver les comptes de messagerie pour « arrêter
  la relève » ; prévoir un compte SMTP, ou une reconnexion si le compte est OAuth.
- **Suppression de fiche en erreur 500** : avec D1, les anciennes fiches fournisseurs apparaissent dans
  `/intra/customers` avec un bouton « Supprimer » ; pour toute fiche comptée par S-6, la suppression échoue en erreur
  500 (violation de clé étrangère, `supplier_products`, `platform_connectors`, `shop_vendors`). Défaut déjà existant,
  rendu plus probable par D1 ; levé par la V24.
- **Écran des comptes de messagerie** : « Dernière vérif. / Jamais vérifié » et les champs IMAP n'ont plus d'effet
  (tout nouveau compte affichera « Jamais vérifié »). Nettoyage en vague 4.
- **Données personnelles conservées** : `subscription_requests` (nom, e-mail, téléphone des ESN candidates) reste en
  base sans aucun écran jusqu'à la V24 ; à purger ou à documenter (durée de conservation) avant ou avec la V24.
- **À reprendre en vague 4 (V24 et nettoyage)** : `DROP TABLE … IF EXISTS … CASCADE` des 48 tables de cette vague
  (liste S-0), plus `team_request_types`, `booking_config_open_days` et les tables des vagues 1-2 ; colonnes de
  `customers` retirées en tâche 5 (13) et en vague 2 (7) ; colonnes `requests.sync_id`/`version`,
  `comments.sync_id` (disparaissent avec leurs tables) ; `DELETE` des lignes `mail_templates` `BOOKING_*`,
  `TICKET_*`, `INVOICE_SENT`, `QUOTE_SENT`, puis retrait des valeurs de `MailTemplateType` et de leurs corps ;
  `beforeEachMigrate.sql` : retirer la création de `sync_conflicts`, `sync_outbox_entries`, `sync_versions_connues` et
  le bloc `requests` (sinon le callback recréerait les tables après la V24) ; adapter `DemarrageTablesMetierAbsentesTest`,
  `InscriptionNonVerifieeTest:164,525-537`, `RepriseRegistreServiceTest`, `RapportDoublonsServiceTest`,
  `CreationCompteDistanteTest` (SQL brut sur des tables supprimées) ; revoir la liste de colonnes de
  `InscriptionSocieteService:498-512` ; supprimer `migration-reconciliation.sql`, `migration-fix-duplicates.sql`,
  `app.angular.login-redirect` et `spring.sql.init.mode` ; nettoyer `admin_modules`, `intra_widgets`,
  `dashboard_module_links` ; commentaires `app.sync.*` des `application-licence-*.properties` ; javadocs de `licence`
  qui citent `RestSyncClient`/`SyncOutboxScheduler`.
- **À reprendre avec les plugins** : contrat SDK « fiche société / contact » (décision 11) avant tout plugin support,
  facturation ou commerce ; sort de `shop.base-url` (renommer en URL publique du site) ; `SyncApiKeyAuthFilter` et la
  clé `cle_api_sync` restent sans route métier tant que le plugin de synchronisation n'existe pas.

## Corrections et précisions apportées à la carte

1. Le cycle ne concerne plus le socle : depuis la vague 0, **une seule** arête Java va du socle vers le bloc
   (`auth.AuthController` → `registration`). Les 192 imports de la carte ont été coupés en vagues 0-2.
2. `sync` n'est plus dans le cycle : il ne dépend que de `request` et personne ne l'importe ; il part seul (tâche 2).
3. `registration`, classé socle par la carte, part par décision 8 ; il emporte `register-confirm.html` et la branche
   ESN de `/register`, et rend `InscriptionSocieteService.controlerIdentitePartenaire` morte.
4. `sync-id-backfill-migration.sql` est maintenant tolérant pour ses `ALTER` (`IF EXISTS`) mais pas pour ses `UPDATE` :
   il doit sortir avec `request`, avant la V24 (tâche 4), et le fichier local `application.properties` doit perdre sa
   ligne en même temps, sinon le démarrage échoue.
5. Dépendances libérées : en plus de `stripe-java` et `mindee-api-java`, `gson` (seul Ingram) et
   `google-auth-library-oauth2-http` (Google Document AI, factures fournisseurs).
6. Nombre réel : 205 fichiers Java (≈ 22 750 lignes), 95 gabarits, 15 fichiers de test, 48 tables dont l'entité part
   (la carte annonçait ≈ 183 Java et ≈ 100 gabarits sans `sync` ni `registration`).
7. `shop.base-url` n'est pas propre à la boutique : `pages.SitemapController` la lit. Elle reste.
