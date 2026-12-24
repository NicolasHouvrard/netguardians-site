# Société globale du Maître et demandes de partenariat — conception

Date : 2026-12-23. Suite du chantier « partenaire principal fourni par le Maître » (v1.40).

## Intention

Le Maître doit avoir un propriétaire explicite : une **société globale**, qui n'existe que sur le Maître et qui possède les
serveurs, les licences et les partenaires hébergés sur les serveurs. Chaque serveur a un **partenaire principal**, créé
avec le serveur et dépendant de la société globale. Ce principal traite les **demandes de création de partenaires** (et
l'éventuel besoin d'un nouveau serveur). Un client devient partenaire en souscrivant un abonnement ; la vérification de
paiement (carte ou RIB, via Stripe ou Qonto) viendra plus tard, mais le mécanisme doit déjà prévoir où elle se branchera.

Aujourd'hui : (1) la société qui « possède » le Maître n'existe pas comme telle ; l'accès « admin principal » du Maître
repose sur un état provisoire (un ADMIN sans société active) ; (2) le partenaire principal d'un serveur est désigné après
coup par SIREN (v1.40) et sa société doit déjà exister sur le serveur ; (3) la création d'un partenaire est une action de
l'administrateur, sans notion de demande.

## Objectifs

1. Une capacité **GLOBALE** (à côté de CLIENT, PARTENAIRE, FOURNISSEUR), attribuable uniquement sur le Maître, **une seule
   société GLOBALE** possible. Les écrans et actions réservés au Maître (serveurs, licences, fédération, partenaires sur les
   serveurs) restent protégés par ROLE_ADMIN_SERVEUR (v1.40) ; la société globale est leur propriétaire de référence.
2. **Création d'un serveur = un seul acte** : le Maître enregistre, avec le serveur, le SIREN, la raison sociale et l'e-mail
   du futur responsable du partenaire principal. Au **premier enrôlement** du serveur, celui-ci crée de lui-même la société
   (capacité PARTENAIRE), le tenant et le premier manager du principal, avec le service de création de partenaires qui
   existe déjà. Ensuite la désignation par SIREN de la v1.40 s'applique sans geste manuel.
3. Un mécanisme unique de **demande de partenariat**, sur chaque serveur, traité par l'admin principal de ce serveur :
   - sources : **CLIENT** (un client connecté demande à devenir partenaire) et **PRINCIPAL** (le principal saisit une
     demande reçue par téléphone ou par e-mail) ;
   - statuts : EN_ATTENTE, ACCEPTEE, REFUSEE (avec motif) ; l'acceptation crée le partenaire (tenant, société, capacité,
     premier manager) rattaché au principal ;
   - une **garde de validation** : interface dont l'implémentation actuelle est « validation manuelle du principal » ;
     la validation de paiement s'y branchera plus tard sans modifier le reste.
4. **Demande de nouveau serveur** (livré) : le **principal** d'un serveur signale au Maître un besoin de nouveau serveur
   (SIREN, raison sociale, e-mail, motif). La société globale (ADMIN Serveur) la consulte puis l'**approuve** (le Maître
   enregistre alors tout seul la licence, la fiche serveur et le partenaire principal, voir plus bas), la refuse, ou la marque
   traitée si elle a créé le serveur à la main. L'installation réelle de la machine reste manuelle. Le principal ne crée
   jamais de licence lui-même. Le dépôt par un client ou un partenaire, avec approbation du principal, n'est PAS livré :
   chantier ultérieur.
5. Protections minimales contre les abus dès maintenant : contrôle du SIREN (somme de Luhn, déjà écrite dans
   `PartenairePrincipalMaitreService`), une seule demande ouverte par SIREN, refus si le SIREN ou l'e-mail est déjà
   utilisé (`EmailsUtilises`), une seule demande ouverte par société demandeuse.

## Non-objectifs

- Transfert d'un partenaire d'un serveur à l'autre avec sa base : chantier ultérieur (conception à part).
- Facturation par abonnement et validation de paiement : plus tard ; ce chantier ne crée que la garde où elles se brancheront.
- **Formulaire public** de demande (sans compte) : exclu tant que la validation de paiement n'existe pas, car c'est
  l'entrée la plus exposée aux abus. La table prévoit la source PUBLIC mais aucune route ne la crée.
- Droits de gestion de la partie publique par le principal, séparation ADMIN/MANAGER, distribution des réglages SSO :
  chantiers à part.
- Resserrer les droits d'accès à l'écran des comptes de licence du Maître : chantier ultérieur, hors de ce périmètre.

## Anti-objectifs (échec même si « ça marche »)

- Une demande ne doit jamais donner de droits ni créer quoi que ce soit avant l'acceptation du principal.
- Un client ne doit jamais pouvoir créer, voir ou trancher la demande d'un autre.
- Le principal d'un serveur ne doit jamais pouvoir agir sur un autre serveur, ni créer une licence.
- La société globale ne doit jamais exister ailleurs que sur le Maître, ni en double.
- Une donnée reçue du Maître (SIREN, e-mail, raison sociale) ne doit jamais élargir des droits si la société locale
  n'existe pas encore : échec fermé, comme en v1.40.
- Le dépôt est public : aucun texte versionné ne décrit une faille non corrigée.

## Contraintes

- Le Maître ne pousse jamais ; les serveurs tirent par la clé de licence (le serveur appelant est déduit de la clé, jamais
  du corps). Un serveur peut appeler le Maître en écriture avec sa clé (comme `/api/licence/jetons`) : c'est le chemin de la
  demande de nouveau serveur. Toute nouvelle route `/api/licence/**` doit être déclarée dans `SecurityConfig` avant `denyAll`.
- Les ids de tenant et de société sont locaux à chaque base : tout ce qui voyage entre serveurs est identifié par SIREN.
- Migrations Flyway nouvelles uniquement (V25 ne doit plus être modifiée) ; contrainte SQL `ck_societe_capacites_capacite`
  (V11) à élargir.
- Un test par comportement, y compris les refus (rôle, SIREN invalide, doublon, serveur autre). Suite complète verte avant
  toute publication. Commentaires et textes en français.

## Approches considérées

- Société globale : (A) nouvelle capacité GLOBALE, **retenue** (cohérent avec « une société + des capacités », pas de type
  de fiche à part) ; (B) table séparée, écartée (recrée un type de fiche).
- Demandes : (A) mécanisme unique avec source, statut et garde de validation, entrées CLIENT et PRINCIPAL seulement,
  **retenu** ; (B) les trois entrées dont le formulaire public, écarté pour l'instant (abus avant paiement) ; (C) saisie par
  le principal seule, écartée (ne couvre pas « le client devient partenaire »).
- Principal d'un serveur : (A) créé au premier enrôlement à partir de données enregistrées sur le Maître, **retenu** ;
  (B) créé sur le Maître puis envoyé, écarté (fait voyager des données de société alors que les ids sont locaux).

## Appels du rédacteur (à corriger si besoin)

- La société globale est unique (index unique partiel sur la capacité) et se désigne depuis un écran du Maître réservé à
  ADMIN Serveur ; l'état « ADMIN sans société active » reste toléré pour l'accès historique (non retiré dans ce chantier :
  `IdentiteCourante` ne permet pas de le distinguer).
- Sur le Maître, l'admin de la société globale est « admin principal » : la résolution du partenaire par défaut y renvoie la
  société globale (les autres serveurs gardent la règle de la v1.40 : SIREN reçu, échec fermé).
- La demande de nouveau serveur est un type de demande distinct, stockée sur le Maître à réception.
  **Décidé par l'utilisateur (2026-12-23, remplace le « choix B »)** : la société globale (ADMIN Serveur) peut **approuver**
  la demande ; le Maître crée alors en une transaction une licence à un siège (compte de licence), la fiche serveur PARTNER
  réservée (sans identifiant d'installation) et désigne le demandeur comme partenaire principal (SIREN, raison sociale,
  e-mail de la demande). Échec = rien d'écrit, demande RECUE, message fixe ; un SIREN déjà principal d'un autre serveur est
  refusé. Les identifiants de la licence sont montrés une seule fois à l'ADMIN Serveur ; aucune clé API n'est générée : le
  premier enrôlement de la machine adopte la fiche réservée sans consommer de siège. Le compte est marqué « siège du
  principal gratuit » (migration V37) : le serveur principal ne compte pas dans son quota, et l'unique siège reste libre pour
  un serveur client. Le refus et « marquer traitée »
  (serveur créé à la main) restent. Garde pluggable `ApprobationServeur` (manuelle par défaut) pour brancher plus tard un
  paiement ou une règle automatique.
- Le premier enrôlement n'a lieu qu'une fois : si la société du principal existe déjà (même SIREN), le serveur ne crée rien.

- **Client qui devient partenaire** : on **convertit** sa société existante (capacité PARTENAIRE ajoutée, tenant créé, son
  contact existant promu premier manager) ; on n'en crée pas une seconde. Le contrôle « SIREN/e-mail déjà utilisé » ne
  s'applique qu'à la source PRINCIPAL pour une société inconnue, et jamais à la conversion d'une société cliente du principal.
  Un client ne peut demander que pour SA société ; la société doit être un client du principal de ce serveur.
- **Premier enrôlement** : si une société de même SIREN existe déjà avec la capacité PARTENAIRE, rien n'est créé ; si elle
  existe sans cette capacité, le serveur ne crée rien (échec fermé, avertissement visible sur l'écran des serveurs) ; sinon
  il crée tout en **une transaction** (la création de partenaires existante) à son prochain tirage périodique, de façon
  idempotente. Une modification ultérieure du SIREN côté Maître ne déplace ni ne renomme rien : elle est traitée comme une
  nouvelle désignation (v1.40).
- **Accès du premier manager** : on réutilise le mécanisme existant (`PremierManagerService` : compte actif existant
  rattaché, sinon compte créé avec le mot de passe initial déjà prévu par ce service). Pas de nouveau mécanisme d'invitation.
- **Qui traite les demandes** : l'« admin principal » existant (`FicheAcces.estAdminPrincipal` : ROLE_ADMIN de la société
  principale du serveur, ou ADMIN sans société active au titre de l'accès historique), **ou** le porteur du rôle dédié
  ROLE_GESTIONNAIRE_PRINCIPAL dans cette société (`FicheAcces.peutGererEcransPrincipal`, voir la puce suivante). Sur le Maître, la société globale joue
  ce rôle pour ses propres écrans ; les écrans de gestion des serveurs gardent ROLE_ADMIN_SERVEUR (v1.40).
- **Droits des écrans du principal (décision utilisateur du 2026-12-23, rôle dédié)** : les écrans « demandes de partenariat »
  et « demander un nouveau serveur » exigent (ROLE_ADMIN **ou** ROLE_GESTIONNAIRE_PRINCIPAL) **et** la qualité de principal
  (société active = société principale du serveur ; l'ADMIN sans société active garde l'accès historique, le porteur du
  rôle dédié sans société active est refusé). Le rôle dédié (migration V35, type PARTENAIRE : un manager client ne peut pas
  l'attribuer) est donné d'office au premier gestionnaire créé pour la société principale ; il ne suffit jamais seul : un
  porteur dans une autre société reçoit 403. La tuile et les contrôleurs suivent la même règle.
- **Attribution et rattrapage du rôle dédié** : donné d'office au premier gestionnaire de la société principale, sur son
  appartenance et, si c'est sa seule appartenance, sur sa fiche (les autorités de session viennent de la fiche dans ce cas).
  À chaque tirage périodique, un rattrapage idempotent le donne aux gestionnaires éligibles de la société principale
  (appartenance du tenant propriétaire, compte actif, ROLE_GESTIONNAIRE sur la fiche si appartenance unique) si personne
  ne le porte ; il ne fait rien si le tenant propriétaire est inconnu. Aucun écran d'attribution par un ADMIN pour
  l'instant. Révocation : une case « Retirer le rôle gestionnaire du partenaire principal » dans l'édition des rôles pose
  une marque persistante (migration V36) que le rattrapage respecte ; une perte implicite (fonction de manager retirée,
  ROLE_GESTIONNAIRE décoché) retire le rôle sans marque, et un nouvel ajout l'efface. `/intra/users` n'accorde jamais le rôle. Sur un serveur sans principal désigné, le
  repli « unique partenaire » peut donner le rôle au premier gestionnaire du premier partenaire : sans effet, la société
  est revérifiée à chaque requête.
- **La société GLOBALE** porte uniquement la capacité GLOBALE : pas de tenant, jamais listée comme client ni comme partenaire.
- **La garde de validation est synchrone** : elle répond tout de suite « acceptable / à valider ». Un paiement asynchrone
  ajoutera plus tard un statut intermédiaire ; le contrat de la garde ne le prévoit pas aujourd'hui.

## Laissé au bâtisseur

- Noms de tables, colonnes et écrans ; disposition des écrans (liste des demandes du principal, formulaire de demande du
  client, écran de création de serveur enrichi) en suivant les modèles Thymeleaf existants.
- Entité qui porte les données du futur principal côté Maître : vérifier le lien entre `SecondaryServer` (créée par l'écran
  `/intra/licence/serveurs`) et `LicenceServeur` (qui porte déjà `partenaire_principal_siren`) et placer les nouvelles
  colonnes là où le serveur les lit déjà.
- Forme exacte de la route de lecture au premier enrôlement (extension de `GET /api/licence/partenaire-principal` ou route sœur).
- Notifications (e-mail au principal à l'arrivée d'une demande) : au choix, si un mécanisme d'e-mail existe déjà ; sinon hors périmètre.
