# Agent de déploiement : convergence vers la version du Maître — spécification courte et plan d'implémentation

> **Pour les agents :** sous-compétence REQUISE : superpowers:subagent-driven-development (recommandé) ou
> superpowers:executing-plans, tâche par tâche. Les étapes utilisent des cases à cocher (`- [ ]`).

**But :** un serveur (VPS, NAS partenaire) ne dépend plus d'un ordre de déploiement à usage unique. Son Agent compare
régulièrement la version qui tourne chez lui à la version que le Maître exécute (« version cible »). Quand elles
diffèrent, il lance la bascule bleu-vert existante. L'ancien mécanisme (release GitHub → ordre → réveil → lecture de
l'ordre) reste en place. Il n'est plus le seul déclencheur. Une release GitHub ne sert plus qu'à annoncer une version.

**Origine :** incidents des 2026-12-09 et 2026-12-10. Un ordre lu pendant que le Maître se mettait à jour a été perdu,
et le serveur est resté sur l'ancienne version jusqu'à l'ordre suivant. La garde de la v1.35 (un Maître en retard ne
sert pas l'ordre) réduit ce risque sans le supprimer : un ordre servi puis perdu (agent arrêté, réponse coupée) n'est
jamais rejoué. La convergence supprime cette classe de problème : l'état voulu est relu à chaque cycle.

**Branche :** `agent-convergence` (part de v1.35, propre). Quatre commits, un par tâche.

---

## Spécification courte

### Côté Maître

- Nouvelle route `GET /api/licence/version-cible`, dans `DeploiementController`. Elle a la même authentification que
  `GET /api/licence/ordre-deploiement` (en-tête `X-Licence-Api-Key`, rôle `LICENCE_SECONDARY` posé par
  `LicenceApiKeyAuthFilter`, serveur `ACTIF`).
- Réponse `200`, en-tête `Cache-Control: no-store`, corps `{"version":"v1.36"}` : la valeur de `app.version`, sans
  espaces autour. Si `app.version` est vide (ancienne image, poste de développement, garde levée par `APP_VERSION=`
  vide), le corps est `{"version":null}`.
- La route ne lit ni n'écrit aucun ordre. La logique des ordres (`ordreDeploiement`, `DeploiementScheduler`) ne change
  pas.

### Côté Agent

**Déclencheurs.** Un même cycle part de deux sources, sous le même verrou :
1. `POST /reveil` (inchangé, réponse `202` immédiate) ;
2. une tâche périodique `@Scheduled`, avec un délai initial de 2 min puis un cycle toutes les 10 min (configurables).

Le verrou et la relance coalescée existants de `ReveilController` (`enCours`, `relanceDemandee`) couvrent les deux.
Il y a au plus une bascule à la fois. Un déclenchement qui arrive pendant un cycle produit exactement un cycle de plus.

**Déroulé d'un cycle** (`OrchestrateurDeploiement.traiterReveil()`) :
1. Lire le port actif dans le fichier upstream Nginx (inchangé). S'il est illisible : WARN, fin, aucun appel au Maître.
2. Lire l'ordre (`recupererOrdre()`, inchangé, consomme l'ordre côté Maître). Un échec réseau donne un WARN court,
   puis on continue.
3. Si la convergence est active, lire la version cible (`recupererVersionCible()`). Un échec réseau donne un WARN
   court, sans trace complète, et le cycle continue sans cible. Le cycle suivant réessaie.
4. **Choisir une seule version voulue** (jamais deux bascules dans un cycle) :
   - si une cible valide existe : la version voulue est la cible. Si un ordre a été lu et diffère de la cible, il est
     ignoré, avec un INFO. Avec la garde v1.35, ce cas n'arrive que pendant une transition.
   - sinon, si un ordre existe : la version voulue est l'ordre. C'est l'ancien comportement, sans lecture de la
     version en place et sans garde de 30 min.
   - sinon : rien à faire (DEBUG).
5. **Chemin « cible »** :
   - lire la version en place : conteneur `site-<port actif>`, qui doit être en marche, d'image
     `ghcr.io/<owner>/site:<tag>` (owner = `app.deploiement.docker-image-owner`). Version en place = `<tag>`.
   - Version en place illisible (conteneur absent ou arrêté, image d'un autre propriétaire, référence par empreinte,
     tag invalide, échec de `docker inspect`) : WARN, rien n'est déployé à l'aveugle. Exception : si un ordre a été
     lu dans ce cycle, il est appliqué comme avant (ancien comportement, l'ordre est explicite).
   - Version en place égale à la cible : rien (DEBUG ; un INFO une seule fois après un changement).
   - Sinon : INFO `Agent : version en place X, version cible Y`. Si la cible est en pause après échec : DEBUG, fin.
     Sinon, bascule.
6. **Bascule :** exactement la séquence actuelle (validation `VERSION_AUTORISEE`, démarrage sur le port inactif,
   contrôle de santé, bascule Nginx, arrêt de l'ancienne instance). Les cas d'échec sont le démarrage impossible, le
   contrôle de santé en échec et la bascule Nginx en échec. En cas d'échec, la version est mise en pause 30 min
   (configurable) et un WARN clair donne l'heure du prochain essai. En cas de succès, la pause est effacée. Un échec
   du chemin « ordre » met aussi la version en pause, pour que le cycle périodique suivant ne la retente pas aussitôt.

**Cas limites décidés :**
- Cible `null`, absente, ou Maître sans la route (ancien Maître : `403` ou `404`) : pas de convergence, les ordres
  seuls font foi. Un INFO l'indique une seule fois par démarrage de l'Agent.
- Cible qui ne respecte pas `VERSION_AUTORISEE` : WARN une fois par valeur, traitée comme absente.
- Maître en cours de bascule : l'ancien conteneur répond l'ancienne version, égale à celle de l'Agent, donc aucune
  action. Le nouveau conteneur répond la nouvelle version au cycle suivant.
- Cible **plus ancienne** que la version en place : l'Agent converge aussi (la règle est « différente », pas « plus
  récente »). Voir les décisions.
- Pas de clé API locale (serveur pas encore enrôlé, ou Maître lui-même, qui n'a pas de licence pour lui-même) :
  aucun appel, rien à faire (comme aujourd'hui pour l'ordre).
- La pause après échec est gardée en mémoire. Un redémarrage de l'Agent l'efface : nouvel essai immédiat, accepté.

**Interrupteur :** `app.agent.convergence.active` (par défaut `true`). À `false`, aucune tâche périodique, aucun appel
à `version-cible`, et l'Agent se comporte exactement comme aujourd'hui. Le paquet le met à `false` sur le Maître
(tâche 3) : la mise à jour manuelle (`mettre-a-jour-maitre.sh`) et le redémarrage de nuit y pilotent déjà les
conteneurs, et deux pilotes concurrents ne doivent jamais coexister.

**Journalisation :** aucune clé, aucun en-tête, aucun corps de réponse dans les messages. Pour un échec réseau, on écrit
le nom simple de l'exception et le message de la cause racine (l'URL du Maître peut y figurer ; elle ne contient aucun
secret), sans trace. Au démarrage, une ligne INFO repère (`Agent : suivi de la version du Maître actif, toutes les 10
min (premier contrôle dans 2 min)` ou `... désactivé`) sert à vérifier qu'on exécute bien le nouvel Agent.

### Propriétés ajoutées à l'Agent (valeurs par défaut dans le code, aucune configuration obligatoire)

| Propriété | Variable d'environnement | Défaut |
|---|---|---|
| `app.agent.convergence.active` | `APP_AGENT_CONVERGENCE_ACTIVE` | `true` |
| `app.agent.convergence.intervalle-ms` | `APP_AGENT_CONVERGENCE_INTERVALLEMS` | `600000` (10 min) |
| `app.agent.convergence.delai-initial-ms` | `APP_AGENT_CONVERGENCE_DELAIINITIALMS` | `120000` (2 min) |
| `app.agent.convergence.pause-apres-echec-minutes` | `APP_AGENT_CONVERGENCE_PAUSEAPRESECHECMINUTES` | `30` |

### Compatibilité pendant la transition (toutes combinaisons)

| Maître | Agent | Comportement |
|---|---|---|
| ancien (sans route) | ancien | inchangé (ordres) |
| ancien (sans route) | nouveau | `version-cible` → `403` (`denyAll`) → INFO une fois, ordres seuls |
| nouveau | ancien | route jamais appelée ; ordres comme avant |
| nouveau, `app.version` vide | nouveau | cible `null` → ordres seuls |
| nouveau, `app.version` renseignée | nouveau | convergence + ordres, une seule bascule par cycle |

---

**Pile :** Maître : Spring Boot 4 / Java 25, Spring Security (chaîne `licenceApiFilterChain`), JUnit 5 + MockMvc
(`@SpringBootTest`). Agent : projet Maven indépendant `agent/pom.xml` (Spring Boot 4.0.2, Jackson 2 classique), JUnit 5
+ Mockito, `com.sun.net.httpserver.HttpServer` pour simuler le Maître. Paquet : bash (`nas-package/tests/run_tests.sh`),
GitHub Actions.

## Contraintes globales

- Branche `agent-convergence` uniquement. **L'implémenteur ne pousse jamais** : le contrôleur pousse. La CI
  (`tests.yml`) doit être verte en fin de chantier.
- Machine de 8 Go : **une seule commande Maven à la fois**, jamais deux en parallèle (ni Maître et Agent en même temps).
  Vérifier la **sortie** (`Tests run:`, `BUILD SUCCESS`), pas le code retour.
  - Module principal : `bash C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/run.sh <Classe>`
  - Module agent (commande équivalente, `-f agent/pom.xml`, plusieurs classes séparées par des virgules) :
    ```bash
    cd /c/Users/nicolas/Desktop/springboot/site-depot-neuf && JAVA_HOME="C:\Users\nicolas\scoop\apps\temurin25-jdk\current" MAVEN_OPTS=-Xmx512m \
      ~/.m2/wrapper/dists/apache-maven-3.9.9/3477a4f1/bin/mvn -B -o -f agent/pom.xml -Dtest='<Classe1>,<Classe2>' -DfailIfNoTests=false \
      "-DargLine=-Xmx384m" test > C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/agent.log 2>&1; \
      grep -E "ERROR.*\.java|Tests run:|FAIL|BUILD|expected|but was|Caused by" C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/agent.log | head -40
    ```
    Suite complète de l'agent : même commande sans `-Dtest=… -DfailIfNoTests=false` (environ 10 classes légères).
    Si `-o` (hors ligne) échoue faute d'une dépendance en cache, relancer **une fois** sans `-o`.
  - Paquet NAS : `bash nas-package/tests/run_tests.sh nas-package/tests/<fichier>.sh` (pas de Maven).
- Dépôt **public** : aucun secret, aucune adresse réelle du réseau privé, aucune clé dans les exemples ni dans les tests
  (clés générées par `LicenceCles.generate()` ou chaînes factices).
- Messages de commit en français, préfixes `feat:`, `feat(agent):`, `feat(nas):`, `test(agent):`.
- Aucune migration Flyway, aucune table, aucun changement d'entité. `DeploiementScheduler`, `OrdreDeploiement` et la
  méthode `ordreDeploiement()` restent intacts.
- Tous les tests existants de l'agent passent **sans modification**. Mockito renvoie `Optional.empty()` pour une
  méthode `Optional` non simulée, donc `recupererVersionCible()` est vide dans les tests existants. C'est pour cela que
  la version en place n'est lue **que** sur le chemin « cible » : `verifyNoInteractions(dockerControl, …)` de
  `neFaitRienQuandAucunOrdreNEstEnAttente` reste vrai. Un test existant rouge révèle un changement de comportement :
  on corrige le code, pas le test.
- Commentaires et javadoc en français, sans accents dans le code Java (convention du module `agent`).

## Hypothèses vérifiées (lecture du code au 2026-12-10, v1.35)

| Élément | Constat | Conséquence |
|---|---|---|
| Format de `app.version` | `Dockerfile` : `ENV APP_VERSION=$APP_VERSION`, avec `build-arg APP_VERSION=${{ github.ref_name }}` (`publier-image.yml`). L'image est taguée **exactement** du même nom (`ghcr.io/<owner>/site:<tag>`). | La cible (`v1.36`) se compare telle quelle au tag de l'image en place. Aucune normalisation. |
| `licenceApiFilterChain` (`SecurityConfig` l. 141-181) | Chaque route `/api/licence/**` est listée ; `.anyRequest().denyAll()` en fin. | La nouvelle route **doit** être ajoutée à côté de `ordre-deploiement` (l. 157). Un ancien Maître répond `403` à la nouvelle route : c'est le signal de compatibilité côté Agent. |
| `DeploiementController.versionMaitre` | Champ non final, déjà lu par `ordreDeploiement()` ; les tests le modifient par `ReflectionTestUtils`. | `versionCible()` lit ce même champ. Les nouveaux tests utilisent le même procédé (`@BeforeEach` et `@AfterEach` existants). |
| Planification dans l'Agent | Aucun `@EnableScheduling` dans `agent/`. `ReveilController` reçoit l'`Executor` `applicationTaskExecutor` par `@Qualifier`. | Ajouter `@EnableScheduling` à `AgentApplication`. Un test de contexte vérifie que `applicationTaskExecutor` existe toujours une fois la planification active (tâche 2). |
| Nom et image des conteneurs | `DockerControl.nomConteneur(port)` = `site-<port>`. La première instance (`postinst`, `postinst-vps.sh`) porte le même nom et l'image `ghcr.io/${IMAGE_OWNER}/site:${IMAGE_TAG}` (`commun.sh` l. 101). `redemarrage_nuit.sh` (l. 72) lit déjà le tag par `docker inspect --format '{{.Config.Image}}' site-<port>`. | Même procédé côté Java : `docker inspect --format "{{.State.Running}} {{.Config.Image}}" site-<port>`. |
| Agent sur le Maître | `mise_a_jour.sh` (en-tête) : « le Maître n'a pas de licence pour lui-même : son Agent n'est jamais réveillé ni autorisé à lire un ordre ». Sans fichier de clé, `MaitreClient` n'appelle rien. | La convergence y est déjà inerte. L'interrupteur à `false` posé par le paquet (tâche 3) le garantit même si un fichier de clé y apparaissait un jour. |
| Durée d'une bascule | Fenêtre de santé de 600 s sur NAS/VPS (`APP_DEPLOIEMENT_FENETRESANTESECONDES=600`, `commun.sh` l. 289). Délai max d'une commande : 5 min (`ProcessBuilderCommandeExecuteur.DELAI_MAX`, couvre le `docker pull` implicite). | Un cycle peut durer plus de 10 min. La tâche périodique ne fait que demander un cycle sous le verrou, jamais en parallèle. |
| Livraison de l'Agent | `construire-spk.yml` construit `agent/target/agent-*.jar` (`-DskipTests`) puis l'embarque dans `package.tgz` → `agent/agent.jar` du `.spk`. Sur un tag `v*`, **seul `armv8`** est construit. Le livrable est un **artefact d'exécution GitHub Actions** (`site-nas-armv8`), pas une pièce jointe de release. | Le jar ne dépend pas de l'architecture : celui de l'artefact `armv8` convient au VPS (x86_64), le JRE embarqué du VPS restant en place. |
| Mise à jour d'un NAS déjà installé | `installer-nas.sh` détecte l'installation existante, réextrait `package.tgz` dans `/usr/local/site-nas` (le jar est donc remplacé), puis `postupgrade` → `ecrire_complement_agent` + `installer_service_agent` → `systemctl restart site-agent`. Si Headscale ou le Maître ne répond pas, `postupgrade` garde l'ancienne unité et **ne redémarre pas** l'Agent (message « la configuration de l'Agent n'a pas pu être rafraîchie »). | Sur NAS, le paquet suffit. Dans le cas du message ci-dessus, il faut un `systemctl restart site-agent` manuel. |
| Mise à jour du VPS | `postinst-vps.sh` n'a pas de chemin de mise à jour : il recrée Postgres et la première instance (README, « Relancer installer-nas.sh »). | **Ne pas relancer `installer-nas.sh` sur le VPS.** Il faut remplacer `/usr/local/site-nas/agent/agent.jar` à la main puis lancer `systemctl restart site-agent` (procédure de la tâche 3). |
| CI | `tests.yml` lance `mvn -B test` sur le module principal seulement : les tests de l'agent ne tournent nulle part en CI. | La tâche 3 ajoute une étape `mvn -B -f agent/pom.xml test`. |

## Review Focus

1. **Une seule bascule à la fois** : la tâche périodique et `POST /reveil` passent par la **même** méthode de
   `ReveilController` (`demanderCycle()`). Aucun second verrou, aucun `@Scheduled` qui appelle directement
   `OrchestrateurDeploiement`.
2. **Jamais à l'aveugle** : sur le chemin « cible », pas de `docker run` si la version en place est illisible. Le seul
   déploiement sans version en place lisible est celui d'un **ordre** explicite (ancien comportement).
3. **Une seule bascule par cycle** : ordre et cible égaux donnent un `demarrerVersion` ; ordre différent de la cible
   donne la cible seule.
4. **Pause après échec** : les trois points d'échec (démarrage, santé, Nginx) mettent la version en pause ; une autre
   version n'est pas bloquée ; un succès efface la pause ; l'heure de reprise utilise une `Clock` injectée (testable).
5. **Compatibilité** : ancien Maître (`403`/`404`) → ordres seuls, sans exception ni WARN répété ; tests existants de
   l'agent inchangés et verts.
6. **Journaux** : aucun secret ; INFO seulement aux changements ; WARN réseau court (pas de `log.warn(…, e)` avec trace).
7. **Maître** : la route ne touche pas aux ordres (un ordre en attente reste servi après un appel à `version-cible`),
   répond `no-store`, et n'est accessible qu'avec une clé de serveur actif.
8. **Livraison** : le README décrit des commandes exactes et sûres ; aucune instruction ne relance `postinst-vps.sh`.

## Pré-vol : fichiers partagés entre tâches (exécution séquentielle)

| Fichier | Tâches | Zones |
|---|---|---|
| `agent/.../OrchestrateurDeploiement.java` | 2 | tâche 4 : lecture seule (le test d'intégration l'utilise tel quel) |
| `agent/.../ReveilController.java` | 2 | — |
| `nas-package/README.md` | 3 | section « Mises à jour automatiques » réécrite, nouvelle section « Mettre à jour l'Agent » |
| `nas-package/spk/src/scripts/commun.sh` | 3 | `ecrire_complement_agent` seulement |
| `.github/workflows/tests.yml`, `construire-spk.yml` | 3 | ajout d'étapes, rien de retiré |

Ordre imposé : 1 → 2 → 3 → 4. Les tâches 1 et 2 sont techniquement indépendantes (un Agent face à un Maître sans la
route est un cas prévu), mais on garde l'ordre.

---

### Task 1: le Maître expose sa version cible (taille : petite, ~30 lignes de code + ~90 de test)

**Fichiers :**
- Modifier : `src/main/java/com/logicielpourtous/site/features/deploiement/DeploiementController.java`
- Modifier : `src/main/java/com/logicielpourtous/site/config/SecurityConfig.java` (une ligne après la l. 157)
- Modifier (tests) : `src/test/java/com/logicielpourtous/site/features/deploiement/DeploiementControllerTest.java`

**Interface :**
```java
public record VersionCibleReponse(String version) {}

/** Version que CE Maitre execute (app.version), pour la convergence des Agents ; null si inconnue.
 *  Ne lit ni n'ecrit aucun ordre. */
@GetMapping("/version-cible")
public ResponseEntity<VersionCibleReponse> versionCible()
```
- Même garde défensive que `ordreDeploiement()` : principal `Long` sinon `403`. Pas d'accès au dépôt : le filtre
  garantit déjà un serveur `ACTIF`. Pas de `@Transactional`.
- `versionMaitre` vide → `new VersionCibleReponse(null)`. Corps via `ResponseEntity.ok().cacheControl(CacheControl.noStore())`.
- `SecurityConfig` : `.requestMatchers(HttpMethod.GET, "/api/licence/version-cible").hasRole(LicenceApiKeyAuthFilter.ROLE)`,
  avec un commentaire d'une ligne (« convergence : l'Agent compare sa version à celle du Maître »).
- Javadoc de classe : une phrase pour la nouvelle route.

- [ ] **Étape 1 : tests rouges** dans `DeploiementControllerTest` (fixtures existantes `enrolerServeur`, `nouvelOrdre` ;
  ajouter un `versionCible(String cleApi)` à côté de `ordreDeploiement(...)`) :
  - `versionCible_versionConnue_renvoieLaVersionDuMaitre` (`versionMaitre` = `v1.36` par réflexion → `"v1.36"`)
  - `versionCible_versionVide_renvoieNull`
  - `versionCible_reponseNonMiseEnCache` (`Cache-Control` contient `no-store`)
  - `versionCible_neConsommeNiNeCreeAucunOrdre` (ordre `v1.36` en attente, `versionMaitre` = `v1.36` : appel à
    `version-cible`, puis `ordre-deploiement` sert toujours `v1.36` ; nombre d'ordres inchangé)
  - `versionCible_sansCle_estNonAutorisee` (`401`)
  - `versionCible_cleInconnue_estNonAutorisee` (`401`)
  - `versionCible_serveurNonActif_estNonAutorisee` (serveur enrôlé puis passé à un statut non `ACTIF` ; consigner le
    code réel, `401` attendu d'après `LicenceApiKeyAuthFilter`)
- [ ] **Étape 2 :** `bash …/run.sh DeploiementControllerTest` → les nouveaux tests échouent (`403` du `denyAll`).
- [ ] **Étape 3 :** implémenter la route et la ligne de `SecurityConfig`.
- [ ] **Étape 4 :** `bash …/run.sh DeploiementControllerTest` → tout vert (anciens et nouveaux).
- [ ] **Étape 5 :** `bash …/run.sh ModularityTests` → vert (aucun nouvel import entre modules).
- [ ] **Étape 6 : commit**
  `feat: le Maitre expose sa version (GET /api/licence/version-cible) pour la convergence des agents`

---

### Task 2: l'Agent converge vers la version du Maître (taille : grande, ~350 lignes de code + ~600 de test)

**Fichiers (tous sous `agent/`) :**
- Créer : `src/main/java/com/logicielpourtous/agent/ReferenceImage.java`
- Créer : `src/main/java/com/logicielpourtous/agent/GardeApresEchec.java`
- Créer : `src/main/java/com/logicielpourtous/agent/VerificationPeriodique.java`
- Modifier : `AgentApplication.java` (`@EnableScheduling` ; bean `Clock` `Clock.systemDefaultZone()`, dans
  `AgentApplication` ou une petite `AgentConfiguration`)
- Modifier : `DockerControl.java`, `MaitreClient.java`, `OrchestrateurDeploiement.java`, `ReveilController.java`
- Modifier : `src/main/resources/application.properties.example` (4 propriétés commentées, voir la spécification)
- Créer (tests) : `ReferenceImageTest`, `GardeApresEchecTest`, `ConvergenceVersionCibleTest`,
  `VerificationPeriodiqueTest`, `AgentContexteTest`
- Modifier (tests, **ajouts seulement**) : `DockerControlTest`, `MaitreClientTest`, `ReveilControllerTest`

**Interfaces :**
```java
// DockerControl : lecture seule, jamais d'exception vers l'appelant
/** Image du conteneur s'il est EN MARCHE (docker inspect --format "{{.State.Running}} {{.Config.Image}}" <nom>) ;
 *  vide si absent, arrete, code de sortie non nul, sortie inattendue ou exception de l'executeur. */
public Optional<String> imageEnMarche(String nomConteneur)

// ReferenceImage (final, methodes statiques, package-visible)
static final Pattern VERSION_AUTORISEE = ...;   // DEPLACEE depuis OrchestrateurDeploiement, meme expression
static boolean versionAutorisee(String version)
/** "ghcr.io/<owner>/site:<tag>" exactement (owner identique a la config, pas de '@', tag autorise) -> tag ; sinon vide. */
static Optional<String> tagDuSite(String image, String owner)

// GardeApresEchec (@Component)
GardeApresEchec(Clock horloge, @Value("${app.agent.convergence.pause-apres-echec-minutes:30}") long minutes)
boolean enPause(String version)          // vrai si echec de CETTE version il y a moins de <pause>
Instant reprise(String version)          // heure du prochain essai (pour le WARN), null si pas en pause
void noterEchec(String version)          // memorise (version, maintenant) ; ecrase un echec precedent
void noterSucces()                       // efface
// Etat : un seul couple (version, instant) suffit. Une autre version n'est jamais bloquee. Acces synchronized.

// MaitreClient
/** GET /api/licence/version-cible avec la cle locale. Vide si : pas de cle, {"version":null}, version vide,
 *  ou 403/404 (Maitre sans la route : INFO une seule fois par demarrage). Leve RestClientException pour un
 *  echec reseau, un 401 ou un 5xx ; IllegalStateException si le JSON est illisible. */
public Optional<String> recupererVersionCible()

// ReveilController
/** Point d'entree unique d'un cycle (reveil HTTP et verification periodique) : meme verrou enCours,
 *  meme relance coalescee. reveil() devient : demanderCycle(); return 202. */
public void demanderCycle()

// VerificationPeriodique (@Component)
VerificationPeriodique(ReveilController reveil, @Value("${app.agent.convergence.active:true}") boolean active, ...)
@Scheduled(initialDelayString = "${app.agent.convergence.delai-initial-ms:120000}",
           fixedDelayString  = "${app.agent.convergence.intervalle-ms:600000}")
void verifier()        // si active : reveil.demanderCycle() ; sinon rien
// + @EventListener(ApplicationReadyEvent) : la ligne INFO reperee (actif/desactive, intervalle, delai initial)

// OrchestrateurDeploiement
// Nouveau constructeur complet (package-visible) :
//   (..., int portBleu, int portVert, Duration fenetreSante, GardeApresEchec garde, boolean convergenceActive)
// Les constructeurs de test existants delèguent avec new GardeApresEchec(Clock.systemUTC(), 30) et true.
// Constructeur Spring : + GardeApresEchec + @Value("${app.agent.convergence.active:true}").
void traiterReveil()                                   // deroule de la specification, etapes 1 a 6
private boolean basculer(String version, int portActif) // corps actuel a partir de la validation de version ;
                                                        // false sur les 3 echecs (+ garde.noterEchec), true sinon
```

**Détails d'implémentation imposés :**
- `MaitreClient` : même `RestClient`, même en-tête `X-Licence-Api-Key`, même lecture de clé (`lireCleApiLocale`), même
  `ObjectMapper`, nouveau record privé `VersionCibleReponse(String version)`. Pour distinguer `403`/`404` : `.retrieve()`
  avec `onStatus` ou capture de `HttpClientErrorException.Forbidden/NotFound`. Le drapeau « INFO déjà émis » est un
  `AtomicBoolean`.
- `OrchestrateurDeploiement` : retenir le dernier couple journalisé (`String dernierCoupleSignale`) pour n'écrire l'INFO
  « en place X, cible Y » qu'au changement de couple ou au lancement d'une bascule. Le WARN « version en place
  illisible » suit la même règle (une fois par couple port/cible). Le WARN réseau : `log.warn("Agent : Maitre injoignable
  pour {} ({}: {}), nouvel essai au prochain cycle", quoi, e.getClass().getSimpleName(), causeRacine(e).getMessage())`,
  sans exception en dernier argument.
- La lecture de la version en place n'a lieu **que** si une cible valide existe (voir Contraintes globales).
- Aucun nouvel état sur les ports : le port actif reste lu à chaque cycle (`BasculeNginx.portActifActuel()`).
- `ReveilController.traiterReveil()` (filet `RuntimeException`) reste en place.

- [ ] **Étape 1 : tests unitaires des briques, rouges puis verts**
  - `ReferenceImageTest` : `tagDuSite_imageDuSiteDuBonProprietaire_renvoieLeTag`,
    `tagDuSite_autreProprietaire_vide`, `tagDuSite_autreDepot_vide`, `tagDuSite_referenceParEmpreinte_vide`,
    `tagDuSite_sansTag_vide`, `tagDuSite_tagInvalide_vide`, `versionAutorisee_memesCasQueLAncienneExpression`
    (`v1.2.3` oui ; `../etc/passwd v1` non ; 129 caractères non).
  - `GardeApresEchecTest` (horloge mutable : `Clock` dont l'instant est modifiable dans le test) :
    `apresUnEchec_laMemeVersionEstEnPause`, `apres30Minutes_laVersionEstDeNouveauEssayee`,
    `unEchecDeV_nebloquePasW`, `unSucces_effaceLaPause`, `reprise_donneLHeureDuProchainEssai`,
    `pauseConfigurable`.
  - `DockerControlTest` (ajouts) : `imageEnMarche_conteneurEnMarche_renvoieLImage` (sortie `true ghcr.io/owner/site:v1.35`),
    `imageEnMarche_conteneurArrete_vide`, `imageEnMarche_conteneurInexistant_vide` (code 1),
    `imageEnMarche_executeurEnErreur_vide`, `imageEnMarche_commandeExacte` (`docker inspect --format
    {{.State.Running}} {{.Config.Image}} site-18081`, en liste d'arguments).
  - Commande agent : `-Dtest='ReferenceImageTest,GardeApresEchecTest,DockerControlTest'`.
- [ ] **Étape 2 : `MaitreClient`** — ajouts dans `MaitreClientTest`. Le serveur HTTP de test gagne un contexte
  `/api/licence/version-cible` ; adapter `demarrerMaitre` par **surcharge**, sans changer la signature existante :
  `recupererVersionCible_renvoieLaVersion_etEnvoieLaCleLocale`, `recupererVersionCible_versionNulle_vide`,
  `recupererVersionCible_fichierCleAbsent_aucunAppel`, `recupererVersionCible_routeAbsente403_vide`,
  `recupererVersionCible_routeAbsente404_vide`, `recupererVersionCible_401_leve`,
  `recupererVersionCible_jsonIllisible_leve`. Commande agent : `-Dtest=MaitreClientTest`.
- [ ] **Étape 3 : verrou partagé** — `ReveilController.demanderCycle()`, `reveil()` qui délègue, puis
  `VerificationPeriodique`. Tests :
  - `ReveilControllerTest` (ajouts) : `demanderCycle_soumetLeCycleALExecutor`,
    `demanderCycle_pendantUnReveilEnCours_neLancePasDeCycleConcurrent_etCoalesce` (même patron à verrous
    `CountDownLatch` que `reveil_secondCallWhileFirstStillRunning_…`).
  - `VerificationPeriodiqueTest` : `verifier_active_demandeUnCycle`, `verifier_desactivee_neDemandeRien`.
  - `AgentContexteTest` : `@SpringBootTest(webEnvironment = NONE, properties = {"app.agent.convergence.delai-initial-ms=3600000",
    "app.maitre.url=http://localhost:1", "app.nginx.fichier-config-upstream=<fichier temporaire>"})` →
    `contexteDemarre_avecExecutorEtTachePlanifiee` : bean `applicationTaskExecutor` présent, et un
    `ScheduledTaskHolder` contient une tâche de `VerificationPeriodique`. Aucun cycle ne doit partir pendant le test
    (délai initial d'une heure).
  - Commande agent : `-Dtest='ReveilControllerTest,VerificationPeriodiqueTest,AgentContexteTest'`.
- [ ] **Étape 4 : orchestration** — `ConvergenceVersionCibleTest` (mocks comme `OrchestrateurDeploiementTest`, vraie
  `GardeApresEchec` sur horloge mutable, port actif 8080, owner `owner`) :
  - `cibleDifferente_basculeVersLaCible` (en place `v1.35`, cible `v1.36` → `demarrerVersion("ghcr.io/owner/site:v1.36", 8081)`,
    `basculerVers(8081)`, `arreterConteneur("site-8080")`)
  - `cibleIdentique_neFaitRien` (aucun `demarrerVersion`, aucun `basculerVers`)
  - `cibleAbsente_sansOrdre_neLitPasLaVersionEnPlace` (`verifyNoInteractions(dockerControl)`)
  - `cibleInvalide_estIgnoree`
  - `versionEnPlaceIllisible_neDeploiePasLaCible`
  - `versionEnPlaceIllisible_avecUnOrdre_appliqueLOrdreCommeAvant`
  - `ordreEtCibleIdentiques_uneSeuleBascule` (`times(1)` sur `demarrerVersion`)
  - `ordreDifferentDeLaCible_seuleLaCibleEstDeployee`
  - `ordreSansCible_ancienComportement_sansLectureDeLaVersionEnPlace`
  - `echecDuControleDeSante_metLaVersionEnPause30Minutes_puisReessaie` (2e cycle à +10 min : aucun `demarrerVersion` ;
    3e cycle à +31 min : `demarrerVersion` de nouveau)
  - `echecDuDemarrage_metLaVersionEnPause`, `echecDeLaBasculeNginx_metLaVersionEnPause`
  - `pauseDeV_nEmpechePasLaCibleW`
  - `succes_effaceLaPause`
  - `maitreInjoignablePourLaCible_pasDException_ordreToujoursTraite` (`recupererVersionCible` lève
    `ResourceAccessException`, `recupererOrdre` renvoie `v1.36` → bascule)
  - `maitreInjoignablePourLOrdre_laCibleEstQuandMemeLue`
  - `convergenceDesactivee_neDemandeJamaisLaCible` (`verify(maitreClient, never()).recupererVersionCible()`)
  - `cyclesIdentiquesRepetes_aucuneActionDocker` (trois cycles en place = cible : seul `imageEnMarche` est appelé)
  - Puis `OrchestrateurDeploiementTest` **inchangé** → vert.
  - Commande agent : `-Dtest='ConvergenceVersionCibleTest,OrchestrateurDeploiementTest'`.
- [ ] **Étape 5 : `application.properties.example`** : les 4 propriétés, avec un commentaire court par propriété
  (même style que les entrées existantes).
- [ ] **Étape 6 : suite complète de l'agent** (commande sans `-Dtest`) → `BUILD SUCCESS`, consigner le total de
  `Tests run:`.
- [ ] **Étape 7 : commit**
  `feat(agent): l'agent compare sa version a celle du Maitre toutes les 10 min et a chaque reveil, et bascule si elles different`

---

### Task 3: livraison du nouvel Agent, documentation et CI (taille : moyenne, ~40 lignes shell/YAML + ~150 de README)

**Fichiers :**
- Modifier : `nas-package/spk/src/scripts/commun.sh` (`ecrire_complement_agent` : sur le Maître seulement, ajouter
  `Environment=APP_AGENT_CONVERGENCE_ACTIVE=false`, avec la condition `if nas_est_maitre` et un commentaire d'une ligne)
- Modifier (tests) : `nas-package/tests/test_installateur.sh`
- Modifier : `.github/workflows/tests.yml` (étape « Tests de l'agent » : `mvn -B -f agent/pom.xml test`, avant ou
  après « Tests », sans base de données)
- Modifier : `.github/workflows/construire-spk.yml` : dans « Assembler le livrable », copier aussi le jar de l'Agent
  (`agent/target/agent-*.jar` sans `original`) en `livrable/agent.jar` et écrire **sa somme SHA-256** dans le résumé
  d'exécution, avec la procédure VPS (bloc ci-dessous). Rien d'autre ne change dans ce flux.
- Modifier : `nas-package/README.md`

- [ ] **Étape 1 : tests shell rouges** dans `test_installateur.sh` :
  - `test_installer_nas_coupe_la_convergence_de_l_agent_sur_le_maitre` (installation de bout en bout, `hostname` =
    `LogiPourtous` comme dans le test existant → `grep -q '^Environment=APP_AGENT_CONVERGENCE_ACTIVE=false$'` dans
    `10-site-nas.conf`)
  - `test_installer_nas_laisse_la_convergence_active_hors_du_maitre` (`hostname` = `client-01` → la ligne est absente)
  - `test_installer_vps_laisse_la_convergence_de_l_agent_active` (préparation `_preparer_vps` → ligne absente)
  - Commande : `bash nas-package/tests/run_tests.sh nas-package/tests/test_installateur.sh` → les 3 tests échouent
    pour la bonne raison (pour le Maître seulement ; les deux autres passent déjà, c'est attendu).
- [ ] **Étape 2 :** modifier `ecrire_complement_agent` ; relancer la commande → tout vert. Relancer aussi
  `test_agent_service.sh` → vert.
- [ ] **Étape 3 : CI** — les deux modifications YAML ci-dessus. Vérifier à l'œil l'indentation YAML et que
  `if-no-files-found: error` couvre toujours le `.spk`.
- [ ] **Étape 4 : README** — réécrire la section « Mises à jour automatiques : le Maître n'envoie ses ordres que s'il est
  à jour » en « Mises à jour automatiques : chaque serveur suit la version du Maître ». Contenu imposé :
  1. **Principe** (5 lignes) : toutes les 10 min, et à chaque réveil, l'Agent compare la version en place à celle du
     Maître et bascule si elles diffèrent. Les ordres et réveils existent toujours. La release GitHub ne déclenche plus
     rien d'indispensable : elle annonce la version.
  2. **Nouvelle procédure de mise à jour** : tag → attendre la CI (image et paquet) → mettre à jour le Maître à la main
     (`sudo bash /usr/local/site-nas/scripts/mettre-a-jour-maitre.sh vX.Y`) → les autres serveurs suivent seuls en 10
     à 20 min (cycle de 10 min, plus le démarrage de la nouvelle instance, jusqu'à 10 min de fenêtre de santé) →
     publier la release quand on veut (annonce).
  3. **Pause après échec** : 30 min par version, message du journal à rechercher (`grep "pas avant"`).
  4. **Interrupteur** : désactiver sans changer de jar (fichier `20-convergence.conf`, voir ci-dessous).
  5. **« Mettre à jour l'Agent sur un serveur déjà installé »** : les deux procédures ci-dessous, **mot pour mot**.
  6. Retirer de l'ancienne section la phrase qui fait de la release le déclencheur. Garder la garde `APP_VERSION` et
     préciser qu'avec `APP_VERSION=` vide le Maître publie une version `null` : les serveurs reviennent aux ordres seuls.

  **Procédure NAS (paquet DSM, y compris le Maître)** — à copier dans le README :
  ```text
  1. Récupérer l'artefact « site-nas-armv8 » de l'exécution « Construire le paquet NAS » du tag (onglet Actions),
     le copier sur le NAS avec installer-nas.sh.
  2. En SSH, lancer la commande affichée dans le résumé de cette exécution (elle vérifie les sommes SHA-256).
     Sur une installation existante, l'installateur suit le chemin « mise à jour » : il remplace
     /usr/local/site-nas/agent/agent.jar et les scripts, réécrit la configuration de l'Agent, puis redémarre
     le service site-agent. Il ne touche ni à Postgres ni aux conteneurs de l'application.
  3. Si la sortie contient « la configuration de l'Agent n'a pas pu être rafraîchie » : sudo systemctl restart site-agent
  4. Vérifier : sudo journalctl -u site-agent -n 50 --no-pager | grep "version du Maitre"
     → la ligne « suivi de la version du Maitre actif » (« desactive » sur le Maître, c'est voulu).
  Retour arrière : relancer installer-nas.sh avec le .spk de la version précédente (même chemin « mise à jour »).
  ```
  **Procédure VPS (Ubuntu)** — **ne jamais relancer `installer-nas.sh` sur le VPS** (il recréerait l'application) :
  ```bash
  # 1. Copier agent.jar (artefact « site-nas-armv8 » de l'exécution du tag) sur le VPS, puis contrôler sa somme
  #    avec celle affichée dans le résumé de l'exécution GitHub :
  sha256sum agent.jar
  # 2. Sauvegarde de l'Agent actuel, puis remplacement par renommage (le processus en cours garde l'ancien fichier) :
  sudo cp -p /usr/local/site-nas/agent/agent.jar /usr/local/site-nas/agent/agent.jar.precedent
  sudo install -o root -g root -m 0644 agent.jar /usr/local/site-nas/agent/agent.jar.nouveau
  sudo mv /usr/local/site-nas/agent/agent.jar.nouveau /usr/local/site-nas/agent/agent.jar
  # 3. Redémarrage (hors bascule en cours : vérifier d'abord que le journal ne montre pas une bascule commencée)
  sudo journalctl -u site-agent -n 20 --no-pager
  sudo systemctl restart site-agent
  # 4. Vérification
  sudo journalctl -u site-agent -n 50 --no-pager | grep "version du Maitre"
  # Retour arrière :
  sudo mv /usr/local/site-nas/agent/agent.jar.precedent /usr/local/site-nas/agent/agent.jar && sudo systemctl restart site-agent
  ```
  **Désactiver la convergence sans changer de jar** (NAS ou VPS) :
  ```bash
  printf '[Service]\nEnvironment=APP_AGENT_CONVERGENCE_ACTIVE=false\n' | sudo tee /etc/systemd/system/site-agent.service.d/20-convergence.conf
  sudo systemctl daemon-reload && sudo systemctl restart site-agent
  # Réactiver : sudo rm /etc/systemd/system/site-agent.service.d/20-convergence.conf, puis les deux mêmes commandes.
  ```
  (`postupgrade` ne réécrit que `10-site-nas.conf` : `20-convergence.conf` survit aux mises à jour du paquet et prime
  sur le premier, l'ordre alphabétique faisant foi.)
- [ ] **Étape 5 : commit**
  `feat(nas): livraison de l'agent qui suit la version du Maitre (convergence coupee sur le Maitre, jar et somme dans le livrable, tests de l'agent en CI)`

---

### Task 4: contrôle de fin (taille : moyenne, ~250 lignes de test, aucun code de production)

**Fichiers :**
- Créer (test) : `agent/src/test/java/com/logicielpourtous/agent/CycleCompletIntegrationTest.java`

**Montage (sans Docker réel) :** vrais `MaitreClient`, `DockerControl`, `BasculeNginx`, `ControleSante`, `GardeApresEchec`,
`OrchestrateurDeploiement` et `ReveilController` (avec `Executor` synchrone `Runnable::run`). Seul le
`CommandeExecuteur` est une doublure (classe interne `ExecuteurSimule`) : il enregistre chaque commande et répond selon
un petit état simulé (conteneur → image et état en marche ; `docker run` crée l'entrée ; `docker stop` l'arrête ;
`nginx -s reload` → code 0, ou 1 si on le demande).
- Maître simulé : `HttpServer` sur un port libre, avec deux contextes (`/api/licence/ordre-deploiement`,
  `/api/licence/version-cible`) dont les réponses se changent pendant le test ; clé factice dans un `@TempDir`.
- Ports bleu/vert : deux ports libres A et B. Un second `HttpServer` sur le port cible répond
  `{"status":"UP"}` sur `/actuator/health` quand le scénario veut une santé bonne. La fenêtre de santé est de 2 s.
- Fichier upstream dans un `@TempDir`, initialisé sur le port A.

- [ ] **Étape 1 : scénarios**
  - `convergence_deLaVersionEnPlaceALaCible` : en place `v1.35` sur A, cible `v1.36` → commandes dans l'ordre :
    `docker inspect … site-A`, `docker ps --filter publish=B -q`, `docker rm -f site-B`, `docker run … ghcr.io/owner/site:v1.36`,
    `nginx -s reload`, `docker stop site-A` ; l'upstream pointe vers B.
  - `cycleSuivant_versionsEgales_aucuneCommandeDocker` (après le précédent : seul `docker inspect site-B`).
  - `santeEnEchec_aucunReload_puisPauseAuCycleSuivant` (pas de serveur de santé : pas de `nginx -s reload`, `docker stop`
    de la nouvelle instance ; cycle suivant à +10 min sans `docker run` ; à +31 min, `docker run` de nouveau).
  - `ordreEtCibleIdentiques_unSeulDockerRun`.
  - `ancienMaitreSansRoute_ordreSeul` (`version-cible` répond `403`, ordre `v1.36` → bascule comme avant).
  - `maitreArrete_aucuneExceptionNiCommande` (Maître simulé arrêté).
- [ ] **Étape 2 :** commande agent `-Dtest=CycleCompletIntegrationTest` → vert. Puis suite complète de l'agent →
  `BUILD SUCCESS`.
- [ ] **Étape 3 :** `bash …/run.sh DeploiementControllerTest`, puis `bash …/run.sh ModularityTests` → verts (une commande
  à la fois).
- [ ] **Étape 4 :** `bash nas-package/tests/run_tests.sh nas-package/tests/test_installateur.sh` et
  `… test_agent_service.sh` → verts.
- [ ] **Étape 5 : mesure** (à consigner dans le compte rendu, pas dans le dépôt) : `git diff --stat v1.35..HEAD` ; nombre
  de tests de l'agent avant (au tag v1.35) et après ; durée du test d'intégration (ligne `Time elapsed`) ; construction
  du jar comme la CI, une fois : la commande agent avec `-DskipTests package` à la place de `test`, puis taille de
  `agent/target/agent-0.0.1-SNAPSHOT.jar`.
- [ ] **Étape 6 : commit**
  `test(agent): cycle complet de convergence avec Maitre et Docker simules`
- [ ] **Étape 7 (contrôleur, après la CI verte et le tag) — essai manuel recommandé sur le VPS**, avant de compter
  dessus :
  1. Installer le nouvel Agent sur le VPS (procédure de la tâche 3) ; vérifier la ligne repère dans le journal.
  2. Le Maître étant déjà sur la nouvelle version (mis à jour à la main), attendre au plus 2 min (délai initial) :
     le VPS doit annoncer `version en place vA, version cible vB`, puis `bascule reussie vers la version vB`.
  3. Vérifier `https://<domaine>` et `docker ps` (un seul conteneur `site-*` en marche).
  4. Rien à faire ensuite : 10 min plus tard, aucune nouvelle ligne INFO (versions égales).

---

## Risques connus

| Risque | Ce qui se passe | Conduite à tenir |
|---|---|---|
| **L'Agent s'arrête pendant une bascule** (redémarrage, coupure) | Avant la bascule Nginx : la nouvelle instance reste démarrée sur le port inactif, Nginx sert toujours l'ancienne. Au cycle suivant (2 min après le redémarrage), la version en place diffère encore de la cible : l'Agent supprime ce reste (`docker rm -f site-<port inactif>`) et recommence. Le cas se répare seul. Après la bascule mais avant l'arrêt de l'ancienne : versions égales, rien n'est refait, mais l'ancien conteneur continue de tourner (mémoire). Entre l'écriture de l'upstream et le rechargement de Nginx (fenêtre très courte) : le fichier désigne la nouvelle instance alors que Nginx sert encore l'ancienne. | Dans le 2e cas : `docker ps` puis `docker stop site-<ancien port>`. Dans le 3e : `sudo nginx -s reload` (VPS : `sudo systemctl reload nginx`). Ne redémarrer l'Agent qu'en dehors d'une bascule (journal). |
| **Version du Maître jamais renseignée** (`APP_VERSION` vide : image construite sans ce paramètre, ou garde levée volontairement par `APP_VERSION=` dans `app.env`) | Cible `null` : aucune convergence, les serveurs n'avancent que par les ordres (comportement d'avant), y compris leur limite connue (un ordre perdu n'est pas rejoué). | Un INFO une fois par démarrage de l'Agent le signale. Remettre `APP_VERSION` (retirer la ligne vide de `app.env`) dès que la garde n'est plus utile. |
| **Deux agents sur la même machine** (lancement manuel de `agent.jar` en plus du service, ou un ancien service resté actif) | Les deux verrous sont indépendants : deux bascules simultanées pourraient se supprimer mutuellement leurs conteneurs. Le second processus échoue normalement au démarrage, car le port 18090 est déjà pris sur la même adresse. | Ne jamais lancer `agent.jar` à la main ; vérifier `pgrep -af agent.jar` (une seule ligne) et `systemctl status site-agent`. Sur le Maître, la convergence est coupée par le paquet pour ne pas concurrencer `mettre-a-jour-maitre.sh` ni le redémarrage de nuit. |
| Cible plus ancienne que la version en place | Retour arrière automatique du serveur vers la version du Maître. Si une migration de base plus récente empêche l'ancienne version de démarrer, le contrôle de santé échoue, l'ancienne instance continue de servir, et l'Agent réessaie toutes les 30 min (un WARN à chaque fois). | Mettre le Maître à la bonne version, ou couper la convergence sur ce serveur (`20-convergence.conf`). |
| Image de la cible absente du registre | `docker run` échoue (démarrage impossible) : pause de 30 min, WARN, l'ancienne version sert. | Normalement impossible (le Maître exécute cette image). Vérifier le tag sur GHCR. |
| Mise à jour manuelle sur un serveur non-Maître (hors paquet) | L'Agent ramène le serveur à la version du Maître au cycle suivant. | Ne plus mettre à jour un VPS ou un NAS partenaire à la main : mettre à jour le Maître. |

## Procédure de mise en service (propriétaire)

1. Après fusion et CI verte : créer le tag (ex. `v1.36`) et attendre l'image et le paquet NAS.
2. Mettre à jour le Maître à la main (`mettre-a-jour-maitre.sh v1.36`), puis son paquet (`installer-nas.sh`).
3. VPS : remplacer `agent.jar` et redémarrer `site-agent` (procédure VPS du README), vérifier la ligne repère.
4. Attendre 2 à 20 min : le journal du VPS doit montrer la bascule vers `v1.36` (ou rien si déjà à jour).
5. NAS partenaires éventuels : relancer `installer-nas.sh` avec le nouveau `.spk` (chemin « mise à jour »).
6. Publier la release `v1.36` quand vous voulez : elle n'est plus nécessaire pour déclencher les serveurs.
7. Versions suivantes : tag → CI → mise à jour du Maître → les serveurs suivent seuls.
8. En cas de doute : `journalctl -u site-agent`, et l'interrupteur `20-convergence.conf` pour revenir aux ordres seuls.
