# Administrateurs fédérés Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Le Maître tient une liste d'e-mails administrateurs par compte de licence ; chaque serveur enrôlé la relit toutes les 10 minutes et crée, promeut ou retire les comptes administrateurs correspondants (connexion par Authelia seulement).

**Architecture:** Module `licence` : table + écran + route côté Maître (`GET /api/licence/administrateurs`), client + service + tâche planifiée côté serveur enrôlé. Module `user` : implémente un contrat de `commun` (`ComptesAdministrateurs`) qui fait les opérations sur les comptes ; `licence` ne touche jamais aux entités `user`. Échec fermé partout.

**Tech Stack:** Spring Boot 4.0.2, Java 25, Flyway, JPA, Thymeleaf, JUnit 5/AssertJ/Mockito.

**Spec:** `docs/superpowers/specs/2026-11-30-administrateurs-federes-design.md`

## Global Constraints

- Migration : la prochaine version libre est **V21** (V20 = réglages du compte unique, publiée en v1.22). UNE seule migration `V21__administrateurs_federes.sql`.
- E-mails : toujours en minuscules, `trim`, au plus 254 caractères, forme `x@y` simple ; au plus 200 e-mails par liste.
- `ModularityTests` doit rester vert : `licence` ne dépend pas des classes de `user` ; le contrat vit dans `features/commun`, l'implémentation dans `features/user`.
- Maven : `~/.m2/wrapper/dists/apache-maven-3.9.9/3477a4f1/bin/mvn`, `JAVA_HOME=C:\Users\nicolas\scoop\apps\temurin25-jdk\current`, `MAVEN_OPTS=-Xmx768m`, `-B -o -Dskip.npm=true -Dtest=X -DfailIfNoTests=false test`, UNE classe par run, lire les lignes `Tests run:` et `BUILD` (le code de sortie ne prouve rien), puis `git checkout -- src/main/resources/static/app`. Ne jamais tuer `java.exe`.
- PostgreSQL local : `pg_ctl start -D C:\Users\nicolas\scoop\persist\postgresql\data` si un test d'intégration l'exige.
- Dépôt public : aucun message de commit, commentaire ou doc ne décrit une faiblesse non corrigée. Trailer des commits : `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
- Rien n'est poussé ni tagué sans demande explicite de l'utilisateur.

## Review Focus

- Liste vide valide envoyée par le Maître : doit retirer les administrateurs fédérés mais JAMAIS laisser le serveur sans administrateur actif (le compte de secours local compte).
- Maître injoignable, 401/403/5xx, JSON invalide, doublons, e-mails mal formés, liste énorme : aucun changement local (échec fermé).
- Un compte local existant qui n'a pas été créé ou promu par la synchronisation n'est JAMAIS modifié, ni retiré, ni désactivé.
- Un compte existant inactif n'est pas réactivé.
- Un serveur ne reçoit jamais la liste d'un autre compte de licence ; la case « administrateurs fédérés » décochée renvoie une liste vide.
- Le compte créé n'a aucun mot de passe utilisable : l'authentification locale (`/login`, `/login/secours`) échoue pour lui.
- Deux passages concurrents de la tâche (démarrage + planifié) ne créent pas de doublon.

---

### Task 1: Maître — table, route, filtre de sécurité

**Files:**
- Create: `src/main/resources/db/migration/V21__administrateurs_federes.sql`
- Create: `src/main/java/com/logicielpourtous/site/features/licence/AdministrateurFedere.java`, `AdministrateurFedereRepository.java`, `AdministrateursController.java`
- Modify: `features/licence/LicenceServeur.java` (champ `administrateursFederes`, boolean, défaut vrai), `config/SecurityConfig.java` (`licenceApiFilterChain` : `GET /api/licence/administrateurs` exige `LicenceApiKeyAuthFilter.ROLE`)
- Test: `src/test/java/com/logicielpourtous/site/features/licence/AdministrateursControllerTest.java`

**Interfaces:**
- Produces: `AdministrateurFedereRepository#findEmailsByCompteId(Long compteId): List<String>` ; `AdministrateurFedereRepository#existsByCompteIdAndEmail(Long, String): boolean` ; `GET /api/licence/administrateurs` → `200 {"version": long, "administrateurs": [String]}` (`Cache-Control: no-store`).

- [ ] **Step 1: Write failing tests** dans `AdministrateursControllerTest` (même patron que les autres tests de contrôleurs de `licence`, appelant authentifié par le principal posé par `LicenceApiKeyAuthFilter`) : `renvoie_les_administrateurs_du_compte_de_l_appelant_seulement` (deux comptes, deux listes distinctes), `renvoie_une_liste_vide_si_la_case_du_serveur_est_decochee`, `renvoie_403_si_le_principal_n_est_pas_un_serveur_actif`, `la_version_change_quand_la_liste_change`.
- [ ] **Step 2: Run** `-Dtest=AdministrateursControllerTest` — Expected: FAIL (classes absentes).
- [ ] **Step 3: Implement** la migration (table `administrateur_federe(id, compte_licence_id, email, ajoute_par, ajoute_a, UNIQUE(compte_licence_id, email))` ; colonne `licence_serveur.administrateurs_federes boolean NOT NULL DEFAULT true` ; tables `administrateur_federe_local(email PK, compte_cree_par_synchro boolean NOT NULL, role_ajoute_par_synchro boolean NOT NULL, ajoute_a timestamp)` pour la Task 3), l'entité, le dépôt, et le contrôleur : l'appelant est résolu depuis le principal (comme `partenaireActifAuthentifieOuNull` mais pour tout `LicenceServeur` ACTIF, jamais depuis la requête) ; `version` = nombre stable dérivé du contenu (hash 63 bits des e-mails triés) ; liste vide si `administrateursFederes` est faux.
- [ ] **Step 4: Run** les tests — Expected: PASS, `BUILD SUCCESS`. Lancer aussi `ModularityTests`.
- [ ] **Step 5: Commit** `feat(licence): route des administrateurs federes`

### Task 2: Maître — écran de la liste et case par serveur

**Files:**
- Modify: `features/licence/CompteLicenceAdminController.java` (routes `POST /intra/licence/comptes/{id}/administrateurs` ajout, `POST .../administrateurs/{adminId}/supprimer`), `features/licence/GestionServeursController.java` ou `FederationAdminController.java` (route `POST /intra/licence/serveurs/{id}/administrateurs-federes` bascule la case) ; gabarits Thymeleaf correspondants sous `templates/` (fiche du compte et liste des serveurs)
- Test: `CompteLicenceAdminControllerTest` (existant, à étendre) ou nouveau `AdministrateursFederesAdminTest`

**Interfaces:**
- Consumes: Task 1 (`AdministrateurFedereRepository`, `LicenceServeur#administrateursFederes`).
- Produces: `AdministrateurFedereService#ajouter(Long compteId, String emailBrut, String auteur): void` (valide et normalise ; `IllegalArgumentException` si invalide ou plus de 200) et `#retirer(Long compteId, Long adminId, String auteur): void`.

- [ ] **Step 1: Write failing tests** : `ajout_normalise_en_minuscules_et_refuse_un_email_invalide`, `un_doublon_est_ignore_sans_erreur`, `la_route_exige_role_admin_et_csrf` (403 sans jeton, 403 pour non-admin), `retirer_n_agit_que_sur_le_compte_vise`, `la_bascule_de_la_case_met_a_jour_le_serveur`.
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement** le service (journal : auteur, e-mail, action ; aucun secret) et les routes. Mettre `/intra/licence/**` sous CSRF/`ROLE_ADMIN` comme les routes voisines (vérifier `SecurityConfig.csrfCible()` : si ces routes n'y figurent pas, les y ajouter). Affichage : liste des e-mails avec bouton retirer, champ d'ajout, case par serveur.
- [ ] **Step 4: Run** les tests et `SocleSecuriteWebTest` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(licence): ecran des administrateurs federes`

### Task 3: Serveur enrôlé — contrat, implémentation, client, service d'application

**Files:**
- Create: `features/commun/ComptesAdministrateurs.java` (contrat) ; `features/user/ComptesAdministrateursImpl.java` ; `features/licence/AdministrateurFedereLocal.java` + dépôt ; `features/licence/SynchronisationAdministrateurs.java`
- Modify: `features/licence/LicenceClient.java` (méthode `lireAdministrateurs()`)
- Test: `ComptesAdministrateursImplTest`, `SynchronisationAdministrateursTest`, `LicenceClientAdministrateursTest`

**Interfaces:**
- Produces (contrat `commun`) :
  - `record StatutCompte(boolean actif, boolean administrateur)`
  - `Optional<StatutCompte> trouver(String email)`
  - `void creerAdministrateurSansMotDePasse(String email)` — crée un `User` actif, e-mail vérifié, mot de passe = empreinte BCrypt d'un secret aléatoire jetable jamais conservé, rôle `ROLE_ADMIN` obtenu COMME le compte administrateur local d'un serveur secondaire (le constructeur confirme par un test que `CustomUserDetails` du compte créé porte l'autorité `ROLE_ADMIN` et que `/admin/apparence` lui est accessible)
  - `void accorderAdministrateur(String email)` / `void retirerAdministrateur(String email)` / `void desactiver(String email)`
  - `long compterAdministrateursActifs()`
- Produces (`LicenceClient`) : `AdministrateursLus lireAdministrateurs()` avec `record AdministrateursLus(long version, List<String> administrateurs)` ; lève une exception vérifiée ou renvoie `Optional.empty()` pour tout échec (réseau, statut ≠ 200, JSON invalide).
- Produces (`SynchronisationAdministrateurs`) : `void synchroniser()` — verrou en méthode (`synchronized`/`ReentrantLock`) pour exclure deux passages concurrents.

- [ ] **Step 1: Write failing tests** `SynchronisationAdministrateursTest` (contrat simulé en mémoire) : `cree_un_compte_manquant_et_note_compte_cree`, `promeut_un_compte_existant_et_note_role_ajoute`, `ne_change_rien_pour_un_compte_deja_administrateur`, `n_active_pas_un_compte_inactif`, `retire_le_role_d_un_compte_promu_absent_de_la_liste`, `retire_et_desactive_un_compte_cree_absent_de_la_liste`, `ne_touche_jamais_un_compte_non_note`, `liste_vide_ne_retire_pas_le_dernier_administrateur_actif`, `echec_du_maitre_ne_change_rien`, `emails_invalides_ou_doublons_ou_trop_nombreux_sont_ecartes_ou_la_liste_rejetee` (plus de 200 → liste rejetée en entier, rien ne change), `deux_passages_concurrents_ne_creent_pas_de_doublon`. `ComptesAdministrateursImplTest` : `le_compte_cree_n_a_aucun_mot_de_passe_utilisable` (aucune saisie ne l'authentifie par `DaoAuthenticationProvider`), `le_compte_cree_porte_ROLE_ADMIN`.
- [ ] **Step 2: Run** chaque classe — Expected: FAIL.
- [ ] **Step 3: Implement** le contrat, son implémentation, `lireAdministrateurs` (même client HTTP et même clé API que `listerNouveauxServeurs`), la table locale (déjà dans V21) et `synchroniser()` suivant la section « Sur chaque serveur enrôlé » du spec. Le dernier-administrateur-actif se calcule via `compterAdministrateursActifs()` APRÈS les retraits prévus (simuler avant d'appliquer).
- [ ] **Step 4: Run** les trois classes et `ModularityTests` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(licence): synchronisation des administrateurs federes sur le serveur`

### Task 4: Tâche planifiée, documentation, vérification de bout en bout

**Files:**
- Create: `features/licence/SynchronisationAdministrateursScheduler.java`
- Modify: `docs/connexion-authelia.md` (section « Administrateurs fédérés » : où les saisir, délai de 10 minutes, case par serveur, comptes sans mot de passe, `/login/secours` inchangé), `application.properties.example` si une propriété d'intervalle est ajoutée
- Test: `SynchronisationAdministrateursSchedulerTest`

**Interfaces:**
- Consumes: Task 3 `SynchronisationAdministrateurs#synchroniser()`.

- [ ] **Step 1: Write failing tests** : `n_existe_pas_sur_le_maitre` (le bean n'est créé que si `app.licence.master-url` est présent ET `app.role` ≠ `MASTER`), `une_exception_du_service_n_arrete_pas_la_planification` (le scheduler capture et journalise), `s_execute_au_demarrage_et_periodiquement` (annotation `@Scheduled` à 10 minutes avec délai initial court, ou `ApplicationReadyEvent`).
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement** le scheduler (mêmes conditions que `LicenceDecouverteScheduler`, sans la garde PARTNER) et la doc.
- [ ] **Step 4: Run** `SynchronisationAdministrateursSchedulerTest`, `ModularityTests`, puis les classes des tâches 1 à 3 — Expected: tout PASS.
- [ ] **Step 5: Commit** `feat(licence): planification et documentation des administrateurs federes`

### Task 5: Portée d'un administrateur (tous les serveurs ou certains serveurs)

Décision du propriétaire (2026-11-30) : un administrateur est par défaut sur TOUS les serveurs du compte ; il peut être limité à certains serveurs.

**Files:**
- Modify: `src/main/resources/db/migration/V21__administrateurs_federes.sql` (si V21 n'est pas encore publiée ; sinon créer `V22__portee_administrateurs_federes.sql`) : table `administrateur_federe_serveur(administrateur_id, licence_serveur_id)` ; aucune ligne = tous les serveurs
- Modify: `features/licence/AdministrateursController.java` (filtre : un administrateur est renvoyé si sa portée est vide OU contient le serveur appelant), `AdministrateurFedereService` et l'écran de la fiche du compte (choix « tous les serveurs » ou liste de cases pour les serveurs du compte)
- Test: `AdministrateursControllerTest`, `AdministrateursFederesAdminTest`

**Interfaces:**
- Consumes: Tâches 1 et 2.
- Produces: `AdministrateurFedereService#definirPortee(Long compteId, Long adminId, Set<Long> serveurIds, String auteur): void` (ensemble vide = tous ; refuse tout serveur n'appartenant pas à ce compte ; au plus la liste des serveurs du compte).

- [ ] **Step 1: Write failing tests** : `un_administrateur_sans_portee_est_renvoye_a_tous_les_serveurs_du_compte`, `un_administrateur_limite_n_est_renvoye_qu_aux_serveurs_choisis`, `la_portee_refuse_un_serveur_d_un_autre_compte`, `retirer_un_administrateur_supprime_sa_portee`, `la_route_exige_role_admin_et_csrf`.
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement** migration, filtre, service et écran. Le retrait d'un serveur de la portée fait disparaître l'administrateur de la liste de CE serveur : la synchronisation de la Tâche 3 lui retire alors le rôle, sans autre code côté serveur.
- [ ] **Step 4: Run** les tests, `ModularityTests`, `SocleSecuriteWebTest` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(licence): portee des administrateurs federes`
