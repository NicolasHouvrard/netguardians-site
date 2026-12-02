# Unicité des e-mails, étape 1 : identités et création par le Maître — Plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal :** Un serveur enrôlé demande au Maître la création d'un compte ; le Maître est le seul à écrire dans lldap, garantit une identité unique par adresse, invite la personne ou lui demande d'accepter un rattachement, et le serveur n'active le compte qu'à la première connexion Authelia.

**Architecture :** Contrat `AnnuaireIdentites` (commun) implémenté par un client GraphQL lldap sur le Maître seulement. Tables `identite`, `rattachement` côté Maître. Route `POST /api/licence/comptes` (clé API du serveur). Page d'acceptation sur le Maître derrière une connexion Authelia. Côté serveur : appel via `LicenceClient`, compte local inactif « invitation en attente », activé par `OidcSocialLoginUserService.rattacher`.

**Tech Stack :** Java 25, Spring Boot 4.0.2, Spring Data JPA, Flyway (V22), Thymeleaf, JDK `HttpClient` (lldap GraphQL), JUnit 5 + MockMvc + AssertJ, `com.sun.net.httpserver` pour le faux lldap.

**Spec :** `docs/superpowers/specs/2026-12-02-unicite-email-comptes-design.md` (décisions 1 à 5 et précisions 1 à 8). Les étapes 2 (suspension, blocage) et 3 (retrait des changements d'adresse, branchement des cinq points de création) ont leurs propres plans.

## Global Constraints
- Modulith : un contrat dans `features/commun` pour tout ce que `licence` et `user`/`auth` s'échangent ; jamais d'import croisé direct ; `ModularityTests` vert.
- Un mot de passe ne passe jamais par le Maître ni par un serveur ; aucune valeur secrète (identifiants lldap) dans le dépôt, les journaux ou les réponses : variables d'environnement seulement.
- Normalisation d'adresse : `AdressesEmail.normaliser` seule (aucun repli des « + » ni des points) ; comparaison insensible à la casse.
- Le Maître n'appelle jamais un serveur ; un serveur n'agit que pour sa propre société (identité tirée du principal `Long` posé par `LicenceApiKeyAuthFilter`, jamais de la requête).
- Jamais le rôle `ROLE_ADMIN` demandé par un serveur ; plafond appliqué par le Maître.
- Échec fermé : Maître ou lldap injoignable, réponse invalide = aucune création, message générique.
- Dépôt PUBLIC : aucun texte décrivant une faiblesse non corrigée dans commits, docs, commentaires.
- Migration : `V22__identites_rattachements.sql` (V21 est publiée en v1.23).
- Tests Maven : une classe à la fois ; commits terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
- Les cinq points de création de compte existants ne sont PAS modifiés dans cette étape (étape 3).

## Review Focus
- Même adresse, casse ou blancs différents, demandée deux fois en même temps par deux serveurs : une seule identité, une seule invitation.
- Adresse d'un administrateur fédéré, d'un compte de secours local connu ou d'une identité bloquée : création refusée sans révéler laquelle.
- Un serveur qui demande pour une société qui n'est pas la sienne, ou un rôle au-dessus du plafond : refus côté Maître.
- Lien d'acceptation transféré à un tiers, rejoué, expiré ou refusé : aucun rattachement, aucun compte créé.
- lldap répond lentement, en erreur ou avec un corps invalide : rien n'est créé chez le Maître (pas d'identité fantôme), la demande est rejouable.

---

### Task 1 : Schéma V22 et entités du Maître

**Files:**
- Create: `src/main/resources/db/migration/V22__identites_rattachements.sql`
- Create: `features/licence/IdentiteCompte.java`, `IdentiteCompteRepository.java`, `RattachementCompte.java`, `RattachementCompteRepository.java`
- Modify: `src/main/resources/db/migration/` (aucune autre) ; `V21` ne change pas.
- Test: `src/test/java/.../licence/IdentitesSchemaTest.java`

**Interfaces:**
- Produces: `IdentiteCompte` (`Long id`, `String email` minuscules unique, `String lldapUid`, `String nom`, `Etat etat` = ACTIVE|BLOQUEE, `Instant creeA`) ; `RattachementCompte` (`Long id`, `Long identiteId`, `Long licenceServeurId`, `Long societeIdServeur`, `String role`, `Etat etat` = EN_ATTENTE_ACCEPTATION|EN_ATTENTE_ACTIVATION|ACTIF|REFUSE|EXPIRE|SUSPENDU, `String jetonHash`, `Instant expireA`, `Instant creeA`, `Instant decideA`) ; repositories : `Optional<IdentiteCompte> findByEmail(String)`, `Optional<RattachementCompte> findByIdentiteIdAndLicenceServeurIdAndSocieteIdServeur(Long, Long, Long)`, `Optional<RattachementCompte> findByJetonHash(String)`, `List<RattachementCompte> findByEtatAndExpireABefore(Etat, Instant)`.

- [ ] **Step 1 : test** `IdentitesSchemaTest` (SpringBootTest, `@Transactional`) : `deux_identites_de_meme_adresse_sont_refusees` (insertion de deux `IdentiteCompte` « a@x.fr » → `DataIntegrityViolationException` au flush) ; `un_rattachement_unique_par_identite_serveur_societe` (deux mêmes → violation) ; `la_migration_est_rejouable` (exécuter le script deux fois via `JdbcTemplate` ne casse pas : `IF NOT EXISTS`).
- [ ] **Step 2 : run** `IdentitesSchemaTest` — Expected : FAIL (classes absentes).
- [ ] **Step 3 : implémenter** migration idempotente (index unique sur `lower(email)`, unique `(identite_id, licence_serveur_id, societe_id_serveur)`, clés étrangères `ON DELETE CASCADE`) et les entités/repositories ci-dessus.
- [ ] **Step 4 : run** `IdentitesSchemaTest`, `FlywayMigrationTest` — Expected : PASS.
- [ ] **Step 5 : commit** `feat(licence): tables des identites et des rattachements`

### Task 2 : Contrat `AnnuaireIdentites` et client lldap

**Files:**
- Create: `features/commun/AnnuaireIdentites.java` (contrat), `features/licence/LldapClient.java`, `LldapProperties.java`, `AnnuaireIndisponibleException.java` (dans `commun`)
- Modify: `src/main/resources/application.properties.example` (variables `LLDAP_URL`, `LLDAP_SERVICE_USER`, `LLDAP_SERVICE_PASSWORD`, sans valeur)
- Test: `LldapClientTest` (faux lldap `HttpServer` local)

**Interfaces:**
- Produces: `interface AnnuaireIdentites { Optional<IdentiteAnnuaire> chercher(String email) throws AnnuaireIndisponibleException; IdentiteAnnuaire creer(String email, String nom) throws AnnuaireIndisponibleException; void envoyerInvitation(String email) throws AnnuaireIndisponibleException; }` avec `record IdentiteAnnuaire(String uid, String email, boolean actif)`. Bean `LldapClient` seulement si `app.lldap.url` non vide ET rôle MASTER : créer `features/licence/SurMaitre.java` (package-private `Condition`, même lecture du rôle que `SurServeurNonMaitre`, condition inverse) ; TOUS les beans « Maître » des tâches 3, 5 et 6 portent `@Conditional(SurMaitre.class)`.

- [ ] **Step 1 : tests** `LldapClientTest` : `chercher_trouve_sans_tenir_compte_de_la_casse` ; `chercher_renvoie_vide_si_inconnu` ; `creer_envoie_une_mutation_createUser_sans_mot_de_passe` (le faux serveur vérifie qu'aucun champ mot de passe n'est transmis) ; `envoyer_invitation_declenche_la_reinitialisation_par_e_mail` ; `un_corps_invalide_ou_un_delai_depasse_leve_AnnuaireIndisponibleException` ; `les_identifiants_de_service_ne_sont_jamais_journalises` (capture du journal).
- [ ] **Step 2 : run** — Expected : FAIL.
- [ ] **Step 3 : implémenter** le client GraphQL (jeton d'authentification lldap obtenu avec les identifiants de service, délais de connexion et de lecture bornés, une seule tentative). Le constructeur lit les noms exacts des opérations GraphQL dans la documentation lldap : le plan fixe les COMPORTEMENTS ci-dessus, pas les noms de champs ; consigner dans `docs/connexion-authelia.md` les champs retenus et le réglage `ENABLE_PASSWORD_RESET` (SMTP de lldap).
- [ ] **Step 4 : run** `LldapClientTest`, `ModularityTests` — Expected : PASS.
- [ ] **Step 5 : commit** `feat(licence): client lldap pour la creation et l'invitation des identites`

### Task 3 : Service du Maître `CreationCompteService`

**Files:**
- Create: `features/licence/CreationCompteService.java`, `PlafondRoles.java`
- Modify: `AdministrateurFedereRepository` (méthode `existsByEmailIgnoreCase(String)` si absente)
- Test: `CreationCompteServiceTest` (faux `AnnuaireIdentites` en mémoire)

**Interfaces:**
- Consumes: Tasks 1 et 2 ; `AdressesEmail.normaliser`.
- Produces: dans `features/commun` (contrat partagé avec la tâche 7, jamais d'import croisé) : `record DemandeCreation(String email, String nom, Long societeIdServeur, String role)`, `record ResultatCreation(Statut statut, Long rattachementId)` avec `enum Statut { INVITATION_ENVOYEE, ACCEPTATION_DEMANDEE, DEJA_ACTIF, REFUSEE }` (jamais la raison dans `REFUSEE`) et `interface ComptesIdentites { void assurerCompteLocal(String email, String nom); }` (implémentée dans `features/user` : crée, s'il n'existe pas, un `User` du Maître actif, `ssoSeulement`, sans rôle, sans mot de passe utilisable, e-mail vérifié, tenant du serveur — nécessaire pour que la personne puisse se connecter par Authelia à la page d'acceptation, car `rattacher` ne crée jamais de compte). Dans `licence` : `ResultatCreation demanderCreation(Long licenceServeurId, DemandeCreation demande)` ; `interface NotificationsCreation { void demanderAcceptation(RattachementCompte r, String jetonClair, String nomSociete); }` (implémentée par la tâche 4 ; la tâche 3 teste avec un faux) ; l'appel à `ComptesIdentites#assurerCompteLocal` a lieu pour toute demande acceptée (identité créée ou déjà dans lldap). Ajouter le test `un_compte_local_sans_droit_est_assure_au_maitre_pour_une_identite_existante_dans_lldap`. `PlafondRoles#autorise(String role)` : refuse `ROLE_ADMIN` et tout rôle inconnu de la liste fournie par configuration (`ROLE_USER`, `ROLE_GESTIONNAIRE`, `ROLE_COLLABORATEUR`, `ROLE_CLIENT` par défaut).

- [ ] **Step 1 : tests** : `adresse_inconnue_cree_l_identite_envoie_l_invitation_et_un_rattachement_en_attente_d_activation` ; `adresse_deja_dans_lldap_cree_un_rattachement_en_attente_d_acceptation_sans_nouvelle_identite` ; `casse_et_blancs_differents_donnent_la_meme_identite` ; `deux_demandes_concurrentes_ne_creent_qu_une_identite_et_une_invitation` (deux threads, `CountDownLatch`) ; `adresse_d_un_administrateur_federe_est_refusee` ; `adresse_d_un_compte_local_du_Maitre_est_refusee` (comptes de secours compris, via le contrat `ComptesAdministrateurs#trouver`) ; `identite_bloquee_est_refusee` ; `role_admin_ou_inconnu_est_refuse` ; `lldap_indisponible_ne_cree_rien_chez_le_maitre` ; `une_demande_rejouee_ne_renvoie_pas_d_invitation_avant_le_delai` ; `un_rattachement_deja_actif_renvoie_DEJA_ACTIF`.
- [ ] **Step 2 : run** — Expected : FAIL.
- [ ] **Step 3 : implémenter** : verrou par adresse normalisée (ex. `ConcurrentHashMap<String, ReentrantLock>` ou contrainte unique + reprise sur violation) ; l'identité n'est enregistrée chez le Maître QU'APRÈS la création réussie dans lldap ; rattachement avec jeton aléatoire (≥256 bits), seul son empreinte SHA-256 est stockée.
- [ ] **Step 4 : run** `CreationCompteServiceTest` — Expected : PASS.
- [ ] **Step 5 : commit** `feat(licence): creation d'identite et de rattachement par le Maitre`

### Task 4 : Mails du Maître et lien d'acceptation

**Files:**
- Create: `features/mail/EnvoiMailSysteme.java` (extrait la logique d'envoi du premier compte actif : même comportement que les méthodes `send` privées existantes), types de gabarit `DEMANDE_RATTACHEMENT` ajoutés à `MailTemplateType` ; `features/licence/NotificationRattachement.java`
- Test: `NotificationRattachementTest`

**Interfaces:**
- Consumes: `NotificationsCreation` (tâche 3), qu'elle implémente.
- Produces: `NotificationRattachement#demanderAcceptation(RattachementCompte, String jetonClair, String nomSociete)` envoie un e-mail contenant `{base}/compte/acceptation/{jetonClair}` ; variables de gabarit `{{fullName}}, {{societe}}, {{acceptUrl}}, {{expiresIn}}`.

- [ ] **Step 1 : tests** : `le_courriel_contient_le_lien_d_acceptation_et_le_nom_de_la_societe` ; `aucun_compte_mail_actif_ne_leve_pas_d_exception_et_journalise_sans_adresse_complete` ; `le_jeton_clair_n_est_jamais_journalise`.
- [ ] **Step 2 : run** — Expected : FAIL.
- [ ] **Step 3 : implémenter** ; brancher dans `CreationCompteService` (Task 3) au cas « adresse déjà connue ».
- [ ] **Step 4 : run** `NotificationRattachementTest`, `CreationCompteServiceTest` — Expected : PASS.
- [ ] **Step 5 : commit** `feat(licence): demande d'acceptation d'un rattachement par e-mail`

### Task 5 : Route du Maître `POST /api/licence/comptes`

**Files:**
- Create: `features/licence/ComptesApiController.java`
- Modify: `SecurityConfig.licenceApiFilterChain` (règle `POST /api/licence/comptes` pour `LicenceApiKeyAuthFilter.ROLE`, sans CSRF comme les autres routes de la clé)
- Test: `ComptesApiControllerTest`

**Interfaces:**
- Consumes: `CreationCompteService`.
- Produces: `POST /api/licence/comptes` corps `{email, nom, societeId, role}` → `200 {"statut": "...", "rattachementId": n}` ; `GET /api/licence/comptes/{rattachementId}` → `{"statut": "..."}` limité aux rattachements du serveur appelant (404 sinon) ; `Cache-Control: no-store` ; corps invalide = 400 sans détail.

- [ ] **Step 1 : tests** : `sans_cle_api_la_route_est_refusee` ; `une_cle_valide_cree_et_renvoie_le_statut` ; `le_serveur_appelant_vient_du_principal_pas_du_corps` (un `licenceServeurId` dans le corps est ignoré) ; `statut_d_un_rattachement_d_un_autre_serveur_est_introuvable` ; `corps_invalide_renvoie_400_generique`.
- [ ] **Step 2 : run** — Expected : FAIL.
- [ ] **Step 3 : implémenter** ; réponse `REFUSEE` toujours avec le même message, quelle que soit la cause.
- [ ] **Step 4 : run** `ComptesApiControllerTest`, `SocleSecuriteWebTest` — Expected : PASS.
- [ ] **Step 5 : commit** `feat(licence): route de creation de comptes par un serveur enrole`

### Task 6 : Page d'acceptation et expiration

**Files:**
- Create: `features/licence/AcceptationRattachementController.java`, `ExpirationRattachementsScheduler.java`, `templates/licence/acceptation-rattachement.html`
- Modify: `SecurityConfig` (la page exige une connexion ; CSRF sur les POST)
- Test: `AcceptationRattachementControllerTest`, `ExpirationRattachementsSchedulerTest`

**Interfaces:**
- Produces: `GET /compte/acceptation/{jeton}` (affiche société et boutons) ; `POST /compte/acceptation/{jeton}/accepter` et `/refuser` ; l'adresse de l'utilisateur connecté par Authelia (compte local du Maître assuré par la tâche 3) DOIT égaler celle de l'identité du rattachement ; l'acceptation passe le rattachement à `EN_ATTENTE_ACTIVATION` ; refus → `REFUSE` ; expiration à 7 jours → `EXPIRE` (tâche toutes les heures, Maître seulement).

- Ajout (arbitrage de la relecture de la tâche 3) : créer un filtre `ComptesSansDroitFiltre` (chaîne de sécurité web du Maître) qui, pour un utilisateur authentifié dont les rôles effectifs sont VIDES et dont le compte est `ssoSeulement`, ne laisse passer QUE `/compte/acceptation/**`, la déconnexion et les ressources statiques ; toute autre route répond 403 (API) ou redirige vers la page d'acceptation. Tests : `un_compte_sans_droit_ne_peut_atteindre_ni_p_ni_api_plugins_ni_api_navigation_ni_accueil` et `le_filtre_ne_touche_pas_un_compte_avec_un_role`.
- [ ] **Step 1 : tests** : `un_tiers_connecte_ne_peut_ni_voir_ni_accepter` ; `la_personne_concernee_accepte` ; `la_personne_concernee_refuse` ; `un_jeton_rejoue_ou_expire_ne_fait_rien` ; `un_jeton_inconnu_donne_la_meme_reponse_qu_un_jeton_expire` ; `les_post_exigent_csrf` ; `le_planificateur_expire_les_demandes_de_plus_de_7_jours` ; `le_planificateur_n_est_pas_cree_hors_du_Maitre`.
- [ ] **Step 2 : run** — Expected : FAIL.
- [ ] **Step 3 : implémenter**.
- [ ] **Step 4 : run** les deux classes — Expected : PASS.
- [ ] **Step 5 : commit** `feat(licence): page d'acceptation d'un rattachement et expiration`

### Task 7 : Côté serveur — demande au Maître et compte en attente

**Files:**
- Create: `features/commun/CreationComptesMaitre.java` (contrat), `features/user/CreationCompteDistante.java` ; migration : dans `V22` (même fichier, idempotent) colonne `users.invitation_en_attente boolean not null default false` ET table locale `creation_compte_en_attente(rattachement_id bigint primary key, email text not null, nom text, societe_id bigint, role text, cree_a timestamp not null default now())` pour retrouver les demandes en attente d'acceptation (entité `CreationCompteEnAttente` + repository dans `features/user`)
- Modify: `LicenceClient` (méthode `demanderCreationCompte(DemandeCreation)` et `statutCreation(Long)`, implémente le contrat), `User` (champ `invitationEnAttente`), `OidcSocialLoginUserService#rattacher` (un compte local `invitationEnAttente` + `ssoSeulement` s'active à la première connexion Authelia avec e-mail vérifié)
- Test: `CreationCompteDistanteTest`, `OidcSocialLoginUserServiceTest` (cas ajoutés)

**Interfaces:**
- Produces: `CreationCompteDistante#creer(String email, String nom, Long societeId, String role): StatutDemande` : appelle le Maître ; sur `INVITATION_ENVOYEE` crée le `User` local (`active=false`, `invitationEnAttente=true`, `ssoSeulement=true`, mot de passe jetable, e-mail non vérifié) ; sur `ACCEPTATION_DEMANDEE` enregistre une ligne `creation_compte_en_attente` sans créer de `User` ; `rafraichirEnAttente()` interroge `GET /api/licence/comptes/{id}` pour chaque ligne et, quand le statut devient `EN_ATTENTE_ACTIVATION`, crée le compte local en attente puis supprime la ligne (statut `REFUSE`/`EXPIRE` : supprime la ligne seulement) ; Maître injoignable = `IllegalStateException` générique, aucun compte local.

- [ ] **Step 1 : tests** : `maitre_injoignable_ne_cree_aucun_compte_local` ; `invitation_envoyee_cree_un_compte_local_inactif_en_attente` ; `acceptation_demandee_ne_cree_rien_puis_cree_apres_acceptation` ; `la_premiere_connexion_authelia_active_le_compte_en_attente` ; `une_connexion_hors_authelia_ne_l_active_pas` ; `un_compte_en_attente_sans_email_verifie_n_est_pas_active`.
- [ ] **Step 2 : run** — Expected : FAIL.
- [ ] **Step 3 : implémenter** (aucun des cinq points de création n'est appelé ; seule la classe et ses tests existent).
- [ ] **Step 4 : run** `CreationCompteDistanteTest`, `OidcSocialLoginUserServiceTest`, `FlywayMigrationTest`, `ModularityTests` — Expected : PASS.
- [ ] **Step 5 : commit** `feat(user): creation de compte demandee au Maitre, activation a la premiere connexion Authelia`

### Task 8 : Documentation et procédure d'essai réel

**Files:**
- Modify: `docs/connexion-authelia.md` (nouvelle section : prérequis lldap — compte de service, SMTP, `ENABLE_PASSWORD_RESET`, variables d'environnement du Maître ; procédure d'essai de bout en bout avec une adresse jetable ; l'étape 1 ne branche aucun écran existant)
- Test: aucun (documentation) ; relecture `ModularityTests` et suite concernée.

- [ ] **Step 1 :** rédiger la section sans aucune valeur secrète ni description de faiblesse.
- [ ] **Step 2 :** lancer `AdministrateursFederesAdminTest`, `ComptesApiControllerTest`, `SocleSecuriteWebTest`, `FlywayMigrationTest`, `ModularityTests` — Expected : PASS.
- [ ] **Step 3 : commit** `docs(auth): procedure lldap pour la creation de comptes par le Maitre`
