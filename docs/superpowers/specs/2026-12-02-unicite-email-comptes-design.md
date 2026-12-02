# Unicité des adresses e-mail sur tous les serveurs (création de comptes par le Maître)

Date : 2026-12-02. Suite de la v1.23 (administrateurs fédérés) et du compte unique par Authelia. Demande du propriétaire :
« il faut une unicité de l'adresse mail sur tous les serveurs, lldap faisant foi même en local ; on doit interroger le
Maître si l'adresse existe déjà, sinon impossible de créer ».

## Intention
Une adresse e-mail désigne UNE identité sur tous les serveurs. lldap (l'annuaire du NAS) fait foi. Aucun serveur ne crée
seul un compte qui peut se connecter : il le demande au Maître, qui est le seul à écrire dans lldap. La personne définit
son mot de passe elle-même, sur une page de lldap, après une invitation par e-mail.

## État actuel (vérifié dans le code)
- Des comptes locaux se créent à cinq endroits : `ComptesAdministrateursImpl` (administrateurs fédérés, v1.23),
  `PortalUserService` (équipe du portail), `PublicCustomerController` (inscription publique d'un client),
  `PremierManagerService` (premier gestionnaire d'une société), `IntraUserController` (écran des utilisateurs de l'intranet).
- L'unicité n'existe que serveur par serveur (table `users`).
- lldap n'est joignable que par le réseau privé ; le Maître est sur le NAS, à côté de lldap. Les comptes locaux existants
  se limitent aux comptes de secours du propriétaire : aucune migration de comptes d'utilisateurs n'est nécessaire.
- Une personne peut avoir plusieurs sociétés, donc plusieurs serveurs, avec une seule identité (appartenances).
- lldap sait envoyer lui-même un lien de réinitialisation de mot de passe par e-mail (option SMTP
  `ENABLE_PASSWORD_RESET`) et se pilote par une API GraphQL. À vérifier par le constructeur : création d'un utilisateur
  sans mot de passe, déclenchement de l'envoi de l'invitation.

## Buts, non-buts, anti-buts
- Buts : adresse unique à l'échelle de tous les serveurs ; création d'un compte seulement par le Maître ; mot de passe
  défini par la personne via lldap ; adresse jamais modifiable ; suspension et blocage réversibles et tracés.
- Non-buts : migration de comptes d'utilisateurs (il n'y en a pas) ; changement d'adresse (interdit) ; connexion locale
  par mot de passe pour ces comptes (seule Authelia ouvre la session) ; fusion automatique d'identités.
- Anti-buts : un mot de passe qui transite par le Maître ou par un serveur ; deux identités pour une adresse (casse
  comprise) ; ajouter quelqu'un à une société sans qu'il l'ait accepté ; un partenaire ou un gestionnaire qui bloque
  l'identité entière d'une personne qui appartient aussi à d'autres sociétés.

## Décisions du propriétaire
1. Flux de création, appelé par le serveur S1 : S1 demande au Maître ; si le Maître est injoignable ou refuse, la
   création est impossible ; le Maître crée dans lldap et chez lui, puis « redescend » le compte sur S1.
2. Mot de passe : invitation par e-mail.
3. L'adresse d'un compte ne change jamais. Compte corrompu ou abusif : blocage ; perte d'accès : réinitialisation sûre
   du mot de passe (lien à usage unique envoyé à l'adresse du compte, sessions et jetons existants invalidés).
4. Adresse déjà connue dans lldap (option B) : le Maître ne crée pas de seconde identité ; il envoie à la personne une
   demande d'acceptation ; sans acceptation, rien n'est créé sur S1.
5. Deux niveaux : suspension d'un rattachement (périmètre d'une société) et blocage de l'identité entière.
   - Suspendre : administrateur du Maître (partout), administrateur d'un partenaire (ses collaborateurs et ses clients),
     gestionnaire d'un client (les utilisateurs de son client). N'agit que sur le rattachement, jamais sur lldap.
   - Bloquer l'identité (désactivation dans lldap, abus avéré) : administrateur du Maître seulement.
   - Lever une suspension ou un blocage : administrateur du Maître seulement.

## Conception (mes choix marqués « mon choix »)
### Flux de création
1. S1 envoie au Maître : adresse, nom, société, rôle voulu, via le canal existant (clé API du serveur ; le serveur
   n'agit que pour sa propre société ; mon choix : route sous `/api/licence/`).
2. Le Maître normalise l'adresse (mêmes règles que `AdressesEmail`) et la cherche dans lldap sans tenir compte de la casse.
3. Absente : le Maître crée l'identité dans lldap et chez lui, et déclenche l'invitation (lien de lldap pour définir le
   mot de passe). Le compte local de S1 est créé dans la réponse du même appel, inactif tant que l'invitation n'est pas
   acceptée (mon choix : activation constatée par le Maître, relayée à S1 par la lecture périodique existante).
4. Présente : le Maître envoie une demande d'acceptation à la personne (« S1 souhaite vous rattacher à la société Y ») ;
   à l'acceptation il renvoie l'identité à S1, qui crée son compte local lié à elle.
5. Les envois d'e-mail partent du Maître (pas de S1).
6. Idempotence : une demande répétée (double clic, relance) ne crée ni deuxième identité ni deuxième invitation
   immédiatement (mon choix : une invitation en attente par couple adresse/société, renvoi possible après un délai).

### Comptes exclus de la règle
Les comptes de secours locaux (connexion `/login/secours`). Leur adresse doit être distincte de celle d'une identité lldap
(à documenter ; le Maître refuse la création d'une identité dont l'adresse est celle d'un compte de secours connu).

### Modifications d'adresse
Interdites partout (`User.changerEmail` et tout changement d'adresse sont supprimés ou refusés pour les comptes
fédérés ; les écrans de profil n'offrent plus la modification).

### Suspension et blocage
- Suspension : état du rattachement, tenu par le Maître et relayé aux serveurs concernés par la lecture périodique
  (même mécanisme que les administrateurs fédérés) ; la personne perd l'accès à cette société seulement.
- Blocage de l'identité : désactivation dans lldap et chez le Maître ; tous les serveurs refusent la connexion.
- Tout est journalisé (qui, quand, pourquoi : un motif est obligatoire).
- Écrans : suspension depuis les écrans d'équipe existants (partenaire, client) ; blocage et levée sur le Maître.

### Panne et sécurité
- Le Maître injoignable : plus de création de compte, les comptes existants continuent de se connecter (Authelia).
- Aucun mot de passe ne passe par le Maître ou un serveur ; lldap seul le reçoit.
- Un serveur ne peut demander que pour sa propre société ; le Maître n'appelle jamais un serveur.
- Dépôt public : aucune description de faiblesse non corrigée dans les messages, la documentation ou les commentaires.

## Précisions (mes choix après relecture, à corriger si besoin)
1. **Activation d'un compte créé.** « Accepté » veut dire : la personne a défini son mot de passe puis s'est connectée par
   Authelia sur S1 avec l'adresse vérifiée. Le compte local de S1 est créé inactif, marqué « invitation en attente » ;
   la première connexion Authelia qui correspond à l'adresse l'active (même rattachement par e-mail qu'aujourd'hui).
   Aucune interrogation de lldap par le Maître : pas de délai d'activation. Les écrans d'équipe de S1 affichent l'état
   « invitation en attente ».
2. **Clé de référence.** L'adresse normalisée (minuscules) reste la clé, comme dans tout le compte unique. Le Maître tient
   la table des identités (adresse, identifiant lldap, état) et des rattachements (identité, société, serveur, rôle, état) ;
   S1 garde sa ligne `users` locale, unique par adresse sur ce serveur, sans identifiant du Maître.
3. **Demande d'acceptation (adresse déjà connue).** L'appel de S1 revient aussitôt avec l'état « en attente ». Le lien
   envoyé à la personne ouvre une page du Maître qui exige une connexion Authelia avec CETTE adresse : transférer ou
   intercepter le lien ne suffit pas. La demande expire au bout de 7 jours ; la personne peut la refuser ; S1 voit
   « en attente », « acceptée », « refusée » ou « expirée » dans ses écrans d'équipe.
4. **Rôles demandés.** S1 ne peut demander que les rôles de son périmètre (collaborateur, gestionnaire, utilisateur) ;
   jamais l'administrateur du serveur (qui passe par les administrateurs fédérés). Le Maître applique un plafond de rôles
   par type de serveur et refuse au-dessus ; il ne fait jamais confiance au rôle envoyé.
5. **Délais et sessions.** Suspension et blocage sont relayés par la lecture périodique existante (10 minutes). Un blocage
   désactive aussi le compte dans lldap (plus aucune nouvelle connexion) et invalide les sessions et jetons déjà émis, comme
   la réinitialisation. L'appel de suspension de S1 vers le Maître porte l'identité de l'auteur ; le Maître vérifie le
   périmètre (un administrateur de partenaire n'agit que sur ses collaborateurs et ses clients) et journalise.
6. **Administrateurs fédérés (v1.23).** Ils restent un mécanisme séparé et inchangé. La vérification d'unicité du Maître
   les inclut (leurs adresses sont réservées) : on ne peut pas créer une identité avec l'adresse d'un administrateur fédéré.
7. **Faute de frappe à la création.** Une identité jamais acceptée peut être supprimée par un administrateur du Maître,
   ce qui libère l'adresse. Une identité bloquée garde son adresse réservée.
8. **Normalisation.** Les règles actuelles d'`AdressesEmail` s'appliquent sans changement (suppression des blancs,
   minuscules, bornes) ; pas de repli des « + » ni des points. La comparaison avec lldap est insensible à la casse.

## Contraintes
- Modulith : contrats dans `features/commun`, pas d'import croisé direct ; `ModularityTests` vert.
- Migrations : prochaine version libre (V22 à vérifier).
- Les comptes d'administrateurs fédérés (v1.23) deviennent des cas particuliers du même mécanisme : à unifier ou à garder
  séparés (à trancher par le constructeur, sans casser la v1.23).

## Approches considérées
1. Le Maître écrit seul dans lldap, appelé par le serveur demandeur (retenue) : un seul endroit décide, pas de course.
2. Chaque serveur écrit dans lldap après vérification : écartée (lldap injoignable hors réseau privé ; création
   simultanée possible).
3. Le Maître tient un simple registre d'adresses : écartée (lldap ne ferait plus foi).

## Questions laissées au constructeur
Noms, schéma de base (identités, rattachements, invitations, suspensions), forme exacte de l'appel au Maître, mécanique
de l'invitation avec lldap (GraphQL, SMTP de lldap), nombre d'étapes de livraison (recommandation : 1. identités et
création, 2. suspension et blocage, 3. retrait des changements d'adresse et migration des cinq points de création).
