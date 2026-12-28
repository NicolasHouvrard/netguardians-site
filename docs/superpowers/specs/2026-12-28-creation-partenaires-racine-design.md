# Création des partenaires : une racine, une conversion depuis la fiche client, des sous-partenaires

Refonte du parcours de création des partenaires et de ses écrans. Conception issue du brainstorming du 2026-12-28.

## Intention

Aujourd'hui (v1.47), pour avoir un partenaire il faut passer par l'écran d'administration « Créer un partenaire »
(plugin `partenaires`) : on y saisit une société complète (SIREN, TVA, raison sociale, premier utilisateur) qui devient
EN MÊME TEMPS cliente du partenaire principal, donc la même société est saisie deux fois d'une certaine façon. La
conversion d'un client en partenaire existe dans le cœur mais n'a aucun écran sur la fiche client. La société globale du
Maître n'est qu'une société « ni cliente ni partenaire » choisie dans le registre : pour avoir un partenaire principal
utilisable, on est donc obligé d'en créer un ailleurs (et le formulaire du plugin « demandes » est inutilisable sur le
Maître).

Le propriétaire veut :
1. que la **société globale soit elle-même la racine des partenaires** (capacité partenaire, tenant public, aucun nouveau
   tenant) ;
2. qu'un partenaire se crée **depuis la fiche d'un client** (« En faire un partenaire », avec son tenant) : une société
   se saisit une seule fois, comme client, puis devient partenaire ;
3. qu'**un partenaire puisse créer un sous-partenaire** de la même façon, depuis la fiche de SES clients ;
4. que ce droit de créer des partenaires soit **accordé par le parent** (décision du propriétaire : option A) : par défaut
   seule la racine l'a.

## Objectifs / non-objectifs / anti-objectifs

- Objectifs : parcours « racine » (déclarer ou activer la société globale) ; bouton « En faire un partenaire » sur la
  fiche client ; conversion ouverte à tout partenaire autorisé sur ses clients directs ; droit `partenaires.creer` accordé
  par le parent (interrupteur dans l'écran des partenaires) ; retrait de l'écran « Créer un partenaire ».
- Non-objectifs : suppression du contrat `GestionPartenairesContrat.creerPartenaire` (il reste dans le cœur, seulement
  retiré des écrans) ; changement de la règle d'appartenance des fiches ; plafonds de licence ou de facturation par
  partenaire ; déplacement d'un client d'un partenaire à un autre ; conversion inverse (partenaire → client).
- Anti-objectifs : un partenaire ne convertit jamais le client d'un autre partenaire ; un partenaire sans `partenaires.creer`
  ne crée jamais de tenant ; aucun droit existant n'est retiré ; la société d'un client converti reste cliente de son parent.

## Contraintes

- Cœur : `ConversionClientEnPartenaireService` (aujourd'hui : seulement pour un client du partenaire PRINCIPAL ; refuse une
  société GLOBALE ou déjà PARTENAIRE), `SocieteGlobaleService`/`SocieteGlobaleAdminController`
  (`/intra/licence/societe-globale`, Maître seulement, rôle ADMIN Serveur), `CreationPartenaireService` (tenant, premier
  manager, droits de départ, état), droits en trois couches (`DroitsService` : plafond, réglage de rôle, rôles de
  l'utilisateur), `AnnuaireClientsContrat`/`GestionPartenairesContrat` (SDK), plugin `partenaires` (ADMIN, `/p/partenaires/**`),
  plugin `clients` (fiche client, emplacements `client.fiche.*` de la v1.44).
- Le cœur ne se redéploie pas à chaud : cette refonte est livrée par une nouvelle version du cœur et une nouvelle version du
  plugin `partenaires`.
- Tout droit nouveau est livré par migration idempotente, sans retrait (même discipline que V40). Dépôt public : aucune
  description de faille non corrigée.
- Une conversion écrit : tenant (schéma), capacité, appartenance du manager, droits, état : une seule transaction, tous les
  refus métier avant la première écriture.

## Approches considérées

- **A. Conversion ouverte à tout partenaire par un contrat, bouton fourni par le plugin `partenaires` sur la fiche client
  (CHOISIE)** : réutilise `ConversionClientEnPartenaireService` généralisé, les emplacements de la v1.44 (bouton sur la
  fiche), et le mécanisme de droits en couches.
- B. Bouton directement dans le gabarit du plugin `clients` : couple `clients` aux partenaires et ne profite pas des
  emplacements. Écartée.
- C. Garder « Créer un partenaire » et ajouter la conversion à côté : conserve la redondance dénoncée. Écartée.

## Conception

### 1. Racine : la société globale devient partenaire racine

- Écran `/intra/licence/societe-globale` (Maître, ADMIN Serveur). Deux situations :
  - **Aucune société globale désignée** : formulaire « Déclarer ma société » (SIREN, TVA facultatif, raison sociale).
    En une transaction : société au registre (si elle n'existe pas), capacité GLOBALE **et PARTENAIRE**, propriétaire = le
    **tenant public du Maître** (le tenant de l'administrateur courant, celui du schéma `public` ; **aucun nouveau schéma**),
    appartenance de l'administrateur courant comme manager partenaire, droits de départ du partenaire (modèle de droits,
    dont `demandes.*`) + `partenaires.creer`, état `ACTIF`.
  - **Société globale déjà désignée (cas du Maître actuel s'il en a une)** : bouton « Faire de la société globale la racine
    des partenaires », qui applique la même activation de façon idempotente à la société existante (ajoute les capacités
    et droits manquants, jamais l'inverse).
- La société globale n'est plus « ni cliente ni partenaire » : les règles du cœur qui excluent GLOBALE de PARTENAIRE
  (`estEligible`, conversion, V40, `PartenaireReferentService`) sont revues pour accepter GLOBALE + PARTENAIRE tout en
  refusant toujours qu'une société cliente devienne globale. `partenaireDefaut()` du Maître reste la société globale, qui a
  maintenant la capacité partenaire (le formulaire public du plugin « demandes » redevient utilisable).
- Le choix d'une société « vierge » existante par SIREN reste possible (compatibilité) mais n'est plus nécessaire.

### 2. Conversion d'un client en partenaire, depuis sa fiche

- Nouveau contrat SDK (méthode de `AnnuaireClientsContrat`, ou contrat dédié si plus clair) :
  `convertirClientEnPartenaire(clientSocieteId, email, nom, raisonSociale)` → résultat à issues fermées (`CONVERTI`,
  `REFUSE`, `ADRESSE_UTILISEE`...). L'identité vient de la requête (jamais d'un identifiant de partenaire en paramètre).
  Le cœur vérifie : droit `partenaires.creer` de l'utilisateur sur sa société (couches) ; la société cible est **cliente
  DIRECTE de la société de l'identité** (aujourd'hui : cliente du principal ; généralisé) ; elle n'est ni GLOBALE ni déjà
  PARTENAIRE ; l'adresse n'appartient pas à un compte étranger à la société. Refus identique (neutre) pour « inconnue »,
  « d'un autre », « sans droit ».
- `ConversionClientEnPartenaireService.convertir` est généralisé : le référent attendu est le partenaire appelant (au lieu
  de `partenaireDefaut()`) ; le reste est inchangé (tenant créé, capacité PARTENAIRE, société cliente conservée, manager
  désigné avec rôles manager et manager partenaire, droits de départ au plafond et au rôle manager partenaire, état).
  La demande de partenariat acceptée par le principal continue d'appeler la même méthode avec le principal.
- Le **plafond du nouveau partenaire** est inclus dans celui de son parent (règle d'appartenance et de plafonds existante) ;
  ses droits de départ sont le modèle des partenaires, sans `partenaires.creer` (il l'obtient de son parent).

### 3. Bouton et page « En faire un partenaire »

- Fourni par le plugin `partenaires` (nouvelle version 1.2.0) via l'emplacement `client.fiche.boutons`
  (`ext.N=client.fiche.boutons|En faire un partenaire|/convertir/{id}|partenaires.creer|30`). Le bouton n'apparaît que pour
  un utilisateur qui a `partenaires.creer` ET dont la société est le parent direct du client ET dont le client n'est pas
  déjà partenaire (le filtre d'affichage est un confort : la route re-contrôle tout).
- Page `/p/partenaires/convertir/{id}` : rappel de la société (SIREN, raison sociale en lecture), choix du **contact
  désigné** (un membre existant de la société, ou nom + courriel), raison sociale du tenant préremplie. POST → contrat ;
  succès ⇒ retour à la fiche client avec un message ; refus ⇒ message neutre. Pages 403/404 fixes identiques.
- Texte d'aide : « Cette société reste votre cliente et devient aussi votre partenaire ; elle aura son propre espace. »

### 4. Droit `partenaires.creer` accordé par le parent

- Nouveau droit `partenaires.creer` (sur la société du partenaire). Livré par migration idempotente (insertion seulement) :
  accordé à la racine (activation) ; **n'est PAS dans le modèle de départ des nouveaux partenaires** ; accordable ensuite par
  le parent.
- Écran des partenaires (plugin `partenaires`, ADMIN) : sur chaque partenaire, un interrupteur « Autoriser à créer des
  partenaires » (ajoute ou retire `partenaires.creer` au plafond et au rôle manager partenaire du partenaire concerné). Ce
  droit ne se délègue pas au-delà du plafond du parent : un parent ne peut pas accorder un droit qu'il n'a pas (règle de
  `DroitsService`). Le Maître (ADMIN Serveur) administre la racine ; un partenaire autorisé à créer gère ses propres
  sous-partenaires depuis sa liste. Retirer `partenaires.creer` ne supprime jamais un partenaire déjà créé.

### 5. Retrait de l'écran « Créer un partenaire »

- Le plugin `partenaires` 1.2.0 retire les routes `GET /nouveau` et `POST /` (et le gabarit `partenaire-form.html`) ; la
  liste affiche à la place un texte d'aide (« Pour créer un partenaire : créez d'abord un client, puis ouvrez sa fiche et
  cliquez sur *En faire un partenaire* »). Les écrans de liste, de modèle de droits et de clients d'un partenaire restent.
- `GestionPartenairesContrat.creerPartenaire` reste dans le cœur (utilisé par les services et les tests) mais n'est plus
  appelé par aucun écran.

### 6. Données et déploiement

- Migration `V41` (numéro à confirmer) : droit `partenaires.creer` dans les tables de droits uniquement pour la société
  globale **si** elle existe déjà et a la capacité PARTENAIRE (idempotent, aucun retrait) ; l'activation de la racine est
  faite par l'écran, jamais par migration (elle crée des capacités et un manager).
- Déploiement : cœur d'abord (contrats, migration, règles), puis plugin `partenaires` 1.2.0 (jar à signer et publier depuis
  le poste de signature). Tant que le plugin 1.2.0 n'est pas publié, l'ancien écran continue de fonctionner.

## Décisions du concepteur (suite à la relecture)

Marquées « mon choix » : l'utilisateur peut les corriger.

1. **Qui gère l'interrupteur `partenaires.creer` (mon choix, version 1)** : seul l'ADMIN Serveur du **Maître** (la racine) accorde
   ou retire `partenaires.creer`, pour n'importe quel partenaire, depuis l'écran ADMIN existant du plugin `partenaires`
   (les gardes `adminDuMaitre()` de `GestionPartenairesContratImpl` restent). Un partenaire autorisé crée ses sous-partenaires
   par le bouton de la fiche client, mais **ne re-délègue pas** ce droit à ses sous-partenaires et n'a pas de liste « mes
   partenaires » en 1.2.0 (suite possible). Aucune nouvelle méthode de contrat de gestion n'est ouverte aux non-Maîtres :
   seul le contrat de conversion (point 3 de la conception) est ouvert, et il est filtré par l'identité.
2. **Plafond du fils inclus dans celui du parent (mon choix, à écrire)** : `DroitsService` ne vérifie aujourd'hui que
   « réglage du rôle ⊆ plafond de la même société ». La conversion ajoute au plafond du nouveau partenaire **seulement les
   droits du modèle que le parent possède lui-même dans son plafond** (jamais plus que le parent) ; ce qui manque est omis et
   journalisé (sans texte utilisateur). Le droit `partenaires.creer` n'est jamais donné par la conversion ; il vient du
   Maître (interrupteur) et uniquement si le parent l'a (sinon refus).
3. **Droit de l'utilisateur et société de session (mon choix)** : `partenaires.creer` est évalué par les trois couches sur la
   **société de session** de l'utilisateur (l'identité courante), comme aujourd'hui pour `clients.lire`. Un utilisateur à deux
   appartenances (client et partenaire) choisit sa société dans le sélecteur ; le bouton n'est montré (et la route n'accepte)
   que lorsque la société de session est le **parent direct** du client. L'activation de la racine rattache comme manager
   partenaire l'**administrateur qui l'exécute** ; les autres administrateurs s'ajoutent par les écrans de gestion des
   managers existants. Aucune règle « ADMIN Serveur contourne les droits » n'est ajoutée.
4. **Racine : règles à relâcher (mon choix)** : la première tâche de l'implémentation dresse la **liste exhaustive** des
   contrôles qui excluent GLOBALE de PARTENAIRE (`SocieteGlobaleService.designer/estEligible`,
   `PartenaireReferentService.rattacher`, `ConversionClientEnPartenaireService.convertir`, V40, `DemandePartenariatService`,
   `CreationPartenairePrincipalService`, `AttributionCapacitesClients`, tests) et la relâche **uniquement** pour la société
   globale : une société CLIENTE ne devient jamais globale, une société globale ne devient jamais CLIENTE. Le tenant de la
   racine est celui de l'administrateur qui l'active : l'activation **refuse** si ce tenant n'est pas le tenant public du
   Maître (schéma `public`), ou si la société a déjà un autre tenant propriétaire (message neutre) ; `proprietaireTenantId`
   d'une globale existante à `null` est complété, jamais remplacé.
5. **Serveurs non-Maître (mon choix)** : la conversion s'exécute sur le serveur où se trouve la fiche du client et y crée le
   tenant local ; elle est supportée sur tout serveur à plateforme active. La **visibilité des sous-partenaires par le
   Maître** et la synchronisation du registre sont **hors périmètre** (suite). `DemandePartenariatService` continue
   d'appeler la conversion avec le partenaire principal.
6. **Contact désigné (mon choix)** : la page saisit nom + courriel seulement ; si l'adresse est celle d'un membre de la société,
   il est promu (comportement existant) ; aucune liste de membres n'est exposée. Toute erreur de conversion visible par
   l'utilisateur est **un seul message neutre** (« Cette conversion n'a pas pu être effectuée. Vérifiez l'adresse et vos
   droits. ») : `ADRESSE_UTILISEE`, `REFUSE`, société inconnue ou d'un autre : même réponse ; les causes distinctes ne vont
   qu'au journal serveur.
7. **Migration et droit (mon choix)** : pas de migration de données pour `partenaires.creer` (l'activation de la racine le
   pose) ; le réalisateur vérifie `DroitsService.valider` (format du droit) et ajoute la constante si un registre existe.
   Si une migration devient nécessaire, prendre le premier numéro libre à ce moment-là (V41 non garanti).
8. **Compatibilité (mon choix)** : le plugin `partenaires` 1.2.0 déclare `coeur-min=0.0.0` comme les autres (non appliqué) ; la
   route de conversion attrape l'indisponibilité du contrat (503) et affiche un message neutre ; ordre de déploiement : cœur
   d'abord. `{id}` du bouton est l'identifiant de société du client (`idEntite` de la fiche, remplacé par
   `EmplacementsService`).

## Laissé au réalisateur

Nom exact du contrat et des issues, numéro de migration, mise en page de la page de conversion, détection du tenant public
(table `tenants`, schéma `public`), gestion du cas « l'administrateur courant a déjà une appartenance », tests de
migration et d'activation idempotente, documentation.

## Hors périmètre / suites

Déplacement d'un client entre partenaires ; conversion partenaire → client ; plafonds de sous-partenaires par licence ;
suppression de `creerPartenaire` du contrat ; écran d'administration du Maître pour voir l'arbre complet des partenaires.
