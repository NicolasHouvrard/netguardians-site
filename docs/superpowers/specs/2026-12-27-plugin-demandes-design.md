# Plugin « demandes » : suivre les demandes des clients d'un partenaire

Premier vrai plugin métier au-dessus des emplacements (v1.44) et des widgets publics (v1.46). Remplace l'ancien module
« request » retiré au `v1.36` (tables supprimées par V24). Conception issue du brainstorming du 2026-12-27.

## Intention

Un partenaire reçoit des demandes de ses clients (assistance, devis, intervention, commande, autre), par le téléphone,
le site web ou, plus tard, le courriel. Il les suit, les traite et en discute avec le client, en privé entre collègues
et en public avec le client. La demande est la **pièce centrale** : d'autres plugins (devis, intervention, commande)
viendront y poser leurs onglets, bandeaux et boutons, sur le modèle de la fiche client.

## Décisions du propriétaire

- Canaux d'entrée : courriel (prévu, réception plus tard), téléphone, site web.
- Natures : devis, intervention, commande, autre ; extensible par d'autres plugins plus tard.
- Discussion **privée** (équipe du partenaire) et **publique** (visible du client) dans la demande.
- Le formulaire web est un **widget public** de plugin inséré dans une page ; sa demande va au **partenaire principal du
  serveur** et est rattachée ensuite à un client (existant ou créé) par un membre du partenaire.
- Les clients connectés créent aussi leurs demandes depuis leur espace client, à destination de leur partenaire.
- Équipes : un futur plugin « équipes » les fournira ; **pas dans ce chantier**. Une demande n'est jamais supprimée.
- Les boîtes de courriel viendront ensuite par types (Gmail, Microsoft, autres) : **prévoir le canal, rien de plus**.
- Les restes du thème sombre se corrigent quand les écrans migrent vers le socle (nouveaux écrans corrects dès le départ).

## Objectifs / non-objectifs / anti-objectifs

- Objectifs : plugin `demandes` 1.0.0 livrable (schéma propre, pages partenaire et client, tuiles, widget public,
  contributions à la fiche client et à l'accueil, emplacements sur sa propre page de demande, contrat de lecture et de
  création pour les autres plugins), avec droits et isolation entre partenaires et entre clients.
- Non-objectifs : réception automatique de courriels ; plugin et contrat d'équipes ; assignation à une autre personne
  que soi ; courriels de notification ; pièces jointes ; temps passé ; synchronisation entre serveurs ; recherche plein
  texte, export, SLA ; types de demande ajoutés par d'autres plugins (seulement le point d'extension).
- Anti-objectifs : un client ne voit jamais un message privé ni la demande d'un autre client ; un partenaire ne voit
  jamais les demandes d'un autre partenaire ; aucune demande n'est supprimée ; le formulaire public ne donne accès à
  aucune donnée existante.

## Contraintes

- Plateforme : manifeste `plugin.properties` (`entree.N`, `ext.N`, `pub.N`), migrations `db/plugin/demandes/V<n>__*.sql`
  dans le schéma `plugin_demandes` (JPA par plugin), contrats SDK (le type d'un contrat appartient au SDK ou au cœur,
  jamais à un plugin ; le plugin fournit l'implémentation), contrôleurs `/p/demandes/**` (session + CSRF) et un
  contrôleur `@WidgetPublic` sous `/pub/demandes/**` (anonyme, protégé par le cœur).
- Pas de clé étrangère vers les tables du cœur (schémas séparés) : identifiants de sociétés et d'utilisateurs stockés
  comme valeurs, vérifiés par les contrats du cœur à chaque accès.
- Le filtre d'affichage par droit n'est pas une protection : chaque route re-contrôle droit et rattachement.
- Dépôt public : aucune description de faille non corrigée.

## Approches considérées

- **A. Plugin autonome avec contrats d'ouverture minimaux (CHOISIE)** : toutes les données et règles dans le plugin ;
  un contrat `DemandesContrat` (fourni par le plugin) et un contrat `PartenairePrincipalContrat` (fourni par le cœur).
- B. Modèle de demande dans le cœur : remet du code métier dans le cœur, contre la direction « tout est plugin ».
- C. Plugin sans contrat : plus rapide, mais les rattachements des plugins devis, intervention et commande seraient
  figés avant leur contrat. Écartée : le propriétaire a dit « on rajoutera des contrats si besoin », donc le contrat
  reste minimal mais existe.

## Conception

### 1. Modèle de données (schéma `plugin_demandes`)

- `demande` : `id`, `reference` (lisible, ex. `D-2026-000123`, unique), `partenaire_societe_id` (propriétaire),
  `client_societe_id` (nul tant que non rattachée), `demandeur_nom`, `demandeur_email`, `demandeur_telephone`
  (utilisés quand le demandeur n'est pas un utilisateur connu : formulaire web, saisie téléphone),
  `titre` (≤ 200), `description` (≤ 10 000), `type`, `canal`, `priorite`, `statut`, `cree_par_user_id` (nul pour le
  web), `assigne_user_id` (nul), `cree_le`, `maj_le`.
- `message` : `id`, `demande_id`, `visibilite` (`PUBLIC` ou `PRIVE`), `auteur_user_id` (nul), `auteur_nom`, `contenu`
  (≤ 5 000), `cree_le`.
- Valeurs : `type` ∈ ASSISTANCE, DEVIS, INTERVENTION, COMMANDE, AUTRE (colonne texte validée par le plugin, extensible) ;
  `canal` ∈ TELEPHONE, SITE_WEB, ESPACE_CLIENT, COURRIEL (COURRIEL se saisit à la main en 1.0.0) ; `statut` ∈ NOUVELLE,
  EN_COURS, TERMINEE, ANNULEE ; `priorite` ∈ BASSE, NORMALE, HAUTE, URGENTE (le réalisateur reprend les libellés de
  l'ancien module au tag `v1.36` si plus proches). Une demande ne se supprime pas : ni route ni requête de
  suppression ; on l'annule (`ANNULEE`).
- Index : par partenaire + statut, par client, par assigné. Les contenus de message sont du texte brut.

### 2. Droits et visibilité

- Droits côté partenaire (sur la société du partenaire) : `demandes.lire` (voir toutes les demandes du partenaire),
  `demandes.creer`, `demandes.traiter` (changer statut, priorité, type, rattacher à un client, se prendre en charge,
  écrire en privé et lire le privé). Droit côté client (sur la société cliente) : `demandes.client` (voir les demandes de
  SA société, en créer, répondre en public).
- **Droits livrés avec le plugin (décision du propriétaire : option A).** Une migration du cœur, idempotente
  (`ON CONFLICT DO NOTHING`, aucune suppression ni retrait de droit existant) : (1) ajoute `demandes.lire`,
  `demandes.creer`, `demandes.traiter` au modèle de droits des nouveaux partenaires (`modele_droits_partenaire`) ;
  (2) les accorde aux partenaires déjà créés, au plafond de leur société et au réglage de leur rôle manager (mêmes
  tables et mêmes règles que `DroitsService` : le réalisateur lit `DroitsService`, `plafonds_client`, `reglages_manager`
  et reproduit ce que fait `CreationPartenaireService` pour le modèle de départ) ; (3) donne `demandes.client` aux
  sociétés clientes existantes (plafond et rôle manager de la société cliente) ; (4) un **nouveau client** reçoit
  `demandes.client` par défaut : le réalisateur trouve où le cœur fixe les droits d'un client créé
  (`AnnuaireClientsContrat.creerClient`, `CreationClient`, création par inscription) et y ajoute ce droit, ou introduit un
  modèle de droits des clients si rien n'existe, au plus petit coût. La migration est testée sur une base neuve (CI) et
  sur une base peuplée, et relue comme une opération de données sensible (aucun droit n'est jamais retiré).
- Messages `PRIVE` : jamais envoyés à une route client (filtrés côté serveur, requête et vue distinctes, pas de simple
  masquage). Les messages publics d'une demande sont visibles du client et du partenaire.
- Un utilisateur client ne voit que les demandes dont `client_societe_id` est sa société (société de son identité, jamais
  un paramètre de requête). Le partenaire ne voit que `partenaire_societe_id` = sa société. Même réponse 404 pour
  « inconnue » et « d'un autre » (aucune fuite).

### 3. Pages et navigation

- Partenaire (`entree.PARTENAIRE`, droit `demandes.lire`) : tuile « Demandes » ; liste (filtres statut, « à moi »,
  client, recherche simple par référence ou titre), détail avec discussion (formulaire public/privé : l'onglet actif
  décide de la visibilité, par défaut public), actions (statut, priorité, type, se prendre en charge ou se libérer,
  rattacher à un client avec sélection par l'annuaire), création (téléphone, courriel manuel : canal choisi, client
  choisi parmi `clientsDuPartenaire` ou saisie libre).
- Client (`entree.CLIENT`, droit `demandes.client`) : tuile « Mes demandes » ; liste de ses demandes ; détail avec la
  discussion publique seulement ; création ; réponse.
- Les écrans suivent le socle (`socle/layout`), composants et classes du thème, corrects en sombre dès le départ.
- Chaque POST de `/p/` exige le CSRF de session (déjà assuré par le cœur) ; formulaires `hx-post` partout où la page
  est un fragment, `th:action` pour les pages complètes.

### 4. Contributions aux écrans des autres

- `client.fiche.bandeau` : « Demandes en cours : N » (indicateur, lien vers l'onglet) ; `client.fiche.onglets` :
  onglet « Demandes » (liste courte du client, bouton « Nouvelle demande ») ; `accueil.widgets` : carte « Demandes à
  traiter » (nouvelles et en cours qui me sont assignées ou non assignées). Chaque route contrôle droit et rattachement
  (le client de la fiche appartient bien au partenaire de l'utilisateur) ; réponses 404 identiques.
- Emplacements de la page d'une demande, déclarés dans le SDK (`Emplacements`) : `demande.fiche.bandeau`,
  `demande.fiche.onglets`, `demande.fiche.boutons`, appelés par le détail du plugin (`idEntite` = identifiant de la
  demande) : c'est là que viendront les plugins devis, intervention et commande.

### 5. Formulaire web (widget public)

- `pub.1=formulaire|Formulaire de demande|/formulaire|/envoyer` ; contrôleur `@WidgetPublic` ; gabarit conforme
  (`widget-public :: champs`, `hx-post` sur `urlEnvoiPublic`). Champs : nom, courriel, téléphone (facultatif), type (liste
  fermée), titre, message. Validation stricte côté plugin (longueurs, courriel simple, valeurs de liste), réponse 200 avec
  message dans le fragment (confirmation avec la référence ou erreur de saisie avec formulaire réaffiché).
- La demande est créée au nom du **partenaire principal du serveur** (contrat du cœur `PartenairePrincipalContrat`),
  canal `SITE_WEB`, sans client, statut NOUVELLE. Aucun courriel envoyé, aucune donnée existante n'est révélée (le
  courriel saisi n'est pas rapproché d'un compte). Si le partenaire principal est inconnu : le fragment répond « service
  indisponible » sans créer de demande.
- Le plafond du cœur borne les envois ; le plugin ajoute la taille et la validation du contenu.

### 6. Contrats SDK

- `PartenairePrincipalContrat` (nouveau, fourni par le cœur, publié par `PublicationContratsCoeur`) :
  `Optional<Long> societeId()` ; lecture seule, sans identité requise.
- `DemandesContrat` (nouveau, fourni par le plugin `demandes`) : `creerDemande(CreationDemande)` (partenaire, client,
  type, titre, description, canal ; l'appelant a vérifié le droit de son utilisateur ; le plugin revérifie et valide),
  `demandesDuClient(partenaireSocieteId, clientSocieteId, limite)` (résumés : référence, titre, statut, type, dates),
  `compterEnCours(partenaireSocieteId, clientSocieteId)`. Même règle que l'annuaire : simples accès, l'appelant vérifie
  le droit, le plugin applique le rattachement.
- Rien d'autre : ni `EquipesContrat` ni `SourceCourrielContrat` en 1.0.0 (le canal `COURRIEL` et l'assignation à une
  personne suffisent) ; ils s'ajouteront avec les plugins qui les fournissent ou les consomment.

### 7. Sécurité, abus et intégrité

- Toutes les routes : droit puis rattachement, avant toute lecture ou écriture ; identifiants numériques validés ;
  aucune société ni utilisateur lu de la requête pour le périmètre.
- Texte brut échappé partout (`th:text`), jamais `th:utext` ; pas de lien actif dans les messages en 1.0.0.
- Bornes : longueurs, nombre de messages par demande (ex. 500), nombre de demandes créées par utilisateur et par heure
  côté connecté (limiteur simple en mémoire, réglable).
- Journal d'audit minimal : création, changement de statut, rattachement (qui, quand), dans la table des messages comme
  messages système privés.
- Les erreurs ne divulguent rien (pages fixes).

### 8. Livraison

Plugin `plugins-demandes` (module Maven autonome comme `plugins-clients`), manifeste complet, tests (manifeste, contrôleurs
sur MockMvc, gabarits conformes via `ConformiteContribution`, règles d'isolation, migrations), documentation du plugin
(README : droits, canaux, contrats) et mise à jour de `docs/plateforme-plugins-local.md` (emplacements `demande.*`,
contrats). Non publié dans le dépôt de plugins du Maître sans ordre de l'utilisateur.

## Décisions du concepteur (suite à la relecture)

Marquées « mon choix » : l'utilisateur peut les corriger. Les droits sont une décision du propriétaire (option A).

1. **Zone client (mon choix)** : `entree.CLIENT` est déjà une zone de navigation du cœur (tuiles filtrées par capacité de
   la société et par droit). Un utilisateur client a, dans son identité, `societeId` = SA société cliente ; le plugin vérifie
   `annuaire.autorise(userId, sa société, "demandes.client")`. Un client a **un seul** partenaire :
   `annuaire.fiche(sa société).partenaireSocieteId()` ; c'est ce partenaire qui reçoit la demande. Si ce lien manque,
   création refusée avec message neutre.
2. **Créer un client depuis une demande (mon choix)** : pas dans ce chantier. Le détail propose de choisir un client
   existant (annuaire) et un lien vers la création de client du plugin `clients` (`/p/clients/nouveau`, droit
   `clients.creer` propre à cet écran).
3. **Vérifier le rattachement (mon choix)** : pour une demande, un partenaire et un client donnés, le plugin appelle
   `annuaire.fiche(clientSocieteId)` et exige `partenaireSocieteId` égal à la société du partenaire de l'identité
   courante. `DemandesContrat` ne reçoit **aucun** identifiant d'utilisateur : le fournisseur lit l'identité de la
   requête (`IdentiteContrat.courante()`), vérifie ses droits sur le partenaire (`annuaire.autorise`) et le rattachement,
   puis crée avec `cree_par_user_id` = cette identité. Sans identité (appel hors requête) : refus.
4. **Statuts et messages (mon choix)** : transitions libres pour un utilisateur `demandes.traiter` (réouverture possible).
   Un client peut répondre en public sur toute demande non `ANNULEE` ; une réponse sur une demande `TERMINEE` la remet en
   `EN_COURS`. « En cours » (bandeau, `compterEnCours`) = `NOUVELLE` + `EN_COURS`. Chaque changement de statut ajoute un
   message système privé.
5. **Demande web sans client (mon choix)** : tant qu'elle n'est pas rattachée à un client, il n'existe pas de personne à qui
   répondre : seuls les messages privés sont proposés, et le visiteur garde la **référence** affichée à l'envoi (aucun
   suivi en ligne en 1.0.0, rien envoyé par courriel).
6. **Partenaire principal (mon choix)** : l'implémentation de `PartenairePrincipalContrat` convertit toute exception de
   `PartenaireReferentService.partenaireDefaut()` en `Optional.empty()` ; un partenaire dont l'état est `BLOQUE` est traité
   comme indisponible (la demande n'est pas créée, message « service indisponible »).
7. **Limiteur côté connecté (mon choix)** : en mémoire, une seule instance par serveur (comme le limiteur des widgets
   publics) ; documenté.
8. **Direction du lien partenaire/client** : un client appartient à un seul partenaire ; si un jour un client en a
   plusieurs, `partenaire_societe_id` de la demande restera le choix explicite fait à la création.

## Laissé au réalisateur

Libellés exacts, numérotation des références, mise en page, pagination, choix des index, détail du limiteur côté
connecté, noms de classes, ordre d'implémentation des écrans, mécanisme exact d'attribution des droits `demandes.*`.

## Hors périmètre / suites

Plugin « équipes » (+ `EquipesContrat`, équipe par défaut, transfert à la suppression d'une équipe) ; réception des
courriels (+ `SourceCourrielContrat`) ; plugins devis, intervention, commande ; notifications ; pièces jointes ;
migration éventuelle d'anciennes demandes (les données de l'ancien module ont été supprimées en V24).
