# plugins-demandes — plugin « demandes »

Premier plugin réel de la plateforme à avoir **sa propre base de données**. Il gère les demandes qu'un client adresse à son
partenaire (assistance, devis, intervention, commande, autre) : le partenaire les reçoit, les traite et discute avec le
client ; le client suit ses demandes depuis son espace ; un visiteur anonyme peut écrire par le formulaire du site.
Spec : `docs/superpowers/specs/2026-12-27-plugin-demandes-design.md`.

## À quoi il sert

- **Partenaire** : liste filtrable des demandes de son périmètre, fiche avec discussion, création d'une demande reçue par
  téléphone ou par courriel, actions du traitant (statut, priorité, type, rattachement à un client, prise en charge).
- **Client** : « Mes demandes » (liste, création, fiche, réponses publiques).
- **Visiteur** : formulaire public (widget `pub.1`) qui crée une demande au nom du partenaire principal du serveur.
- **Autres plugins** : contributions aux écrans (fiche client, accueil) et contrat `DemandesContrat`.

## Modèle de données (schéma `plugin_demandes`, migration `db/plugin/demandes/V1__demandes.sql`)

- `demande` : référence unique `D-AAAA-NNNNNN`, `partenaire_societe_id` (propriétaire), `client_societe_id` (nul tant que la
  demande n'est pas rattachée), coordonnées du demandeur inconnu (nom, courriel, téléphone), titre (200), description
  (10 000), `type`, `canal`, `priorite`, `statut`, `cree_par_user_id`, `assigne_user_id`, dates, `version` (verrou
  optimiste).
- `message` : `demande_id`, `visibilite`, auteur (identifiant et libellé de rôle), contenu en texte brut (5 000), date.
  Le **journal d'audit** de la demande (création, statut, prise en charge, rattachement...) est stocké comme des messages
  système PRIVÉS ; il ne compte pas dans le plafond de 500 messages de discussion (plafond dur de 2 000 messages au total ;
  au-delà, le journal s'arrête avec une dernière entrée « journal saturé »).
- **Aucune clé étrangère vers le cœur** : sociétés et utilisateurs ne sont que des identifiants.
- **Une demande ne se supprime jamais** : on l'annule (`ANNULEE`). Les dépôts n'étendent que `Repository` (via
  `DepotSansSuppression`, qui n'expose que `save`) : aucune méthode `delete*` et aucune lecture nue (`findById`, `count`...) ;
  toute lecture de demande porte `partenaireSocieteId`. Des tests par réflexion le garantissent.

### Valeurs

| Champ | Valeurs |
| --- | --- |
| `statut` | `NOUVELLE`, `EN_COURS`, `TERMINEE`, `ANNULEE` (valeurs fermées par `CHECK`) |
| `type` | texte extensible (50 caractères max, forme `^[A-Z][A-Z0-9_]{0,49}$` contrôlée par la base) ; le service propose `ASSISTANCE`, `DEVIS`, `INTERVENTION`, `COMMANDE`, `AUTRE` (absent : `AUTRE`) |
| `canal` | `TELEPHONE`, `COURRIEL`, `ESPACE_CLIENT`, `SITE_WEB` (valeurs fermées) |
| `priorite` | `BASSE`, `NORMALE` (défaut), `HAUTE`, `URGENTE` (valeurs fermées) |
| `visibilite` (message) | `PUBLIC`, `PRIVE` |

Le canal est fixé par l'entrée de la demande : `ESPACE_CLIENT` pour une création dans l'espace client, `SITE_WEB` pour le
formulaire public, `TELEPHONE` ou `COURRIEL` quand le partenaire (ou un autre plugin par le contrat) la saisit.
**`COURRIEL` se saisit à la main** : aucune boîte de courriel n'est lue en 1.0.0.

## Droits et livraison

| Droit | Donne |
| --- | --- |
| `demandes.lire` | partenaire : liste, fiche (messages publics), comptages, accueil, fiche client ; message PUBLIC |
| `demandes.creer` | partenaire : créer une demande |
| `demandes.traiter` | partenaire : actions (statut, priorité, type, rattachement, prise en charge), notes PRIVÉES et lecture des notes internes |
| `demandes.client` | client : « Mes demandes » de sa société |

Les droits sont indépendants (un traitant sans `lire` peut agir par identifiant mais ne lit ni liste ni fiche). **Ils sont
livrés par la migration V40 du cœur** (`V40__droits_demandes.sql`), pas par le plugin : elle ajoute `demandes.lire|creer|traiter`
au modèle `modele_droits_partenaire` (nouveaux partenaires), crée `modele_droits_client` avec `demandes.client` (nouveaux
clients), et accorde les droits aux sociétés existantes (plafond, et réglage du rôle gestionnaire quand il existe). Elle ne
retire ni ne modifie aucun droit existant.

**Déploiement : la migration V40 du cœur doit être appliquée AVANT l'installation du jar du plugin** (déployer d'abord le
cœur qui la contient). Sans elle, personne n'a les droits `demandes.*` et le plugin refuse tout.

## Pages et routes

Servies par le noyau sous `/p/demandes` (session et CSRF côté noyau) :

| Route | Rôle |
| --- | --- |
| `GET /liste` | liste du partenaire (filtres statut, « à moi », client, texte ; pagination bornée) |
| `GET/POST /nouvelle` | création par le partenaire (`?client=` pré-remplit un client de son annuaire) |
| `GET /{id}` | fiche de la demande et discussion ; `POST /{id}/message`, actions du traitant |
| `GET /mes-demandes`, `/mes-demandes/nouvelle`, `/mes-demandes/{id}` | espace client |

Menu : « Demandes » (partenaire, droit `demandes.lire`) et « Mes demandes » (client, droit `demandes.client`). Chaque route
délègue au `DemandeService`, qui contrôle le droit PUIS le rattachement avant toute lecture ou écriture ; l'utilisateur et
la société viennent EXCLUSIVEMENT de l'identité de la requête, jamais d'un paramètre. « Inconnue », « d'un autre
partenaire » et « d'un autre client » donnent la **même 404**. La fiche de la demande offre les emplacements
`demande.fiche.bandeau`, `demande.fiche.onglets` et `demande.fiche.boutons` pour d'autres plugins.

## Discussion publique et privée : qui voit quoi

- Le **partenaire** (`lire`) écrit des messages PUBLICS ; avec `traiter` il écrit aussi des notes PRIVÉES (jamais montrées
  au client) et les lit. Une demande sans client n'accepte que des notes internes.
- Le **client** ne voit que les messages PUBLICS, via une lecture qui fige la visibilité (il n'existe aucun chemin client vers
  un message privé ni vers le journal) ; il ne peut écrire qu'en public. Il ne voit ni assigné, ni priorité interne, ni
  coordonnées du demandeur.
- Une demande annulée n'accepte plus de message. Une réponse du client sur une demande `TERMINEE` la remet `EN_COURS`.
- Les textes sont du texte brut, affichés échappés ; les caractères de contrôle et les caractères de format Unicode
  trompeurs (bidirectionnalité, largeur nulle, séparateurs de ligne, opérateurs invisibles) sont refusés, avec un message
  d'erreur neutre. Les liaisons U+200C et U+200D restent permises (persan, écritures indiennes).
- Les listes de choix de clients (filtre, création, rattachement) ne sont proposées qu'à qui a `clients.lire` ou
  `demandes.traiter` ; sinon l'écran n'affiche que « Société n° X ».

## Formulaire web public (`pub.1`)

`GET /pub/demandes/formulaire` (affichage) et `POST /pub/demandes/envoyer` (envoi), par la passerelle des widgets publics du
cœur, pour des visiteurs **anonymes**. Protections :

- côté cœur, AVANT le plugin : taille du corps, jeton signé (`_jeton`, durée de vie et âge minimal), champ piège `site_web`,
  limites de débit par adresse, par bloc et globale (voir `docs/plateforme-plugins-local.md`, « Widgets publics ») ;
- côté plugin : aucune identité lue ; validation stricte (nom, courriel valide, téléphone facultatif, type, titre,
  message de 5 000 caractères au plus, compté après normalisation des fins de ligne et rognage) ; saisie réaffichée
  échappée ; réponse identique que le courriel corresponde ou non à un compte (aucun rapprochement, aucun courriel envoyé) ;
- la demande est créée au nom du **partenaire principal** (`PartenairePrincipalContrat`), canal `SITE_WEB`, **sans client**,
  statut `NOUVELLE` ; sans partenaire principal (absent, ambigu, bloqué ou en erreur) : page « service indisponible » et
  aucune écriture. Le partenaire la rattache ensuite à un client. **Sur un serveur dont le partenaire principal n'a pas la
  capacité partenaire (par exemple la société globale du Maître), le formulaire répond « service indisponible »** : le
  noyau ne propose jamais une société sans cette capacité comme partenaire principal.

## Contributions aux écrans des autres (`ContributionsController`)

Déclarées au manifeste (`ext.1` à `ext.3`, droit `demandes.lire`) ; chaque route passe par `DemandeService`, répond
**seulement aux requêtes HTMX ordinaires** (sinon 404), et donne la même 404 pour un client inconnu, d'un autre partenaire ou
un identifiant mal formé ; sans droit ni identité : 403 à corps fixe.

- `GET /p/demandes/bandeau/{id}` (`client.fiche.bandeau`) : « Demandes en cours : N » (nouvelles + en cours du client), avec un
  lien vers `/p/demandes/liste?client={id}`.
- `GET /p/demandes/onglet/{id}` (`client.fiche.onglets`) : les 10 demandes les plus récentes du client, « Voir les N
  demandes » si d'autres existent, et « Nouvelle demande » pour qui a `demandes.creer`.
- `GET /p/demandes/widget` (`accueil.widgets`) : carte « Demandes à traiter » (nouvelles et en cours, **non assignées ou
  assignées à moi**, total et 5 plus récentes). Le lien « Voir toutes les demandes » mène à la liste complète : la liste n'a
  pas de filtre équivalent au compteur de la carte.

Aucun message, description, coordonnée du demandeur ni assigné n'apparaît dans ces fragments.

## Contrat fourni : `DemandesContrat` (`DemandesContratImpl`)

À l'usage d'un **autre plugin** (par exemple devis ou intervention) : il obtient `DemandesContrat` par le registre de contrats
du cœur (un proxy stable ; `ContratIndisponibleException` quand le plugin n'est pas actif) et appelle :

- `creerDemande(CreationDemande)` : mêmes règles que la création par le partenaire (droit `demandes.creer`, client rattaché,
  type/titre/description validés). Canal : seuls `TELEPHONE` et `COURRIEL` ; tout autre canal (ou son absence) donne
  `IllegalArgumentException`. L'entrée du journal de la demande porte la mention fixe « via contrat ».
- `demandesDuClient(client, limite)` : droit `demandes.lire` + rattachement ; `limite` bornée à **50** (`< 1` refusé). Le
  refus de sécurité passe avant la validation de la limite. Le résumé (`DemandeResume`) donne identifiant, référence, titre,
  type, statut, date : ni message, ni description, ni coordonnées.
- `compterEnCours(client)` : nouvelles + en cours.
- `demande(demandeId)` : résumé d'UNE demande (même `DemandeResume`), droit `demandes.lire`, chargée par partenaire de
  l'identité ; inconnue, d'un autre partenaire ou refusée : la même `SecurityException`. Sert à un plugin branché sur
  `demande.fiche.*` à re-contrôler que la demande appartient bien au partenaire de l'utilisateur.

**Identité** : le contrat ne reçoit ni utilisateur ni partenaire ; il lit l'identité de la **requête en cours** et applique
le droit sur la société de cette identité, puis le rattachement du client à ce partenaire. **Limites** : il n'a donc de sens
que dans une requête d'un utilisateur partenaire authentifié (hors requête ou sans droit : refus) ; un traitement de fond
sans identité ne peut pas l'appeler. Refus (sans identité, sans droit, client inconnu ou d'un autre partenaire) :
`SecurityException` à message fixe, le même pour toutes les causes ; saisie invalide : `IllegalArgumentException`.

## Extensions futures (non faites en 1.0.0)

Équipes (affectation à une équipe plutôt qu'à une personne), boîtes de courriel (création automatique de demandes à partir
des courriels reçus, canal `COURRIEL` aujourd'hui saisi à la main), notifications (courriel ou interne au partenaire et au
client), pièces jointes.

## Limites connues

- **Limiteur de création en mémoire** : `LimiteurCreations` (20 créations par heure et par utilisateur connecté) est local à
  l'instance et perdu au redémarrage ; le formulaire public est limité par le cœur (aussi local à l'instance).
- **Référence globale** : `D-AAAA-NNNNNN` suit une séquence unique de la base ; un client peut en déduire le volume de la
  plateforme. Une numérotation par partenaire pourra venir.
- **Pas d'anti-doublon propre au plugin** : deux envois identiques créent deux demandes.
- **Un client est rattaché à un seul partenaire** (celui de sa fiche) ; une demande appartient à un partenaire.
- **Plafonds sans verrou** : le plafond de 500 messages se vérifie avant l'écriture ; deux réponses simultanées peuvent le
  dépasser de peu.
- **Migration V1 modifiée en place avant le premier déploiement** (colonne `version` ajoutée) : une base de développement
  qui avait déjà installé une version antérieure du plugin doit supprimer le schéma (`DROP SCHEMA plugin_demandes CASCADE`).
- Le budget de 16 Ko du corps d'un envoi public se consomme plus vite avec des caractères non ASCII (encodage de formulaire).

## Construire et tester

```
JAVA_HOME=<Java 25> mvn -q -f plugins-demandes/pom.xml test      # sans base de données
JAVA_HOME=<Java 25> mvn -q -f plugins-demandes/pom.xml package   # produit target/demandes-1.0.0.jar (non publié)
```

Le test d'intégration `PluginDemandesIT` (dans le cœur, **pas en CI**) installe ce jar par le `PluginManager` sur la base
locale de test (il refuse de tourner si le nom de la base ne contient pas `test`) : migration, contexte JPA (`validate`),
requêtes réelles, réinstallation, absence de fuite de chargeur, formulaire public par la vraie passerelle, et un
**scénario de bout en bout** (partenaire, client, autre partenaire et autre client simulés par des doublures d'identité et
d'annuaire du cœur ; formulaire web ; contrat `DemandesContrat` ; arrêt puis réinstallation sans perte).

## Non publié

Aucun jar ni signature n'est versionné, et le plugin n'est ajouté à aucune liste de plugins installés.
