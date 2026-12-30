# Membres de la société (plan 1/3) : modèle unifié et écran `/espace/membres`

> **Pour les exécutants :** sous-compétence requise : superpowers:subagent-driven-development (recommandée). Les étapes utilisent des cases `- [ ]`.

**Objectif :** un collaborateur = une appartenance (personne + société du registre + tenant + rôle) ; un écran unique `/espace/membres` pour le gestionnaire de la société active (liste, élever, rétrograder, retirer) ; disparition des écrans et chemins qui créent des comptes avec un mot de passe visible.

**Architecture :** `ManagersService` reste la seule porte d'écriture (verrou de société, dernier gestionnaire, rôles de type CLIENT). Un nouveau `MembresSocieteService` (module `clients`) ajoute la garde « gestionnaire de la société de la session » et la règle d'un seul rôle de société. Le contrôleur Web `/espace/membres` n'accepte jamais d'identifiant de société ; il désigne un membre par l'identifiant de son appartenance, vérifié comme appartenant à la société ET au tenant de la session.

**Pile :** Java 25, Spring Boot 4, Thymeleaf+HTMX, Flyway (aucune migration prévue), JUnit/MockMvc.

**Spec :** `docs/superpowers/specs/2026-12-29-membres-societe-et-consentement-conversion-design.md` (sections 4.1, 4.2, 5 et 8). Plans suivants (hors de celui-ci) : plan 2 invitation, plan 3 consentement à la conversion.

## Contraintes globales

- Rôles de société : `ROLE_CLIENT` (collaborateur) et `ROLE_GESTIONNAIRE` (gestionnaire) ; **un seul** par appartenance. `ROLE_GESTIONNAIRE_PRINCIPAL` n'est jamais posé ni retiré depuis l'écran ; `ROLE_GESTIONNAIRE_PARTENAIRE` est posé par le service des membres (jamais choisi) à l'élévation en gestionnaire d'une société partenaire.
- Les rôles historiques sans préfixe (`CLIENT`, `GESTIONNAIRE`) ne sont plus créés par aucun chemin.
- L'autorisation vient de la session (`IdentiteContrat.courante()` : `userId`, `societeId`, `tenantId`, `roles`), jamais d'un paramètre. Isolation entre sociétés ET entre tenants testée.
- Dernier gestionnaire : refusé (`DernierManagerException`), message clair. Retrait = suppression de l'appartenance, jamais du compte.
- Collaborateur simple : 403 sur l'écran. Aucun mot de passe affiché ni choisi. CSRF sur tous les POST. Toute valeur affichée échappée.
- Aucune migration modifiée ; la dernière est V40 (en prendre une nouvelle seulement si indispensable, ce plan n'en prévoit pas).
- Dépôt public : messages de commit et documentation sobres. Commits terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. Tests sans tenant supposé en base.

## Points de vigilance (à tester, aucune tâche ne les couvre autrement)

- Un gestionnaire de la société A ne voit, ne modifie, ne retire jamais un membre de la société B, même en forgeant l'identifiant d'appartenance.
- Une personne qui a deux appartenances dans la même société (client chez le principal, partenaire chez elle) : l'écran ne montre et ne modifie que celles du tenant de la session.
- Se retirer ou se rétrograder soi-même quand on est le dernier gestionnaire : refusé ; quand ce n'est pas le dernier : autorisé, mais la session ne doit pas conserver le rôle retiré (redirection claire).
- Deux gestionnaires qui se rétrogradent en même temps : jamais zéro gestionnaire (verrou de société).
- Un POST sans CSRF, un identifiant d'appartenance inconnu ou d'une autre société, un rôle hors liste fermée : refus uniforme sans écriture ni détail.

---

### Task 1 : une appartenance toujours rattachée à sa société, rôles unifiés

**Fichiers :** modifier `features/auth/InscriptionSocieteService.java` (`creerAppartenance`), `features/portal/PortalUserService.java` (`ensureRole`, `createExplicit`, `createForContact`, `NOMS_ROLES_PORTAIL`), les services qui créent des appartenances sans `societe_id` (chercher `new Appartenance()`) ; tests : `InscriptionSocieteServiceTest` (adapter), `AppartenanceSocieteTest` (nouveau).

**Interfaces.**
- Produit : toute appartenance créée par le cœur porte `societe_id` ; les rôles posés à l'inscription sont `ROLE_GESTIONNAIRE` (premier compte) via `ManagersService` ou `ROLE_CLIENT`, jamais `CLIENT`/`GESTIONNAIRE` sans préfixe.
- Consomme : `ManagersService.ajouterUtilisateur(Long userId, Long societeId, Set<String> rolesDemandes)`, le registre des sociétés (`societes_identites`, pont `fiche_type='customers'`/`fiche_id`).

- [ ] **Étape 1 : tests rouges** : (a) une inscription autonome réussie crée l'appartenance **avec `societe_id`** de la société du registre correspondant et le rôle `ROLE_GESTIONNAIRE` du type CLIENT ; (b) aucun rôle de nom `CLIENT` ou `GESTIONNAIRE` sans préfixe n'existe après l'inscription ; (c) `DroitsService.autorise` voit le nouveau gestionnaire (droit du modèle) ; (d) l'ancien chemin `PortalUserService.createExplicit/createForContact` n'est plus appelable depuis l'espace client (voir tâche 4) mais reste utilisable par les écrans de l'intranet : leur comportement est inchangé SAUF qu'ils ne créent plus de rôle sans préfixe (rôle `ROLE_CLIENT`/`ROLE_GESTIONNAIRE` du type CLIENT à la place).
- [ ] **Étape 2 : lancer** ces tests ; attendu : échec.
- [ ] **Étape 3 : implémenter** : `creerAppartenance(User, Long customerId)` retrouve la société du registre via la fiche et renseigne `societeId` (échec fermé : si la société est introuvable, l'inscription échoue au lieu de créer une appartenance sans société) ; `ensureRole` ne crée plus que des rôles typés (`ROLE_*`, type CLIENT) ; `NOMS_ROLES_PORTAIL` et les comparaisons de noms sont unifiées sur les noms préfixés.
- [ ] **Étape 4 : lancer** les tests de la tâche, `InscriptionSociete*`, `PortalUser*`, `RolesComptesPortailWebTest`, `ModularityTests` à part ; attendu : succès.
- [ ] **Étape 5 : commit** `refactor(clients): toute appartenance porte sa société, rôles de société unifiés`.

### Task 2 : `MembresSocieteService`

**Fichiers :** créer `features/clients/MembresSocieteService.java` ; modifier `ManagersService` seulement si indispensable (nouvelle opération de changement de rôle) ; test `MembresSocieteServiceTest`.

**Interfaces.**
- Produit : `record Membre(Long appartenanceId, Long userId, String nom, String email, String role, boolean actif, boolean moi)` ; `enum RoleMembre { COLLABORATEUR, GESTIONNAIRE }` ;
  `List<Membre> lister()` ; `void elever(Long appartenanceId)` ; `void retrograder(Long appartenanceId)` ; `void retirer(Long appartenanceId)`. Toutes lisent l'identité de la session (`IdentiteContrat.courante()`), jamais un paramètre société/tenant ; exceptions fermées : `AccesMembresRefuseException` (pas gestionnaire de la société active, société ou tenant illisible, appartenance d'une autre société ou d'un autre tenant), `DernierManagerException` (existante) pour le dernier gestionnaire.
- Consomme : `ManagersService` (verrou de société, `retirerRoleManager`, `retirerUtilisateur`, `ajouterUtilisateur`), `AppartenanceRepository`, `UserRepository`.

- [ ] **Étape 1 : tests rouges** : lister ne renvoie que les appartenances (société, tenant) de la session, avec le bon rôle ; un collaborateur simple ⇒ refus ; `elever` donne `ROLE_GESTIONNAIRE` et retire `ROLE_CLIENT` (un seul rôle) ; `retrograder` l'inverse ; rétrograder ou retirer le dernier gestionnaire ⇒ `DernierManagerException`, rien n'est écrit ; retirer supprime l'appartenance mais pas le compte (`users` inchangé) ; une appartenance d'une autre société, d'un autre tenant, ou inexistante ⇒ même refus ; un rôle de partenaire/principal présent sur l'appartenance est conservé tel quel par `elever`/`retrograder` ; deux rétrogradations concurrentes (deux threads) ne laissent jamais zéro gestionnaire.
- [ ] **Étape 2 : lancer** `MembresSocieteServiceTest` ; attendu : échec.
- [ ] **Étape 3 : implémenter** `MembresSocieteService` (transactionnel, verrou de société via `ManagersService`) ; changement de rôle = ajouter le nouveau rôle de société, retirer l'ancien, en préservant tout rôle de type PARTENAIRE.
- [ ] **Étape 4 : lancer** la classe, `ManagersServiceTest`, `DroitsServiceTest`, `ModularityTests` à part ; attendu : succès.
- [ ] **Étape 5 : commit** `feat(clients): gestion des membres d'une société par son gestionnaire`.

### Task 3 : écran `/espace/membres`

**Fichiers :** créer `features/espace/EspaceMembresController.java`, `templates/espace/membres.html` ; modifier `SecurityConfig` (CSRF et accès `/espace/membres/**` pour `GESTIONNAIRE`/`ADMIN`), `features/plateforme/AppsAdvice.java` (tuiles de l'espace) ; tests `EspaceMembresControllerTest`.

**Interfaces.**
- Produit : `GET /espace/membres` (liste) ; `POST /espace/membres/{appartenanceId}/elever`, `/retrograder`, `/retirer` (PRG avec message flash fixe, jamais la cause) ; une seule entrée de tuile « Membres » (remplace « Mes comptes » et « Mes collaborateurs ») pour `ROLE_GESTIONNAIRE`.
- Consomme : `MembresSocieteService` (tâche 2).

- [ ] **Étape 1 : tests rouges (MockMvc sur la vraie chaîne)** : gestionnaire ⇒ 200 avec la liste et les boutons ; collaborateur simple ⇒ 403 ; compte sans société active ⇒ refus ; POST sans CSRF ⇒ 403 ; identifiant d'une autre société/tenant ⇒ même réponse que l'inconnu, aucune écriture ; dernier gestionnaire ⇒ message clair, aucune écriture ; XSS (nom/adresse hostiles) échappé ; aucun mot de passe nulle part ; le gestionnaire qui se rétrograde lui-même ne garde pas la page après redirection ; tuile « Membres » visible au gestionnaire, absente du collaborateur.
- [ ] **Étape 2 : lancer** `EspaceMembresControllerTest` ; attendu : échec.
- [ ] **Étape 3 : implémenter** contrôleur, gabarit, règles de sécurité, tuile.
- [ ] **Étape 4 : lancer** la classe, `AppsAdviceTest`, `CsrfCibleCheminsTest`, `EspaceFichesIsolationTest`, `RolesComptesPortailWebTest`, `ModularityTests` à part ; attendu : succès.
- [ ] **Étape 5 : commit** `feat(espace): écran des membres de la société`.

### Task 4 : retrait des anciens écrans et chemins de l'espace

**Fichiers :** supprimer `features/espace/EspaceTeamController.java`, `templates/espace/team.html`, l'espace réservé `/espace/accounts` (`EspaceController`, `templates/espace/accounts.html`) ; modifier `EspaceCompanyController` (retirer la création de contacts/comptes avec mot de passe temporaire ; garder la fiche société et la lecture) ; nettoyer `AppsAdvice` (anciennes tuiles), `espace/nav.html` ; tests adaptés ou supprimés.

**Interfaces.** Produit : plus aucune route `/espace/team/**` ni `/espace/accounts` (404) ; plus aucun message flash contenant un mot de passe dans `features/espace`. Consomme : tâches 1 à 3.

- [ ] **Étape 1 : tests rouges** : `/espace/team` et `/espace/accounts` répondent 404 pour tout rôle ; aucun contrôleur de `features/espace` n'appelle `PortalUserService.createExplicit/createForContact` (test d'architecture ou recherche par réflexion) ; la page « Ma société » existante reste inchangée (lecture) ; le menu `espace/nav.html` ne pointe plus vers les anciennes pages.
- [ ] **Étape 2 : lancer** ; attendu : échec.
- [ ] **Étape 3 : implémenter** les suppressions et le nettoyage. Les écrans de l'intranet (`/intra/customers`) ne sont PAS touchés (hors périmètre) ; si une dépendance les relie à un code supprimé, la signaler dans le rapport sans la contourner.
- [ ] **Étape 4 : lancer** `mvn` sur les classes de l'espace, `EspaceFichesIsolationTest`, `EspaceCompanySocieteTest`, `AppsAdviceTest`, puis les ITs de plateforme et `ModularityTests` ; attendu : succès.
- [ ] **Étape 5 : commit** `refactor(espace): retrait des écrans d'équipe et de comptes fondés sur les fiches clients`.

### Task 5 : parcours de bout en bout et documentation

**Fichiers :** test `MembresSocieteBoutEnBoutTest` (cœur) ; documentation `docs/exploitation-vps.md` (courte section « Membres d'une société » : qui gère quoi, pas d'ajout avant le plan 2).

- [ ] **Étape 1 : test** : société A (deux membres, un gestionnaire, un collaborateur) et société B ; le gestionnaire de A élève le collaborateur, rétrograde l'autre, le dernier gestionnaire ne peut se retirer ; B ne voit rien de A ; le compte retiré existe toujours ; la racine (société globale + partenaire) fonctionne de la même façon avec ses deux appartenances (client/partenaire) distinguées par tenant.
- [ ] **Étape 2 : lancer** ; si le test passe dès l'écriture, le dire et le valider par mutation (retirer la vérification de société/tenant, la vérifier échouer).
- [ ] **Étape 3 : rédiger** la documentation.
- [ ] **Étape 4 : suite complète** (`groupes.sh`), `ModularityTests` ; attendu : tout vert.
- [ ] **Étape 5 : commit** `docs: membres d'une société, parcours de bout en bout`.
