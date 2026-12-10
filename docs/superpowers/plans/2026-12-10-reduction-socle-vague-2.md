# Réduction du site — vague 2 « crm et ticketing » : plan d'implémentation

> **Pour les agents :** sous-compétence REQUISE : superpowers:subagent-driven-development (recommandé) ou
> superpowers:executing-plans, tâche par tâche. Les étapes utilisent des cases à cocher (`- [ ]`).

**But :** supprimer du code les paquets `crm` (prospects, pipeline d'opportunités, devis, activités, objectifs
commerciaux) et `ticketing` (règles de routage des tickets). On coupe d'abord le seul lien entrant,
`request.MailService` → `ticketing.TicketRoutingService`. Ensuite on retire de la fiche société du socle les champs
commerciaux que seul `crm` lisait. Après chaque tâche, le site compile, démarre et passe ses tests. Les tables restent
en base.

**Périmètre vérifié (recherche dans le code au 2026-12-10, branche `reduction-vague-2` = `main` 4cdfe7b = v1.33) :**

| Paquet | Contenu (fichiers principaux) | Liens entrants hors du paquet (coupés dans la tâche indiquée) |
|---|---|---|
| `ticketing` | 4 Java : `TicketRoutingRule`, `TicketRoutingRuleController` (`/intra/tickets/routing`), `TicketRoutingRuleRepository`, `TicketRoutingService` ; 1 gabarit `intra/tickets/routing.html` ; 1 test | `request/MailService.java` (import l. 10, champ l. 48, paramètre l. 61, affectation l. 70, appel l. 263), `request/package-info.java` (`"ticketing"` dans `allowedDependencies`) : **tâche 1**. Bouton « Règles de routage » de `templates/intra/tickets/list.html:12-14` et javadoc de 2 tests : **tâche 2** |
| `crm` | 17 Java : `activity/` (3), `objective/` (4), `opportunity/` (3, `/intra/pipeline`), `prospect/ProspectController` (`/intra/prospects`), `quote/` (6, `/intra/quotes`) ; 11 gabarits `intra/pipeline/` (3), `intra/prospects/` (4, dont le fragment `_team-members.html`), `intra/quotes/` (4, dont `print.html`) | **Aucun** import ni nom complet hors du paquet (vérifié dans `src`, `plugins-*`, `agent`). Méthodes du socle qui deviennent mortes : `TeamRepository.findByIdWithMembers` (**tâche 3**), `CustomerRepository.findProspects` (**tâche 4**) |

Recherches faites et **vides** (aucun lien à couper) : `SecurityConfig` (aucune règle propre à `/intra/pipeline`,
`/intra/prospects`, `/intra/quotes`, `/intra/tickets/routing` : seule la règle générale `/intra/**` → ADMIN s'applique ;
aucune exclusion CSRF `modulesHorsSocle`), `WebConfig`, `SelectionSocieteFilter`, `ComptesSansDroitFiltre`,
`DataInitializer` (ni seed de module ou de widget, ni `ALTER TABLE` sur ces tables depuis la vague 0),
`beforeEachMigrate.sql`, `sync-id-backfill-migration.sql`, `migration-*.sql`, `application*.properties.example`,
`application-sync-*.properties`, `application-licence-*.properties`, `pom.xml` (aucune dépendance propre : les imports
hors `com.logicielpourtous` de ces paquets sont JPA, Spring, Lombok, SLF4J et `java.*`), tuiles de `/accueil`
(`plateforme.AppsAdvice`), `IntraNavAdvice`, en-têtes et layouts, `static/js`, `plugins-*`, contrats du SDK, `agent`,
`nas-package`, `Dockerfile`, `.github`. Aucune entité restante n'a de relation JPA vers une entité de `crm` ou de
`ticketing`. Aucune contrainte de clé étrangère d'une table restante ne vise une de leurs tables (V1 : les seules FK
qui visent `quotes` et `crm_opportunities` partent de `quote_lines`, `quotes` et `prospect_activities`). **Aucun module
n'est repoussé.**

**Architecture :** quatre tâches de code dans l'ordre des dépendances, plus une tâche de contrôle :
1. couper `request` → `ticketing` (le routage automatique des courriels entrants s'arrête) ;
2. supprimer `ticketing` ;
3. supprimer `crm` ;
4. retirer de `Customer` les sept champs commerciaux que seul `crm` lisait (préparé par la vague 0, décision 1 de la
   conception) ;
5. contrôle de fin de vague.

Une classe de test commune, `ModulesRetiresVague2Test`, est créée en tâche 2 et enrichie en tâche 3. Elle vérifie par
le rendu HTTP que les routes ont disparu et que les routes voisines du socle répondent encore. `ModularityTests` sert de
test rouge à la tâche 1. Il n'y a pas de test de « non-existence de classe ».

**Pile :** Spring Boot / Java, Spring Modulith (`ModularityTests`), Thymeleaf + HTMX, Flyway (`ddl-auto=update`, forcé
par `MultiTenantJpaConfiguration`), PostgreSQL, JUnit 5 + MockMvc.

**Conception (autorité) :** `docs/superpowers/specs/2026-12-07-reduction-socle-design.md` (décisions 1, 9 ; vague 2).
Modèle et pièges : plan et comptes rendus de la vague 1 (`docs/superpowers/plans/2026-12-09-reduction-socle-vague-1.md`,
`.superpowers/sdd/2026-12-09-reduction-socle-vague-1/`), correction 5 du plan de la vague 0.

## Contraintes globales

- Branche `reduction-vague-2` uniquement. Ne pas changer de branche. **L'implémenteur ne pousse jamais** : le
  contrôleur pousse, et la CI GitHub (`.github/workflows/tests.yml`, suite complète d'environ 5 min) doit être verte en
  fin de vague.
- **Le code part, les tables restent.** Aucune migration Flyway n'est créée ni modifiée. Les tables `crm_opportunities`,
  `prospect_activities`, `commercial_objectives`, `quotes`, `quote_lines` et `ticket_routing_rules`, ainsi que les
  colonnes commerciales de `customers` (tâche 4), partent en V24 (vague 4) par `DROP … IF EXISTS`. `ddl-auto=update`
  (mode réel, forcé) ne supprime ni table ni colonne sans correspondance dans une entité.
- Aucun script de démarrage ne touche ces tables (vérifié). Il n'y a donc rien à rendre tolérant.
- Machine de 8 Go : **une seule commande Maven à la fois**. Les tests se lancent classe par classe :
  `bash C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/run.sh <Classe>`
  (au plus 4 classes par tâche, plus `ModularityTests`, qui compile aussi tout le code de test). La CI lance la suite
  complète. Vérifier la **sortie** (`Tests run:`, `BUILD SUCCESS`), pas seulement le code retour : une compilation
  peut échouer faute de mémoire et rendre 0.
- Dépôt public : aucun secret. Messages de commit en français, préfixe `refactor:`/`test:`/`chore:`.
- Tests supprimés, **liste fermée** : `src/test/java/com/logicielpourtous/site/features/ticketing/TicketRoutingRuleControllerTest.java`
  (tâche 2). Tout autre test rouge se corrige ; il ne se supprime pas.
- Rôles : aucun rôle n'est propre à ces paquets. `ROLE_COMMERCIAL` et `ROLE_MARKETING` restent : `SecurityConfig`
  (l. 413-417), `IntraController`, `IntraNavAdvice` et des candidats de la vague 3 (`shop`, `supplier`) les lisent. Leurs
  seeds de `DataInitializer` restent.
- Outil commun « liens morts », à lancer en fin de tâche et en tâche 5. Il ne doit **rien** renvoyer une fois la tâche
  du paquet concerné faite :
  ```bash
  grep -rnE "/intra/(pipeline|prospects|quotes)\b|/intra/tickets/routing|redirect:/intra/(pipeline|prospects|quotes)" src/main/java src/main/resources/templates src/main/resources/static
  ```
  Quand seule une partie des paquets est supprimée, seules les lignes des paquets déjà supprimés comptent. L'outil de
  la vague 1 (plan de la vague 1, Contraintes globales) doit rester vide lui aussi.

## Hypothèses vérifiées : données et types partagés encore lus par le socle

| Élément partagé | Constat | Traitement |
|---|---|---|
| Effet fonctionnel de la tâche 1 sur les courriels entrants | `MailService.pollAllAccounts` (`@Scheduled`, toutes les 120 s) relève **tous** les comptes `mail_accounts` actifs (IMAP, Google, Microsoft). Les trois chemins passent par `resolveOrCreateRequest`. Une réponse (`In-Reply-To` connu) devient un commentaire, sans routage. Un nouveau message crée un ticket : `NEW`, priorité `MEDIUM` (valeur par défaut de `Request.priority`), contact et société retrouvés par l'adresse de l'expéditeur. Ensuite `applyRules` affecte équipe et technicien, et peut changer statut et priorité, selon les règles actives. | Après la tâche 1, la relève et la création des tickets continuent. **Plus aucune affectation automatique** : tout nouveau ticket issu d'un courriel arrive `NEW`, `MEDIUM`, sans équipe ni technicien. **Aucun comportement par défaut ne remplace le routage.** L'affectation manuelle reste possible depuis la fiche du ticket (`TicketController` `/{id}/assign-team`, `/{id}/assign-user`). Le bouton « Réappliquer » (`/intra/tickets/routing/reapply`) disparaît en tâche 2. Aucun courriel n'est envoyé à la création d'un ticket, avant comme après (`MailTemplateType.TICKET_CREATED` n'a aucun émetteur). |
| `request/package-info.java` : `"ticketing"` dans `allowedDependencies` | Spring Modulith résout chaque nom déclaré. Un module disparu, encore cité, ferait échouer `ModularityTests`. | Retiré en **tâche 1**, avec l'appel (l'arête n'existe plus). |
| `/intra/tickets/routing` après la tâche 2 | `TicketController` (`/intra/tickets`, paquet `request`) a un `@GetMapping("/{id}")` avec `@PathVariable Long id`. `routing` n'est pas un nombre. | Un ADMIN reçoit **400** (conversion impossible), pas 404. Le test l'attend (`is4xxClientError()` ; consigner le code réel). Un non-ADMIN reçoit 403 (règle `/intra/**`), comme avant. |
| `mail.MailTemplateType.QUOTE_SENT` (« Devis envoyé ») | Aucun code ne l'envoie, même avant la vague (vérifié : seuls `PASSWORD_RESET`, `REGISTRATION_CONFIRMATION`, `DEMANDE_RATTACHEMENT` sont utilisés). La contrainte CHECK de V23 liste la valeur. Une ligne `mail_templates` peut exister. | **Conservé** avec son corps par défaut (`MailTemplateService`), comme `BOOKING_*` en vague 1. Nettoyage en vague 4. `TICKET_CREATED`/`TICKET_REPLY` relèvent de `request` (vague 3) : non touchés. |
| Tables des deux paquets et leurs FK vers `customers`, `users`, `teams` | FK sortantes : `quotes` → `customers` et `users` (×2), `prospect_activities` → `users` et `customers`, `crm_opportunities` → `customers`, `commercial_objectives` → `users` et `teams`. `ticket_routing_rules` n'a aucune FK (`assign_team_id`, `assign_user_id` sont des identifiants nus). | Inchangé : elles continuent de contraindre la suppression d'un utilisateur, d'une fiche ou d'une équipe référencés, comme aujourd'hui. `auth.InscriptionSocieteService.liberer` et `plateforme.ReferencesEntrantes` lisent le catalogue PostgreSQL : comportement inchangé tant que les tables existent. Une règle de routage qui vise une équipe ou un utilisateur supprimé ne gêne plus rien, puisqu'elle n'est plus lue. |
| `auth/InscriptionNonVerifieeTest.liberer_compteCommercialDUneOpportunite_jamaisLibere` (l. 525-537) | Insère en SQL brut dans `crm_opportunities` (colonne sans FK `assigned_commercial_id`). Ne dépend d'aucune classe de `crm`. | **Garder** tel quel : il reste valide tant que la table existe. **À adapter avant la V24**, à reporter dans le plan de la vague 4 avec `liberer_clientAvecUneIntegration_jamaisLibere`. |
| Liste des colonnes d'identifiant usuelles de `InscriptionSocieteService` (l. 500 : `'commercial_id', 'assigned_commercial_id'`) | Ces colonnes existent toujours en base (`customers.assigned_commercial_id`, `prospect_activities.commercial_id`…). | Conservée. À revoir en vague 4. |
| Champs prospect de `customers.Customer` (l. 165-199) | `isProspect` et `prospectStatus` (+ enum `ProspectStatus`) sont encore écrits par `request.PublicRequestController` (l. 78-80) et lus par `findAllContacts`/`searchAllContacts`/`findCustomers`. Les sept autres (`prospectSource`, `assignedCommercialId`, `assignedTeamId`, `estimatedValue`, `expectedCloseDate`, `prospectNotes`, `lostReason`) et l'enum `ProspectSource` ne sont lus que par `crm` et ses gabarits. Les colonnes correspondantes de `customers` sont toutes **nullables** (V1). Aucune sérialisation JSON de `Customer` (sync, API) n'existe. | **Tâche 4** : retirer les sept champs, `ProspectSource` et les deux requêtes mortes. **Garder** `isProspect`, `prospectStatus`, `ProspectStatus` jusqu'à la vague 3 (`request`). Les colonnes restent en base (V24). Une insertion de `Customer` sans ces colonnes reste valide (nullables, pas de défaut requis). |
| Méthodes de dépôts du socle appelées par ces paquets | `TeamRepository.findByIdWithMembers` : seul `crm` l'appelle. `CustomerRepository.findProspects` : seul `crm`. `CustomerRepository.findProspectsByCommercial` : **déjà sans appelant** avant la vague. `RequestRepository.findByStatusInOrderByCreatedAtDesc` : seul `ticketing` (`/reapply`). Les autres (`findAllContacts`, `findById`, `findAll`, `UserRepository.findByRoleNameIn`, `findByEmail`, `RequestRepository.findAllByOrderByCreatedAtDesc`, méthodes de `VatRateRepository`, `OrderRepository`, `ProductRepository`) gardent au moins un autre appelant. | Retirées : `findByStatusInOrderByCreatedAtDesc` (tâche 2), `findByIdWithMembers` (tâche 3), `findProspects` et `findProspectsByCommercial` (tâche 4). Les autres sont conservées. |
| Dépendances sortantes de `crm.quote.QuoteController` vers `order`, `product`, `vatrate` (vague 3) | Arêtes sortantes seulement : les supprimer ne casse rien. | Rien à faire. La conversion « devis → commande » disparaît avec l'écran. |
| `@Secured({"ROLE_ADMIN", "ROLE_USER", "ROLE_COMMERCIAL"})` sur `ProspectController` et `QuoteController` | La règle `/intra/**` → ADMIN de `SecurityConfig` passait déjà avant : un USER ou un COMMERCIAL recevait 403. | Aucun changement visible pour ces rôles. |
| Lignes `admin_modules`, `intra_widgets`, `dashboard_module_links` qui citeraient ces écrans | Plus aucun code ne les lit depuis la vague 0. | Inchangées ; nettoyées par la V24. |

## Review Focus

1. **Courriels entrants (tâche 1) :** la relève continue de créer des tickets et de rattacher les réponses ; le bean
   `MailService` se construit sans `TicketRoutingService` (constructeur explicite, pas Lombok : le paramètre, le champ
   et l'affectation partent ensemble, et la virgule de fin du paramètre précédent aussi). Aucun autre comportement de
   `resolveOrCreateRequest` ne change.
2. **Modulith :** `request/package-info.java` ne cite plus `ticketing` ; `ModularityTests` vert à chaque tâche. `crm`
   et `ticketing` n'ont pas de `package-info` et ne sont pas dans `MODULES_VERIFIES`.
3. **Base déployée (Maître NAS, VPS) :** les 6 tables et les 7 colonnes de `customers` restent ; aucun code de démarrage
   ne les touche ; une fiche société dont ces colonnes sont remplies se charge et s'enregistre (tâche 4, tâche 5
   étape 6).
4. **Base neuve de la CI :** aucune migration ni script SQL n'est modifié ; chaque `@SpringBootTest` valide le
   démarrage.
5. **Écran des tickets :** `/intra/tickets` répond toujours 200 sans le bouton « Règles de routage » ; le reste de la
   barre (« Nouveau ticket ») est intact.
6. **Sécurité :** aucune règle de `SecurityConfig` n'est ajoutée, retirée ni déplacée. Rien ne devient accessible à un
   rôle qui ne l'était pas.

## Pré-vol : fichiers partagés entre tâches (exécution séquentielle obligatoire)

| Fichier | Tâches | Zones |
|---|---|---|
| `config/ModulesRetiresVague2Test.java` | 2 (création), 3 | chaque tâche ajoute ses méthodes |
| `request/MailService.java`, `request/package-info.java` | 1 | — |
| `customers/CustomerRepository.java`, `customers/Customer.java` | 4 seulement | la tâche 3 ne les touche pas (la tâche 4 exige que `crm` soit parti : `CrmOpportunity` utilise `ProspectSource`) |

Ordre imposé : 1 → 2 (sinon `request` ne compile plus) ; 3 → 4 (sinon `crm` ne compile plus). Les paires 1-2 et 3-4
sont indépendantes l'une de l'autre, mais on garde l'ordre 1, 2, 3, 4.

---

### Task 1: les courriels entrants ne passent plus par les règles de routage

Correction 5 du plan de la vague 0 : déplacer `MailService` dans `request` a créé l'arête `request` → `ticketing`. On la
coupe ici, sans rien supprimer d'autre. Entre la tâche 1 et la tâche 2, l'écran des règles fonctionne encore, et le
bouton « Réappliquer » applique encore les règles aux tickets ouverts. Seule l'application automatique à la création
s'arrête. C'est un état transitoire accepté (deux commits consécutifs).

**Fichiers :**
- Modifier : `src/main/java/com/logicielpourtous/site/features/request/MailService.java` : retirer l'import
  `…features.ticketing.TicketRoutingService` (l. 10), le champ `routingService` (l. 48), le paramètre
  `TicketRoutingService routingService` du constructeur (l. 61 ; la ligne précédente
  `MicrosoftMailService microsoftMailService,` se termine alors par `)`), l'affectation (l. 70) et l'appel
  `routingService.applyRules(request, fromAddress);` (l. 263). Ne rien ajouter à la place : le ticket est déjà
  enregistré par `requestRepository.save(request)` deux lignes plus haut.
- Modifier : `src/main/java/com/logicielpourtous/site/features/request/package-info.java` : retirer `"ticketing"` de
  `allowedDependencies` (l. 8).
- Ne pas toucher : le paquet `ticketing` (tâche 2), `TicketController`, les autres usages de `MailService`.

**Décision :** pas de nouveau test de `MailService`. La classe part en vague 3 avec `request`, et aucun test ne
l'exerce aujourd'hui. La preuve est triple : `ModularityTests` (rouge puis vert), le démarrage du contexte dans les
`@SpringBootTest` (le bean se construit), et la tâche 5, étape 6.

- [ ] **Étape 1 : test qui échoue** — retirer d'abord `"ticketing"` de `request/package-info.java`, puis lancer
  `run.sh ModularityTests` : FAIL attendu (`request` dépend de `ticketing` sans le déclarer).
- [ ] **Étape 2 : couper** l'appel, le champ, le paramètre et l'import dans `MailService`.
- [ ] **Étape 3 : vérifier** — `grep -rn "ticketing\|TicketRouting\|routingService" src/main/java/com/logicielpourtous/site/features/request` : vide.
  Lancer `run.sh ModularityTests`, `run.sh RequestSyncListenerTest`, `run.sh TicketRoutingRuleControllerTest` (encore
  présent, doit rester vert), `run.sh SocleDroitsIntraTest` : verts.
- [ ] **Étape 4 : commit** — `refactor: la releve des courriels ne passe plus par les regles de routage`.

---

### Task 2: suppression de `ticketing` (règles de routage des tickets)

**Fichiers :**
- Mesure de départ (étape 1) avant toute modification.
- Supprimer : `src/main/java/com/logicielpourtous/site/features/ticketing/` (`TicketRoutingRule`,
  `TicketRoutingRuleController`, `TicketRoutingRuleRepository`, `TicketRoutingService`)
- Supprimer : `src/main/resources/templates/intra/tickets/routing.html` (et **seulement** lui : `create.html`,
  `detail.html`, `list.html` appartiennent à `request`)
- Supprimer : `src/test/java/com/logicielpourtous/site/features/ticketing/TicketRoutingRuleControllerTest.java` (le
  dossier de test disparaît)
- Modifier : `src/main/resources/templates/intra/tickets/list.html:12-14` : supprimer le lien
  `<a href="/intra/tickets/routing" …>…Règles de routage</a>`. Garder le `div.d-flex.gap-2` et le bouton
  « Nouveau ticket ».
- Modifier : `src/main/java/com/logicielpourtous/site/features/request/RequestRepository.java:28` : supprimer
  `findByStatusInOrderByCreatedAtDesc` (seul appelant : `TicketRoutingRuleController.reapply`). `RequestStatus` reste
  utilisé par les autres méthodes.
- Modifier (javadoc seulement, qui cite la classe supprimée) :
  - `src/test/java/com/logicielpourtous/site/features/licence/CompteLicenceAdminControllerTest.java:36` : remplacer
    « Meme patron que {@code TicketRoutingRuleControllerTest} : » par « Patron commun des tests MockMvc du socle (voir
    aussi {@code SocleDroitsIntraTest}) : ». Le reste du paragraphe, qui explique déjà le pourquoi, reste.
  - `src/test/java/com/logicielpourtous/site/features/sync/RequestSyncListenerTest.java:53-54` : remplacer « (meme
    mecanisme que {@code TicketRoutingRuleControllerTest}) » par « (MockMvc s'execute dans le fil du test : la
    transaction du controleur rejoint celle du test, annulee a la fin) ». L. 408 : remplacer
    « voir {@code TicketRoutingRuleControllerTest} » par « voir {@code CompteLicenceAdminControllerTest} ».
- Créer : `src/test/java/com/logicielpourtous/site/config/ModulesRetiresVague2Test.java`

**Interfaces :**
- `ModulesRetiresVague2Test` : `@SpringBootTest @AutoConfigureMockMvc @Transactional`. Aide `compte(String role)`
  recopiée de `ModulesRetiresVague1Test` (tenant persisté, `CustomUserDetails`, rôle de type `ESN`, préfixe de schéma
  `test_modules_retires_v2_`). Javadoc : « Routes des modules retirés en vague 2 : absentes, routes voisines du socle
  intactes. »
- Après la tâche, GET `/intra/tickets/routing` (ADMIN) → 400 (voir Hypothèses). POST `/intra/tickets/routing…` exige le
  jeton CSRF comme avant et n'a plus de contrôleur derrière.

- [ ] **Étape 1 : mesure de départ** (sur le HEAD de la branche, avant toute modification de cette tâche ; consigner
  les chiffres dans le compte rendu, ils servent à la tâche 5). **Avec `clean`** (piège de la vague 1 : sans `clean`,
  les gabarits supprimés restent dans `target/classes` et faussent le jar) :
  ```bash
  cd C:/Users/nicolas/Desktop/springboot/site-depot-neuf
  git ls-files src/main/java | wc -l; git ls-files src/main/resources/templates | wc -l; git ls-files src/test/java | wc -l
  export JAVA_HOME="C:\Users\nicolas\scoop\apps\temurin25-jdk\current"; export MAVEN_OPTS=-Xmx512m
  ~/.m2/wrapper/dists/apache-maven-3.9.9/3477a4f1/bin/mvn -B -o -q -Dskip.npm=true -DskipTests clean package
  ls -l target/site-0.0.1-SNAPSHOT.jar
  unzip -l target/site-0.0.1-SNAPSHOT.jar | grep -c 'BOOT-INF/classes/.*\.class$'
  unzip -l target/site-0.0.1-SNAPSHOT.jar | grep 'BOOT-INF/lib/.*\.jar$' | awk '{print $4}' | sort > <scratchpad>/v2-libs-depart.txt; wc -l < <scratchpad>/v2-libs-depart.txt
  ```
  Valeurs attendues pour les fichiers suivis : 589 Java, 204 gabarits, 221 tests. Ces chiffres sont mesurés après le
  commit de la tâche 1, qui ne change aucun nombre de fichiers. Référence de la vague 1 : jar 141 952 257 o,
  869 classes, 204 bibliothèques. **Vérifier la sortie elle-même** (taille et date du jar).
- [ ] **Étape 2 : test qui échoue** — dans `ModulesRetiresVague2Test` :
  - `routage_des_tickets_retire` : ADMIN, GET `/intra/tickets/routing` → `is4xxClientError()` (400 attendu, voir
    Hypothèses ; aujourd'hui 200).
  - `liste_des_tickets_sans_regles_de_routage` : ADMIN, GET `/intra/tickets` → 200, et le corps ne contient pas
    `/intra/tickets/routing`.
  - Lancer `run.sh ModulesRetiresVague2Test` : les deux échouent.
- [ ] **Étape 3 : supprimer et modifier** selon la liste.
- [ ] **Étape 4 : vérifier**
  - `grep -rnE "features\.ticketing\b|TicketRouting|ticket_routing|tickets/routing|findByStatusInOrderByCreatedAtDesc" src plugins-*/src` :
    seules les lignes `ticket_routing_rules` de `V1__baseline.sql` répondent.
  - L'outil « liens morts » ne renvoie aucune ligne `tickets/routing`.
  - Lancer `run.sh ModulesRetiresVague2Test`, `run.sh RequestSyncListenerTest`, `run.sh SocleDroitsIntraTest`,
    `run.sh ModularityTests` : verts.
- [ ] **Étape 5 : commit** — `refactor: suppression des regles de routage des tickets`.

---

### Task 3: suppression de `crm` (prospects, pipeline, devis, activités, objectifs)

`crm` n'a plus aucun dépendant depuis la vague 1 (`commercial` est parti). L'entité `crm.objective.CommercialObjective`
et son dépôt n'avaient plus d'appelant ni d'écran : ils partent avec le paquet.

**Fichiers :**
- Supprimer : `src/main/java/com/logicielpourtous/site/features/crm/` (17 fichiers : `activity/ActivityType`,
  `ProspectActivity`, `ProspectActivityRepository` ; `objective/CommercialObjective`, `CommercialObjectiveRepository`,
  `ObjectiveMetric`, `ObjectivePeriod` ; `opportunity/CrmOpportunity`, `CrmOpportunityController`,
  `CrmOpportunityRepository` ; `prospect/ProspectController` ; `quote/Quote`, `QuoteController`, `QuoteLine`,
  `QuoteLineRepository`, `QuoteRepository`, `QuoteStatus`)
- Supprimer : `src/main/resources/templates/intra/pipeline/` (`detail.html`, `list.html`, `new.html`),
  `src/main/resources/templates/intra/prospects/` (`detail.html`, `list.html`, `new.html`, `_team-members.html`),
  `src/main/resources/templates/intra/quotes/` (`detail.html`, `form.html`, `list.html`, `print.html`)
- Modifier : `src/main/java/com/logicielpourtous/site/features/team/TeamRepository.java:11-12` : supprimer
  `findByIdWithMembers` (seuls appelants : `ProspectController`, `CrmOpportunityController`). Retirer ensuite les
  imports devenus inutiles (`Optional`, `Param`), mais seulement s'ils le sont : `findAllWithMembers` n'utilise ni l'un
  ni l'autre.
- Ne pas toucher : `customers/Customer.java`, `ProspectSource`, `ProspectStatus`, `CustomerRepository` (tâche 4 et
  vague 3) ; `mail/MailTemplateType.QUOTE_SENT` et son corps dans `MailTemplateService` (vague 4) ;
  `auth/InscriptionNonVerifieeTest` (SQL brut sur `crm_opportunities`, voir Hypothèses) ;
  `customers/FicheClientEcransTest:89` (il vérifie déjà l'absence du lien `/intra/prospects`) ; seeds `ROLE_COMMERCIAL`.

- [ ] **Étape 1 : test qui échoue** — dans `ModulesRetiresVague2Test` :
  - `crm_retire` : ADMIN, GET `/intra/prospects`, `/intra/pipeline`, `/intra/quotes` → 404 chacun (aujourd'hui 200).
  - `fiches_clients_et_equipes_intactes` : ADMIN, GET `/intra/customers` → 200 ; GET `/intra/teams` → 200.
  - Lancer `run.sh ModulesRetiresVague2Test` : `crm_retire` échoue, l'autre passe.
- [ ] **Étape 2 : supprimer et modifier** selon la liste.
- [ ] **Étape 3 : vérifier**
  - `grep -rnE "features\.crm\b|CrmOpportunit|ProspectActivit|ProspectController|CommercialObjective|ObjectiveMetric|ObjectivePeriod|\bQuote(Line|Status|Repository|Controller)?\b|findByIdWithMembers" src plugins-*/src` :
    vide. Le motif est sensible à la casse : `QUOTE_SENT` et `Pattern.quote` ne répondent pas, c'est voulu.
  - `grep -rnE "/intra/(pipeline|prospects|quotes)" src` : seule `FicheClientEcransTest.java:89` répond (assertion
    d'absence).
  - L'outil « liens morts » : vide en entier.
  - Lancer `run.sh ModulesRetiresVague2Test`, `run.sh TeamEcransTest`, `run.sh InscriptionNonVerifieeTest`,
    `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: suppression du module crm (prospects, pipeline, devis)`.

---

### Task 4: fiche société sans les champs commerciaux du crm

Décision 1 de la conception : purger `Customer` de ses champs prospect. La vague 0 a gardé ces champs parce que `crm`
les lisait. Après la tâche 3, sept d'entre eux n'ont plus aucun lecteur. On les retire. Les deux champs encore écrits
par `request` restent jusqu'à la vague 3. Les colonnes restent en base. Tâche de nettoyage sans comportement nouveau :
il n'y a pas de test rouge, la preuve vient de la compilation, des écrans clients et du démarrage sur une base remplie
(tâche 5).

**Fichiers :**
- Modifier : `src/main/java/com/logicielpourtous/site/features/customers/Customer.java:175-199` : supprimer les champs
  `prospectSource` (et son `@Enumerated`), `assignedCommercialId`, `assignedTeamId`, `estimatedValue`,
  `expectedCloseDate`, `prospectNotes`, `lostReason`, avec leurs `@Column`. **Garder** `isProspect` (avec
  `isProspect()`/`setProspect`) et `prospectStatus`. Renommer le commentaire de section en « Champs prospect (lus par
  le formulaire public de demande, partent avec request en vague 3) ». Retirer l'import `java.time.LocalDate` s'il
  devient inutile ; `BigDecimal` reste (`defaultHourlyRate`).
- Supprimer : `src/main/java/com/logicielpourtous/site/features/customers/ProspectSource.java`
- Modifier : `src/main/java/com/logicielpourtous/site/features/customers/CustomerRepository.java:28-32` : supprimer
  `findProspects` et `findProspectsByCommercial`. L'import `Param` reste (`searchAllContacts` l'utilise).
  Ne pas toucher à `findCustomers`, `findAllContacts` et `searchAllContacts`, qui lisent `isProspect`.
- Modifier : `src/main/java/com/logicielpourtous/site/features/customers/package-info.java:6-8` : la phrase devient
  « Plus aucun lien vers les demandes, abonnements, NinjaOne, ESN ni prospects. Les colonnes ESN, NinjaOne et
  fournisseur de {@link …Customer} restent tant que des modules candidats les lisent ({@link …ApiType} part avec
  elles) ; du prospect ne restent que {@code isProspect} et {@code prospectStatus}, écrits par le formulaire public de
  demande. »
- Ne pas toucher : `ProspectStatus`, `request/PublicRequestController`, `auth/InscriptionSocieteService` (liste de
  colonnes l. 500).

**Interfaces :**
- Les colonnes `prospect_source`, `assigned_commercial_id`, `assigned_team_id`, `estimated_value`,
  `expected_close_date`, `prospect_notes`, `lost_reason` de `customers` ne sont plus lues ni écrites. Toutes sont
  nullables : une nouvelle fiche y laisse `NULL`. Une fiche existante garde ses valeurs, qui ne sont plus affichées.
  Une fiche existante enregistrée par l'écran garde aussi ses valeurs : Hibernate ne met à jour que les colonnes
  mappées.

- [ ] **Étape 1 : modifier** selon la liste.
- [ ] **Étape 2 : vérifier**
  - `grep -rnE "ProspectSource|prospectSource|assignedCommercialId|assignedTeamId|estimatedValue|expectedCloseDate|prospectNotes|lostReason|findProspects" src plugins-*/src` :
    vide.
  - `grep -rn "setProspect\|ProspectStatus" src/main/java` : seuls `Customer.java`, `ProspectStatus.java` et
    `request/PublicRequestController.java` répondent.
  - Lancer `run.sh FicheClientEcransTest`, `run.sh ComptesGeresDepuisLesEcransClientsWebTest`,
    `run.sh DataInitializerComptesTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 3 : commit** — `refactor: fiche societe sans les champs commerciaux du crm`.

---

### Task 5: contrôle de fin de vague (sans code nouveau)

- [ ] **Étape 1 : imports et noms complets** — la commande suivante ne doit rien renvoyer :
  `grep -rnE "site\.features\.(crm|ticketing)\b" src plugins-sdk plugins-bonjour plugins-clients plugins-partenaires agent --include=*.java --include=*.html --include=*.xml --include=*.properties`.
  Les dossiers `src/main/java/com/logicielpourtous/site/features/{crm,ticketing}`,
  `src/test/java/com/logicielpourtous/site/features/ticketing` et `src/main/resources/templates/intra/{pipeline,prospects,quotes}`
  n'existent plus ; `templates/intra/tickets/` ne contient plus que `create.html`, `detail.html`, `list.html`.
- [ ] **Étape 2 : liens morts** — l'outil commun de cette vague et celui de la vague 1 ne renvoient rien. Puis
  `grep -rnE "~\{ *intra/(pipeline|prospects|quotes|tickets/routing)" src/main/resources/templates` : vide (aucune
  inclusion de fragment supprimé). Enfin, une recherche élargie, qui voit aussi les `hx-get`, `th:href` et
  `redirect:` : `grep -rnE "(pipeline|prospects|quotes|routing)" src/main/resources/templates src/main/java | grep -i "intra"`.
  Elle ne doit renvoyer aucune ligne qui désigne une route supprimée. Consigner chaque ligne restante et sa raison.
- [ ] **Étape 3 : dépendances et propriétés** — le `pom.xml` et les `*.properties.example` ne changent pas sur la vague
  (`git diff main -- pom.xml src/main/resources/*.example` : vide). Résultat attendu négatif, à consigner : aucune
  dépendance ni propriété n'était propre à `crm` ou `ticketing`. Les remarques préexistantes de la vague 1
  (`htmx-spring-boot`, `spring-boot-starter-webflux-test`, `ingram.base-url`) restent hors périmètre.
- [ ] **Étape 4 : mesure d'arrivée** — rejouer les commandes de la tâche 2, étape 1 (avec `clean`). Valeurs attendues
  pour les fichiers suivis : **567 Java** (589 − 4 `ticketing` − 17 `crm` − `ProspectSource`), **192 gabarits**
  (204 − 1 − 11), **221 tests** (221 − 1 + 1). Classes de `BOOT-INF/classes` : baisse d'au moins 22 (davantage avec les
  classes internes, par exemple les énumérations de `TicketRoutingRule`). Bibliothèques : 204, inchangé, liste
  identique (`diff` des deux listes : vide). Consigner avant et après : taille du jar, classes, bibliothèques.
- [ ] **Étape 5 :** `run.sh ModularityTests` vert. Le contrôleur pousse la branche ; la CI GitHub doit être verte (suite
  complète).
- [ ] **Étape 6 : base existante** — sur la base d'essai locale `site_essai_maj` (données synthétiques, V23), avec le
  lanceur `essai-maj/lancer.ps1` du scratchpad (profil local, `APP_ROLE=MASTER`, port 8197, plateforme désactivée ;
  voir `.superpowers/sdd/2026-12-09-reduction-socle-vague-1/task-7-report.md`). **Uniquement sur cette base locale,
  jamais sur un serveur.**
  1. Avant de démarrer, semer sur la base d'essai une ligne par table retirée : une fiche `customers` prospect avec
     `prospect_notes`, `estimated_value` et `assigned_commercial_id` remplis, une `crm_opportunities`, une `quotes` et
     une `quote_lines`, une `prospect_activities`, une `commercial_objectives`, une `ticket_routing_rules` active.
     Relever les comptes de ces 6 tables et les valeurs de la fiche.
  2. `pg_dump -s` avant ; construire le jar de la branche avec `clean` ; démarrer **deux fois** ; `pg_dump -s` après :
     identiques (hors jeton `\restrict`). Journal sans exception. Seuls les WARN connus de la vague 1 sont admis.
  3. Écrans (administrateur connecté par le formulaire) : `/accueil`, `/intra/users`, `/intra/customers` (la fiche
     prospect y figure), la fiche de ce prospect `/intra/customers/{id}` → 200. Enregistrer cette fiche sans changement
     par son formulaire, puis vérifier en SQL que `prospect_notes`, `estimated_value` et `assigned_commercial_id` ont
     gardé leurs valeurs. `/intra/tickets` → 200 sans « Règles de routage ». `/intra/teams` → 200 ;
     `/intra/mail/templates` → 200. `/intra/prospects`, `/intra/pipeline`, `/intra/quotes` → 404 ;
     `/intra/tickets/routing` → 400.
  4. Comptes des 6 tables inchangés après les deux démarrages.
  5. Témoin : le jar `essai-maj/site-vague1.jar` (v1.33 sans le dernier commit de tests) sur la même base donne
     `/intra/prospects`, `/intra/pipeline`, `/intra/quotes` et `/intra/tickets/routing` → 200 : le contrôle discrimine.
  Arrêter chaque JVM par son PID. Une seule JVM lourde à la fois. Pas de Maven pendant qu'une application tourne.
  Consigner le tout dans le compte rendu.

---

## À vérifier sur les serveurs avant déploiement (Maître, VPS, chaque NAS)

Requêtes en lecture seule, à faire avant de déployer. Noms de tables et de colonnes vérifiés contre `V1__baseline.sql`
(aucune migration V2-V23 ne touche ces tables). En PostgreSQL, `\y` est la borne de mot ; `\b` n'y existe pas. Ne
sélectionner aucune colonne de secret de `mail_accounts` (`encrypted_password`, `access_token`, `refresh_token`,
`client_secret`).

1. **Comptes de messagerie qui alimentent les tickets.** Chaque compte actif est relevé toutes les 2 minutes. Après la
   vague, ses nouveaux messages deviendront des tickets non affectés :
   `SELECT id, name, provider, auth_type, user_id, last_checked FROM mail_accounts WHERE active ORDER BY name;`
2. **Règles de routage actives.** C'est ce qui ne s'appliquera plus. Noter les équipes ou personnes qui recevaient
   automatiquement des tickets, pour les prévenir :
   `SELECT id, name, match_field, match_type, assign_team_id, assign_user_id, set_status, set_priority, stop_on_match FROM ticket_routing_rules WHERE active ORDER BY sort_order;`
3. **Volume de tickets issus de courriels** (ordre de grandeur de ce qu'il faudra affecter à la main) et tickets déjà
   en attente d'affectation. La première requête part des messages entrants (le premier message entrant crée le
   ticket) ; `requests.senderemail` ne convient pas, car le formulaire public le remplit aussi :
   `SELECT count(DISTINCT m.request_id) FROM mail_messages m JOIN requests r ON r.id = m.request_id WHERE m.direction = 'INBOUND' AND r.createdat > now() - interval '30 days';`
   `SELECT status, count(*) FROM requests WHERE assigned_team_id IS NULL AND assigned_to_user_id IS NULL AND status IN ('NEW', 'IN_PROGRESS') GROUP BY status;`
4. **Opportunités CRM** (elles ne seront plus consultables ; les données restent jusqu'à la V24) :
   `SELECT coalesce(status, '(vide)') AS status, count(*) FROM crm_opportunities GROUP BY 1 ORDER BY 1;`
   (en cours = tout sauf `GAGNE` et `PERDU`).
5. **Devis** : surtout ceux `ENVOYE` encore valides, qu'un client pourrait accepter alors que l'écran et l'impression
   ont disparu :
   `SELECT status, count(*), max(valid_until) FROM quotes GROUP BY status;`
6. **Relances commerciales à venir et objectifs** :
   `SELECT count(*) FROM prospect_activities WHERE next_action_date >= current_date;`
   `SELECT count(*) FROM commercial_objectives;`
7. **Prospects dont les informations commerciales ne seront plus affichées.** Les fiches restent listées dans
   `/intra/customers` ; seuls ces champs disparaissent de l'écran :
   `SELECT count(*) FILTER (WHERE is_prospect) AS prospects, count(*) FILTER (WHERE prospect_notes IS NOT NULL OR estimated_value IS NOT NULL OR expected_close_date IS NOT NULL OR lost_reason IS NOT NULL OR prospect_source IS NOT NULL OR assigned_commercial_id IS NOT NULL OR assigned_team_id IS NOT NULL) AS avec_infos_commerciales FROM customers;`
8. **Liens vers les écrans retirés posés dans le menu public ou dans une page** (y compris brouillons et URL
   absolues) :
   `SELECT id, label, url FROM menu_items WHERE url ~ '/intra/(pipeline|prospects|quotes|tickets/routing)(/|$|\?)';`
   `SELECT p.slug, p.published, b.id FROM page_blocks b JOIN public_pages p ON p.id = b.page_id WHERE b.content ~* '/intra/(pipeline|prospects|quotes)\y|/intra/tickets/routing';`
9. Un favori ou un lien enregistré vers `/intra/prospects`, `/intra/pipeline` ou `/intra/quotes` affichera désormais
   « page introuvable » (404). Un lien vers `/intra/tickets/routing` affichera une erreur 400. À garder en tête si
   quelqu'un le signale.
10. **Prospects qui ne pourront plus devenir clients par l'écran** (fiches `is_prospect` non clientes ; voir
    « Conséquences à consigner ») :
    `SELECT count(*) FROM customers WHERE is_prospect AND is_customer = false;`
11. **Suppressions bloquées** par des lignes du crm que plus aucun écran ne gère (clés étrangères vers `customers`,
    `users` et `teams`, sans `ON DELETE`) :
    ```sql
    SELECT 'fiches' AS cible, count(DISTINCT customer_id) FROM (
        SELECT customer_id FROM quotes UNION ALL SELECT customer_id FROM crm_opportunities
        UNION ALL SELECT customer_id FROM prospect_activities) x WHERE customer_id IS NOT NULL
    UNION ALL
    SELECT 'utilisateurs', count(DISTINCT u) FROM (
        SELECT created_by_id AS u FROM quotes UNION ALL SELECT assigned_to_id FROM quotes
        UNION ALL SELECT commercial_id FROM prospect_activities UNION ALL SELECT commercial_id FROM commercial_objectives) y
        WHERE u IS NOT NULL
    UNION ALL
    SELECT 'equipes', count(DISTINCT team_id) FROM commercial_objectives WHERE team_id IS NOT NULL;
    ```
12. (Facultatif) Sur un serveur ancien, une table des requêtes 4 à 6 peut ne jamais avoir existé : la requête
    échouera alors, sans aucun risque. Pour le vérifier d'abord :
    `SELECT t, to_regclass('public.' || t) FROM unnest(ARRAY['crm_opportunities','quotes','quote_lines','prospect_activities','commercial_objectives','ticket_routing_rules']) t;`

Toute ligne renvoyée par les requêtes 1, 2 ou 5 est à signaler au propriétaire **avant** le déploiement. Celles des
requêtes 8 sont des liens à retirer dans l'éditeur.

## Conséquences à consigner

Décisions et pertes de fonction acceptées avec la vague 2 (relecture finale) :

- **La conversion prospect → client disparaît** avec `ProspectController`. Plus aucun écran ne modifie `is_customer`
  ni le statut prospect. Les fiches créées par le formulaire public restent des prospects non clientes : visibles dans
  `/intra/customers`, mais absentes de la liste qui sert à rattacher un serveur à un client sur
  `/intra/licence/serveurs` (cette liste ne lit que `is_customer = true`). Mesure : requête 10 ci-dessus.
- **Sort de `isProspect` et `prospectStatus` : à décider en vague 3**, avec le module des demandes (`request`). Décision
  à reprendre : accepter la perte, ou migrer ces fiches (les passer en clientes, ou lire aussi `is_prospect`).
  Sans décision, leur retrait ferait disparaître les fiches non clientes de `/intra/customers`.
- **Clés étrangères bloquantes jusqu'à la vague 4** : les tables du crm gardent des clés vers `customers`, `users` et
  `teams`. Tant qu'elles existent, supprimer une fiche, un utilisateur ou une équipe concernés échoue (violation de
  clé étrangère), et plus aucun écran ne peut retirer ces lignes. Mesure : requête 11.
- **Le modèle de courriel « Devis envoyé » (`QUOTE_SENT`) reste visible et modifiable** dans `/intra/mail/templates`
  sans rien qui l'envoie, jusqu'à la vague 4.

## Corrections et précisions apportées à la carte

1. `crm` ne contient pas seulement des prospects et un pipeline. Il contient aussi les **devis** (`Quote`, `QuoteLine`,
   `/intra/quotes`, impression, conversion d'un devis en commande). C'est une fonction visible qui disparaît. Ses
   dépendances vers `order`, `product` et `vatrate` (vague 3) sont sortantes et ne bloquent rien.
2. Le routage n'est appelé qu'à la **création** d'un ticket depuis un courriel, et pour les trois fournisseurs (IMAP,
   Google, Microsoft), par `resolveOrCreateRequest`. Les réponses rattachées à un ticket existant n'étaient pas routées.
   Aucune création manuelle (`TicketController`, formulaire public) n'appelait le routage.
3. `/intra/tickets/routing` ne renvoie pas 404 après la suppression, mais 400 : la route tombe sur
   `TicketController.detail(@PathVariable Long id)`.
4. Hors de son paquet, `ticketing` est aussi cité par le bouton de `intra/tickets/list.html` et par la javadoc de
   `CompteLicenceAdminControllerTest` et de `RequestSyncListenerTest`.
5. `crm` rend mortes trois méthodes de dépôt : `TeamRepository.findByIdWithMembers` (socle),
   `CustomerRepository.findProspects` (socle) et, côté `ticketing`, `RequestRepository.findByStatusInOrderByCreatedAtDesc`.
   `CustomerRepository.findProspectsByCommercial` était déjà sans appelant avant la vague. Les quatre sont retirées.
6. Sept champs prospect de `Customer` n'ont plus de lecteur une fois `crm` parti : ils sont retirés en tâche 4.
   `isProspect` et `prospectStatus` restent jusqu'à la vague 3 (`request.PublicRequestController`).
7. `MailTemplateType.QUOTE_SENT` n'avait déjà aucun émetteur ; il reste jusqu'à la vague 4, comme `BOOKING_*`.
8. Pour la vague 3 : `request` ne dépend plus de `ticketing`. Pour la vague 4 : ajouter à la V24 les 6 tables, les
   7 colonnes de `customers`, la ligne `mail_templates` `QUOTE_SENT` et l'enum correspondant. Adapter aussi
   `InscriptionNonVerifieeTest.liberer_compteCommercialDUneOpportunite_jamaisLibere` et revoir la liste de colonnes de
   `InscriptionSocieteService`.
