# Invitation d'un membre de société : plan d'implémentation (plan 2)

> **Pour les agents d'exécution :** utiliser superpowers:subagent-driven-development (recommandé) ou superpowers:executing-plans. Les étapes utilisent des cases à cocher.

**Objectif :** permettre au gestionnaire d'une société d'inviter un nouveau membre (collaborateur ou gestionnaire) par un lien à usage unique, sans mot de passe visible ni oracle sur l'existence d'une adresse ; et intégrer deux corrections de sécurité héritées du plan 1.

**Architecture :** une table d'invitations (empreinte SHA-256 du jeton seule en base, état conditionnel, plafond compté en base sous le verrou de la société) ; un service `InvitationsSocieteService` (module `clients`) ; une page d'acceptation authentifiée (même adresse que l'invitation ; sans session, le lien n'ouvre qu'un mini-écran « Continuer » qui crée l'identité) qui crée l'appartenance via `ManagersService` dans la même transaction que le changement d'état ; l'envoi du courriel se fait hors du verrou ; la création d'identité d'un invité sans compte, faite à l'ouverture du lien et non à l'envoi, passe par un port de `commun` implémenté dans `licence` (Maître seulement).

**Pile :** Spring Boot 4, Java 25, Thymeleaf + HTMX, Flyway, PostgreSQL, tests MockMvc/`@SpringBootTest`.

**Spec :** `docs/superpowers/specs/2026-12-29-membres-societe-et-consentement-conversion-design.md` (§ 4.3, 5, 8) ; plan 1 livré en v1.51 (`docs/superpowers/plans/2026-12-29-membres-societe-plan1.md`).

## Contraintes globales

- Maître seulement (`@Conditional(SurMaitre.class)` pour tout ce qui envoie ou accepte) ; les serveurs enrôlés ne sont pas couverts.
- Société et tenant de l'inviteur dérivés de `IdentiteContrat.courante()` (jamais de paramètre), invités enregistrés avec la société ET le tenant de la session ; revérifiés à l'acceptation.
- Réponse à l'inviteur **toujours identique** (« Si l'adresse est valide, une invitation a été envoyée »), pour : adresse inconnue, compte existant, déjà membre, administrateur fédéré/compte réservé/identité bloquée, limite atteinte, annuaire indisponible, échec d'envoi.
- Jeton : `LicenceCles.generate()` / `LicenceCles.hash()` ; seule l'empreinte est stockée, index **unique** ; usage unique par `UPDATE … WHERE jeton_hash=? AND etat='EN_ATTENTE' AND expire_a > now()` ; expiration 7 jours ; 404 identique pour tout jeton invalide (page `licence/acceptation-rattachement` : même mécanisme et mêmes en-têtes `Cache-Control: no-store`, `Referrer-Policy: no-referrer`).
- Adresses : `AdressesEmail.normaliser`, comparaison insensible à la casse ; jamais en clair dans les journaux (`EnvoiMailSysteme.masquer`).
- Rôles invitables : liste fermée `COLLABORATEUR` (`ROLE_CLIENT`) / `GESTIONNAIRE` (`ROLE_GESTIONNAIRE`) ; jamais ADMIN/PRINCIPAL ni PARTENAIRE choisi par l'inviteur (le rôle partenaire est posé par le service à l'acceptation d'une invitation en gestionnaire dans une société partenaire) ; `ROLE_COLLABORATEUR` n'existe pas.
- Plafonds **en base** : 20 invitations en attente par société (compté sous le verrou de la société), 10 invitations créées par inviteur et par heure, délai de renvoi 15 minutes par invitation ; aucun compteur seulement mémoire.
- Aucun appel réseau (mail, annuaire) tant que le verrou de la société est tenu ; ordre de verrouillage : société d'abord, invitation ensuite.
- Tests : base neuve, aucun tenant supposé (utiliser `support/TenantsDeTest`, `ComptesDeTest`) ; une seule commande Maven à la fois.
- Dépôt PUBLIC : commits, commentaires et doc sobres (aucune description de faille non corrigée). Messages de commit terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
- Prochaine migration libre : **V41**. Ne jamais modifier V1–V40.

## Revue : points à surveiller (aucune tâche ne les teste seule)

- Une invitation vers une personne **déjà membre** (même société, même tenant) : réponse neutre identique, aucun doublon, aucune erreur visible (cas couvert en T2).
- Deux invitations simultanées vers la même adresse : une seule reste en attente (index unique partiel), sans erreur pour l'inviteur (T2).
- L'invité est retiré/rétrogradé ou l'inviteur perd son droit entre l'envoi et l'acceptation : l'inviteur n'a plus besoin d'être gestionnaire à l'acceptation ? Règle : l'invitation reste valable (l'autorité est celle de la société), mais si la société a disparu ou le tenant a changé elle échoue en 404 (T3).
- L'acceptation ferme la session de l'invité à la requête suivante (filtre de revalidation) : la page de succès ne doit pas exiger de session (T3).
- Personne confinée par `ComptesSansDroitFiltre` : le lien d'invitation doit rester accessible (T3).
- Un serveur secondaire ne doit exposer ni formulaire ni routes d'invitation (T4).
- Double POST « accepter » : un seul membre créé (T3).

---

### Task 1 : table des invitations, gabarit de courriel, notification

**Fichiers :** créer `src/main/resources/db/migration/V41__invitations_societe.sql` ; créer dans `features/clients/` `InvitationSociete.java` (entité), `InvitationSocieteRepository.java` ; créer dans `features/clients/` `NotificationInvitation.java` (ou dans `licence` si `mail` n'est pas accessible depuis `clients` : vérifier `ModularityTests`, sinon port dans `commun`) ; modifier `features/mail/MailTemplateType.java` (valeur `INVITATION_SOCIETE`) et `features/mail/MailTemplateService.java` (`buildDefault` + gabarit HTML) ; tests `InvitationSocieteRepositoryTest`, `NotificationInvitationTest`.

**Interfaces.**
- Produit : `enum Etat { EN_ATTENTE, ACCEPTEE, REFUSEE, EXPIREE, ANNULEE }` ; entité `InvitationSociete(id, societeId, tenantId, email (normalisé), nom, role ("ROLE_CLIENT"|"ROLE_GESTIONNAIRE"), inviteParUserId, jetonHash, etat, expireA, creeA, decideA, dernierEnvoiA)` ;
  repository : `Optional<InvitationSociete> findByJetonHash(String)`, `long countBySocieteIdAndEtat(Long, Etat)`, `long countByInviteParUserIdAndCreeAAfter(Long, Instant)`, `List<InvitationSociete> findBySocieteIdAndTenantIdAndEtatOrderByCreeADesc(...)`, `Optional<InvitationSociete> findBySocieteIdAndEmailAndEtat(...)`, `@Modifying int decider(Long id, String jetonHash, Etat attendu, Etat decision, Instant maintenant)` (même JPQL conditionnelle que `RattachementCompteRepository.decider`, remet `jetonHash` à null), `@Modifying int expirerAvant(Etat attente, Etat expire, Instant maintenant)` ;
  `NotificationInvitation.envoyer(InvitationSociete inv, String jetonClair, String nomSociete, String nomInviteur) : boolean` (false si l'envoi échoue ; ne lève rien) ; lien `{app.oauth.redirect-base}/compte/invitation/{jeton}` (retirer le `/` final comme `NotificationRattachement`) ; valeurs HTML échappées, `{{` neutralisé en `{ {`.
- Migration : table `invitation_societe` ; index **unique** sur `jeton_hash` (partiel `WHERE jeton_hash IS NOT NULL`) ; index unique partiel `(societe_id, lower(email)) WHERE etat='EN_ATTENTE'` ; index `(etat, expire_a)` ; `CHECK (etat IN (...))` et `CHECK (role IN ('ROLE_CLIENT','ROLE_GESTIONNAIRE'))` ; étendre `mail_templates_type_check` avec `INVITATION_SOCIETE` en reprenant **toute** la liste actuelle (`BOOKING_CONFIRMATION, BOOKING_CANCELLATION, TICKET_CREATED, TICKET_REPLY, INVOICE_SENT, QUOTE_SENT, PASSWORD_RESET, REGISTRATION_CONFIRMATION, DEMANDE_RATTACHEMENT`) comme V23. Idempotente (`IF NOT EXISTS`).

- [ ] **Étape 1 : tests rouges** : migration appliquée sur base neuve (table, index uniques) ; deux invitations EN_ATTENTE de même société et même adresse (casse différente) refusées par la base, une ACCEPTEE + une EN_ATTENTE acceptées ; `decider` renvoie 1 la première fois et 0 ensuite ou si expiré ; `expirerAvant` ; `NotificationInvitation` : le sujet/corps contient le lien, le nom de société est échappé (`<script>` hostile), l'adresse n'apparaît pas dans les journaux, retourne false si `EnvoiMailSysteme` renvoie false ; le gabarit par défaut existe et l'écran d'édition des gabarits ne casse pas.
- [ ] **Étape 2 : lancer** les classes ; attendu : échec.
- [ ] **Étape 3 : implémenter** migration, entité, repository, valeur d'enum, `buildDefault`, notification.
- [ ] **Étape 4 : lancer** les classes + `ModularityTests` à part + un test des gabarits de mail existant ; attendu : succès.
- [ ] **Étape 5 : commit** `feat(clients): table des invitations de membres et gabarit de courriel`.

### Task 2 : `InvitationsSocieteService` (inviter, annuler, renvoyer, lister)

**Fichiers :** créer `features/clients/InvitationsSocieteService.java`, `ReponseInvitation` (record), port `commun/CreationIdentiteInvitee.java` (interface) et son implémentation Maître dans `features/licence/` ; test `InvitationsSocieteServiceTest` ; `InvitationsSocieteConcurrenceTest` (sans transaction de test).

**Interfaces.**
- Consomme : T1 ; `IdentiteContrat.courante()` ; `MembresSocieteService` (verrou de société et garde « gestionnaire de la société de session » : réutiliser/exposer ses méthodes `session()`, `verrouiller`, `exigerGestionnaire` — les rendre package-private partagées ou les extraire dans un petit composant commun) ; `AnnuaireIdentites` et `ComptesIdentites.assurerCompteLocal` via le port.
- Produit : `ResultatInvitation inviter(String email, String nom, RoleInvite role)` renvoie **toujours** le même résultat visible (`ResultatInvitation.NEUTRE`) ; `void annuler(Long invitationId)` ; `ResultatInvitation renvoyer(Long invitationId)` ; `List<InvitationEnAttente> enAttente()` (id, nom, email, rôle, expire, état) ; `enum RoleInvite { COLLABORATEUR, GESTIONNAIRE }` ; exceptions `AccesMembresRefuseException` pour tout appelant non gestionnaire/sans société active.
- Port `CreationIdentiteInvitee.assurer(String email, String nom) : boolean` (true = identité et compte local existent désormais, ou existaient ; false = refus silencieux : administrateur fédéré, compte réservé, identité bloquée, annuaire indisponible), implémenté dans `licence` en réutilisant la logique de `CreationCompteService` (réservation `identite_creation_en_cours`, `AnnuaireIdentites.creer` + `envoyerInvitation`, `IdentiteCompte`, `assurerCompteLocal`) **sans** créer de `RattachementCompte` ; extraire de `CreationCompteService` la partie réutilisable plutôt que la dupliquer.

Règles de `inviter` : (1) sous le verrou de la société (transaction courte) : vérifier le droit, normaliser l'adresse, refuser en silence si la personne est déjà membre du même (société, tenant) ou si une invitation EN_ATTENTE existe déjà (dans ce cas ne rien renvoyer avant le délai de renvoi), compter les plafonds en base (20 en attente/société, 10 créées/heure/inviteur), créer l'invitation EN_ATTENTE avec jeton et `expireA = now + 7 jours`, hors verrou ensuite : (2) vérification d'éligibilité de l'adresse (`CreationIdentiteInvitee.eligible`), (3) envoi du courriel avec le lien (aucune identité n'est créée à l'envoi : `assurer` n'est appelé qu'à l'ouverture du lien, voir « Invitations v1.52.1 ») ; si l'envoi échoue : passer l'invitation à ANNULEE (écriture conditionnelle) sans le dire à l'inviteur. Le jeton clair n'est jamais conservé.

- [ ] **Étape 1 : tests rouges** : gestionnaire invite → invitation EN_ATTENTE, courriel envoyé (mock `EnvoiMailSysteme`), réponse neutre ; **réponse identique** (même valeur, même durée approximative non mesurée mais mêmes étapes visibles) pour adresse inconnue / compte existant / déjà membre / administrateur fédéré / limite atteinte / annuaire indisponible / échec d'envoi ; collaborateur simple, compte sans société active, autre société → `AccesMembresRefuseException` ; rôle hors liste fermée impossible (enum) ; plafond 20 par société et 10 par heure et par inviteur ; deux invitations simultanées même adresse → une seule EN_ATTENTE (test de concurrence sans transaction) ; annuler (conditionnel, seulement les invitations de la société de session, refus neutre sinon) ; renvoyer (nouveau jeton, ancien invalide, délai 15 min) ; aucun jeton clair ni adresse complète dans les journaux ; aucune ligne `User`/`Appartenance` créée par `inviter` (l'appartenance n'est créée qu'à l'acceptation, T3) ; l'annuaire n'est jamais appelé pendant que le verrou de société est tenu (vérifier par ordre d'appel avec un mock).
- [ ] **Étape 2 : lancer** ; attendu : échec.
- [ ] **Étape 3 : implémenter** service, port, implémentation `licence` (Maître seulement), extraction de la logique de création d'identité.
- [ ] **Étape 4 : lancer** la classe, `InvitationsSocieteConcurrenceTest`, `CreationCompteServiceTest` (non-régression de l'extraction), `MembresSocieteServiceTest`, `ModularityTests` à part ; attendu : succès.
- [ ] **Étape 5 : commit** `feat(clients): invitation d'un membre par lien à usage unique (service)`.

### Task 3 : acceptation par lien, expiration, confinement

**Fichiers :** créer `features/licence/` (ou le module retenu en T1) `AcceptationInvitationController.java`, `ExpirationInvitationsScheduler.java`, vue `templates/licence/acceptation-invitation.html` (modes `demande`, `introuvable`, `fini`) ; modifier `features/auth/ComptesSansDroitFiltre.java` (autoriser `/compte/invitation/**` et le rejeu du lien mémorisé), `config/SecurityConfig.java` (`csrfCible()` pour `/compte/invitation/**`, accepter/refuser authentifiés ; `permitAll` seulement pour GET `/compte/invitation/*` et POST `/compte/invitation/*/continuer`, mini-écran sans donnée et création de l'identité à l'ouverture du lien, limitée par lien) ; ajouter à `InvitationsSocieteService` : `Optional<InvitationVue> consulter(String jeton, String emailSession)`, `ResultatAcceptation accepter(String jeton, String emailSession)`, `void refuser(String jeton, String emailSession)` ; tests `AcceptationInvitationControllerTest`, `InvitationAcceptationTest`, `ExpirationInvitationsSchedulerTest`, adaptation `ComptesSansDroitFiltreTest`.

**Interfaces.**
- Consomme : T1, T2, `ManagersService.ajouterUtilisateur(Long userId, Long societeId, Set<String> roles)` et `nommerManager(userId, societeId, tenantId)` ; `AdressesEmail.normaliser`.
- Produit : `GET /compte/invitation/{jeton}` (page de décision), `POST /compte/invitation/{jeton}/accepter` et `/refuser` (PRG vers `/compte/invitation?resultat=acceptee|refusee`, page `fini` ne demandant aucune donnée de session).

Règles d'acceptation : forme du jeton (`^[A-Za-z0-9_-]{20,128}$`) → empreinte → invitation EN_ATTENTE non expirée → **utilisateur authentifié dont `auth.getName()` normalisé = adresse de l'invitation** (pas d'exigence Authelia : un compte local convient) ; sinon 404 identique. `accepter` dans UNE transaction : `decider(EN_ATTENTE→ACCEPTEE)` doit renvoyer 1, puis vérifier que la société existe encore et que son tenant propriétaire = `tenantId` de l'invitation (sinon rollback + 404), puis `ajouterUtilisateur` (rôle collaborateur) ou `ajouterUtilisateur` + `nommerManager` (rôle gestionnaire) pour le `User` de l'adresse ; personne déjà membre dans (société, tenant) → l'invitation passe ACCEPTEE sans doublon (pas d'erreur visible) ; échec de `ajouterUtilisateur` (garde périmètre partenaire, etc.) → rollback complet (jeton non consommé), page neutre « impossible ». Aucun rôle ADMIN/PRINCIPAL n'est posé par ce chemin ; le rôle partenaire du gestionnaire n'est posé que par le service, dans une société partenaire.

- [ ] **Étape 1 : tests rouges** : accepter crée exactement une appartenance (avec `societe_id`, tenant propriétaire, rôle choisi, un seul rôle de société) ; double POST → un seul membre ; jeton invalide / expiré / déjà utilisé / mauvaise adresse de session / anonyme → même 404 (corps identique) ; compte local (non Authelia) accepté ; refuser ne crée rien ; rollback si `ajouterUtilisateur` échoue (jeton toujours EN_ATTENTE) ; société disparue ou tenant changé → 404 ; invitation créée pour un collaborateur n'élève jamais en gestionnaire ; `ComptesSansDroitFiltre` laisse passer `/compte/invitation/{jeton}` et rejoue le lien après connexion ; CSRF exigé sur les POST ; en-têtes `no-store`/`no-referrer` ; la page `fini` se rend sans session ; le scheduler expire les invitations échues et vide `jeton_hash`.
- [ ] **Étape 2 : lancer** ; attendu : échec.
- [ ] **Étape 3 : implémenter** contrôleur, vue, scheduler (même motif que `ExpirationRattachementsScheduler`, `@Conditional(SurMaitre.class)`), règles de sécurité, filtre.
- [ ] **Étape 4 : lancer** les classes, `ComptesSansDroitFiltreTest`, `AcceptationRattachementControllerTest` (non-régression), `RevalidationAppartenancesTest`, `CsrfCibleCheminsTest`, `ModularityTests` à part ; attendu : succès.
- [ ] **Étape 5 : commit** `feat(clients): acceptation d'une invitation de membre par lien`.

### Task 4 : écran des membres (inviter, invitations en attente) et correction de l'auto-action

**Fichiers :** modifier `features/espace/EspaceMembresController.java` (ou créer `EspaceInvitationsController.java` conditionné `@Conditional(SurMaitre.class)` pour les routes `POST /espace/membres/inviter`, `/invitations/{id}/annuler`, `/invitations/{id}/renvoyer`) ; modifier `templates/espace/membres.html` (formulaire « Inviter » masqué hors Maître, carte « Invitations en attente » avec adresse, rôle, expiration, boutons annuler/renvoyer) ; modifier `MembresSocieteService` (`retrograder`/`retirer` renvoient `boolean cibleEtaitLAppelant` calculé **dans la transaction verrouillée**) ; tests `EspaceMembresInvitationsTest`, adaptation `EspaceMembresControllerTest`, test de concurrence via le contrôleur.

**Interfaces.**
- Consomme : T2 (`InvitationsSocieteService`), `MembresSocieteService`.
- Produit : `MembresSocieteService.retrograder(Long) : boolean` et `retirer(Long) : boolean` (true si la cible est l'appartenance de l'appelant) ; `EspaceMembresController.agir` n'appelle plus `lister()` avant le verrou.

- [ ] **Étape 1 : tests rouges** : le formulaire n'apparaît que sur le Maître ; POST `inviter` → flash fixe neutre (jamais la cause), redirection ; collaborateur simple → 403 ; POST sans CSRF → 403 ; XSS (nom/adresse hostiles) échappé dans la carte ; annuler/renvoyer une invitation d'une autre société → même refus neutre, aucune écriture ; hors Maître les routes répondent 404 et le formulaire est absent ; auto-rétrogradation et auto-retrait redirigent hors de l'écran **sans** lecture préalable de la liste (le test échoue avec l'ancien code : deux requêtes concurrentes ne produisent pas de redirection erronée) ; aucun mot de passe nulle part.
- [ ] **Étape 2 : lancer** ; attendu : échec.
- [ ] **Étape 3 : implémenter** contrôleur, gabarit, signature des méthodes du service, `agir`.
- [ ] **Étape 4 : lancer** `EspaceMembresControllerTest`, `EspaceMembresChaineReelleTest`, `MembresSocieteServiceTest`, `MembresSocieteConcurrenceTest`, `AppsAdviceTest`, `ModularityTests` à part ; attendu : succès.
- [ ] **Étape 5 : commit** `feat(espace): inviter un membre et suivre les invitations en attente`.

### Task 5 : revalidation des administrateurs, parcours de bout en bout, documentation

**Fichiers :** modifier `features/auth/RevalidationAdministrateurFiltre.java` et `RevalidationAppartenancesFiltre.java` (suppression de l'exemption `ROLE_ADMIN` fondée sur les autorités de session) ; test `InvitationBoutEnBoutTest` ; adaptation `RevalidationAdministrateurFiltreTest` ; documentation `docs/exploitation-vps.md` (courte section « Invitations de membres »).

**Interfaces.** Consomme T1–T4. Règle : pour tout compte (admin local ou fédéré) dont la lecture en base **réussit**, la session n'est conservée que si le compte existe, est actif et détient toujours `ROLE_ADMIN` (fiche ou appartenance active) ; **seul l'échec de lecture** (exception) tolère le compte de secours local (comportement actuel conservé dans ce cas uniquement) ; les autres comptes gardent la revalidation du plan 1.

- [ ] **Étape 1 : tests rouges** : admin local désactivé ou supprimé après connexion → session coupée à la requête suivante (302 `/login`, 401 + `HX-Redirect` en HTMX) ; admin local rétrogradé (plus `ROLE_ADMIN`) → coupé ; admin inchangé → servi sans boucle ; erreur de lecture en base → le compte de secours local reste servi (et seul lui) ; admin fédéré : comportement existant inchangé ; parcours de bout en bout sans mock d'identité : le gestionnaire de A invite (réponse neutre), l'invité (compte existant puis compte nouveau) accepte avec la même adresse, devient membre avec les droits de départ minimaux du collaborateur, B ne voit rien de A, le gestionnaire retire puis la personne est refusée à la requête suivante.
- [ ] **Étape 2 : lancer** ; attendu : échec.
- [ ] **Étape 3 : implémenter** les filtres, rédiger la documentation (limites : annuaire requis à l'ouverture du lien par une personne sans compte, plus à l'envoi ; deux courriels pour une personne sans compte (celui de l'invitation, puis celui de l'annuaire pour définir son mot de passe après « Continuer ») ; plan 3 à venir).
- [ ] **Étape 4 : suite complète** (`groupes.sh` du scratchpad), `ModularityTests` ; attendu : tout vert (`PluginAdminControllerTest` instable sous charge : le relancer seul).
- [ ] **Étape 5 : commit** `feat(auth): revalidation des administrateurs en base ; docs: invitations de membres`.
