# Création des partenaires : racine, conversion depuis la fiche client, sous-partenaires — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** La société globale du Maître devient la racine des partenaires ; un partenaire autorisé fait d'un de ses clients un partenaire (avec son tenant) depuis la fiche client ; l'écran « Créer un partenaire » disparaît.

**Architecture:** Cœur : règles GLOBALE+PARTENAIRE relâchées pour la seule société globale, service d'activation de la racine, conversion généralisée au partenaire appelant (plafond du fils inclus dans celui du parent), nouveau contrat SDK `ConversionPartenaireContrat`, interrupteur `partenaires.creer` (Maître). Plugin `partenaires` 1.2.0 : bouton `client.fiche.boutons` + page de conversion, interrupteur, retrait de l'écran de création.

**Tech Stack:** Spring Boot 4, Java 25, JPA/Flyway, Thymeleaf + HTMX, JUnit 5/AssertJ/MockMvc/Mockito, Spring Modulith.

**Spec:** `docs/superpowers/specs/2026-12-28-creation-partenaires-racine-design.md` (« Décisions du concepteur » comprises).

## Global Constraints

- Textes et commentaires en français (rapports des sous-agents compris). Aucun `th:utext`/script/style/couleur en dur dans les gabarits de plugin ; écrans corrects en clair et en sombre.
- Droit `partenaires.creer` (sur la société du partenaire) : accordé par le Maître seul (interrupteur) ; jamais dans le modèle de départ des nouveaux partenaires ; jamais donné par une conversion ; vérifié par les trois couches de `DroitsService` sur la **société de session** ; un parent n'accorde que ce qu'il possède.
- Une conversion : tous les refus métier AVANT la première écriture ; une transaction ; la société reste CLIENTE de son parent ; la cible doit être cliente **directe** de la société de l'identité, ni GLOBALE ni déjà PARTENAIRE ; les droits de départ du fils sont le modèle ∩ plafond du parent ; refus identique et neutre (« Cette conversion n'a pas pu être effectuée. Vérifiez l'adresse et vos droits. ») pour inconnue / d'un autre / sans droit / adresse utilisée ; les causes ne vont qu'au journal serveur (sans texte utilisateur).
- Règles GLOBALE : une société CLIENTE ne devient jamais globale ; la globale ne devient jamais CLIENTE ; seule la globale peut cumuler GLOBALE + PARTENAIRE ; l'activation est idempotente (aucun droit ni capacité retiré) et refuse si le tenant de l'administrateur n'est pas le tenant public du Maître ou si la société a déjà un autre tenant propriétaire.
- Aucune migration ne retire un droit ; si une migration est nécessaire, prendre le premier numéro libre au moment de l'écrire (V41 non garanti).
- Une seule commande Maven à la fois (machine 8 Go) ; Maven 3.9.9 de `~/.m2/wrapper` avec le JDK temurin25 de scoop (`mvn` absent du PATH) ; scripts `run-petit.sh <Classe>` du scratchpad ; lire les journaux ; après toute modif du SDK : `mvn -q -f plugins-sdk/pom.xml install`. Postgres local : `pg_ctl start -D C:\Users\nicolas\scoop\persist\postgresql\data`. Les `*IT` ne tournent pas en CI : la logique critique doit aussi être couverte par des tests sans base.
- Les tests ne supposent JAMAIS qu'un tenant existe en base (la CI part d'une base neuve) : créer ce qui manque.
- Un agent ne commite que SES fichiers (jamais `git add -A`/`commit -a`), commits terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. Ne jamais pousser, fusionner, taguer ni déployer. Dépôt public : aucune faille non corrigée décrite.

## Review Focus

- Escalade : un partenaire qui convertit le client d'un AUTRE partenaire ; un client qui se convertit lui-même ; un utilisateur sans `partenaires.creer` ; un sous-partenaire qui obtient plus de droits que son parent (modèle ∩ plafond) ; `partenaires.creer` obtenu par conversion ; un manager client d'une société cliente-et-partenaire qui acquiert des droits partenaire.
- Racine : activation par un utilisateur qui n'est pas ADMIN Serveur ; sur un serveur non-Maître ; deux fois de suite ; avec un tenant non public ; sur une société déjà cliente ; le tenant public jamais recréé ni supprimé.
- Rupture : un partenaire ou client existant perd un droit/capacité ; la conversion demandée par une demande de partenariat (principal) fonctionne encore ; la liste ADMIN des partenaires et le modèle de droits fonctionnent ; `partenaireDefaut()` reste la société globale et le formulaire du plugin « demandes » redevient utilisable sur le Maître.
- Écran : double soumission, XSS (SIREN, raison sociale, nom, courriel), CSRF, 403/404 fixes, aucun oracle (adresse utilisée vs inconnue).

---

### Task 1: Audit et relâchement GLOBALE + PARTENAIRE pour la seule société globale

**Files:**
- Modify: `src/main/java/com/logicielpourtous/site/features/clients/{SocieteGlobaleService,PartenaireReferentService,ConversionClientEnPartenaireService,DemandePartenariatService,AttributionCapacitesClients,CreationPartenairePrincipalService}.java` (seulement les contrôles concernés, à confirmer par l'audit), `src/main/resources/db/migration/V40__droits_demandes.sql` n'est PAS modifiée (déjà appliquée ailleurs)
- Create: `docs/superpowers/plans/2026-12-28-audit-globale.md` n'est PAS à créer : la liste exhaustive va dans le rapport de la tâche
- Test: `src/test/java/com/logicielpourtous/site/features/clients/GlobalePartenaireRegleTest.java` + adaptations des tests existants concernés

**Interfaces:**
- Produces: `SocieteGlobaleService.estGlobaleEtPartenaire(Long societeId)` (vrai si la société cumule GLOBALE et PARTENAIRE) ; les services acceptent une globale+partenaire comme **référent** (`PartenaireReferentService.rattacher`), `partenaireDefaut()` sur le Maître reste la globale ; refus inchangés pour : un client qui devient globale, une globale qui devient CLIENTE (capacité CLIENT), une globale qui est elle-même rattachée comme cliente, plusieurs sociétés globales.

- [ ] **Step 1: Audit (rapport)** : `grep -rn "TypeCapacite.GLOBALE\|estEligible\|designer(" src/main/java src/test/java` ; dresser dans le rapport la LISTE EXHAUSTIVE des contrôles qui excluent GLOBALE de PARTENAIRE (fichier:ligne, ce qu'il fait, ce qu'on change ou garde) ; en particulier `PartenaireReferentService.rattacher` (aujourd'hui refuse une globale comme référent : or la racine doit pouvoir avoir des clients).
- [ ] **Step 2: Write the failing tests** `GlobalePartenaireRegleTest` : une globale+partenaire peut être référente d'un client (`rattacher`) ; `partenaireDefaut()` sur Maître = globale ; une société cliente ne peut PAS être désignée globale ; la globale ne reçoit jamais la capacité CLIENT ; deux globales refusées ; `estEligible` inchangé pour les sociétés vierges ; une société globale ne peut pas être rattachée comme cliente d'un autre ; les refus d'avant restent (mutations).
- [ ] **Step 3: Run** `run-petit.sh GlobalePartenaireRegleTest`. Expected: FAIL.
- [ ] **Step 4: Implement** les relâchements minimaux listés par l'audit (jamais plus larges que nécessaire) ; adapter les tests existants qui encodaient « globale jamais référente ».
- [ ] **Step 5: Run** la classe + `SocieteGlobale*Test`, `PartenaireReferentServiceTest`, `ConversionClientEnPartenaire*Test`, `DemandePartenariat*Test`, `AttributionCapacites*Test`, `CreationPartenairePrincipal*Test`, `ModularityTests` à part ; commit : `feat(clients): la société globale peut aussi être partenaire racine`.

---

### Task 2: Service d'activation de la racine

**Files:**
- Create: `src/main/java/com/logicielpourtous/site/features/clients/ActivationRacineService.java`
- Modify: `src/main/java/com/logicielpourtous/site/features/clients/ModeleDroitsPartenaireService.java` seulement si la validation d'un nouveau droit l'exige (`partenaires.creer`)
- Test: `src/test/java/com/logicielpourtous/site/features/clients/ActivationRacineServiceTest.java`

**Interfaces:**
- Consumes: règles de la tâche 1 ; `CreationPartenaireService`/`PremierManagerService`/`ManagersService`/`DroitsService`/`TenantRepository` (lire : comment un tenant, un manager et les droits de départ sont posés pour un partenaire ; le tenant public = le tenant de l'administrateur courant, schéma `public`).
- Produces: `ActivationRacineService.declarerEtActiver(DeclarationRacine d)` (`record DeclarationRacine(String siren, String tva, String raisonSociale)` ; crée la société au registre si absente, désigne la globale, active) et `activerRacineExistante()` ; résultat `record ResultatRacine(Issue issue, Long societeId)` avec issues fermées (`ACTIVEE`, `DEJA_ACTIVE`, `REFUSEE`) ; l'administrateur courant (identité de la session, jamais un paramètre) devient manager partenaire de la société ; capacités GLOBALE + PARTENAIRE ; `proprietaireTenantId` = tenant public ; droits de départ (modèle, dont `demandes.*`) + `partenaires.creer` au plafond et au rôle manager partenaire ; état ACTIF ; idempotent ; refuse (rien n'est écrit) : serveur non-Maître, appelant sans rôle ADMIN Serveur, tenant de l'administrateur ≠ tenant public, société avec un autre tenant propriétaire, société cliente, SIREN invalide.

- [ ] **Step 1: Write the failing tests** : déclaration sur un registre vide crée société + capacités + tenant public + manager + droits ; activation d'une globale existante (sans PARTENAIRE) complète sans retirer ; deux appels = un seul effet ; refus (non-Maître, non-ADMIN Serveur, tenant non public, autre tenant, cliente, SIREN invalide) n'écrivent rien ; `DroitsService.autorise(manager, société, "partenaires.creer")` vrai et pour un utilisateur sans rôle faux ; le modèle des NOUVEAUX partenaires ne contient pas `partenaires.creer` ; aucune création de schéma de tenant (compteur) ; aucun tenant supposé en base.
- [ ] **Step 2: Run** `run-petit.sh ActivationRacineServiceTest`. Expected: FAIL.
- [ ] **Step 3: Implement** le service (une transaction, refus avant écriture, verrou sur la société comme `convertir`) ; ne PAS créer de tenant.
- [ ] **Step 4: Run** la classe, les tests de création de partenaire et de droits, `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(clients): activation de la société globale comme racine des partenaires`.

---

### Task 3: Écran de la société globale (déclarer ou activer la racine)

**Files:**
- Modify: `src/main/java/com/logicielpourtous/site/features/licence/SocieteGlobaleAdminController.java`, `src/main/resources/templates/feature/licence/societe-globale.html`, `src/main/java/com/logicielpourtous/site/config/SecurityConfig.java` seulement si une route est ajoutée
- Test: `src/test/java/com/logicielpourtous/site/features/licence/SocieteGlobaleAdminRacineTest.java` (+ tests existants du contrôleur)

**Interfaces:**
- Consumes: `ActivationRacineService`.
- Produces: `POST /intra/licence/societe-globale/declarer` (champs `siren`, `tva`, `raisonSociale`) et `POST /intra/licence/societe-globale/activer` ; réservés ADMIN Serveur sur le Maître (garde existante) ; CSRF ; redirection PRG sur la page avec un message d'issue fixe ; le formulaire « Déclarer ma société » n'est affiché que s'il n'y a pas de société globale ; le bouton « Faire de la société globale la racine des partenaires » seulement si la globale existe sans capacité PARTENAIRE ; page claire sur l'état (société, capacités, tenant) ; aucune saisie reflétée non échappée.

- [ ] **Step 1: Write the failing tests** (MockMvc sur la vraie chaîne si c'est le modèle des tests existants du contrôleur) : accès refusé sans ADMIN Serveur et hors Maître ; CSRF requis ; déclaration valide ⇒ service appelé avec les champs et redirection ; SIREN invalide ⇒ page avec message sans création ; XSS dans raison sociale échappé ; double soumission ⇒ idempotent ; bouton visible/caché selon l'état.
- [ ] **Step 2: Run** `run-petit.sh SocieteGlobaleAdminRacineTest`. Expected: FAIL.
- [ ] **Step 3: Implement** contrôleur et gabarit.
- [ ] **Step 4: Run** la classe + les tests existants du contrôleur et de la sécurité (`SocleSecuriteWebTest`), `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(licence): déclarer ou activer la racine depuis l'écran de la société globale`.

---

### Task 4: Conversion généralisée et contrat `ConversionPartenaireContrat`

**Files:**
- Create: `src/sdk/java/com/logicielpourtous/site/sdk/ConversionPartenaireContrat.java`, `src/main/java/com/logicielpourtous/site/features/clients/ConversionPartenaireContratImpl.java`
- Modify: `src/main/java/com/logicielpourtous/site/features/clients/ConversionClientEnPartenaireService.java` (référent = partenaire appelant, plafond du fils ∩ parent), `PublicationContratsCoeur.java` (publication), `DemandePartenariatService.java` (appelle avec le principal)
- Test: `src/test/java/com/logicielpourtous/site/features/clients/ConversionClientEnPartenaireGeneraliseeTest.java`, `ConversionPartenaireContratImplTest.java`, adaptations des tests existants de conversion

**Interfaces:**
- Produces:
  - SDK : `interface ConversionPartenaireContrat { ResultatConversion convertir(long clientSocieteId, String email, String nom, String raisonSociale); record ResultatConversion(Issue issue) ; enum Issue { CONVERTI, REFUSE } }` ; javadoc : identité de la requête, aucun identifiant de partenaire en paramètre, refus neutre.
  - `ConversionClientEnPartenaireService.convertir(Long societeId, Long partenaireAppelantId, String email, String nom, String raisonSociale)` : le référent attendu est `partenaireAppelantId` (au lieu de `partenaireDefaut()`), tous les autres refus inchangés ; droits de départ = `modele ∩ plafond du parent` (jamais `partenaires.creer`) ; les droits omis sont journalisés sans texte utilisateur.
  - `ConversionPartenaireContratImpl` : lit `IdentiteContrat.courante()` ; exige `DroitsService.autorise(userId, société de session, "partenaires.creer")` ; la société de session doit avoir la capacité PARTENAIRE ; appelle le service avec la société de session comme référent ; toute exception/refus ⇒ `REFUSE` (journal détaillé serveur) ; sans identité ⇒ `REFUSE`.

- [ ] **Step 1: Write the failing tests** : un partenaire autorisé convertit SON client direct ⇒ tenant créé, PARTENAIRE ajoutée, CLIENT conservée, manager désigné, droits = modèle ∩ plafond parent ; un parent sans `demandes.*` ⇒ le fils n'a pas `demandes.*` ; `partenaires.creer` jamais donné ; client d'un AUTRE partenaire ⇒ REFUSE sans écriture ; sans droit ⇒ REFUSE ; la cible déjà partenaire/globale ⇒ REFUSE ; adresse d'un compte étranger ⇒ REFUSE (même résultat) ; sans identité ⇒ REFUSE ; la conversion du principal par demande de partenariat fonctionne encore ; la conversion est transactionnelle (une erreur n'écrit rien : simuler un échec au milieu) ; mutations : retirer le contrôle du référent, retirer l'intersection, retirer le droit.
- [ ] **Step 2: Run** `run-petit.sh ConversionClientEnPartenaireGeneraliseeTest`. Expected: FAIL.
- [ ] **Step 3: Implement** le SDK (réinstaller : `mvn -q -f plugins-sdk/pom.xml install`), le service généralisé, le contrat et sa publication.
- [ ] **Step 4: Run** les classes, tous les tests de conversion/partenariat/droits existants, `PluginClientsIT` (hôte inchangé), `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(clients): conversion d'un client en partenaire par tout partenaire autorisé`.

---

### Task 5: Interrupteur `partenaires.creer` côté cœur (Maître)

**Files:**
- Modify: `src/sdk/java/com/logicielpourtous/site/sdk/GestionPartenairesContrat.java` (méthode `autoriserCreationPartenaires` + champ de lecture), `src/main/java/com/logicielpourtous/site/features/clients/GestionPartenairesContratImpl.java`, `DroitsService.java` seulement si nécessaire
- Test: `src/test/java/com/logicielpourtous/site/features/clients/AutorisationCreationPartenairesTest.java`

**Interfaces:**
- Consumes: `DroitsService` (`ajouterAuPlafond`, `accorderAuRole`, retrait ciblé : lire si une méthode existe ; sinon en ajouter une MINIMALE qui retire un seul droit d'un plafond/rôle donné et ne touche rien d'autre).
- Produces: `GestionPartenairesContrat.autoriserCreationPartenaires(Long partenaireSocieteId, boolean autoriser)` (garde `adminDuMaitre()` existante ; `IllegalArgumentException` si la société n'est pas un partenaire ; refus si le droit n'est pas dans le plafond du parent/de la racine quand on l'accorde ; retirer ne supprime aucun partenaire créé ; idempotent) et `PartenaireResume` expose `peutCreerPartenaires` (booléen lu dans le plafond ET le réglage du rôle manager partenaire).

- [ ] **Step 1: Write the failing tests** : accorder ⇒ présent au plafond et au rôle manager (partenaire natif : `ROLE_GESTIONNAIRE` ; converti : `ROLE_GESTIONNAIRE_PARTENAIRE` : reprendre la règle de V40 : marqueurs durables, échec fermé : plafond seul si indécidable) ; retirer ⇒ absent, les autres droits intacts ; idempotence ; refus pour non-ADMIN Serveur et hors Maître ; société non partenaire ⇒ erreur ; `autorise` donne vrai/faux en conséquence ; un sous-partenaire à qui on retire le droit ne perd pas ses partenaires.
- [ ] **Step 2: Run** `run-petit.sh AutorisationCreationPartenairesTest`. Expected: FAIL.
- [ ] **Step 3: Implement** ; réinstaller le SDK.
- [ ] **Step 4: Run** la classe, `GestionPartenairesContratImplTest`, `ModularityTests` à part, `mvn -q -f plugins-partenaires/pom.xml test` (compilation avec le nouveau contrat). Expected: PASS.
- [ ] **Step 5: Commit** : `feat(clients): droit partenaires.creer accordé par le Maître`.

---

### Task 6: Plugin `partenaires` 1.2.0 : bouton, page de conversion, interrupteur, retrait de la création

**Files:**
- Modify: `plugins-partenaires/pom.xml` (version 1.2.0 ; testResources `slots`, `composants`), `plugins-partenaires/src/main/resources/plugin.properties` (version 1.2.0 + `ext.1=client.fiche.boutons|En faire un partenaire|/convertir/{id}|partenaires.creer|30`), `PartenairesPagesController.java` (retirer `GET /nouveau` et `POST /`), `liste.html` (aide + interrupteur), tests existants
- Create: `plugins-partenaires/src/main/java/.../ConversionPagesController.java`, gabarits `convertir.html`, `convertir-refuse.html` (pages 403/404 fixes), `ext-bouton.html` (le bouton rendu dans la fiche : fragment sans document complet, conforme `ConformiteContribution`)
- Delete: `plugins-partenaires/src/main/resources/templates/plugins/partenaires/partenaire-form.html`
- Test: `ConversionPagesControllerTest.java`, `GabaritsPartenairesTest.java` (adapter), `ManifestePartenairesTest.java` (1.2.0 + extension), `PartenairesPagesControllerTest.java` (adapter : plus de création), `src/test/java/com/logicielpourtous/site/features/plateforme/PluginPartenairesIT.java` + `JarPartenairesReel.java` (version 1.2.0)

**Interfaces:**
- Consumes: `ConversionPartenaireContrat` (tâche 4), `GestionPartenairesContrat.autoriserCreationPartenaires` et `PartenaireResume.peutCreerPartenaires` (tâche 5), `IdentiteContrat`, `AnnuaireClientsContrat.fiche`, `RequetesDemandes`-équivalent (copier la validation d'identifiant et la règle htmx du plugin demandes dans une petite classe du plugin).
- Produces: `GET /p/partenaires/convertir/{id}` (page : rappel de la société en lecture seule, nom + courriel du contact désigné, raison sociale préremplie ; id validé `^[0-9]{1,15}$`, pas de `;`), `POST /p/partenaires/convertir/{id}` (contrat ; succès ⇒ redirection vers la fiche du client avec un message ; refus ⇒ message neutre fixe, jamais la cause) ; `GET` du bouton (fragment `client.fiche.boutons`, seulement requêtes HTMX ordinaires, 404 sinon ; 404 si la société de session n'est pas le parent direct ou la cible est déjà partenaire) ; interrupteur `POST /p/partenaires/{id}/creation` (admin Maître) dans la liste ; la liste n'a plus « Créer un partenaire » : texte d'aide ; 503 du contrat ⇒ message neutre.

- [ ] **Step 1: Write the failing tests** : manifeste (version 1.2.0, l'extension `client.fiche.boutons` reconnue par `Emplacements.typeDe`) ; la route de création n'existe plus (404) ; page de conversion : 403 sans identité/droit, 404 identique pour client inconnu/d'un autre/mal formé/`;` ; POST appelle le contrat avec les champs (jamais un identifiant de partenaire) ; contrat REFUSE ⇒ message neutre unique ; XSS (nom, courriel, raison sociale) échappé ; CSRF dans le formulaire ; fragment du bouton conforme (`ConformiteContribution`), absent hors requête HTMX ; interrupteur : appelle le contrat, réservé au Maître ; la liste affiche l'aide ; mutations (retirer le contrôle d'id, appeler le contrat avec un partenaire du formulaire, rendre la saisie brute).
- [ ] **Step 2: Run** `mvn -q -f plugins-partenaires/pom.xml test`. Expected: FAIL.
- [ ] **Step 3: Implement** le plugin ; reconstruire le jar (`mvn -q -f plugins-partenaires/pom.xml package`) et adapter `JarPartenairesReel`/`PluginPartenairesIT` à la version 1.2.0.
- [ ] **Step 4: Run** `mvn -q -f plugins-partenaires/pom.xml test`, `package`, `run-petit.sh PluginPartenairesIT`, `mvn -q -f plugins-clients/pom.xml test`, `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `feat(partenaires): conversion depuis la fiche client, interrupteur, retrait de la création isolée (plugin 1.2.0)`.

---

### Task 7: Documentation et test de bout en bout

**Files:**
- Modify: `docs/plateforme-plugins-local.md` (contrat `ConversionPartenaireContrat`, droit `partenaires.creer`, ordre de déploiement : cœur puis plugin), `plugins-partenaires/README.md` (si absent, le créer court), un guide d'exploitation court `docs/exploitation-vps.md` (section « Déclarer la racine » : écran, ce que l'activation fait, pré-requis : être administrateur sur le tenant public)
- Test: `src/test/java/com/logicielpourtous/site/features/clients/ParcoursPartenairesBoutEnBoutTest.java` (cœur, sans plugin : activation → client → conversion → sous-client → sous-conversion) 

**Interfaces:**
- Consumes: tout ce qui précède.

- [ ] **Step 1: Write the failing test** : parcours complet sur le cœur : racine déclarée ⇒ client créé pour la racine ⇒ conversion par la racine ⇒ le nouveau partenaire (sans `partenaires.creer`) ne peut PAS convertir ⇒ l'interrupteur du Maître lui accorde le droit ⇒ il convertit son client ⇒ sous-partenaire dont les droits ⊆ ceux du parent ⇒ retirer le droit ne casse rien ; un partenaire ne convertit pas le client d'un autre ; aucune capacité ni droit retiré au long du parcours ; formulaire public « demandes » : `PartenairePrincipalContrat.societeId()` renvoie la racine (capacité PARTENAIRE) ; aucun tenant supposé en base.
- [ ] **Step 2: Run** `run-petit.sh ParcoursPartenairesBoutEnBoutTest`. Expected: FAIL ou PASS ; si PASS dès l'écriture : le dire et valider par mutation.
- [ ] **Step 3: Implement** ce qui manque et rédiger la documentation (procédure de déploiement : cœur v1.48 d'abord, puis jar du plugin `partenaires` 1.2.0 signé ; première activation de la racine ; accorder `partenaires.creer` ; rappel : l'ancien écran « Créer un partenaire » disparaît avec le plugin 1.2.0).
- [ ] **Step 4: Run** le parcours, `PluginPartenairesIT`, `ModularityTests` à part. Expected: PASS.
- [ ] **Step 5: Commit** : `docs: création des partenaires depuis la fiche client, parcours de bout en bout`.
