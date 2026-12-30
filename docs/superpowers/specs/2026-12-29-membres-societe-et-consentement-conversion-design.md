# Membres de la société et consentement à la conversion : conception

Date : 2026-12-29. Version de départ : cœur v1.50 (main = d7867fb), plugins demandes 1.0.0, partenaires 1.2.1.
Public visé : le concepteur du plan et les réalisateurs. Dépôt public : aucune faille non corrigée n'est décrite ici.

## 1. Intention et raisons

L'utilisateur est administrateur d'un Maître unique (base vide à ce jour). Connecté comme société partenaire (la racine),
il ne peut ni ajouter de collaborateurs ni gérer des comptes : les écrans « Mes collaborateurs » et « Mes comptes »
n'existent que pour une société qui a une fiche client. Il veut aussi que personne ne devienne gestionnaire d'un partenaire
converti sans l'avoir accepté.

Décisions de l'utilisateur (2026-12-29) :
- Une société possède des collaborateurs ; chaque collaborateur a **un rôle** (collaborateur ou gestionnaire).
- Une société a **toujours au moins un gestionnaire**.
- Le gestionnaire ajoute ses collaborateurs et **lui seul** les élève au rôle de gestionnaire.
- La conversion d'un client en partenaire peut être lancée **soit par le gestionnaire du client, soit par le partenaire**
  (bouton « En faire un partenaire », conservé). Le déclenchement automatique à la souscription du premier abonnement
  (validée par le partenaire ou par le paiement) viendra plus tard avec le module abonnements ; il n'est pas construit ici.
- La base est vide : **on unifie tout de suite** (pas de migration de données, pas de double modèle).

## 2. Objectifs, non-objectifs, anti-objectifs

Objectifs :
- Un modèle unique : un collaborateur = une **appartenance** (utilisateur + société du registre + rôle). Tous les chemins
  qui créent des comptes de société renseignent `appartenances.societe_id`.
- Un écran unique de gestion des membres de la société active, qui remplace `/espace/team` et `/espace/accounts`.
- Plus aucun mot de passe affiché ni choisi par un tiers : l'accès d'un nouveau membre passe par une invitation.
- Une conversion lancée par le partenaire ne prend effet qu'après l'acceptation du gestionnaire du client.

Non-objectifs (cette passe) : déclenchement par abonnement ; unicité d'e-mail multi-serveurs au-delà de ce qui existe ;
refonte des fiches clients de l'intranet (`/intra/customers`) ; invitations en masse ; gestion de rôles personnalisés.

Anti-objectifs (échec même si ça « marche ») : un gestionnaire qui voit ou modifie une autre société ; la suppression
d'un compte (au lieu du retrait d'une appartenance) ; une société sans gestionnaire ; un oracle sur l'existence d'une
adresse ; un rôle d'administration attribuable depuis l'écran.

## 3. Approches considérées

Choix retenu par l'utilisateur : **A, tout unifier** (la base est vide). L'alternative B (écran de société en plus, sans
migration) a été écartée. Pour l'ajout d'un membre : invitation par lien à usage unique (retenue) contre ajout direct avec
mot de passe fourni (écarté : mot de passe visible, compte actif sans vérification d'adresse).

## 4. Conception

### 4.1 Modèle des membres (sous-projet 1)

- Membre = `Appartenance` avec `societe_id` non nul. Rôles de société : `ROLE_CLIENT` (collaborateur) et
  `ROLE_GESTIONNAIRE` (gestionnaire). **Un seul rôle de société par appartenance** ; le gestionnaire n'a pas besoin de
  `ROLE_CLIENT` en plus. Dans une société partenaire (convertie ou racine), le gestionnaire reçoit en plus `ROLE_GESTIONNAIRE_PARTENAIRE`, posé par le service des membres à l'élévation et à l'acceptation d'une invitation en gestionnaire (jamais choisi par l'utilisateur) ; `ROLE_GESTIONNAIRE_PRINCIPAL` reste posé par les
  services du cœur (conversion, activation, principal), jamais depuis l'écran des membres.
- Les rôles historiques sans préfixe ni type (`CLIENT`, `GESTIONNAIRE`, créés à la volée par `PortalUserService.ensureRole`)
  disparaissent : base vide, plus aucun chemin ne les crée. `PortalUserService.createExplicit`/`createForContact`
  (premier tenant de la base, mot de passe fourni ou affiché) sont retirés ou réécrits au-dessus de `ManagersService`.
- **Tous** les chemins de création (inscription autonome `InscriptionSocieteService`, écrans partenaire, conversion,
  racine) créent l'appartenance avec `societe_id`. Sans cela `DroitsService.autorise` et `ManagersService` ne voient pas
  le membre.
- `ManagersService` reste la seule porte d'écriture sur les membres (verrou de société, protection du dernier gestionnaire,
  rôles attribuables limités au type CLIENT).
- Le droit d'un collaborateur simple et celui d'un gestionnaire diffèrent par les réglages `reglages_manager` du rôle ;
  les droits de départ d'un collaborateur sont minimaux (lecture de sa société) : à fixer au plan.

### 4.2 Écran des membres : `/espace/membres`

- Accessible au rôle `ROLE_GESTIONNAIRE` de la **société de la session** (`IdentiteContrat.courante().societeId()`),
  jamais un identifiant de société en paramètre. Un collaborateur simple voit la liste en lecture seule (à confirmer au
  plan : sinon 403).
- Liste : nom, adresse, rôle, état (actif / invitation en attente).
- Actions (POST, CSRF) : **inviter** (adresse + nom + rôle collaborateur par défaut) ; **élever** un collaborateur en
  gestionnaire ; **rétrograder** un gestionnaire (refus si dernier gestionnaire) ; **retirer** un membre (refus si dernier
  gestionnaire, impossible de se retirer si c'est le dernier). Le membre est désigné par l'identifiant de son
  appartenance, **vérifié comme appartenant à la société active** avant toute écriture.
- Le retrait supprime l'appartenance, jamais le compte. Le profil personnel (`/espace/profile`) reste inchangé ;
  `/espace/accounts` (aujourd'hui un espace réservé) et `/espace/team` sont remplacés ; les tuiles pointent vers
  `/espace/membres`.
- Même écran pour la racine et les partenaires (société partenaire sans fiche client) que pour les clients.

### 4.3 Invitation d'un membre (sous-projet 2)

- Réponse **toujours neutre** à l'inviteur (« Si l'adresse est valide, une invitation a été envoyée »), que l'adresse ait
  déjà un compte ou non : aucun oracle.
- Adresse sans compte : aucune identité n'est créée à l'envoi. La personne ouvre le lien sans session (mini-écran « Continuer »,
  sans donnée de l'invitation) et c'est alors que son identité sans mot de passe est créée (comme le fait déjà le Maître via
  lldap/Authelia) ; elle définit son mot de passe, se connecte avec la même adresse, rouvre le lien et accepte.
- Adresse avec compte : la personne **accepte** son rattachement à la société par un lien à usage unique (même schéma que
  `RattachementCompte` : jeton 256 bits, empreinte SHA-256 seule stockée, usage unique, expiration, page 404 neutre,
  session avec la même adresse exigée). L'appartenance n'est créée qu'à l'acceptation.
- Le réalisateur **réutilise** l'infrastructure existante (`CreationCompteService` côté Maître, `EnvoiMailSysteme`,
  `MailTemplateService` avec un nouveau type de gabarit) plutôt que d'en bâtir une seconde. Aujourd'hui ces classes ne sont
  joignables que par l'API de licence d'un serveur enrôlé : il faut un point d'entrée interne pour les sociétés hébergées
  par le Maître lui-même. L'inviteur et la société invitante sont tracés (qui invite qui).
- Le rôle de l'invité est choisi par l'inviteur parmi une liste fermée (collaborateur, gestionnaire) ; aucun rôle
  d'administration. Limites d'invitations par inviteur et par société.
- `ROLE_COLLABORATEUR` n'existe pas en base : on n'en crée pas, le collaborateur est `ROLE_CLIENT`.

### 4.4 Consentement à la conversion (sous-projet 3)

- **Conversion lancée par le client** : le gestionnaire du client demande lui-même (écran existant). Le contact désigné
  n'est plus saisi librement : c'est le **demandeur** (identité de la session), qui est par construction le consentant.
  Le principal valide ensuite comme aujourd'hui (la garde de validation reste le point d'extension du futur automatisme).
- **Conversion lancée par le partenaire** (bouton existant, droit `partenaires.creer`) : la demande est créée à l'état
  « en attente de consentement ». Le partenaire désigne un **gestionnaire existant de la société du client** ; ce
  gestionnaire reçoit un lien à usage unique (même schéma que 4.3). La conversion s'exécute (`convertirAvecMembreExistant`)
  seulement quand il accepte ; sinon refusée ou expirée (7 jours). Le partenaire peut annuler une demande en attente.
- Une seule demande ouverte par société. États : en attente de consentement, acceptée (conversion faite), refusée, expirée,
  annulée. Chaque transition est une écriture conditionnelle unique ; la conversion et le changement d'état sont dans
  la même transaction.
- Le futur déclenchement par abonnement créera la même demande avec une validation par le partenaire ou par le paiement.

## 5. Sécurité (à respecter, liste non exhaustive)

- Autorisation toujours dérivée de la session (société active), jamais d'un paramètre ; isolation entre sociétés testée.
- Anti-escalade : liste fermée de rôles ; aucun rôle ADMIN, PRINCIPAL ou PARTENAIRE choisi depuis l'écran (le rôle partenaire du gestionnaire d'une société partenaire n'est posé que par le service, jamais par un paramètre) ; un collaborateur ne
  s'élève pas lui-même.
- Dernier gestionnaire : refusé par `ManagersService` (`DernierManagerException`), message clair à l'utilisateur.
- Aucun mot de passe en clair, nulle part (flash, journal, mail).
- Adresses : comparaison insensible à la casse (`findAllByEmailIgnoreCase`), jamais en clair dans les journaux ; échec
  d'envoi d'e-mail : l'invitation reste en attente (elle expire ou s'annule à la main) et l'inviteur reçoit un message neutre.
- CSRF sur tous les POST, jeton non stocké en clair, usage unique, expiration, réponse 404 identique pour tout jeton
  invalide.
- Limites de fréquence (inviteur, société, adresse) ; les compteurs en mémoire par instance ne suffisent pas à eux seuls :
  prévoir un plafond durable en base (nombre d'invitations en attente par société).
- Dépôt public : messages de commit et documentation sobres.

## 6. Ce qui reste au réalisateur

Seuils et durées exacts, textes des mails et des écrans, nom des tables et colonnes des demandes d'invitation et de
consentement (migrations à partir de V41), droits de départ d'un collaborateur, présentation des états, découpage en
plans (trois plans, dans l'ordre 4.1-4.2, puis 4.3, puis 4.4 ; le plan 1 est livrable seul). Les tests de chaque plan
incluent : isolation entre deux sociétés, dernier gestionnaire, absence d'oracle, aucun mot de passe affiché.

## 7. Décisions du concepteur à relire

1. Un seul rôle de société par membre (gestionnaire inclut collaborateur).
2. Réponse toujours neutre à l'inviteur ; adresse existante = acceptation par lien, adresse nouvelle = invitation.
3. Conversion par le client : le contact désigné = le demandeur (plus de saisie libre d'une adresse).
4. Conversion par le partenaire : en attente jusqu'à l'acceptation d'un **gestionnaire existant** du client ; expiration 7 jours ;
   annulation possible.
5. Suppression de `/espace/team`, `/espace/accounts` et des créations de comptes avec mot de passe visible.
6. Collaborateur simple : lecture de la liste seulement (à confirmer).

## 8. Réponses aux questions de la relecture « réalisateur » (décisions du concepteur)

1. **Gestionnaire d'un partenaire ou de la racine.** Il garde `ROLE_GESTIONNAIRE` (c'est lui qui compte pour la règle du
   dernier gestionnaire, via `ManagersService` réutilisé tel quel) ; `ROLE_GESTIONNAIRE_PARTENAIRE` est un marqueur
   supplémentaire, posé par le service des membres à l'élévation et à l'acceptation dans une société partenaire (décision utilisateur I-2). L'écran liste et modifie **uniquement les appartenances du tenant de la session
   active** pour la société active : une personne a deux appartenances (client chez le principal, partenaire chez
   elle-même) mais l'écran ne voit que celle de son tenant courant.
2. **Nouveau membre d'un partenaire ou de la racine.** Son appartenance est dans le tenant propriétaire de la société ;
   il se connecte donc au portail partenaire avec les droits de départ minimaux de `ROLE_CLIENT` (lecture de sa société,
   rien d'autre). Les droits supplémentaires restent accordés par rôle (`reglages_manager`) par le gestionnaire/le cœur.
3. **Anciennes données.** Un seul serveur existe (le Maître) et sa base ne contient aucune société cliente ni membre
   ajouté par ces chemins : **aucune migration de rattrapage**, suppression nette des chemins à retirer. Si un serveur
   enrôlé apparaît un jour, il aura sa propre décision.
4. **Plan 1 sans invitation.** Le plan 1 livre l'écran avec liste, élévation, rétrogradation et retrait ; l'action
   « inviter » est absente jusqu'au plan 2 (aucun ajout provisoire, aucun mot de passe). Le plan 1 est donc déployable
   seul et sans régression de sécurité.
5. **Invitation sur le Maître.** Chemin réservé au Maître (serveur unique) ; le réalisateur choisit entre
   `CreationCompteService` réutilisé par un point d'entrée interne et un jeton d'activation local, à condition de
   respecter la section 5 (aucun oracle, jeton à usage unique, lien non stocké en clair). Les serveurs enrôlés ne sont pas
   couverts par ce chantier.
6. **Conversion par le client.** Le demandeur doit être gestionnaire de sa société au dépôt **et à la validation** par le
   principal (revérifié). Les autres gestionnaires ne sont pas prévenus (hors périmètre).
7. **Conversion par le partenaire.** Le partenaire désigne un gestionnaire existant du client ; le lien lui est envoyé ; à
   l'acceptation il doit être encore gestionnaire de cette société, sinon la demande est refusée. Si le gestionnaire est
   retiré ou rétrogradé pendant les 7 jours, la demande tombe (état « annulée »). Un client sans gestionnaire utilisable
   (invitation en attente, compte inactif) : la demande est refusée dès la création (un gestionnaire actif est requis).
8. **Personne déjà membre.** Une personne ne peut avoir qu'une appartenance par (société, tenant). Une invitation vers
   une personne déjà membre dans le même tenant est ignorée en silence (réponse neutre identique, aucun doublon).
9. **Collaborateur simple.** Pas d'accès à l'écran des membres (403) : la liste des collègues et leurs adresses n'est
   pas exposée. Ce choix est réversible plus tard.
