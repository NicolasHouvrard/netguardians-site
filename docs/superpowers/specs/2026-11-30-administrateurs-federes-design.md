# Administrateurs fédérés (comptes administrateurs synchronisés depuis le Maître)

Date : 2026-11-30. Suite du compte unique par Authelia (v1.18 à v1.22). Demande du propriétaire : « me connecter avec mon compte admin sur tous les
serveurs que j'administre avec Authelia ; le compte doit être reconnu sur tous les serveurs ; lors de l'enrôlement on indique les comptes admin ;
synchronisé ». Les emplacements d'interface (en-tête) et le menu « Mes serveurs » sont HORS de ce document (chantiers suivants).

## Intention
Le propriétaire tient, sur le Maître, la liste des e-mails administrateurs d'un compte de licence. Chaque serveur enrôlé sous ce compte relit
régulièrement cette liste et s'assure que ces personnes existent localement avec le rôle administrateur, sans mot de passe local (connexion
par Authelia seulement). Retirer un e-mail sur le Maître retire l'accès sur tous les serveurs au prochain passage.

## Pourquoi c'est nécessaire (état actuel, vérifié dans le code)
- Après Authelia, `OidcSocialLoginUserService.rattacher` rattache l'e-mail à un compte local EXISTANT et ne crée jamais de compte ; sur un serveur
  secondaire, un e-mail inconnu part vers l'aiguillage (serveur de la société), jamais vers l'administration.
- L'enrôlement (`LicenceEnrolementController`) et les appels suivants (clé API : jetons, plugins, ordres, aiguillage) ne transportent aucune liste
  d'administrateurs.
- Un administrateur de serveur = autorité `ROLE_ADMIN` (règle de `/admin/**`, `AppsAdvice`) ; un compte local est un `User` + `Appartenance`.

## Buts, non-buts, anti-buts
- Buts : une liste d'administrateurs par compte de licence, saisie sur le Maître ; synchronisation (création, ajout, retrait) sur les serveurs
  enrôlés ; connexion par Authelia seulement ; retrait propagé ; aucune action manuelle par serveur.
- Non-buts : emplacements d'interface et menu de basculement (chantiers 1 et 3) ; distribution de réglages Authelia ou de secrets ; migration de
  sociétés entre serveurs ; création des comptes dans lldap ; synchronisation d'autres rôles que l'administrateur.
- Anti-buts : un mot de passe local connu ou transmis pour ces comptes ; supprimer un compte ; retirer un droit à un compte qui n'a pas été
  créé ou promu par la synchronisation ; laisser un serveur sans aucun administrateur ; une panne du Maître qui retire des accès ; un serveur
  qui lit la liste d'un autre compte de licence.

## Décisions du propriétaire
1. Synchronisation continue (pas un don unique à l'enrôlement).
2. Identité = l'e-mail (clé unique, comme pour tout le compte unique).
3. Les signatures Authelia restent manuelles (hors sujet ici).

## Conception (les choix marqués « mon choix » sont à corriger si besoin)
### Sur le Maître
- Table `administrateur_federe` : `compte_licence_id`, `email` (minuscules, unique par compte), `ajoute_par`, `ajoute_a`. Écran : sur la fiche d'un
  compte de licence (`/intra/licence/comptes/{id}`), liste + ajout + retrait, réservé à `ROLE_ADMIN` du Maître, protégé par CSRF.
- Case par serveur « Administrateurs fédérés » sur `LicenceServeur`, cochée par défaut (mon choix : un serveur client peut refuser les
  administrateurs fédérés, sans quoi un serveur appartenant à un tiers recevrait des administrateurs sans qu'il puisse le décider ; l'effet de la
  case est de renvoyer une liste vide pour ce serveur).
- Route `GET /api/licence/administrateurs`, authentifiée par la clé API du serveur appelant (même filtre que les autres routes de la clé), qui renvoie
  `{ "version": n, "administrateurs": ["a@x.org", ...] }` pour le compte de licence DE L'APPELANT (jamais celui d'un autre), `Cache-Control: no-store`.

### Sur chaque serveur enrôlé
- Une tâche planifiée (même rythme que les autres lectures du Maître, 10 minutes, plus un passage au démarrage) lit la route et applique la liste.
  Table locale `administrateur_federe_local` : `email`, `compte_cree_par_synchro` (booléen), `role_ajoute_par_synchro` (booléen). Elle seule dit
  ce que la synchronisation a fait, donc ce qu'elle a le droit de défaire.
- Pour chaque e-mail de la liste (validé, minuscules, bornes de taille et de nombre) :
  - aucun `User` : en créer un actif, e-mail marqué vérifié, mot de passe = empreinte d'un secret aléatoire jetable que personne ne connaît,
    avec le rôle administrateur du serveur, exactement comme le compte administrateur local (même `Role` et même `Appartenance` que lui) ;
    noter `compte_cree_par_synchro`.
  - `User` existant sans droit administrateur : lui ajouter ce rôle ; noter `role_ajoute_par_synchro`. S'il est inactif, ne PAS le réactiver
    (journaliser et ignorer).
  - `User` déjà administrateur : ne rien changer ; ne rien noter.
- Pour chaque e-mail noté en local mais absent de la liste : retirer le rôle administrateur (compte créé : aussi le désactiver, jamais le
  supprimer). Un compte non noté n'est jamais touché.
- Échec fermé : si le Maître est injoignable, répond autre chose que 200, ou renvoie un contenu invalide, AUCUN changement. Une liste vide valide
  est acceptée (retrait explicite), mais jamais si l'application laisserait zéro administrateur actif sur le serveur (le compte de secours local
  compte) : dans ce cas, journaliser un avertissement et ne retirer personne.
- Journal : « administrateur fédéré ajouté / retiré : <e-mail> » (l'e-mail est une donnée d'exploitation déjà journalisée ailleurs ; aucun secret).
- Le Maître lui-même n'exécute pas cette tâche (ses administrateurs sont locaux).

### Sécurité
- Pas de mot de passe local utilisable : `/login/secours` ne peut pas servir à entrer avec ces comptes ; seul Authelia ouvre la session.
- Confiance : Authelia déclare toujours `email_verified=true`, donc la confiance repose sur la maîtrise des écritures dans lldap (déjà connue).
  Un Maître compromis peut ajouter un administrateur partout ; c'est déjà le cas pour les licences, les plugins et les ordres de déploiement.
- Le serveur ne fait confiance qu'au Maître de son enrôlement (mêmes garanties de transport que les autres routes de la clé).
- Délai de révocation : jusqu'à 10 minutes (mon choix, cohérent avec les autres lectures). Une action « synchroniser maintenant » côté serveur est
  possible plus tard, hors périmètre.

## Contraintes
- Modulith : un contrat dans `commun` pour ce que `licence` fournit à `user` (ou l'inverse), jamais d'import croisé direct ; `ModularityTests` vert.
- Migrations : prochaine version libre à vérifier (V20 est prise par les réglages du compte unique, publiée en v1.22).
- Dépôt public : aucune description de faiblesse non corrigée dans les messages, la doc ou les commentaires.

## Approches considérées
1. Liste sur le Maître, lue par chaque serveur (retenue) : un seul endroit, retrait propagé, même canal que le reste.
2. Liste donnée une seule fois à l'enrôlement (écartée : un administrateur retiré garderait son accès).
3. Groupe Authelia/lldap « administrateurs » lu comme rôle (écartée pour l'instant : Authelia 4.39 ne transmet pas les groupes dans notre
   configuration actuelle, et cela lierait le rôle à la gestion de lldap ; à reconsidérer plus tard).

## Questions laissées au constructeur
Noms de classes et de colonnes, version de migration, forme de l'écran, mécanisme exact pour créer un administrateur « comme le compte local »
(rôle et appartenance, à reproduire d'après le compte administrateur existant), rythme de la tâche, test d'intégration de bout en bout.
