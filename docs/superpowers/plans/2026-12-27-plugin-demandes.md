# Plugin « demandes » Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Livrer le plugin `demandes` 1.0.0 (demandes, discussion publique/privée, pages partenaire et client, formulaire web public, contributions à la fiche client et à l'accueil, contrat `DemandesContrat`) avec ses droits livrés par une migration du cœur.

**Architecture:** Module Maven autonome `plugins-demandes` (modèle de `plugins-notes`, premier plugin à persistance : schéma `plugin_demandes`, JPA + Flyway montés par `DemarreurContexte`). Le cœur ajoute deux choses : le contrat `PartenairePrincipalContrat` et une migration de droits. Les écrans suivent le socle ; les routes `/p/demandes/**` re-contrôlent droit et rattachement ; le formulaire web est un contrôleur `@WidgetPublic` (`/pub/demandes/**`).

**Tech Stack:** Spring Boot 4, Java 25, Spring Data JPA/Hibernate (fournis par le cœur, scope `provided`), Flyway, Thymeleaf + HTMX, JUnit 5/AssertJ/MockMvc/Mockito.

**Spec:** `docs/superpowers/specs/2026-12-27-plugin-demandes-design.md` (« Décisions du concepteur » et droits livrés avec le plugin compris).

## Global Constraints

- Textes et commentaires en français (rapports des sous-agents compris). Aucun `th:utext`, aucun `<script>`/`<style>`/couleur en dur dans les gabarits du plugin ; nouveaux écrans corrects en clair ET en sombre.
- Valeurs : `type` ∈ ASSISTANCE, DEVIS, INTERVENTION, COMMANDE, AUTRE ; `canal` ∈ TELEPHONE, SITE_WEB, ESPACE_CLIENT, COURRIEL ; `statut` ∈ NOUVELLE, EN_COURS, TERMINEE, ANNULEE ; `priorite` ∈ BASSE, NORMALE, HAUTE, URGENTE ; `visibilite` ∈ PUBLIC, PRIVE. Longueurs : titre ≤ 200, description ≤ 10 000, message ≤ 5 000, ≤ 500 messages par demande. Référence `D-AAAA-NNNNNN` unique.
- Droits : `demandes.lire`, `demandes.creer`, `demandes.traiter` (sur la société du partenaire) ; `demandes.client` (sur la société cliente). Toute route : droit PUIS rattachement avant toute lecture/écriture ; périmètre lu dans `IdentiteContrat.courante()` (jamais dans la requête) ; 404 identique pour « inconnue » et « d'un autre ».
- Un message `PRIVE` n'est jamais renvoyé à une route client (requête et vue distinctes, pas de masquage). Une demande n'est jamais supprimée (aucune route, aucune requête de suppression) ; annuler = statut `ANNULEE`. Réponse d'un client : refusée si `ANNULEE`, remet `TERMINEE` en `EN_COURS`. « En cours » = NOUVELLE + EN_COURS. Chaque changement de statut/rattachement ajoute un message système privé.
- `DemandesContrat` ne reçoit AUCUN identifiant d'utilisateur : le fournisseur lit l'identité de la requête. `PartenairePrincipalContrat.societeId()` : `Optional`, toute exception ⇒ vide, partenaire `BLOQUE` ⇒ vide.
- Formulaire public : `pub.1=formulaire|Formulaire de demande|/formulaire|/envoyer` ; gabarit conforme (`widget-public :: champs`, `hx-post` sur `urlEnvoiPublic`, jamais `th:action`) ; réponse 200 avec message dans le fragment ; demande au nom du partenaire principal, canal SITE_WEB, sans client ; aucun courriel envoyé.
- Migration de droits du cœur : `V40__droits_demandes.sql`, idempotente (`ON CONFLICT DO NOTHING`), AUCUNE suppression ni retrait de droit existant, testée sur base neuve (CI) et peuplée.
- Une seule commande Maven à la fois (machine 8 Go) ; Maven 3.9.9 de `~/.m2/wrapper` avec le JDK temurin25 de scoop (`mvn` absent du PATH) ; scripts `run-petit.sh <Classe>` du scratchpad ; lire les journaux ; après toute modif du SDK : `mvn -q -f plugins-sdk/pom.xml install`. Postgres local : `pg_ctl start -D C:\Users\nicolas\scoop\persist\postgresql\data`. Les `*IT` ne tournent pas en CI : la logique critique doit aussi être couverte par des tests sans base.
- Les tests ne supposent JAMAIS qu'un tenant existe en base (la CI part d'une base neuve).
- Un agent ne commite que SES fichiers (jamais `git add -A` ni `commit -a`), commits terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. Ne jamais pousser, fusionner, taguer ni déployer. Dépôt public : aucune faille non corrigée décrite.

## Review Focus

- Isolation : un partenaire A ne voit/modifie jamais une demande du partenaire B (liste, détail, messages, actions, widget d'accueil, onglet, bandeau, contrat) ; un client ne voit jamais la demande d'un autre client ni un message privé ; un identifiant numérique forgé donne le même 404.
- Un message privé n'apparaît dans AUCUNE réponse destinée au client (détail, liste, fragment, contrat), même si le message public est renvoyé au partenaire.
- Migration de droits : rejouable, ne retire rien, n'accorde `demandes.client` qu'à des sociétés clientes (jamais à un partenaire par erreur), ne casse pas un partenaire sans manager.
- Formulaire public : visiteur hostile (titre/message avec balises, longueurs limites, courriel invalide, valeur de type hors liste), partenaire principal absent/bloqué : aucune demande créée, message « service indisponible », aucune donnée existante divulguée.
- Premier plugin à persistance : démarrage/arrêt/mise à jour à chaud du plugin (fuite de chargeur de classes, contexte JPA fermé), migration au premier chargement réel, `hbm2ddl=validate` cohérent avec le schéma Flyway.
- Concurrence : deux créations simultanées ne produisent jamais la même référence ; deux changements de statut simultanés restent cohérents.

---

### Task 1: SDK et cœur — `PartenairePrincipalContrat`, `DemandesContrat`, emplacements `demande.fiche.*`

**Files:**
- Create: `src/sdk/java/com/logicielpourtous/site/sdk/PartenairePrincipalContrat.java`, `src/sdk/java/com/logicielpourtous/site/sdk/DemandesContrat.java`
- Modify: `src/sdk/java/com/logicielpourtous/site/sdk/Emplacements.java` (constantes `DEMANDE_FICHE_BANDEAU`, `DEMANDE_FICHE_ONGLETS`, `DEMANDE_FICHE_BOUTONS` + `CONNUS`), `src/main/java/com/logicielpourtous/site/features/clients/PublicationContratsCoeur.java` (publication), un fournisseur cœur dans `features/clients/` (à côté de `PartenaireReferentService`)
- Test: `src/test/java/com/logicielpourtous/site/sdk/EmplacementsSdkTest.java` (cas ajoutés), `src/test/java/com/logicielpourtous/site/features/clients/PartenairePrincipalContratImplTest.java`

**Interfaces:**
- Produces:
  - `interface PartenairePrincipalContrat { Optional<Long> societeId(); }` ; implémentation cœur : appelle `PartenaireReferentService.partenaireDefaut()`, toute exception ⇒ `Optional.empty()`, partenaire `BLOQUE` (`partenaires_etat`) ⇒ vide.
  - `interface DemandesContrat { ResultatCreation creerDemande(CreationDemande d); List<DemandeResume> demandesDuClient(long clientSocieteId, int limite); int compterEnCours(long clientSocieteId); }` avec `record CreationDemande(long clientSocieteId, String type, String titre, String description, String canal)`, `record ResultatCreation(long id, String reference)`, `record DemandeResume(long id, String reference, String titre, String type, String statut, java.time.Instant creeLe)` ; javadoc : l'identité vient de la requête, le fournisseur revérifie droit et rattachement ; `IllegalArgumentException` si invalide, `SecurityException` si refus ; `limite` bornée à 50.
  - Constantes d'emplacements `demande.fiche.bandeau|onglets|boutons` reconnues par `typeDe` et listées dans `CONNUS`.

- [ ] **Step 1: Write the failing tests** : `typeDe("demande.fiche.bandeau")` = BANDEAU (idem onglets, boutons) ; `CONNUS` contient les 7 constantes ; `PartenairePrincipalContratImplTest` : partenaire par défaut valide ⇒ présent ; exception ⇒ vide ; `BLOQUE` ⇒ vide ; `LIMITE` ⇒ présent ; aucun partenaire ⇒ vide.
- [ ] **Step 2: Run to see them fail** : `run-petit.sh EmplacementsSdkTest`, `run-petit.sh PartenairePrincipalContratImplTest`. Expected: FAIL (compilation).
- [ ] **Step 3: Implement** les interfaces du SDK, les constantes, le fournisseur cœur (conditionné par `app.plateforme.actif` comme `PublicationContratsCoeur`) et sa publication ; réinstaller le SDK.
- [ ] **Step 4: Run** les deux classes, `ManifestePluginTest`, `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(sdk): contrats PartenairePrincipal et Demandes, emplacements de la page demande`.

---

### Task 2: Migration de droits `V40` et droit par défaut des nouveaux clients

**Files:**
- Create: `src/main/resources/db/migration/V40__droits_demandes.sql`
- Modify: le code du cœur qui fixe les droits d'un client créé (à trouver : `AnnuaireClientsContrat.creerClient`, `CreationClient`, `CreationPartenaireService`/`ModeleDroitsPartenaireService`, inscription : `grep -rn "fixerPlafond\|accorderAuRole\|ajouterAuPlafond" src/main/java`)
- Test: `src/test/java/com/logicielpourtous/site/features/clients/MigrationV40DroitsDemandesTest.java` (+ test du droit par défaut d'un client créé)

**Interfaces:**
- Consumes: tables `modele_droits_partenaire`, `plafonds_client`, `reglages_manager` (lis `DroitsService` et V14/V17 pour les colonnes exactes et la règle « le droit doit être dans le plafond »).
- Produces: après migration : `demandes.lire`, `demandes.creer`, `demandes.traiter` dans `modele_droits_partenaire` ; chaque partenaire existant a ces trois droits dans son plafond ET dans le réglage de son rôle manager (comme le modèle de départ) ; chaque société cliente existante (capacité CLIENT, non partenaire) a `demandes.client` dans son plafond et dans le réglage de son rôle manager ; un client CRÉÉ ensuite reçoit `demandes.client` par défaut (par le même mécanisme que les droits de départ des clients si un tel mécanisme existe, sinon un modèle `modele_droits_client` minimal) ; la migration ne retire ni ne modifie aucune ligne existante.

- [ ] **Step 1: Write the failing tests** (base de test avec sociétés construites dans le test, aucun tenant supposé) : partenaire existant avec manager ⇒ reçoit les 3 droits (plafond + rôle) ; partenaire sans manager ⇒ plafond seulement, aucune erreur ; client existant ⇒ `demandes.client` ; un partenaire ne reçoit PAS `demandes.client` ; rejouer le script deux fois ⇒ aucun doublon, aucune erreur ; une ligne de droit préexistante (autre droit, ou droit retiré volontairement ailleurs) n'est pas modifiée ; un client créé après coup a `demandes.client` ; le modèle des nouveaux partenaires contient les 3 droits.
- [ ] **Step 2: Run** `run-petit.sh MigrationV40DroitsDemandesTest`. Expected: FAIL.
- [ ] **Step 3: Implement** la migration (instructions `INSERT … SELECT … ON CONFLICT DO NOTHING`, aucune suppression) et le droit par défaut des clients créés ; documenter en commentaire SQL ce que la migration fait et ne fait pas.
- [ ] **Step 4: Run** la classe, les tests de droits et de création de partenaire/client existants (`grep -rl "DroitsService\|CreationPartenaire\|creerClient" src/test`), `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(droits): droits demandes.* livrés par migration, droit client par défaut`.

---

### Task 3: Squelette du plugin et persistance (premier plugin à base de données)

**Files:**
- Create: `plugins-demandes/pom.xml` (modèle : `plugins-notes/pom.xml` + dépendances `provided` spring-data-jpa, jakarta.persistence, hibernate ; mêmes `testResources` vers les vrais fragments du socle, y compris `widget-public.html`), `plugins-demandes/README.md`, `plugins-demandes/src/main/resources/plugin.properties` (manifeste complet : `nom=demandes`, `version=1.0.0`, `mise-a-jour=chaud`, `paquet`, `configuration`, `entree.1=PARTENAIRE|Demandes|inbox|/liste|demandes.lire`, `entree.2=CLIENT|Mes demandes|inbox|/mes-demandes|demandes.client`, `ext.1=client.fiche.bandeau|Demandes|/bandeau/{id}|demandes.lire|20`, `ext.2=client.fiche.onglets|Demandes|/onglet/{id}|demandes.lire|20`, `ext.3=accueil.widgets|Demandes à traiter|/widget|demandes.lire|20`, `pub.1=formulaire|Formulaire de demande|/formulaire|/envoyer`), `plugins-demandes/src/main/resources/db/plugin/demandes/V1__demandes.sql`, entités `Demande`, `Message`, dépôts, `DemandesConfiguration` (`@Configuration`, `@ComponentScan`, `@EnableJpaRepositories`, `@EnableTransactionManagement`, voir `JarDePluginDeTest.java` pour le modèle d'un plugin JPA)
- Test: `plugins-demandes/src/test/java/.../ManifesteDemandesTest.java`, `plugins-demandes/src/test/java/.../MigrationDemandesTest.java` (lecture statique du SQL et du modèle), `src/test/java/com/logicielpourtous/site/features/plateforme/PluginDemandesIT.java` (IT : jar réel, installation par `PluginManager`, schéma créé, dépôt fonctionnel ; modèle `PluginManagerIT`/`JarDePluginDeTest`)

**Interfaces:**
- Produces: schéma `demande` et `message` conformes à la spec (colonnes, longueurs, index par partenaire+statut, client, assigné ; séquence de référence), entités JPA cohérentes (`hbm2ddl=validate`), `DemandeRepository` (requêtes par partenaire, par client, par statut, par assigné, comptage en cours), `MessageRepository` (par demande, avec filtre de visibilité), aucune méthode de suppression exposée ; manifeste valide pour `ManifestePlugin.depuis`.

- [ ] **Step 1: Write the failing tests** : `ManifesteDemandesTest` (manifeste lu : 2 entrées PARTENAIRE/CLIENT, 3 extensions typées par `Emplacements.typeDe`, un widget public ; version 1.0.0) ; test statique de la migration (tables, contraintes CHECK des valeurs, longueurs, index, pas de clé étrangère vers le cœur) ; `PluginDemandesIT` : installe le jar réel, vérifie la table, enregistre et relit une demande et un message, vérifie qu'aucune suppression n'est exposée (réflexion sur les dépôts), arrête puis réinstalle le plugin (pas d'erreur de migration rejouée).
- [ ] **Step 2: Run** `mvn -q -f plugins-demandes/pom.xml test` (FAIL), puis plus tard l'IT.
- [ ] **Step 3: Implement** le module, la migration, les entités et les dépôts ; ajouter `plugins-demandes` au workflow CI comme `plugins-notes` (`.github/workflows/tests.yml`).
- [ ] **Step 4: Run** `mvn -q -f plugins-demandes/pom.xml test`, puis `run-petit.sh PluginDemandesIT` (Postgres local), puis `ModularityTests` à part. Expected: PASS ; relever dans le rapport tout problème de chargeur de classes ou de contexte JPA.
- [ ] **Step 5: Commit** : `feat(plugins): squelette du plugin demandes avec persistance`.

---

### Task 4: Domaine — création, statuts, discussion, références, droits

**Files:**
- Create: `plugins-demandes/src/main/java/.../DemandeService.java` (règles métier), `.../GardeAcces.java` (droit + rattachement via `IdentiteContrat`, `AnnuaireClientsContrat`), `.../ReferenceDemande.java`, `.../LimiteurCreations.java` (limiteur mémoire borné par utilisateur et par heure, horloge injectable)
- Test: `plugins-demandes/src/test/java/.../DemandeServiceTest.java`, `.../GardeAccesTest.java`, `.../LimiteurCreationsTest.java` (Mockito pour les contrats ; dépôts en mémoire de test ou doublures)

**Interfaces:**
- Consumes: `IdentiteContrat`, `AnnuaireClientsContrat` (`autorise`, `fiche`, `clientsDuPartenaire`), `PartenairePrincipalContrat`.
- Produces (côté plugin, utilisés par les tâches 5 à 8) :
  - `DemandeService.creerParPartenaire(CreationPartenaire)` (droit `demandes.creer`, client facultatif vérifié par rattachement), `creerParClient(CreationClient)` (droit `demandes.client`, partenaire = `annuaire.fiche(société du client).partenaireSocieteId()`, canal ESPACE_CLIENT), `creerDepuisWeb(CreationWeb)` (partenaire principal, canal SITE_WEB, sans client ; échec contrôlé « indisponible » si partenaire absent/bloqué), `changerStatut`, `changerPriorite`, `changerType`, `rattacherClient`, `sePrendreEnCharge`, `seLiberer`, `ajouterMessage(demandeId, visibilite, contenu)` (public autorisé au client et au partenaire ; privé seulement `demandes.traiter` ; refus si `ANNULEE` ; réponse du client sur `TERMINEE` ⇒ `EN_COURS`), `lister(filtres)` (partenaire), `listerPourClient()`, `detailPartenaire(id)`, `detailClient(id)` (sans messages privés), `compterEnCours(client)` ;
  - références `D-AAAA-NNNNNN` uniques sous concurrence (séquence base ou verrou) ;
  - exceptions : `AccesRefuse` (403), `Introuvable` (404 identique), `DonneeInvalide(message neutre)`.

- [ ] **Step 1: Write the failing tests** : droits manquants ⇒ refus sans lecture ni écriture ; demande d'un autre partenaire ⇒ `Introuvable` identique à une inconnue ; client d'un autre partenaire non rattachable ; `detailClient` ne contient aucun message privé ; un client ne peut pas écrire en privé ni changer le statut ; transitions et réouverture ; réponse client sur `TERMINEE` ⇒ `EN_COURS`, sur `ANNULEE` ⇒ refus ; messages système privés pour statut/rattachement ; bornes de longueur, 501e message refusé, type/canal hors liste refusés ; création web sans partenaire principal/bloqué ⇒ indisponible sans écriture ; limiteur : N créations/heure par utilisateur, horloge injectable, mémoire bornée ; deux créations simultanées (tâches parallèles sur un dépôt de test synchronisé) ⇒ références distinctes.
- [ ] **Step 2: Run** `mvn -q -f plugins-demandes/pom.xml test`. Expected: FAIL.
- [ ] **Step 3: Implement** le domaine, les gardes et le limiteur ; aucun appel de suppression.
- [ ] **Step 4: Run** les tests du module. Expected: PASS ; mutations mentales documentées dans le rapport pour chaque règle d'isolation.
- [ ] **Step 5: Commit** : `feat(demandes): règles métier, gardes d'accès et références`.

---

### Task 5: Pages du partenaire

**Files:**
- Create: `plugins-demandes/src/main/java/.../DemandesPartenaireController.java`, gabarits `templates/plugins/demandes/{liste,detail,nouvelle,refuse,introuvable,erreur}.html` (+ fragments de discussion)
- Test: `.../DemandesPartenaireControllerTest.java` (MockMvc autonome, contrats simulés, modèle `NotesControllerTest`), `.../GabaritsDemandesTest.java` (rendu avec le vrai moteur et les vrais fragments, `ConformiteContribution`)

**Interfaces:**
- Consumes: `DemandeService` (tâche 4).
- Produces: `GET /p/demandes/liste` (filtres `statut`, `moi`, `client`, `q`, pagination bornée), `GET /p/demandes/{id}`, `GET/POST /p/demandes/nouvelle`, `POST /p/demandes/{id}/message` (champ `visibilite`), `POST /p/demandes/{id}/statut|priorite|type|prise-en-charge|liberation|client` ; le détail appelle `slots :: bandeau/onglets/boutons` avec `demande.fiche.*` et l'id de la demande ; vues sous `socle/layout` ; formulaires HTMX/`th:action` selon le type de page ; page 403/404 fixes ; lien « Créer un client » vers `/p/clients/nouveau`.

- [ ] **Step 1: Write the failing tests** : 403 sans droit, 404 identique pour inconnue/autre partenaire/identifiant mal formé/`;`, liste filtrée par statut et « à moi » sans fuite d'autres partenaires, création valide/invalide (erreurs de champ sans valeur hostile non échappée), message privé et public selon l'onglet, refus de l'écriture privée sans `demandes.traiter`, texte hostile échappé (`<script>`), CSRF sur les POST (via la chaîne réelle si accessible, sinon test de gabarit : `th:action`/jeton), emplacements `demande.fiche.*` appelés sur le détail, conformité des gabarits.
- [ ] **Step 2: Run** `mvn -q -f plugins-demandes/pom.xml test`. Expected: FAIL.
- [ ] **Step 3: Implement** contrôleur et gabarits (réutiliser les composants du socle : tableau de liste, panneau de fiche, statuts).
- [ ] **Step 4: Run** les tests du module. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(demandes): pages du partenaire`.

---

### Task 6: Pages du client

**Files:**
- Create: `plugins-demandes/src/main/java/.../DemandesClientController.java`, gabarits `templates/plugins/demandes/{mes-demandes,mon-detail,nouvelle-client}.html`
- Test: `.../DemandesClientControllerTest.java`, extensions de `GabaritsDemandesTest`

**Interfaces:**
- Consumes: `DemandeService.creerParClient`, `listerPourClient`, `detailClient`, `ajouterMessage`.
- Produces: `GET /p/demandes/mes-demandes`, `GET /p/demandes/mes-demandes/{id}`, `GET/POST /p/demandes/mes-demandes/nouvelle`, `POST /p/demandes/mes-demandes/{id}/message` (toujours public) ; jamais de message privé ni de champ interne (assigné, priorité interne si non voulu) dans les réponses ; mêmes règles 403/404.

- [ ] **Step 1: Write the failing tests** : un client voit seulement les demandes de SA société (autre client ⇒ 404 identique) ; aucun message privé dans la page, dans la liste ni dans les fragments ; création ⇒ partenaire du client et canal ESPACE_CLIENT, jamais lus de la requête ; réponse sur `TERMINEE` ⇒ `EN_COURS` ; sur `ANNULEE` ⇒ refus neutre ; client sans lien de partenaire ⇒ refus neutre ; XSS ; conformité des gabarits.
- [ ] **Step 2: Run** `mvn -q -f plugins-demandes/pom.xml test`. Expected: FAIL.
- [ ] **Step 3: Implement** contrôleur et gabarits.
- [ ] **Step 4: Run** les tests du module. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(demandes): pages du client`.

---

### Task 7: Contributions à la fiche client et à l'accueil, fournisseur de `DemandesContrat`

**Files:**
- Create: `plugins-demandes/src/main/java/.../ContributionsController.java`, `.../DemandesContratImpl.java`, gabarits `templates/plugins/demandes/{bandeau,onglet-client,widget}.html`
- Test: `.../ContributionsControllerTest.java`, `.../DemandesContratImplTest.java`, extensions de `GabaritsDemandesTest`

**Interfaces:**
- Consumes: `DemandeService`, composants du cœur (`composants :: bandeau-element`, `carte-widget`, `etat-vide`).
- Produces: `GET /p/demandes/bandeau/{id}` (réponses seulement aux requêtes HTMX ordinaires ; `{id}` = société du client ; bandeau « Demandes en cours : N », sans lien mort), `GET /p/demandes/onglet/{id}` (liste courte + lien « Nouvelle demande » vers la création préremplie du client), `GET /p/demandes/widget` (carte « Demandes à traiter » : nouvelles et en cours non assignées ou assignées à moi) ; `DemandesContratImpl implements DemandesContrat` (identité lue de la requête, `annuaire.autorise` + rattachement, limite bornée à 50, `SecurityException`/`IllegalArgumentException`) fourni au registre par la configuration du plugin.

- [ ] **Step 1: Write the failing tests** : 403 sans droit ; 404 identique pour un client d'un autre partenaire ; non-HTMX ⇒ 404 ; compteur et listes ne comptent que le partenaire de l'identité ; widget n'affiche rien d'un autre partenaire ni de privé ; contrat : sans identité ⇒ refus, client d'un autre partenaire ⇒ refus, `limite` 1000 ⇒ 50, création par le contrat = mêmes règles que le service ; conformité des fragments (`ConformiteContribution` BANDEAU/ONGLETS/WIDGETS).
- [ ] **Step 2: Run** `mvn -q -f plugins-demandes/pom.xml test`. Expected: FAIL.
- [ ] **Step 3: Implement** les routes, gabarits et le fournisseur du contrat.
- [ ] **Step 4: Run** les tests du module ; puis `mvn -q -f plugins-clients/pom.xml test` (aucune régression de l'hôte). Expected: PASS.
- [ ] **Step 5: Commit** : `feat(demandes): contributions à la fiche client et à l'accueil, contrat DemandesContrat`.

---

### Task 8: Formulaire web public

**Files:**
- Create: `plugins-demandes/src/main/java/.../FormulairePublicController.java` (`@Controller @WidgetPublic`), gabarits `templates/plugins/demandes/{formulaire,formulaire-merci}.html`
- Test: `.../FormulairePublicControllerTest.java`, extensions de `GabaritsDemandesTest`

**Interfaces:**
- Consumes: `DemandeService.creerDepuisWeb`, fragment `widget-public :: champs`, variable `urlEnvoiPublic`.
- Produces: `GET /pub/demandes/formulaire` (fragment : nom, courriel, téléphone facultatif, type liste fermée, titre, message ; `hx-post` sur `urlEnvoiPublic`, `hx-swap="outerHTML"`), `POST /pub/demandes/envoyer` (valide : longueurs, courriel simple, type dans la liste ; succès ⇒ 200 fragment de confirmation avec la RÉFÉRENCE ; erreur de saisie ⇒ 200 formulaire réaffiché avec message (jeton neuf fourni par le cœur) ; partenaire principal absent/bloqué ⇒ 200 « service indisponible », rien créé) ; aucune donnée existante divulguée ; aucun courriel envoyé.

- [ ] **Step 1: Write the failing tests** : manifeste : `pub.1` cohérent avec les routes ; gabarit conforme à `ConformiteContribution.violationsWidgetPublic` ; envoi valide ⇒ demande créée au nom du partenaire principal, canal SITE_WEB, sans client, référence affichée ; erreurs (champ vide, 201 caractères de titre, courriel invalide, type hors liste, balises) ⇒ réaffichage sans création et sans réflexion non échappée ; partenaire absent/bloqué ⇒ indisponible ; le contrôleur est bien monté sous `/pub` et pas sous `/p` (annotation) ; un test sur la vraie chaîne si c'est praticable (modèle `WidgetsPublicsBoutEnBoutTest`).
- [ ] **Step 2: Run** `mvn -q -f plugins-demandes/pom.xml test`. Expected: FAIL.
- [ ] **Step 3: Implement** le contrôleur et les gabarits.
- [ ] **Step 4: Run** les tests du module. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(demandes): formulaire web public`.

---

### Task 9: Documentation et test de bout en bout

**Files:**
- Modify: `plugins-demandes/README.md`, `docs/plateforme-plugins-local.md` (emplacements `demande.fiche.*`, contrats `DemandesContrat` et `PartenairePrincipalContrat`)
- Test: `src/test/java/com/logicielpourtous/site/features/plateforme/PluginDemandesIT.java` (scénario complet)

**Interfaces:**
- Consumes: tout ce qui précède.

- [ ] **Step 1: Write the failing test** : scénario sur le plugin réel installé par `PluginManager` (Postgres local) : partenaire et client créés dans le test (aucun tenant supposé) → création par le partenaire → message public et privé → le client ne voit que le public → réponse du client → statut terminé/réouverture → formulaire web ⇒ demande au partenaire principal → le contrat `DemandesContrat` répond pour un client de ce partenaire et refuse pour un autre → arrêt/réinstallation du plugin sans perte ni fuite.
- [ ] **Step 2: Run** `run-petit.sh PluginDemandesIT`. Expected: FAIL (ou passe si tout est livré : dis-le et valide par mutation).
- [ ] **Step 3: Implement** ce qui manque et rédiger la documentation (droits et migration V40, canaux, statuts, discussion, formulaire web et vérifications de déploiement déjà documentées, `COURRIEL` saisi à la main, extensions futures : équipes, boîtes courriel).
- [ ] **Step 4: Run** `PluginDemandesIT`, `mvn -q -f plugins-demandes/pom.xml test`, `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `docs: plugin demandes, test de bout en bout`.
