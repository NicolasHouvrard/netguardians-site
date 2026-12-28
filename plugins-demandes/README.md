# plugins-demandes — plugin « demandes » (squelette et persistance)

Premier plugin réel de la plateforme à avoir **sa propre base de données**. Il gère les demandes d'un client à son
partenaire (assistance, devis, intervention, commande, autre). Spec : `docs/superpowers/specs/2026-12-27-plugin-demandes-design.md`.

Livré : manifeste, migration, entités et dépôts, service de domaine (règles, références `D-AAAA-NNNNNN`), pages du partenaire
et du client, contributions aux écrans des autres et contrat `DemandesContrat` (sections ci-dessous). Le formulaire public
(`pub.1`) vient dans une tâche suivante : son chemin déclaré ne répond pas encore.

## Modèle (schéma `plugin_demandes`, migration `db/plugin/demandes/V1__demandes.sql`)

- `demande` : référence unique, `partenaire_societe_id` (propriétaire), `client_societe_id` (nul tant que non rattachée),
  coordonnées du demandeur inconnu, titre (200), description (10 000), `type`, `canal`, `priorite`, `statut`,
  `cree_par_user_id`, `assigne_user_id`, dates.
- `message` : `demande_id`, `visibilite` (`PUBLIC` ou `PRIVE`), auteur, contenu en texte brut (5 000), date.
- `type` : texte extensible (50 max), la base ne contrôle que la forme `^[A-Z][A-Z0-9_]{0,49}$` ; `TypeDemande` liste les
  valeurs de base que propose le service. `canal`, `statut`, `priorite`, `visibilite` : valeurs fermées par `CHECK`.
- Séquence `demande_reference_seq` pour des références uniques sous concurrence (le service formatera). **La référence est
  globale** (un client peut en déduire le volume de la plateforme) ; une numérotation par partenaire pourra venir.
- **Aucune clé étrangère vers le cœur** (sociétés et utilisateurs sont de simples identifiants). La clé message -> demande
  n'a pas de `ON DELETE CASCADE`.
- **Une demande ne se supprime jamais** : on l'annule (`ANNULEE`). Les dépôts n'étendent que `Repository` (via
  `DepotSansSuppression`, qui n'expose que `save`) : aucune méthode `delete*` n'existe, et aucune lecture nue
  (`findById`, `count`...) : toute lecture de demande porte `partenaireSocieteId`. Les messages n'ont que deux lectures,
  `messagesPublicsDeLaDemande` (visibilité PUBLIC figée, seule utilisable côté client) et
  `messagesDeLaDemandePourLePartenaire` (notes internes comprises, jamais pour une route client). Des tests par
  réflexion le garantissent.

## Droits

`demandes.lire` (partenaire : liste, fiche client, accueil) et `demandes.client` (espace client : « Mes demandes »).
Chaque route devra vérifier elle-même le droit et borner la lecture au partenaire de l'identité (les dépôts sont écrits
pour cela : toute requête porte `partenaireSocieteId`).

## Contributions aux écrans des autres (`ContributionsController`)

Déclarées au manifeste (`ext.1` à `ext.3`, droit `demandes.lire`) ; chaque route passe par `DemandeService` (droit PUIS
rattachement du client au partenaire de l'identité), répond **seulement aux requêtes HTMX ordinaires** (sinon 404, sans
appel du service), et donne la **même 404** pour un client inconnu, d'un autre partenaire ou un identifiant mal formé
(`;` compris) ; sans droit ni identité : 403 à corps fixe. Le noyau retire le conteneur sur toute réponse non 2xx.

- `GET /p/demandes/bandeau/{id}` : indicateur « Demandes en cours : N » (nouvelles + en cours du client), avec un lien vers
  `/p/demandes/liste?client={id}` (page réelle qui accepte ce filtre ; état « attention » si N > 0).
- `GET /p/demandes/onglet/{id}` : les 10 demandes les plus récentes du client (référence, titre, statut, date, lien vers
  `/p/demandes/{idDemande}`), « Voir les N demandes » si d'autres existent, et le bouton « Nouvelle demande »
  (`/p/demandes/nouvelle?client={id}`), affiché seulement à qui a `demandes.creer`. La page de création ne pré-remplit le
  client que s'il figure dans la liste des clients du partenaire (la création re-contrôle le rattachement).
- `GET /p/demandes/widget` : carte « Demandes à traiter » (`DemandeService.aTraiter`) : nouvelles et en cours **non
  assignées ou assignées à moi**, total et les 5 plus récentes, du seul partenaire de l'identité.

Aucun message (privé ou public), aucune description, aucune coordonnée du demandeur ni assigné n'apparaît dans ces
fragments : seulement des compteurs et des lignes référence/titre/statut/date.

## Contrat fourni : `DemandesContrat` (`DemandesContratImpl`)

Bean du plugin (`@Component`) : le registre du cœur le repère par `getBeansOfType` dans le contexte du plugin et le publie
derrière son proxy (`ContratIndisponibleException` avant l'installation et après l'arrêt). Aucune règle propre : tout passe
par `DemandeService`, qui lit l'identité de la requête (le contrat ne reçoit aucun identifiant d'utilisateur ni de
partenaire).

- `creerDemande(CreationDemande)` : mêmes règles que la création par le partenaire (droit `demandes.creer`, client
  rattaché, type/titre/description validés). **Canal** : seuls `TELEPHONE` et `COURRIEL` (comme un partenaire qui saisit la
  demande) ; `ESPACE_CLIENT`, `SITE_WEB`, toute autre valeur ou l'absence de canal : `IllegalArgumentException`.
- `demandesDuClient(client, limite)` : droit `demandes.lire` + rattachement ; `limite` bornée à **50** (`< 1` refusé) ;
  `DemandeResume` = identifiant, référence, titre, type, statut, date (ni message, ni description, ni coordonnées).
- `compterEnCours(client)` : nouvelles + en cours.
- Refus (sans identité, sans droit, client inconnu ou d'un autre partenaire) : `SecurityException` à message fixe, le même
  pour toutes les causes ; saisie invalide : `IllegalArgumentException`. Le refus de sécurité passe avant la validation.

## Construire et tester

```
JAVA_HOME=<Java 25> mvn -q -f plugins-demandes/pom.xml test      # sans base de données
JAVA_HOME=<Java 25> mvn -q -f plugins-demandes/pom.xml package   # produit target/demandes-1.0.0.jar (non publié)
```

Le test d'intégration `PluginDemandesIT` (dans le cœur, **pas en CI**) installe ce jar par le `PluginManager` sur la base
locale : migration, contexte JPA (`validate`), enregistrement/relecture, réinstallation, absence de fuite de chargeur.

## Non publié

Aucun jar ni signature n'est versionné, et le plugin n'est ajouté à aucune liste de plugins installés.
