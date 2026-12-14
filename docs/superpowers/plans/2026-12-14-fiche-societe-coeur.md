# Fiche société du cœur — Plan d'implémentation

> **Pour les agents :** SOUS-COMPÉTENCE REQUISE : superpowers:subagent-driven-development (recommandé) ou superpowers:executing-plans. Les étapes utilisent des cases `- [ ]`.

**But :** une règle d'appartenance unique décide qui lit ou modifie une fiche client ; les écrans `/intra/customers` et un contrat SDK pour les plugins l'appliquent.

**Architecture :** un service `FicheAcces` (paquet `clients`) répond à « l'identité courante peut-elle lire/modifier la fiche `customers` N ? » via `societes_identites` (`fiche_type='customers'`, `fiche_id`) puis `liens_clients` et les capacités. Les contrôleurs de `customers` l'appellent avant toute action ; le contrat `AnnuaireClientsContrat` reçoit trois lectures qui l'appellent aussi. Aucune table nouvelle, aucune migration.

**Pile :** Java 25, Spring Boot 4, JPA/Hibernate, Thymeleaf, JUnit, MockMvc, Spring Modulith.

**Spec :** `docs/superpowers/specs/2026-12-14-fiche-societe-coeur-design.md` (lire aussi sa section « Décisions prises en l'absence du propriétaire »).

## Contraintes globales

- Dépôt PUBLIC : aucun secret, aucune description d'une faiblesse non corrigée dans commits, messages, commentaires, rapports versionnés. Ne jamais `git add -f` un rapport `.superpowers`.
- Messages de commit terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
- Tout ce que lit le propriétaire est en FRANÇAIS (rapports, commentaires, messages d'erreur).
- Machine 8 Go : UNE commande Maven à la fois ; ne jamais tuer de processus `java`. Lancer les tests avec le script du contrôleur : `bash C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/run-correctif.sh <Classe[,Classe]>` (~2 min).
- Échec fermé : toute cause de refus (fiche inconnue, d'un autre partenaire, sans lien, sans société active, société non partenaire, plusieurs lignes de registre) donne la MÊME réponse (404 côté écrans, `SecurityException` côté SDK), sans révéler l'existence.
- Pas de nouveaux droits fins (`DroitsService`) : la règle = rôle `ADMIN`/`USER` (inchangé dans `SecurityConfig`) + appartenance.
- Le SDK change de façon compatible seulement (ajouts) ; la version du SDK ne change pas.
- `ModularityTests` doit rester vert (pas de cycle `clients` ↔ `customers`).

## Revue ciblée (Review Focus)

1. Identifiant de contact/site d'une autre fiche glissé dans l'adresse d'une fiche autorisée → refus.
2. Recherche par fragment de nom/e-mail ne fait jamais apparaître une fiche hors périmètre.
3. Société active absente, ou sans capacité PARTENAIRE → refus, jamais repli sur « tout voir ».
4. Fiche sans ligne de registre, ou avec plusieurs lignes → visible de l'`ADMIN` du serveur seulement / refus (jamais d'accès au hasard).
5. Routes sensibles (comptes de connexion) réservées à l'`ADMIN` même pour une fiche du partenaire.
6. Contrat SDK appelé hors requête web ou par un plugin sans identité → refus ; aucun champ sensible dans les enregistrements.

## Rulings du plan (à relire)

- **R1 — Création de fiche depuis l'écran** : `/intra/customers/new` crée une fiche sans société de registre (aucun SIREN/TVA demandé). Une fiche ainsi créée n'a pas de propriétaire : visible de l'`ADMIN` seul. La création de clients PAR un partenaire se fait par le chemin existant `AnnuaireClientsContrat.creerClient` (société, lien, premier manager), pas par cet écran. Cela corrige la spec (« la fiche créée est rattachée au partenaire »), car un rattachement exige un SIREN ou une TVA que l'écran ne collecte pas.
- **R2 — Rapport d'écart** des fiches sans propriétaire : non fait (YAGNI). L'`ADMIN` voit ces fiches dans la liste, c'est suffisant.

---

### Tâche 1 : service `FicheAcces` et sa matrice de tests

**Fichiers :**
- Créer : `src/main/java/com/logicielpourtous/site/features/clients/FicheAcces.java` (service, `public`, exposé hors du paquet `clients` si le module Modulith l'exige : `@NamedInterface`/`package-info`, voir l'existant)
- Modifier : `features/identite/SocieteIdentiteRepository.java` (requêtes nécessaires), `features/clients/LienClientRepository.java` si besoin
- Test : `src/test/java/com/logicielpourtous/site/features/clients/FicheAccesTest.java`

**Interfaces :**
- Produit : `public class FicheAcces` avec
  - `void exigerLecture(Long customerId)` et `void exigerModification(Long customerId)` : lèvent `AccesRefuseException` (existante) sinon ;
  - `boolean peutLire(Long customerId)` ;
  - `List<Long> fichesVisibles()` : identifiants `customers` visibles de l'identité courante (tous pour l'`ADMIN`, y compris les fiches sans propriétaire) ;
  - `boolean estAdmin()` (rôle `ADMIN` de l'identité courante).
  L'identité vient de `IdentiteContrat.courante()` (ne jamais lire d'identifiant dans la requête).
- Consomme : `IdentiteContrat`, `SocieteIdentiteRepository`, `LienClientRepository`, `CapaciteSocieteRepository`, `TypeCapacite`.

- [ ] **Étape 1 : écrire les tests qui échouent** (`FicheAccesTest`, base de test réelle, identité simulée) — nommer et vérifier au minimum : `partenaireVoitLaFicheDeSonClient`, `partenaireNeVoitPasLaFicheDUnAutrePartenaire`, `ficheSansLigneDeRegistreRefuseeAuPartenaire`, `ficheSansLienRefusee`, `ficheAvecDeuxLignesDeRegistreRefusee`, `societeSansCapacitePartenaireRefusee`, `sansSocieteActiveRefuse`, `adminVoitFicheSansProprietaire`, `adminVoitLesFichesDeSesClients`, `fichesVisiblesNeContientQueLePerimetre`, `refusIdentiquePourInconnueEtAutrePartenaire` (même exception, même message).
- [ ] **Étape 2 : lancer, constater l'échec** — Attendu : échec de compilation ou d'assertion, classe absente.
- [ ] **Étape 3 : implémenter `FicheAcces`** selon la section « Règle d'appartenance » de la spec : fiche → ligne(s) de registre (`fiche_type='customers'`) → exactement une ligne, sinon refus (sauf `ADMIN` pour « aucune ligne ») ; lien client → partenaire = société active ; capacités CLIENT sur la société cliente et PARTENAIRE sur la société active. L'`ADMIN` passe aussi par la règle pour les fiches avec propriétaire : il voit ses propres clients et les fiches sans propriétaire, rien d'autre (extension future en un seul point : méthode privée `perimetreSupplementaire`, retournant vide).
- [ ] **Étape 4 : lancer, constater le succès** — Attendu : tous les tests de `FicheAccesTest` verts.
- [ ] **Étape 5 : vérifier la modularité** — `ModularityTests` vert. Si un cycle apparaît, déplacer l'accès aux fiches dans le paquet `customers` (le service lit alors le registre par une interface déjà exposée) et le consigner dans le journal du plan.
- [ ] **Étape 6 : commit** — `git add` des fichiers de la tâche, message « feat: regle d'appartenance des fiches clients ».

### Tâche 2 : `CustomerController` appliquant la règle

**Fichiers :**
- Modifier : `features/customers/CustomerController.java`, `features/customers/CustomerRepository.java` (requête par liste d'identifiants), gabarits `intra/customers/*` si un champ change
- Test : `src/test/java/com/logicielpourtous/site/features/customers/CustomerControllerIsolationTest.java` (MockMvc)

**Interfaces :**
- Consomme : `FicheAcces` (tâche 1). Produit : aucune interface nouvelle.

- [ ] **Étape 1 : écrire les tests qui échouent** : `listeNeMontreQueLesFichesVisibles`, `rechercheNeFaitPasApparaitreUneFicheHorsPerimetre` (fragment de nom et d'e-mail d'une fiche d'un autre partenaire), `detailFicheDUnAutrePartenaire404` (même statut et même corps que `detailFicheInconnue404`), `modificationFicheDUnAutrePartenaire404`, `routesComptesRefuseesAuPartenaireNonAdmin` (création d'accès, réinitialisation de mot de passe, promotion/rétrogradation, ajout/promotion/rétrogradation d'équipe, suppression de contact), `adminAccedeAuxComptesDeSesClients`, `creationDeFicheParAdminProduitUneFicheSansProprietaire` (R1).
- [ ] **Étape 2 : lancer, constater l'échec** — Attendu : échecs d'isolation.
- [ ] **Étape 3 : implémenter** : `list` utilise `fichesVisibles()` (liste et recherche filtrées en base, jamais après chargement complet) ; `detail`, `save` et chaque route `/{id}/…` appellent `exigerLecture`/`exigerModification` AVANT toute lecture de la fiche ; les routes touchant aux comptes de connexion (create-access, revoke-access, reset-password, promote/demote, team/*, suppression de contact avec compte) exigent en plus `estAdmin()`. Faire produire un 404 uniforme par `AccesRefuseException` pour les routes web (gestion d'erreur existante `CustomErrorController` ; vérifier ce que renvoie déjà `IllegalArgumentException("Client introuvable")` et aligner pour que « inconnue » et « refusée » soient indiscernables). Les routes HTMX renvoient le même statut.
- [ ] **Étape 4 : lancer, constater le succès** — Attendu : verts, plus `CustomerController*Test` existants verts.
- [ ] **Étape 5 : commit** — « feat: les ecrans de fiches clients appliquent la regle d'appartenance ».

### Tâche 3 : `ContactController` et `SiteController`

**Fichiers :**
- Modifier : `features/customers/ContactController.java`, `features/customers/SiteController.java`
- Test : `features/customers/ContactSiteIsolationTest.java`

**Interfaces :** consomme `FicheAcces`.

- [ ] **Étape 1 : tests qui échouent** : `contactDUneAutreFicheRefuseSurFicheAutorisee` (identifiant de contact appartenant à une autre fiche dans l'adresse d'une fiche autorisée : modification, suppression, édition), `siteDUneAutreFicheRefuse`, `ficheHorsPerimetre404` pour chaque route `/intra/customers/{customerId}/contacts/**`, `/sites/**`, `/sites/{siteId}/contacts/**` (add, save, update, edit, quick-form, quick-save, delete).
- [ ] **Étape 2 : constater l'échec.**
- [ ] **Étape 3 : implémenter** : chaque route vérifie d'abord la fiche (`exigerLecture` pour GET, `exigerModification` pour POST/DELETE), puis que le contact/site demandé appartient bien à cette fiche (comparaison d'identifiants, refus identique sinon) ; les suppressions de contact avec compte de connexion suivent la règle « admin seul » de la tâche 2.
- [ ] **Étape 4 : constater le succès** (tests existants de ces contrôleurs inclus).
- [ ] **Étape 5 : commit** — « feat: contacts et sites rattaches a la regle d'appartenance ».

### Tâche 4 : contrat SDK — lectures de la fiche

**Fichiers :**
- Modifier : `src/sdk/java/com/logicielpourtous/site/sdk/AnnuaireClientsContrat.java` (ajouts compatibles), `features/clients/AnnuaireClientsContratImpl.java`
- Test : `features/clients/AnnuaireClientsFicheContratTest.java`

**Interfaces :**
- Produit (SDK, noms laissés à l'implémenteur, forme imposée) :
  - `Optional<FicheDetaillee> ficheDetaillee(Long clientSocieteId)` ; `List<ContactFiche> contacts(Long clientSocieteId)` ; `List<SiteFiche> sites(Long clientSocieteId)` ;
  - enregistrements immuables : identité (nom, contact principal, e-mail, téléphone, site web, adresse), fiscalité (siren, siret, naf, forme juridique, ville RCS, zone fiscale, TVA), contact (id, nom, e-mail, téléphone, fonction), site (id, nom, adresse). AUCUN mot de passe, jeton, identifiant de compte de connexion.
- Les trois méthodes appliquent la règle elles-mêmes (identité courante via `IdentiteContrat`) ; refus : `SecurityException`, cause non distinguable. Hors requête (aucune identité) : refus.

- [ ] **Étape 1 : tests qui échouent** : `ficheDetailleeDuClientDuPartenaire`, `refusPourClientDUnAutrePartenaire`, `refusSansIdentite`, `contactsEtSitesLimitesALaFiche`, `aucunChampSensibleDansLesEnregistrements` (inspection par réflexion des composants des records : aucun nom contenant `password`, `token`, `jeton`, `motdepasse`, `userId`), `ancienneMethodeFicheInchangee` (compatibilité).
- [ ] **Étape 2 : constater l'échec.**
- [ ] **Étape 3 : implémenter** (client société → fiche via le registre, puis `FicheAcces.exigerLecture`, puis lecture), vérifier que `PublicationContratsCoeur` publie déjà l'implémentation (sinon l'ajouter).
- [ ] **Étape 4 : constater le succès** ; vérifier aussi la compilation de l'archive SDK et `ModularityTests`.
- [ ] **Étape 5 : commit** — « feat: lectures de la fiche societe offertes aux plugins ».

### Tâche 5 : traçabilité et contrôle de fin de chantier

**Fichiers :**
- Modifier : service de journal existant (`audit` ou `JournalAccesPartenaire`, selon l'existant) ; `FicheAcces` ou les contrôleurs pour tracer
- Test : `FicheAccesJournalTest`

- [ ] **Étape 1 : test qui échoue** : `lectureEtModificationParUnPartenaireSontTracees`, `refusTrace` (sans révéler la cause dans la réponse), `adminLisantSaPropreFicheNeTracePasDeBruit` (ne pas tracer l'`ADMIN` sur une fiche sans propriétaire).
- [ ] **Étape 2 : constater l'échec.**
- [ ] **Étape 3 : implémenter** la trace au meilleur endroit (un seul point, appelé par `FicheAcces` après décision), sans jamais faire échouer un refus si le journal échoue (échec fermé du refus, comme `AccesEspaceClientService`).
- [ ] **Étape 4 : suite complète** — lancer la suite entière en un seul passage (`mvn -o -Dskip.npm=true test` via le script, une commande à la fois) ; Attendu : `BUILD SUCCESS`, 0 échec, `ModularityTests` vert.
- [ ] **Étape 5 : commit** — « feat: traçabilité des accès aux fiches clients ».
