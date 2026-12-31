# Réglage de l'annuaire lldap depuis l'écran d'administration — conception

Date : 2026-12-31. Statut : à approuver.

## Intention

Le Maître crée les identités dans lldap (invitations de membres, demandes de comptes des serveurs enrôlés). Aujourd'hui l'adresse
de lldap, l'identifiant et le mot de passe du compte de service sont trois variables d'environnement lues une seule fois au
démarrage (`LLDAP_URL`, `LLDAP_SERVICE_USER`, `LLDAP_SERVICE_PASSWORD`). L'administrateur veut les régler **depuis l'écran
d'administration**, sans éditer un fichier sur le serveur ni redémarrer. Objectif : simplicité de configuration.

## Buts, non-buts

- But : une section « Annuaire lldap » (adresse, identifiant, mot de passe, test de connexion) qui s'applique sans redémarrage.
- But : le mot de passe est chiffré en base avec le chiffrement de secrets déjà en place (`ChiffrementSecrets`, clé et sel propres
  au serveur, générés à l'installation) : aucune nouvelle clé.
- Non-but : annuaire propre à chaque serveur enrôlé. Seul le Maître crée des identités ; la connexion à d'autres LDAP sera
  étudiée plus tard pour d'autres fonctionnalités (décision utilisateur 2026-12-31).
- Anti-but : le mot de passe ne doit jamais ressortir (formulaire, journaux, messages d'erreur, sauvegarde en clair, réponses HTTP).

## Approches considérées

- **A (retenue)** : écran sur le Maître, rechargement à chaud du client lldap, base prioritaire sur l'environnement.
- B : chaque serveur avec son lldap — remet en cause « seul le Maître crée les identités » et l'unicité des e-mails ; chantier
  d'architecture distinct, reporté.
- C : seulement le mot de passe en base, le reste en environnement — ne donne pas la simplicité demandée.

## Conception (A)

1. **Stockage** : adresse et identifiant en clair, mot de passe chiffré par `ChiffrementSecrets`, en base (même mécanisme de
   réglages que `/admin/sso-config` : ce qui est en base prime, champ vide = retour à la variable d'environnement). Les variables
   d'environnement existantes restent valables (valeurs par défaut) : un Maître déjà configuré continue de fonctionner.
2. **Écran** : section « Annuaire lldap » dans l'espace d'administration du Maître, réservée à `ROLE_ADMIN` (comme sso-config),
   champ mot de passe en écriture seule (jamais réaffiché ; vide = inchangé), bouton « Tester la connexion » (obtention d'un jeton
   avec les valeurs saisies, résultat générique sans détail sensible), CSRF, en-têtes no-store. Visible seulement sur le Maître.
3. **Rechargement à chaud** : `LldapClient` n'existe aujourd'hui que si les trois propriétés sont non vides au démarrage
   (`LldapConfigure`). Il devient reconstruit à l'enregistrement. Les consommateurs (`CreationCompteService`,
   `CreationIdentiteInviteeMaitre`) lisent l'annuaire par `ObjectProvider<AnnuaireIdentites>` et traitent « absent » comme
   « indisponible » : l'équivalence « non configuré = indisponible (503) » doit être conservée exactement.
4. **Validation** : adresse absolue http(s) avec hôte (règle actuelle de `LldapClient.validerUrl`), identifiant et mot de passe non
   vides ; une erreur ne contient jamais la valeur saisie.
5. **Droits et journal** : modification réservée à `ROLE_ADMIN` ; trace d'audit sans valeur de secret.
6. **Documentation** : `docs/connexion-authelia.md` (section lldap) explique le réglage par l'écran, garde les variables comme
   valeurs par défaut, et rappelle de créer un compte de service **dédié au Maître** dans le groupe `lldap_admin` (distinct de
   celui d'Authelia).

## À la charge du constructeur

- Table et migration des réglages (suivre la numérotation : plan 3 réserve V42 et suivantes ; prendre le numéro libre suivant à
  l'implémentation), nom exact des colonnes.
- Mécanisme exact de rechargement (bean délégant reconstruit, ou fournisseur interrogé à chaque appel) en préservant la
  sémantique « absent = indisponible ».
- Que faire si la clé de chiffrement change (valeur illisible → traiter comme non configuré, avec message fixe).
- Tests : mot de passe jamais dans une réponse/journal/exception ; priorité base > environnement ; vide = retour à l'environnement ;
  accès refusé hors `ROLE_ADMIN` et hors Maître ; test de connexion sans fuite.

## Risques connus

- Un administrateur ayant `ROLE_ADMIN` peut remplacer l'adresse de lldap par un serveur à lui et récupérer ainsi le mot de passe de
  service lors du test ou des opérations : l'adresse doit rester une décision d'administrateur de confiance (même niveau de
  confiance que l'accès au fichier d'environnement). À mentionner dans la documentation d'exploitation.
- Le compte de service reste puissant (`lldap_admin`) : le garder dédié et à mot de passe unique.
