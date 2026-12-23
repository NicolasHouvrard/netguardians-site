# Société globale et demandes de partenariat — plan d'implémentation

> **Pour les agents :** SOUS-COMPÉTENCE OBLIGATOIRE : superpowers:subagent-driven-development (recommandé) ou superpowers:executing-plans. Les étapes utilisent des cases `- [ ]`.

**Objectif :** donner au Maître une société globale unique, créer le partenaire principal d'un serveur à son premier enrôlement, et ajouter des demandes de partenariat (et de nouveau serveur) traitées par le principal.

**Architecture :** nouvelle capacité `GLOBALE` (Maître seul) ; le Maître enregistre sur la licence du serveur le SIREN, la raison sociale et l'e-mail du futur principal ; le serveur les lit par la route existante (étendue) et crée tout au tirage périodique ; une table `demandes_partenariat` locale à chaque serveur avec une garde de validation (manuelle pour l'instant) ; une table `demandes_serveur` côté Maître alimentée par une route serveur→Maître.

**Stack :** Spring Boot 4, Java 25, PostgreSQL 18, Flyway, Thymeleaf + HTMX, JUnit 5 / MockMvc / AssertJ.

**Spec :** `docs/superpowers/specs/2026-12-23-societe-globale-demandes-partenariat-design.md` (lire en entier avant toute tâche ; elle prime sur ce plan).

## Contraintes globales

- Dépôt PUBLIC : aucun commentaire, message de commit ou doc versionné ne décrit une faille non corrigée.
- Migrations Flyway nouvelles uniquement (`V26` à `V34`, une par tâche qui en a besoin, dans l'ordre : T1 V26, T2 V27, T3 V28, T5 V29, T8 V34 (V31 = creation_autorisee de T4, V33 = rôle ROLE_GESTIONNAIRE_PARTENAIRE de T6)) ; `V25` ne doit plus être modifiée (somme de contrôle).
- Les ids de tenant/société sont locaux à chaque base : tout ce qui voyage entre serveurs est identifié par SIREN (9 chiffres, somme de Luhn, normalisation déjà écrite dans `PartenairePrincipalMaitreService` et `NumerosSociete.chiffres`).
- Le Maître ne pousse jamais ; le serveur appelant est déduit de la clé de licence (principal `Long` posé par `LicenceApiKeyAuthFilter`), jamais du corps. Toute route `/api/licence/**` nouvelle est déclarée dans `SecurityConfig` avant `denyAll`.
- Commentaires, messages et textes d'écran en français ; commits en français terminés par `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
- UNE seule commande Maven à la fois (machine 8 Go) ; lanceur : `bash C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/run-correctif.sh <Classe[,Classe]>` (sans argument : suite complète ; son journal complet est `scratchpad/correctif-<arg>.log`). Postgres local à démarrer à la main si besoin. Ne jamais tuer `java.exe`.
- Jamais de push, merge ni tag, jamais de secret affiché.
- Rôles : `ROLE_ADMIN_SERVEUR` (v1.40) protège les écrans propres au Maître ; « admin principal » = `FicheAcces.estAdminPrincipal()`.

## Points à revoir en priorité

- Un client qui dépose une demande pour la société d'un autre (la société demandeuse vient de la session, jamais du formulaire).
- Une demande acceptée deux fois (double clic, deux onglets) : un seul partenaire créé.
- Premier enrôlement rejoué ou deux tirages en même temps : aucun doublon de société/tenant.
- SIREN du principal reçu qui correspond à une société cliente existante sans capacité PARTENAIRE : rien n'est créé, avertissement visible.
- La capacité GLOBALE créée hors Maître, ou en double : refus.
- Un principal (ou un serveur) qui lit ou tranche les demandes d'un autre serveur, ou un serveur révoqué qui appelle la route de demande de serveur : 403.

---

### Task 1: Capacité GLOBALE et société globale (Maître)

**Fichiers :**
- Créer : `src/main/resources/db/migration/V26__societe_globale_et_principal_a_creer.sql`
- Modifier : `features/clients/TypeCapacite.java`, `features/clients/CapacitesSocieteService.java` (lire d'abord), `features/clients/PartenaireReferentService.java`
- Créer : `features/clients/SocieteGlobaleService.java`, `features/licence/SocieteGlobaleAdminController.java`, gabarit `templates/feature/licence/societe-globale.html`
- Modifier : `config/SecurityConfig.java` (règle `/intra/licence/societe-globale/**` → `hasRole("ADMIN_SERVEUR")`, avant `/intra/**`)
- Tests : `features/clients/SocieteGlobaleServiceTest.java`, `features/licence/SocieteGlobaleAdminControllerTest.java`

**Interfaces :**
- Produit : `TypeCapacite.GLOBALE` ; `SocieteGlobaleService` (public) avec `Optional<Long> societeGlobaleId()`, `void designer(Long societeId)` (jette `IllegalStateException` hors Maître ou si une autre société est déjà GLOBALE, `IllegalArgumentException` si la société n'existe pas) ; sur le Maître, `PartenaireReferentService.partenaireDefaut()` renvoie `societeGlobaleId()` quand `app.role` = MASTER et qu'elle existe, sinon la règle actuelle.
- Consomme : `ServerRoleProperties` / lecture de `app.role` (même mécanisme que `AppsAdvice`), `SocieteIdentiteRepository`.

- [ ] **Étape 1 : test qui échoue** (`SocieteGlobaleServiceTest`, contexte Spring avec `app.role=MASTER`) : `designerPoseLaCapaciteGlobale`, `uneSecondeSocieteGlobaleEstRefusee`, `designerHorsMaitreEstRefuse` (contexte `app.role=PARTNER`), `laSocieteGlobaleNApparaitNiCommeClientNiCommePartenaire` (elle n'est dans aucune liste `partenairesConnus`/clients), `surLeMaitrePartenaireDefautEstLaSocieteGlobale`, `sansSocieteGlobalePartenaireDefautGardeLaRegleActuelle`.
- [ ] **Étape 2 :** lancer la classe, constater l'échec (compilation / assertions).
- [ ] **Étape 3 :** `V26` : élargir `ck_societe_capacites_capacite` à `'GLOBALE'` ; index unique partiel `CREATE UNIQUE INDEX uq_societe_globale ON societe_capacites (capacite) WHERE capacite = 'GLOBALE'`. Implémenter `SocieteGlobaleService` et le point d'entrée Maître dans `partenaireDefaut()`.
- [ ] **Étape 4 :** écran `GET/POST /intra/licence/societe-globale` (choix d'une société du registre par SIREN, `designer`), contrôleur `@PreAuthorize ADMIN_SERVEUR` ; test MockMvc : un ADMIN simple reçoit 403, un ADMIN_SERVEUR désigne avec succès, un second essai est refusé avec message.
- [ ] **Étape 5 :** lancer `SocieteGlobaleServiceTest,SocieteGlobaleAdminControllerTest,PartenaireReferentServicePrincipalTest,ModularityTests` : tout vert.
- [ ] **Étape 6 : commit** « feat: capacite GLOBALE et societe globale du Maitre ».

### Task 2: Le Maître enregistre le futur principal avec le serveur

**Fichiers :**
- Créer : `src/main/resources/db/migration/V27__principal_a_creer_colonnes.sql`
- Modifier : `features/licence/LicenceServeur.java`, `features/licence/PartenairePrincipalMaitreService.java`, `features/licence/FederationAdminController.java`, `templates/feature/licence/federation.html`
- Test : `features/licence/PartenairePrincipalMaitreServiceTest.java` (existe : étendre), `FederationAdminControllerPartenairePrincipalTest`

**Interfaces :**
- Produit : colonnes `licence_serveurs.partenaire_principal_raison_sociale VARCHAR(255)` et `partenaire_principal_email VARCHAR(255)` (nulles) ; `PartenairePrincipalMaitreService.definir(Long serveurId, String siren, String raisonSociale, String email, String auteur)` (la signature actuelle `definir(serveurId, siren, auteur)` reste valable, l'étendre sans casser ses appelants) ; validation : e-mail au format simple et ≤ 255, raison sociale ≤ 255, les deux obligatoires si le SIREN est renseigné, tous vides = effacer.
- Consomme : normalisation SIREN/Luhn existante.
- Étape préalable : lire `GestionServeursController.creerServeur` (crée un `SecondaryServer`) et `LicenceServeur` ; consigner dans le rapport comment les deux se rattachent et placer les colonnes sur l'entité que le serveur lit déjà (celle qui porte `partenaire_principal_siren`).

- [ ] **Étape 1 : tests qui échouent :** `definirEnregistreSirenRaisonSocialeEtEmail`, `emailInvalideEstRefuse`, `sirenSansEmailOuSansRaisonSocialeEstRefuse`, `toutVideEfface`, `unNonAdminServeurRecoitUn403` (écran).
- [ ] **Étape 2 :** lancer, constater l'échec. **Étape 3 :** migration, entité, service, formulaire de l'écran de fédération (colonnes raison sociale et e-mail à côté du SIREN). **Étape 4 :** lancer les classes touchées, vert. **Étape 5 : commit** « feat: le Maitre enregistre raison sociale et e-mail du futur partenaire principal ».

### Task 3: Route de lecture étendue et lecture côté serveur

**Fichiers :** `features/licence/PartenairePrincipalController.java`, `features/licence/LicenceClient.java` (`PartenairePrincipalLu`), `features/licence/ReglageServeur.java`, `V28__reglages_serveur_principal_a_creer.sql` (colonnes locales `reglages_serveur.partenaire_principal_raison_sociale`, `partenaire_principal_email`), `features/licence/SynchronisationPartenairePrincipal.java` ; tests `PartenairePrincipalControllerTest`, `LicenceClientPartenairePrincipalTest`, `SynchronisationPartenairePrincipalTest` (existent : étendre).

**Interfaces :**
- Produit : `GET /api/licence/partenaire-principal` renvoie `{ "siren", "raisonSociale", "email" }` (chaque valeur peut être `null`, `no-store`, comportement de sécurité inchangé) ; `record PartenairePrincipalLu(String siren, String raisonSociale, String email)` ; `ReglageServeur` expose `getPartenairePrincipalRaisonSociale()`, `getPartenairePrincipalEmail()`.
- Un contenu avec champ de mauvais type reste « contenu invalide » (échec fermé, aucune écriture).

- [ ] **Étape 1 : tests qui échouent :** `laRouteRenvoieSirenRaisonSocialeEtEmailDuServeurAppelant`, `unServeurNeVoitQueSesPropresValeurs`, `lecteurParseLesTroisChampsEtRefuseUnTypeInvalide`, `lasynchroniseEnregistreLesTroisChampsEtNeLesEffacePasSiLeMaitreRepondNull`. **Étape 2 :** constater l'échec. **Étape 3 :** implémenter. **Étape 4 :** lancer les 3 classes + `ModularityTests`, vert. **Étape 5 : commit** « feat: la route partenaire-principal transmet raison sociale et e-mail ».

### Task 4: Création du principal au premier enrôlement (serveur)

**Fichiers :** créer `features/clients/CreationPartenairePrincipalService.java` ; modifier `features/licence/SynchronisationPartenairePrincipal.java`, `features/licence/SynchronisationPartenairePrincipalScheduler.java` ; tests `CreationPartenairePrincipalServiceTest`, `SynchronisationPartenairePrincipalCreationTest`.

**Interfaces :**
- Produit : `public final class CreationPartenairePrincipalService` avec `Resultat creerSiAbsent(String siren, String raisonSociale, String email)` où `enum Resultat { CREE, DEJA_PRESENT, SOCIETE_SANS_CAPACITE_PARTENAIRE, DONNEES_INCOMPLETES }`. Une transaction ; idempotent ; s'appuie sur `CreationPartenaireService.creer(new CreationPartenaire(siren, null, raisonSociale, email, <nom du manager = e-mail avant @>, true))` (TVA nulle : lire la validation de `creer` et, si elle exige la TVA ou rejette `null`, la faire accepter pour ce cas sans affaiblir les autres chemins).
- Consomme : `SocieteIdentiteRepository.findBySiren`, `CapaciteSocieteRepository.existsBySocieteIdAndCapacite`.
- Règles (spec) : société de même SIREN avec capacité PARTENAIRE → `DEJA_PRESENT` sans rien écrire ; société existante sans cette capacité → `SOCIETE_SANS_CAPACITE_PARTENAIRE`, rien créé, avertissement (réutiliser la bannière de `serveurs.html` / `sirenAttenduNonResolu`) ; sinon création complète. Appel depuis `SynchronisationPartenairePrincipal.passage()` après l'écriture de la ligne, seulement si les trois valeurs sont reçues, jamais sur le Maître.

- [ ] **Étape 1 : tests qui échouent :** `creeSocieteTenantEtPremierManagerEnUneTransaction`, `rejoueNeCreeRien`, `deuxAppelsSimultanesNeCreentQuUnPartenaire` (deux threads), `societeClienteSansCapacitePartenaireNEstPasTouchee`, `donneesIncompletesNeCreentRien`, `uneErreurEnCoursDeCreationAnnuleToutLeSchemaCompris`, `lePartenairePrincipalCreeResolveSurLeSirenRecu` (`partenaireDefaut()` renvoie sa société). **Étape 2 :** constater l'échec. **Étape 3 :** implémenter. **Étape 4 :** lancer les 2 classes + `PartenaireReferentServicePrincipalTest` + `ModularityTests`, vert. **Étape 5 : commit** « feat: le serveur cree son partenaire principal au premier enrolement ».

### Task 5: Table des demandes, garde de validation, dépôt et refus

**Fichiers :** `V29__demandes_partenariat.sql` ; créer dans `features/clients/` : `DemandePartenariat.java`, `DemandePartenariatRepository.java`, `ValidationDemandePartenariat.java`, `ValidationManuelle.java`, `DemandePartenariatService.java` ; tests `DemandePartenariatServiceTest`.

**Interfaces :**
- Produit : table `demandes_partenariat(id, source CHECK IN ('CLIENT','PRINCIPAL','PUBLIC'), societe_demandeuse_id NULL, siren, raison_sociale, email, nom_contact, statut CHECK IN ('EN_ATTENTE','ACCEPTEE','REFUSEE'), motif_refus, cree_a, tranche_a, tranche_par)` ; index unique partiel `(siren) WHERE statut='EN_ATTENTE'` ; `interface ValidationDemandePartenariat { Validation verifier(DemandePartenariat d); }` avec `record Validation(boolean acceptable, String raison)` ; `ValidationManuelle` (bean par défaut) renvoie toujours `acceptable=true, raison="validation manuelle"` ; `DemandePartenariatService` : `DemandePartenariat deposerParClient(Long societeId, String email, String nomContact)` (SIREN et raison sociale lus sur la société, jamais saisis), `DemandePartenariat saisirParPrincipal(String siren, String raisonSociale, String email, String nom)`, `void refuser(Long demandeId, String motif, String auteur)`, `List<DemandePartenariat> enAttente()`, `List<DemandePartenariat> deLaSociete(Long societeId)`.
- Contrôles : SIREN valide (Luhn), une seule demande ouverte par SIREN, une seule par société demandeuse, `deposerParClient` refuse une société qui n'est pas CLIENT du principal ou qui est déjà PARTENAIRE, source PRINCIPAL refuse un SIREN déjà connu ou un e-mail déjà utilisé (`EmailsUtilises`), `PUBLIC` n'est créée par aucune route.

- [ ] **Étape 1 : tests qui échouent :** `deposerParClientCreeUneDemandeEnAttente`, `lasocieteVientDeLaSessionPasDuFormulaire` (l'API ne prend pas de SIREN pour la source CLIENT), `unSecondDepotOuvertSurLeMemeSirenEstRefuse`, `sirenInvalideRefuse`, `societeDejaPartenaireRefusee`, `saisieParPrincipalRefuseSirenOuEmailDejaConnus`, `refuserEnregistreMotifAuteurEtDate`, `aucuneDroitNiCreationAvantAcceptation` (aucune capacité/tenant créé par le dépôt). **Étape 2 :** constater l'échec. **Étape 3 :** implémenter. **Étape 4 :** lancer, vert. **Étape 5 : commit** « feat: demandes de partenariat (depot, refus, garde de validation) ».

### Task 6: Acceptation d'une demande (création ou conversion)

**Fichiers :** modifier `DemandePartenariatService.java` ; créer `features/clients/ConversionClientEnPartenaireService.java` ; tests `DemandePartenariatAcceptationTest`.

**Interfaces :**
- Produit : `DemandePartenariatService.accepter(Long demandeId, String auteur)` → `enum IssueAcceptation { CREE, CONVERTI, REFUSEE_PAR_LA_GARDE }` ; source CLIENT → `ConversionClientEnPartenaireService.convertir(Long societeId, String email, String nom)` (ajoute la capacité PARTENAIRE à la société existante, crée tenant et schéma, promeut le contact existant premier manager, conserve son lien de client, rattache le nouveau partenaire au principal) ; source PRINCIPAL → `CreationPartenaireService.creer(...)` ; un seul passage en `ACCEPTEE` (verrouillage pessimiste ou mise à jour conditionnelle `WHERE statut='EN_ATTENTE'`) ; la garde est appelée avant toute écriture ; échec en cours → tout annulé, statut inchangé.
- Étape préalable : lire `CreationPartenaireService.creer` pour réutiliser création de tenant/droits/manager sans la dupliquer (extraire une méthode package-private commune si nécessaire).

- [ ] **Étape 1 : tests qui échouent :** `accepterUneDemandeClientConvertitSaSocieteEtCreeLeTenant`, `accepterUneDemandePrincipalCreeSocieteTenantEtManager`, `accepterDeuxFoisNeCreeQuUnPartenaire` (deux threads), `uneGardeQuiRefuseNEcritRien`, `uneErreurDeCreationLaisseLaDemandeEnAttente`, `lePartenaireAcceptéEstRattachéAuPrincipal` (`tenants.tenant_partenaire_id` et lien). **Étape 2 :** constater l'échec. **Étape 3 :** implémenter. **Étape 4 :** lancer, vert + `ModularityTests`. **Étape 5 : commit** « feat: acceptation d'une demande de partenariat (creation ou conversion) ».

### Task 7: Écrans — demandes (principal) et demande (client)

**Fichiers :** créer `features/clients/DemandesPartenariatPrincipalController.java`, `features/espace/` ou le module de l'espace client existant pour `DemandePartenariatClientController` (lire où vivent les écrans `/espace/**` et suivre leur modèle), gabarits `templates/feature/clients/demandes-partenariat.html`, `templates/feature/espace/demande-partenariat.html` ; `SecurityConfig` ; tests `DemandesPartenariatPrincipalControllerTest`, `DemandePartenariatClientControllerTest`.

**Interfaces :** routes `GET /intra/demandes-partenariat`, `POST /intra/demandes-partenariat` (saisie PRINCIPAL), `POST /intra/demandes-partenariat/{id}/accepter|refuser` (réservées à `FicheAcces.estAdminPrincipal()`, sinon 403 ; CSRF actif) ; `GET/POST /espace/demande-partenariat` (CLIENT/GESTIONNAIRE, société active de la session). Tuile « Demandes de partenariat » dans `AppsAdvice` pour l'admin principal, sans compter sur un lien menant à un 403.

- **Prérequis de sécurité reportés des relectures de T6 (à traiter dans cette tâche) :** (a) `ajouterUtilisateur` (ou tout chemin d'ajout de membre) sur une société convertie en partenaire ne doit PAS donner à un simple client le tenant du nouveau partenaire ni le périmètre partenaire : garde fermée avec test ; (b) tests manquants pour la règle « société active explicite ⇒ session dans le tenant propriétaire » : un cas dans `FicheAccesTest` (tenant et propriétaire renseignés, refus quand ils diffèrent) et le refus de `AccesEspaceClientService.entrerEspaceClient` ; (c) `FicheAcces`/écrans : un auteur fiable (identité de session) est passé à `accepter`/`refuser`, jamais lu d'un formulaire ; (d) le dépôt client exige un manager de la société.

- [ ] **Étape 1 : tests qui échouent :** `unAdminNonPrincipalRecoitUn403`, `l_admin_principal_voit_accepte_et_refuse`, `unClientNeVoitQueSaDemande`, `unClientNePeutPasDeposerPourUneAutreSociete`, `lesFormulairesSontEchappes`, `latuileApparaitSeulementPourLAdminPrincipal`. **Étape 2 :** constater l'échec. **Étape 3 :** implémenter. **Étape 4 :** lancer ces classes + `AppsAdviceTest,AccueilSansPlateformeTest`, vert. **Étape 5 : commit** « feat: ecrans des demandes de partenariat ».

### Task 8: Demande de nouveau serveur (principal → Maître)

**Fichiers :** `V34__demandes_serveur.sql` ; créer `features/licence/DemandeServeur.java`, `DemandeServeurRepository.java`, `DemandeServeurController.java` (route `POST /api/licence/demandes-serveur`), `DemandeServeurAdminController.java` (écran Maître `/intra/licence/demandes-serveur`, `ADMIN_SERVEUR`), gabarit ; `LicenceClient.envoyerDemandeServeur(...)` ; côté serveur, action « demander un nouveau serveur » dans l'écran du principal (tâche 7) ; `SecurityConfig` (route API avant `denyAll`, écran avant `/intra/**`) ; tests `DemandeServeurControllerTest`, `DemandeServeurAdminControllerTest`, `LicenceClientDemandeServeurTest`.

**Interfaces :** corps `{siren, raisonSociale, email, motif}` ; serveur appelant déduit de la clé (serveur ACTIF et rôle PARTNER, sinon 403) ; statuts `RECUE, TRAITEE, REFUSEE` ; stockage `demandes_serveur(id, licence_serveur_id, siren, raison_sociale, email, motif, statut, cree_a, traitee_par, traitee_a)` ; le Maître n'ouvre AUCUNE licence automatiquement (traitement manuel de l'ADMIN Serveur, qui crée le serveur à la main) ; limite : au plus 5 demandes `RECUE` par serveur.

- [ ] **Étape 1 : tests qui échouent :** `uneDemandeEstEnregistreeAvecLeServeurDeLaCle`, `unServeurRevoqueEstRefuse`, `leCorpsNePeutPasChangerLeServeurAppelant`, `lasixiemeDemandeOuverteEstRefusee`, `sirenInvalideRefuse`, `unSimpleAdminNeVoitPasLEcranMaitre` (403), `uneDemandeTraiteeNeCreeAucuneLicence`. **Étape 2 :** constater l'échec. **Étape 3 :** implémenter. **Étape 4 :** lancer, vert + `ModularityTests`. **Étape 5 : commit** « feat: demande de nouveau serveur du principal au Maitre ».

### Task 9: Vérification d'ensemble

**Fichiers :** aucun nouveau ; mise à jour de la spec si une décision a bougé.

- [ ] **Étape 1 :** lancer la suite complète (lanceur sans argument, journal `scratchpad/correctif-.log`) ; attendu : `BUILD SUCCESS`, 0 échec.
- [ ] **Étape 2 :** vérifier `git diff` : aucune trace de secret, aucun texte décrivant une faille non corrigée, `V25` intacte.
- [ ] **Étape 3 : commit** des éventuels correctifs de la revue ; ne pas pousser.

### Task 10: Rôle dédié pour les écrans du principal

**Décision utilisateur (2026-12-23)** : remplacer l'exigence ROLE_ADMIN des écrans du principal par un rôle dédié, donné au premier gestionnaire du principal. (Annule la décision « voulu » du matin.)

**Files:** migration `V35__role_gestionnaire_principal.sql` (même modèle que V33), `SecurityConfig`, `FicheAcces.estAdminPrincipal`/contrôleurs `DemandesPartenariatPrincipalController` et `DemandeServeurPrincipalController`, `PremierManagerService`/`ManagersService`, tuile `AppsAdvice`, spec (retirer la phrase « droits des écrans du principal »).

**Interfaces:**
- Nouveau rôle `ROLE_GESTIONNAIRE_PRINCIPAL`, attribué automatiquement au premier gestionnaire créé pour le principal (`PremierManagerService`), attribuable ensuite par un ADMIN ; jamais attribuable par un manager client (cf. règle V33 pour ROLE_GESTIONNAIRE_PARTENAIRE).
- Les 6 routes `/intra/demandes-partenariat**` et `/intra/licence/nouveau-serveur**` : accès = (ROLE_ADMIN **ou** ROLE_GESTIONNAIRE_PRINCIPAL) ET `estAdminPrincipal()` (société active = société principale du serveur, ou accès historique ADMIN sans société active). Le rôle seul ne suffit JAMAIS : un porteur du rôle dans une autre société est refusé (403).
- La tuile `AppsAdvice` et les liens suivent la même règle.

- [ ] Tests d'abord (vus échouer) : porteur du rôle + société principale = accès ; porteur du rôle dans une autre société = 403 ; porteur sans société active = 403 ; ADMIN comme avant ; manager client ne peut pas attribuer le rôle ; premier gestionnaire créé reçoit le rôle ; migration ne touche aucune donnée existante hors ajout du rôle ; CSRF inchangé.
- [ ] Implémenter, lancer les suites touchées (une commande Maven à la fois), commiter.

### Task 11: Enregistrement automatique du serveur approuvé

**Décision utilisateur (2026-12-23)** : « Enregistrement auto » — quand la société globale (ADMIN_SERVEUR) **approuve** une demande de nouveau serveur, le Maître crée tout seul la fiche serveur + sa licence, avec le demandeur comme futur partenaire principal (SIREN, raison sociale, e-mail de la demande → `PartenairePrincipalMaitreService.definir`). L'installation réelle de la machine reste manuelle. Cela remplace le « choix B » (le demandeur ne devenait pas principal) ; le refus reste possible.

**Files:** `DemandeServeurAdminController` (action « approuver » à côté de refuser), un service Maître `DemandeServeurService.approuver(id, auteur)` appelant les services existants de création de serveur/licence et de désignation du principal, migration `V36__demandes_serveur_approuvee.sql` si une colonne (serveur créé, date) est nécessaire, gabarit `demandes-serveur.html`, spec.

**Interfaces:**
- `approuver` : réservé à ROLE_ADMIN_SERVEUR, auteur de session, une seule fois (verrou + statut RECUE → TRAITEE), transaction unique : si la création ou la désignation échoue (SIREN déjà principal d'un autre serveur, société d'un autre type, e-mail déjà utilisé), RIEN n'est écrit, la demande reste RECUE et l'écran affiche un message fixe (jamais un texte technique).
- Un SIREN ne peut être principal de deux serveurs (règle existante de la désignation) ; l'ancien « marquer traitée à la main » reste disponible pour le cas où le serveur est créé hors de cet écran.
- La création de serveur réutilise le chemin existant de l'écran `/intra/licence/serveurs` (aucune nouvelle logique de licence dupliquée) ; la licence ouverte est du même type que celle d'une création manuelle ; clé API générée par le mécanisme existant, jamais affichée dans les journaux ni renvoyée au demandeur.
- Garde pluggable : `ApprobationServeur` (interface, implémentation actuelle = approbation manuelle par l'ADMIN_SERVEUR) pour brancher plus tard un paiement/une règle automatique sans toucher au reste.

- [ ] Tests d'abord (vus échouer) : approbation crée serveur+licence+principal désigné ; double approbation impossible (concurrence) ; échec partiel = rien d'écrit ; simple ADMIN = 403 ; auteur de session ; SIREN déjà principal ailleurs = refus propre ; XSS ; aucune clé API dans la réponse/journal.
- [ ] Implémenter, lancer les suites touchées, commiter.
