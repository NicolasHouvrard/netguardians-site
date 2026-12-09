# Réduction du site — vague 1 « feuilles » : plan d'implémentation

> **Pour les agents :** sous-compétence REQUISE : superpowers:subagent-driven-development (recommandé) ou
> superpowers:executing-plans, tâche par tâche. Les étapes utilisent des cases à cocher (`- [ ]`).

**But :** supprimer du code les huit paquets feuilles `blog`, `booking`, `campaign`, `social`, `stock`, `commercial`,
`chat`, `integration`, ainsi que l'infrastructure WebSocket (configuration STOMP, dépendance Maven), qui ne sert qu'au
chat. Après chaque tâche, le site compile, démarre et passe ses tests. Les tables restent en base.

**Périmètre vérifié (recherche dans le code au 2026-12-09, `main` 7ce0fa4 = v1.32) :** aucun des huit paquets n'est
importé par du code principal hors de lui-même, ni par nom complet. Aucun n'est utilisé par un paquet du socle, par un
paquet des vagues 2-3, par `plateforme`, par le SDK ou par `plugins-*`. **Aucun module n'est repoussé.** Les seuls liens
entrants sont des liens hors Java ou des tests, coupés dans la tâche du module concerné :

| Paquet | Liens entrants hors du paquet (coupés dans sa tâche) |
|---|---|
| blog | aucun (la route publique `/blog` appartient à `pages`, voir Contraintes) |
| campaign, stock, commercial | aucun |
| social | `DataInitializer` (2 `ALTER TABLE IF EXISTS social_*`), `DemarrageTablesMetierAbsentesTest` |
| integration | `RolesComptesPortailWebTest` (import + 2 tests), `SecurityConfig.modulesHorsSocle` (`/espace/config/**`), `CsrfCibleCheminsTest`, `CsrfGabaritsTest` |
| booking | `SecurityConfig` (`/booking/**`) ; `MailTemplateType.BOOKING_*` **conservé** (voir Hypothèses) |
| chat + WebSocket | `layout.html` (bulle publique), `intra-layout.html` (bac des agents), `SecurityConfig` (`/chat`, `/ws/**`, `/espace/chat/**`), `WebConfig` (2 × `/ws/**`), `SelectionSocieteFilter`, `ComptesSansDroitFiltre` (`/ws/**`), `config/WebSocketConfig.java`, `pom.xml`, `application.properties.example` (`gemini.api-key`), `ChoixSocieteControllerTest`, `CsrfCibleCheminsTest`, `CsrfGabaritsTest`, javadoc de `TicketRoutingRuleControllerTest` |

**Architecture :** une tâche par paquet ou petit groupe, du plus isolé au plus câblé. Une classe de test commune,
`ModulesRetiresVague1Test`, créée en tâche 1 et enrichie à chaque tâche, vérifie par le rendu HTTP que les routes ont
disparu et que les routes du socle voisines répondent encore (pas de test de « non-existence de classe »).
`ModularityTests` ne change pas : aucun module vérifié ne dépend des paquets supprimés.

**Pile :** Spring Boot / Java, Spring Modulith (`ModularityTests`), Thymeleaf + HTMX, Flyway (`ddl-auto=update`, forcé par `MultiTenantJpaConfiguration`),
PostgreSQL, JUnit 5 + MockMvc.

**Conception (autorité) :** `docs/superpowers/specs/2026-12-07-reduction-socle-design.md` (décisions 9 et 10, vague 1).
Modèle et pièges : plan et compte rendu de la vague 0 (`docs/superpowers/plans/2026-12-07-reduction-socle-vague-0.md`).

## Contraintes globales

- Branche `reduction-vague-1` uniquement. Ne pas changer de branche. **L'implémenteur ne pousse jamais** : le contrôleur
  pousse, et la CI GitHub (`.github/workflows/tests.yml`, suite complète d'environ 5 min) doit être verte en fin de vague.
- **Le code part, les tables restent.** Aucune migration Flyway n'est créée ni modifiée. Les tables `blog_posts`,
  `booking_configs`, `booking_config_open_days`, `mail_campaigns`, `social_network_configs`, `social_posts`,
  `social_post_targets`, `stock_items`, `stock_movements`, `chat_conversations`, `chat_messages`, `client_integrations`
  partent en V24 (vague 4), par `DROP … IF EXISTS`. `ddl-auto=update` (mode réel, forcé) ne supprime aucune table sans entité.
- Aucun script de démarrage ne touche ces tables, à part les deux lignes `social_*` de `DataInitializer`, supprimées en
  tâche 2 (vérifié : `beforeEachMigrate.sql`, `sync-id-backfill-migration.sql` et `migration-*.sql` n'en citent aucune).
- **La route publique `/blog` reste.** Elle est servie par `pages.PublicPageController` (`PageType.BLOG_POST`) et
  listée par `pages.SitemapController`. Le paquet `blog` ne sert que l'écran `/intra/blog` et la table `blog_posts`, que
  rien n'affiche publiquement. Ne pas toucher à `SecurityConfig` `"/blog", "/blog/**"`, à `public/blog-list.html` ni au
  plan du site.
- Les colonnes `social_facebook`… de `settings.SiteSettings` sont les liens du pied de page du socle. Elles n'ont rien à
  voir avec le paquet `social` et ne doivent pas être touchées.
- Rôles : aucun rôle n'est propre à ces paquets. `ROLE_COMMERCIAL` et `ROLE_MARKETING` restent : ils sont utilisés par
  les règles du socle (`SecurityConfig`, `/intra/pages/**`) et par `crm`.
- Machine de 8 Go : **une seule commande Maven à la fois**. Les tests se lancent classe par classe :
  `bash C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/run.sh <Classe>`
  (au plus 4 classes par tâche, plus `ModularityTests`, qui compile aussi tout le code de test). La CI lance la suite
  complète.
- Dépôt public : aucun secret. Messages de commit en français, préfixe `refactor:`/`test:`/`chore:`.
- Tests supprimés, **liste fermée** : `features/chat/ChatWebSocketControllerAgentTest.java` (tâche 6), et deux méthodes
  de `RolesComptesPortailWebTest` (tâche 4). Tout autre test rouge se corrige ; il ne se supprime pas.
- Outil commun « liens morts », à lancer en fin de tâche et en tâche 7. Il ne doit **rien** renvoyer : contrairement à
  la vague 0, il n'y a aucune exception admise.
  `\b``bash
  P='/intra/(blog|booking|campaigns|social|stock|commercial|chat|integrations)\b|/espace/(chat|config)\b|["'"'"'(]/(booking|chat)\b|/ws\b|sockjs|stomp|chatActiveCount|chatPendingCount'
  grep -rnE "$P" src/main/resources/templates src/main/resources/static
  grep -rnE "\"/(booking|chat|ws)\b|\"/(intra|espace)/(blog|booking|campaigns|social|stock|commercial|chat|integrations|config)\b" src/main/java | grep -v "ninja/NinjaOneClient.java"
  `\b``
  (`NinjaOneClient` contient l'URL `"/ws/oauth/token"` de l'API NinjaOne, sans rapport ; il part en vague 3.)
  Quand la tâche ne supprime qu'une partie des paquets, seules les lignes des paquets déjà supprimés comptent.

## Hypothèses vérifiées : données et types partagés encore lus par le socle

| Élément partagé | Constat | Traitement |
|---|---|---|
| `mail.MailTemplateType.BOOKING_CONFIRMATION/CANCELLATION` | `MailTemplate.type` est un enum en `@Enumerated` ; la contrainte CHECK de V23 liste les 9 valeurs ; `MailTemplateController` affiche `MailTemplateType.values()` et charge toutes les lignes `mail_templates`. Une valeur retirée, alors qu'une ligne existe en base, ferait échouer l'écran au chargement. | **Conservés** en vague 1, avec leurs corps par défaut dans `MailTemplateService`. L'écran « Modèles de mail » montre encore les deux modèles de réservation, sans effet. Nettoyage en vague 4 : `DELETE` des lignes dans la V24, puis retrait de l'enum. |
| Tables des huit paquets, et leurs clés étrangères vers `users`, `customers`, `sites`, `teams`, `tenants` | Aucune entité du socle n'a de relation vers elles. Leurs FK continuent de contraindre la suppression d'un utilisateur ou d'une fiche qu'elles référencent, comme aujourd'hui. | Inchangé. `auth.InscriptionSocieteService.liberer` découvre ces références dans le catalogue PostgreSQL à chaque appel : il les voit tant que les tables existent, puis les ignore après la V24. |
| `client_integrations`, `crm_opportunities` dans `auth/InscriptionNonVerifieeTest` (lignes 514 et 529) | Le test insère en SQL brut pour prouver qu'une référence sans nom usuel bloque la libération. Il ne dépend d'aucune classe Java des paquets. | **Garder** le test tel quel en vague 1 : il reste valide tant que les tables existent. **À adapter avant la V24** (à reporter dans le plan de la vague 4). |
| `DemarrageTablesMetierAbsentesTest` (`social_network_configs`, `social_post_targets`) | Masque ces tables pour prouver que `DataInitializer` tolère leur absence. | Tâche 2 : retirer ces deux noms de la liste, puisque `DataInitializer` ne touche plus ces tables. |
| Rôles `ROLE_COMMERCIAL`, `ROLE_MARKETING` | Encore lus par les règles du socle et par `crm`. | Conservés, ainsi que leurs seeds dans `DataInitializer`. |
| Lignes `admin_modules` et `intra_widgets` des modules (Blog, Campagnes, Stock, Chat…) | Plus aucun code ne les lit depuis la vague 0. | Inchangées ; nettoyées par la V24. |
| Propriété `gemini.api-key` | Seul `chat.ChatAiService` la lit (vérifié dans `src/`, `.github`, `nas-package`, `Dockerfile`). | Retirée de `application.properties.example` (tâche 6). Une valeur restée dans un `application.properties` local ou dans un `app.env` ne gêne pas : propriété inconnue, ignorée. |
| `app.oauth.redirect-base`, `app.upload-dir`, `shop.base-url` | Encore lues par le socle (`auth`, `mail`, `licence`, `pages.SitemapController`) ou par d'autres candidats. | Conservées. |
| Dépendance `spring-boot-starter-websocket` | Seuls `chat` et `config/WebSocketConfig` importent `org.springframework.messaging` ou `org.springframework.web.socket` (vérifié dans `src/main`, `src/test`, `plugins-*`). | Retirée en tâche 6. `spring-boot-starter-webflux` reste : `WebClient` est utilisé par `CaptchaService`, `AuditLogService` et `mail`. |
| Méthodes de dépôts du socle appelées par ces paquets (`TeamRepository.findByIdWithMembers`, `MailAccountRepository.findFirstByUserIdAndAuthTypeIn…`, `CustomerRepository.findCustomers/findProspects`) | Chacune a encore un autre appelant (`crm`, `appointment`, `intervention`, `licence`, `mail`). | Conservées : aucun code du socle ne devient mort. |

## Review Focus

1. **Base déployée (Maître NAS, VPS) :** les 12 tables restent ; aucun code de démarrage ne les touche après la tâche 2 ;
   l'application démarre sur une copie de base déployée (tâche 7, étape 5).
2. **Base neuve de la CI :** aucune migration ni script SQL n'est modifié ; chaque `@SpringBootTest` de chaque tâche
   valide le schéma.
3. **Pages publiques :** la bulle de discussion disparaît de `layout.html` sans casser les scripts voisins
   (`cleanupBootstrapArtifacts`, Google Analytics). `/blog` et `/sitemap.xml` répondent comme avant. `/chat` et
   `/booking` tombent dans la règle `/{slug}` et renvoient 404.
4. **Sécurité :** chaque règle supprimée (`/booking/**`, `/chat…`, `/ws/**`, exclusions CSRF `/espace/chat/**` et
   `/espace/config/**`) ne doit ouvrir aucune route restante. Un chemin supprimé de `modulesHorsSocle` exige désormais
   le jeton CSRF : c'est voulu, puisqu'il n'y a plus de contrôleur derrière.
5. **Filtres de sélection et de compte sans droit :** retirer `/ws/**` de `NON_NAVIGABLES` ne doit rien changer pour les
   autres chemins → `ChoixSocieteControllerTest`, `ComptesSansDroitFiltreTest`.

## Pré-vol : fichiers partagés entre tâches (exécution séquentielle obligatoire)

| Fichier | Tâches | Zones |
|---|---|---|
| `config/ModulesRetiresVague1Test.java` | 1 (création) à 6 | chaque tâche ajoute ses méthodes |
| `config/SecurityConfig.java` | 4, 5, 6 | `modulesHorsSocle` (`/espace/config/**` en 4, `/espace/chat/**` en 6) ; chaîne web (`/booking/**` en 5, ligne `/chat…/ws/**` en 6). Repérer par contenu : les numéros de ligne glissent. |
| `config/CsrfCibleCheminsTest.java`, `config/CsrfGabaritsTest.java` | 4, 6 | entrées `config` en 4, `chat` en 6 |
| `config/DataInitializer.java` | 2 | lignes `social_*` seulement |

---

### Task 1: mesure de départ ; `blog` et `campaign`

**Fichiers :**
- Supprimer : `src/main/java/com/logicielpourtous/site/features/blog/` (`BlogController`, `BlogPost`, `BlogPostRepository`)
- Supprimer : `src/main/java/com/logicielpourtous/site/features/campaign/` (`CampaignController`, `MailCampaign`, `MailCampaignRepository`)
- Supprimer : `src/main/resources/templates/intra/blog/list.html`, `src/main/resources/templates/intra/campaigns/list.html`
- Créer : `src/test/java/com/logicielpourtous/site/config/ModulesRetiresVague1Test.java`
- Ne pas toucher : `pages/PublicPageController` (`/blog`), `pages/SitemapController`, `templates/public/blog-list.html`,
  règle `"/blog", "/blog/**"` de `SecurityConfig`

**Interfaces :**
- `ModulesRetiresVague1Test` : `@SpringBootTest @AutoConfigureMockMvc @Transactional`. Aide `compte(String role)`
  recopiée de `SocleDroitsIntraTest` (tenant persisté, `CustomUserDetails`, rôle de type `ESN`). Javadoc : « Routes des
  modules retirés en vague 1 : absentes (404), routes voisines du socle intactes. »

- [ ] **Étape 1 : mesure de départ** (avant toute modification, sur le HEAD de la branche ; consigner les chiffres dans
  le compte rendu de la tâche, ils servent à la tâche 7) :
  `\b``bash
  cd C:/Users/nicolas/Desktop/springboot/site-depot-neuf
  git ls-files src/main/java | wc -l; git ls-files src/main/resources/templates | wc -l; git ls-files src/test/java | wc -l
  export JAVA_HOME="C:\Users\nicolas\scoop\apps\temurin25-jdk\current"; export MAVEN_OPTS=-Xmx512m
  ~/.m2/wrapper/dists/apache-maven-3.9.9/3477a4f1/bin/mvn -B -o -q -Dskip.npm=true -DskipTests package
  ls -l target/site-0.0.1-SNAPSHOT.jar
  unzip -l target/site-0.0.1-SNAPSHOT.jar | grep -c 'BOOT-INF/classes/.*\.class$'
  unzip -l target/site-0.0.1-SNAPSHOT.jar | grep -c 'BOOT-INF/lib/.*\.jar$'
  `\b``
  Valeurs attendues pour les fichiers suivis : 640 Java, 231 gabarits, 221 tests. **Vérifier la sortie elle-même**
  (taille du jar et date) et pas seulement le code retour : une compilation peut échouer pour manque de mémoire tout en
  rendant 0.
- [ ] **Étape 2 : test qui échoue** — dans `ModulesRetiresVague1Test` :
  - `blog_et_campagnes_retires` : ADMIN, GET `/intra/blog` → 404 ; GET `/intra/campaigns` → 404.
  - `blog_public_intact` : anonyme, GET `/blog` → 200 (servi par `pages`).
- [ ] **Étape 3 : lancer** `run.sh ModulesRetiresVague1Test` : `blog_et_campagnes_retires` échoue (200) et
  `blog_public_intact` passe.
- [ ] **Étape 4 : supprimer** les fichiers listés.
- [ ] **Étape 5 : vérifier** — `grep -rn "features\.\(blog\|campaign\)\b\|BlogPost\|MailCampaign" src plugins-*/src` : vide.
  L'outil « liens morts » ne renvoie aucune ligne `blog` (hors `/blog` public, que le motif n'attrape pas) ni
  `campaigns`. Lancer `run.sh ModulesRetiresVague1Test`, `run.sh PagesPubliquesTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 6 : commit** — `refactor: suppression des modules blog interne et campagnes mail`.

---

### Task 2: `social`

**Fichiers :**
- Supprimer : `src/main/java/com/logicielpourtous/site/features/social/` (12 fichiers, dont `SocialPostScheduler` en
  `@Scheduled` toutes les 60 s)
- Supprimer : `src/main/resources/templates/intra/social/` (`config/form.html`, `config/list.html`, `posts/detail.html`,
  `posts/form.html`, `posts/list.html`)
- Modifier : `src/main/java/com/logicielpourtous/site/config/DataInitializer.java` : supprimer le commentaire
  `// -- paquet social (partira avec lui)` et ses deux lignes `ALTER TABLE IF EXISTS social_network_configs …`,
  `… social_post_targets …`
- Modifier : `src/test/java/com/logicielpourtous/site/config/DemarrageTablesMetierAbsentesTest.java:47-48` : retirer
  `"social_network_configs"` et `"social_post_targets"` du tableau (garder les 4 autres tables)
- Ne pas toucher : les colonnes `social_*` de `settings.SiteSettings` et leur usage dans `layout.html` (liens du pied de page)

- [ ] **Étape 1 : test qui échoue** — `ModulesRetiresVague1Test.reseaux_sociaux_retires` : ADMIN, GET `/intra/social`
  → 404 ; GET `/intra/social/posts` → 404. `run.sh ModulesRetiresVague1Test` : FAIL.
- [ ] **Étape 2 : supprimer et modifier** selon la liste.
- [ ] **Étape 3 : vérifier** — `grep -rn "features\.social\b\|SocialPost\|SocialNetwork\|social_network_configs\|social_post" src` :
  seul `V1__baseline.sql` répond. L'outil « liens morts » ne renvoie aucune ligne `social`. Lancer
  `run.sh ModulesRetiresVague1Test`, `run.sh DemarrageTablesMetierAbsentesTest`, `run.sh DataInitializerComptesTest`,
  `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: suppression du module de publication sur les reseaux sociaux`.

---

### Task 3: `stock` et `commercial`

Le paquet `commercial` dépend de `crm`, `request`, `invoice` et d'autres, mais personne ne dépend de lui : il part
avant `crm` (vague 2). L'entité `crm.objective.CommercialObjective` reste dans `crm` ; seul son écran d'édition
(`/intra/commercial/objectives`) part ici.

**Fichiers :**
- Supprimer : `src/main/java/com/logicielpourtous/site/features/stock/` (`StockController`, `StockItem`,
  `StockItemRepository`, `StockMovement`, `StockMovementRepository`)
- Supprimer : `src/main/java/com/logicielpourtous/site/features/commercial/CommercialDashboardController.java` (paquet entier)
- Supprimer : `src/main/resources/templates/intra/stock/` (`list.html`, `movements.html`, `site.html`),
  `src/main/resources/templates/intra/commercial/` (`dashboard.html`, `objectives.html`)
- Ne pas toucher : `intra/AccueilRedirectionsTest` (`/intra/dashboard/commercial` est une ancienne adresse de tableau de
  bord, redirigée par `IntraController` ; elle n'a rien à voir avec ce paquet)

- [ ] **Étape 1 : test qui échoue** — `ModulesRetiresVague1Test.stock_et_tableau_commercial_retires` : ADMIN, GET
  `/intra/stock` → 404, GET `/intra/commercial` → 404. `run.sh ModulesRetiresVague1Test` : FAIL.
- [ ] **Étape 2 : supprimer** les fichiers listés.
- [ ] **Étape 3 : vérifier** — `grep -rn "features\.\(stock\|commercial\)\b\|StockItem\|StockMovement\|CommercialDashboard" src` : vide.
  L'outil « liens morts » ne renvoie aucune ligne `stock` ni `commercial`. Lancer `run.sh ModulesRetiresVague1Test`,
  `run.sh SocleDroitsIntraTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: suppression des modules stock et tableau de bord commercial`.

---

### Task 4: `integration`

**Fichiers :**
- Supprimer : `src/main/java/com/logicielpourtous/site/features/integration/` (`ClientIntegration`,
  `ClientIntegrationRepository`, `EspaceConfigController`, `IntraIntegrationController`)
- Supprimer : `src/main/resources/templates/intra/integrations/` (`edit.html`, `list.html`),
  `src/main/resources/templates/espace/config.html`
- Modifier : `src/main/java/com/logicielpourtous/site/config/SecurityConfig.java`, méthode `modulesHorsSocle` : retirer
  `chemins.matcher("/espace/config/**")` et le mot « connecteurs » de la javadoc, qui ne désignait que lui
- Modifier : `src/test/java/com/logicielpourtous/site/features/espace/RolesComptesPortailWebTest.java` : supprimer
  l'import ligne 30, le champ `integrationRepository` (ligne 54) et les méthodes
  `un_client_ne_declare_pas_d_integration_pour_la_societe` et `un_gestionnaire_declare_une_integration_pour_la_societe`
  (lignes 235-253)
- Modifier : `src/test/java/com/logicielpourtous/site/config/CsrfCibleCheminsTest.java:83-84` : retirer
  `"POST /espace/config"`, `"POST /espace/config/1/toggle"`, `"POST /espace/config/1/delete"` de `NON_EXIGES`
- Modifier : `src/test/java/com/logicielpourtous/site/config/CsrfGabaritsTest.java` : retirer `"espace/config.html"` de
  `ECRANS_EXCLUS` (ligne 38), et `config|` de `CHEMIN_EXCLU` (ligne 45, qui devient `espace/(chat|devices)`)
- Ne pas toucher : `auth/InscriptionNonVerifieeTest.liberer_clientAvecUneIntegration_jamaisLibere` (SQL brut sur une
  table qui existe encore, voir Hypothèses) ; `customers/FicheClientEcransTest:76` (il vérifie déjà l'absence du lien
  `/intra/integrations`)

**Interfaces :**
- Après la tâche, un POST vers `/espace/config/**` exige le jeton CSRF comme le reste de `/espace/**`. Il n'y a plus de
  contrôleur derrière : la réponse est 403 sans jeton et 404 avec.

- [ ] **Étape 1 : test qui échoue** — `ModulesRetiresVague1Test.integrations_retirees` : ADMIN, GET
  `/intra/integrations` → 404 ; ADMIN, GET `/espace/config` → 404. `run.sh ModulesRetiresVague1Test` : FAIL.
- [ ] **Étape 2 : supprimer et modifier** selon la liste.
- [ ] **Étape 3 : vérifier** — `grep -rn "features\.integration\b\|ClientIntegration\|espace/config" src` : seules
  restent les lignes SQL `client_integrations` de `InscriptionNonVerifieeTest` et de `V1__baseline.sql`. L'outil
  « liens morts » ne renvoie aucune ligne `integrations` ni `espace/config`. Lancer `run.sh ModulesRetiresVague1Test`,
  `run.sh RolesComptesPortailWebTest`, `run.sh CsrfCibleCheminsTest`, `run.sh CsrfGabaritsTest`,
  `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: suppression des integrations declarees par les clients`.

---

### Task 5: `booking`

`booking` dépend de `appointment`, `mail`, `team`, `intervention` et `user` ; personne ne dépend de lui.

**Fichiers :**
- Supprimer : `src/main/java/com/logicielpourtous/site/features/booking/` (`BookingAvailabilityService`,
  `BookingConfig`, `BookingConfigRepository`, `BookingMailService`, `IntraBookingController`, `PublicBookingController`)
- Supprimer : `src/main/resources/templates/intra/booking/` (`form.html`, `list.html`),
  `src/main/resources/templates/public/booking.html`, `public/booking-cancel.html`, `public/booking-confirmation.html`
- Modifier : `src/main/java/com/logicielpourtous/site/config/SecurityConfig.java`, chaîne web : supprimer la ligne
  `.requestMatchers("/booking/**").permitAll()`
- **Ne pas toucher** : `mail/MailTemplateType` (`BOOKING_*`), `mail/MailTemplateService` (corps par défaut des deux
  modèles), `V23__…sql`. Voir Hypothèses.

**Interfaces :**
- Après la tâche, `/booking` tombe dans `/{slug}` (permitAll) et renvoie 404 « Page introuvable ». `/booking/cancel/{token}`
  (liens des courriels déjà envoyés) tombe dans `anyRequest().authenticated()` : redirection vers `/login` pour un
  anonyme. Ce comportement est accepté, puisque le module n'a aucun client en production (spécification, Intention).

- [ ] **Étape 1 : test qui échoue** — `ModulesRetiresVague1Test.reservation_retiree` : ADMIN, GET `/intra/booking` →
  404 ; anonyme, GET `/booking` → 404. `run.sh ModulesRetiresVague1Test` : FAIL.
- [ ] **Étape 2 : supprimer et modifier** selon la liste.
- [ ] **Étape 3 : vérifier** — `grep -rn "features\.booking\b\|BookingConfig\|BookingMail\|\"/booking" src/main/java src/test/java` : vide.
  `grep -rn "BOOKING_" src/main/java` ne renvoie que `mail/MailTemplateType.java` et `mail/MailTemplateService.java`.
  L'outil « liens morts » ne renvoie aucune ligne `booking`. Lancer `run.sh ModulesRetiresVague1Test`,
  `run.sh SocleSecuriteWebTest`, `run.sh PagesPubliquesTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: suppression de la prise de rendez-vous en ligne`.

---

### Task 6: `chat` et l'infrastructure WebSocket

Décision 10 de la conception : le chat deviendra un plugin. Il emporte le broker STOMP `/ws` et la dépendance Maven,
puisque rien d'autre ne les utilise.

**Fichiers :**
- Supprimer : `src/main/java/com/logicielpourtous/site/features/chat/` (16 fichiers, dont `ChatIntraAdvice`, un
  `@ControllerAdvice` global qui pose `chatActiveCount` et `chatPendingCount` sur toute page `/intra`, et
  `ChatWebSocketController`, avec ses `@MessageMapping`)
- Supprimer : `src/main/java/com/logicielpourtous/site/config/WebSocketConfig.java`
- Supprimer : `src/main/resources/templates/intra/chat/` (`conversation.html`, `inbox.html`, `tray.html`),
  `templates/espace/chat/` (`detail.html`, `list.html`), `templates/public/chat.html`, `templates/public/chat-widget.html`
- Supprimer : `src/test/java/com/logicielpourtous/site/features/chat/ChatWebSocketControllerAgentTest.java`
- Modifier : `src/main/resources/templates/layout.html:74-243`. Supprimer le bloc qui va du commentaire
  `<!-- ── Widget chat flottant` jusqu'au `</script>` qui ferme l'IIFE du widget : style, conteneur
  `#chat-widget-container`, chargement de SockJS/STOMP depuis le CDN. Garder intacts le `<script>` suivant
  (`cleanupBootstrapArtifacts`, lignes 245-263) et le bloc Google Analytics.
- Modifier : `src/main/resources/templates/intra-layout.html:159-218`. Supprimer le bloc qui va du commentaire
  `<!-- ── Pastille chat agents` jusqu'au `</script>` de `toggleIntraChatTray`/`openConvTab` : style, conteneur
  `#intra-chat-tray-container`, script. Garder le `<script>` `cleanupBootstrapArtifacts` (lignes 220-237) et
  `layout:fragment="script"`.
- Modifier : `src/main/java/com/logicielpourtous/site/config/SecurityConfig.java`. Supprimer la ligne
  `.requestMatchers("/chat", "/chat/**", "/ws/**").permitAll()`. Dans `modulesHorsSocle`, retirer
  `chemins.matcher("/espace/chat/**")` et le mot « chat » de la javadoc.
- Modifier : `src/main/java/com/logicielpourtous/site/config/WebConfig.java:79,86` : retirer `"/ws/**"` des deux
  `excludePathPatterns`.
- Modifier : `src/main/java/com/logicielpourtous/site/features/auth/SelectionSocieteFilter.java`. Retirer
  `chemins.matcher("/ws/**")` de `NON_NAVIGABLES` (ligne 52 ; la liste ne garde que `/api/**`) et la mention
  « et {@code /ws/**} » de la javadoc (ligne 24).
- Modifier : `src/main/java/com/logicielpourtous/site/features/auth/ComptesSansDroitFiltre.java`. Retirer
  `chemins.matcher("/ws/**")` de `NON_NAVIGABLES` (ligne 65 ; restent `/api/**` et `/p/**`) et `{@code /ws/**}` de la
  javadoc (ligne 29).
- Modifier : `pom.xml:45-48` : supprimer la dépendance `spring-boot-starter-websocket`.
- Modifier : `src/main/resources/application.properties.example:156-157` : supprimer le commentaire
  « Gemini AI (chat bot + résumé) » et `gemini.api-key=…`.
- Tests à adapter :
  - `features/auth/ChoixSocieteControllerTest.java:122-136`. Renommer
    `enAttenteDeChoix_lesApisLeWebSocketEtLesEcrituresSontRefusees` en
    `enAttenteDeChoix_lesApisEtLesEcrituresSontRefusees`, supprimer les deux appels `get("/ws/info")` et `get("/ws")`,
    et retirer « poignee de main WebSocket » du commentaire. Les autres assertions restent.
  - `config/CsrfCibleCheminsTest.java:83` : retirer `"POST /espace/chat/start"` de `NON_EXIGES`.
  - `config/CsrfGabaritsTest.java` : retirer `"espace/chat/"` de `ECRANS_EXCLUS`. `CHEMIN_EXCLU` devient
    `"^/(intra/customers/[^/]+/(requests|subscriptions)|espace/devices)"`.
  - `features/ticketing/TicketRoutingRuleControllerTest.java:42-47` : supprimer le paragraphe de javadoc sur
    `ChatIntraAdvice`, qui est maintenant faux. Ne pas toucher au code du test : persister un `Tenant` reste inoffensif,
    et la classe part en vague 2.

**Interfaces :**
- Après la tâche, `/chat` tombe dans `/{slug}` et renvoie 404. `/ws`, `/ws/**` et `/chat/**` tombent dans
  `anyRequest().authenticated()`. Pour une personne en attente de choix de société, `GET /ws` sans en-tête `Accept`
  devient une navigation, donc une redirection vers le sélecteur : c'est pourquoi les deux assertions sont retirées,
  et non inversées.
- La dépendance `spring-boot-starter-websocket` est retirée hors ligne (`-o`) : la retirer ne télécharge rien.

- [ ] **Étape 1 : test qui échoue** — dans `ModulesRetiresVague1Test` :
  - `discussion_retiree` : ADMIN, GET `/intra/chat` → 404 ; ADMIN, GET `/espace/chat` → 404 ; anonyme, GET `/chat` → 404.
  - `pages_sans_bulle_de_discussion` : anonyme, GET `/` → 200 et corps sans `chat-widget-container` ni `sockjs` ;
    ADMIN, GET `/intra/users` → 200 et corps sans `intra-chat-tray`.
  - Lancer `run.sh ModulesRetiresVague1Test` : FAIL.
- [ ] **Étape 2 : supprimer et modifier** selon la liste.
- [ ] **Étape 3 : vérifier**
  - `grep -rn "features\.chat\b\|WebSocket\|websocket\|org\.springframework\.messaging\|/ws\b\|gemini" src pom.xml plugins-*/src` :
    vide (`NinjaOneClient` contient `"/ws/oauth/token"`, une URL de l'API NinjaOne, sans rapport ; c'est la seule
    exception admise).
  - L'outil « liens morts » : vide en entier.
  - Lancer `run.sh ModulesRetiresVague1Test`, `run.sh ChoixSocieteControllerTest`, `run.sh CsrfGabaritsTest`,
    `run.sh ComptesSansDroitFiltreTest`, `run.sh ModularityTests` : verts. `CsrfCibleCheminsTest` est un test unitaire
    rapide : le lancer aussi.
- [ ] **Étape 4 : commit** — `refactor: suppression du chat et de l'infrastructure WebSocket`.

---

### Task 7: contrôle de fin de vague (sans code nouveau)

- [ ] **Étape 1 : imports et noms complets** — la commande suivante ne doit rien renvoyer :
  `grep -rnE "site\.features\.(blog|booking|campaign|social|stock|commercial|chat|integration)\b" src plugins-sdk plugins-bonjour plugins-clients plugins-partenaires --include=*.java --include=*.html --include=*.xml --include=*.properties`.
  Les dossiers `src/main/java/com/logicielpourtous/site/features/{blog,booking,campaign,social,stock,commercial,chat,integration}`
  et `src/test/java/com/logicielpourtous/site/features/chat` n'existent plus.
- [ ] **Étape 2 : liens morts** — l'outil commun ne renvoie rien. Puis
  `grep -rnE "~\{ *(intra/(blog|booking|campaigns|social|stock|commercial|chat|integrations)|espace/(chat|config)|public/(booking|chat))" src/main/resources/templates` :
  vide (aucune inclusion de fragment supprimé).
- [ ] **Étape 3 : dépendances et propriétés** — `grep -n "websocket" pom.xml` et
  `grep -n "gemini" src/main/resources/*.example` : vides. Vérifier aussi qu'aucune autre dépendance du `pom.xml` n'est
  devenue inutile. Pour chaque `groupId` restant, au moins un import doit subsister dans `src/main/java` ou
  `src/test/java`. Ce contrôle est attendu négatif : `gson`, `stripe-java` et `mindee-api-java` servent encore aux
  candidats de la vague 3, et `webflux`, `mail`, `oauth2-client`, `google-auth`, `springdoc` au socle. Consigner le
  résultat.
- [ ] **Étape 4 : mesure d'arrivée** — rejouer les commandes de la tâche 1, étape 1. Valeurs attendues pour les fichiers
  suivis : 589 Java (640 − 50 des paquets − `WebSocketConfig`), 204 gabarits (231 − 27), 221 tests (221 − 1 + 1).
  Consigner dans le compte rendu de la vague, avant et après : taille du jar, nombre de classes de
  `BOOT-INF/classes`, nombre de bibliothèques de `BOOT-INF/lib`, et la liste des bibliothèques disparues
  (`unzip -l … | grep BOOT-INF/lib`, différence entre les deux listes).
- [ ] **Étape 5 :** `run.sh ModularityTests` vert. Le contrôleur pousse la branche ; la CI GitHub doit être verte (suite
  complète).
- [ ] **Étape 6 : base déployée** (avec le propriétaire, sur une copie de la base du Maître ; profil local,
  `ddl-auto=update`, `PLATEFORME_ACTIF` comme sur le serveur). Le jar doit démarrer sans erreur. Pour un
  administrateur, `/accueil`, `/intra/users`, `/intra/mail/templates` (les deux modèles de réservation y figurent encore)
  et `/blog` doivent répondre 200, et `/chat` 404. Consigner le résultat dans le compte rendu.

---

## À vérifier sur les serveurs avant déploiement (Maître, VPS, chaque NAS)

Requêtes en lecture seule, à faire avant de déployer (noms vérifiés contre `V1__baseline.sql` ; `\y` est la borne de
mot de PostgreSQL, `\b` n'y existe pas) :
1. **Menus, pages et blocs qui pointent vers les routes retirées.** Ce seraient des liens morts côté données, que le grep
   ne voit pas. Les URL absolues sont couvertes, les brouillons aussi (un brouillon publié plus tard garderait le lien),
   et `chatwidget` attrape un appel à `toggleChatWidget()` dans un bloc HTML (ancienne fonction globale) :
   `SELECT id, label, url FROM menu_items WHERE url ~ '/(booking|chat)(/|$|\?)';`
   `SELECT p.slug, p.published, b.id FROM page_blocks b JOIN public_pages p ON p.id = b.page_id WHERE b.content ~* '(/(booking|chat)\y|chatwidget)';`
2. **Page publique de slug `chat` ou `booking`.** Elle était masquée par l'ancien `@GetMapping("/chat")` ; elle
   deviendrait visible :
   `SELECT slug, published FROM public_pages WHERE slug IN ('chat', 'booking');`
3. **Publications sociales non traitées.** Elles ne partiront plus. Il faut compter aussi celles déjà échues mais
   encore `SCHEDULED` (ou `PUBLISHING`), que le planificateur n'avait pas encore traitées :
   `SELECT status, count(*) FROM social_posts WHERE status IN ('SCHEDULED', 'PUBLISHING') GROUP BY status;`
4. **Réservations actives et rendez-vous à venir.** Le lien d'annulation des courriels déjà envoyés
   (`/booking/cancel/{token}`) mène désormais à `/login` pour un anonyme :
   `SELECT slug, title FROM booking_configs WHERE active;`
   `SELECT count(*) FROM appointments WHERE cancellation_token IS NOT NULL AND start_at > now() AND status IN ('SCHEDULED', 'CONFIRMED');`
5. **Conversations ouvertes** (elles ne seront plus consultables) :
   `SELECT status, count(*) FROM chat_conversations WHERE status IN ('PENDING', 'OPEN') GROUP BY status;`
6. **`GEMINI_API_KEY`** dans `app.env` ou dans l'environnement du conteneur : à retirer quand on veut, sans urgence.
7. Une iframe `/chat/widget` ou un lien `/booking/{slug}` posé sur un site tiers ou dans une signature de courriel
   affichera désormais la page de connexion : à garder en tête si quelqu'un le signale.

## Corrections et précisions apportées à la carte

1. La carte range `/blog` (route publique) parmi les routes de `pages`, mais propose d'en retirer la règle de sécurité
   avec `blog`. **C'est faux** : `/blog` et `/blog/{slug}` sont servis par `pages` (`PageType.BLOG_POST`) et repris par le
   plan du site. Seul `/intra/blog` et la table `blog_posts`, jamais affichée publiquement, partent ici.
2. `integration` n'est pas une feuille pure côté tests : `RolesComptesPortailWebTest` l'importe, et
   `InscriptionNonVerifieeTest` écrit dans sa table en SQL. Le premier est adapté (tâche 4) ; le second reste valide
   jusqu'à la V24.
3. `/ws/**` n'apparaît pas seulement dans `SecurityConfig` et `WebSocketConfig`. Il figure aussi dans `WebConfig`
   (2 exclusions d'intercepteurs), `SelectionSocieteFilter`, `ComptesSansDroitFiltre` et `ChoixSocieteControllerTest`
   (tâche 6).
4. Les exclusions CSRF `modulesHorsSocle` (`/espace/chat/**`, `/espace/config/**`), ajoutées après la carte (v1.31),
   et leurs miroirs dans `CsrfCibleCheminsTest` et `CsrfGabaritsTest` partent avec leurs paquets.
5. `MailTemplateType.BOOKING_*` reste jusqu'à la vague 4. Cela confirme la correction 2 du plan de la vague 0.
6. `gemini.api-key` est une propriété propre au chat, absente de l'inventaire Maven/propriétés de la carte.
7. Conséquence pour la vague 2 : `crm` n'a plus aucun dépendant (ni `commercial` ni `intra`). `ticketing` reste lié à
   `request.MailService` (vague 0, correction 5) : rien ne change sur ce point.
