# Connexion unique par Authelia et LDAP : procédure d'installation

Objectif : une personne a UN identifiant et UN mot de passe pour tous les serveurs du site. Elle se connecte sur le
portail `https://auth.logicielpourtous.com` (Authelia, sur le VPS, adossé à l'annuaire lldap hébergé au même endroit), puis arrive sur le serveur de
sa société sans retaper son mot de passe. Les mots de passe ne sont jamais saisis dans le site lui-même.

Exploitation courante du serveur (le Maître sur le VPS, sauvegardes, mises à jour) : voir `docs/exploitation-vps.md`.

Architecture :

- lldap (conteneur du même `compose.yml` qu'Authelia, sur le VPS) : annuaire des utilisateurs. Son port LDAP n'est joignable que par Authelia, sur
  le réseau Docker du compose (aucun port publié) ; seule l'interface web écoute, sur `127.0.0.1`, et s'atteint par tunnel SSH.
- Authelia (VPS, `100.64.0.3`) : portail et fournisseur OpenID Connect, derrière le Nginx du VPS.
- Chaque serveur du site (Maître `https://master.logicielpourtous.com`, VPS, serveurs de partenaires et de clients) est un client
  OpenID Connect d'Authelia, avec son propre identifiant et son propre secret.
- Le rattachement société -> serveur reste dans la base du Maître (page « Fédération »).

Exemples de fichiers : `docs/exemples/authelia/` (`compose.exemple.yml`, `configuration.exemple.yml`, `nginx-auth.exemple.conf`,
`proprietes-site.exemple.md`). Les valeurs `CHANGER_MOI` sont à remplacer ; aucun secret ne doit être ajouté au dépôt.

Ordre conseillé : 1, 2, 3, 4, 5, puis les tests de base (point 9) et la vérification (point 10). Ne migrez les comptes (point 6) qu'une fois la vérification réussie.

---

## 1. Annuaire lldap (sur le VPS, dans le compose d'Authelia)

lldap est un annuaire LDAP léger. Il tourne dans le **même `compose.yml`** qu'Authelia (voir `docs/exemples/authelia/compose.exemple.yml`) : Authelia le
joint par `ldap://lldap:3890` sur le réseau Docker du compose, sans publier le port LDAP sur l'hôte.

1. **Secrets**, un fichier chacun dans `lldap/secrets/` (droits `0400`, dossier en `0700`), jamais dans le dépôt : `jwt` et `key_seed` (chaînes aléatoires
   longues, par exemple `openssl rand -base64 48 | tr -d '\n'`) et `admin_pass` (mot de passe du compte `admin` de lldap, à saisir sans qu'il apparaisse
   dans l'historique). Les variables `LLDAP_JWT_SECRET_FILE`, `LLDAP_KEY_SEED_FILE` et `LLDAP_LDAP_USER_PASS_FILE` du compose sont à vérifier dans la
   documentation de la version de lldap installée.
2. `docker compose up -d lldap`, puis `docker logs lldap` : aucune erreur.
3. **Interface web par tunnel SSH** : depuis votre poste, `ssh -L 17170:127.0.0.1:17170 <utilisateur>@<serveur>`, puis `http://127.0.0.1:17170`. Connexion avec
   l'identifiant `admin` et le mot de passe du fichier `admin_pass`. L'interface n'est jamais exposée sur Internet.
4. **Compte de service `authelia`** : créer l'utilisateur `authelia`, avec un e-mail qui n'est celui d'aucune personne (par exemple
   `authelia@service.invalid`, domaine réservé qui ne peut ni exister ni recevoir de courrier), le mettre dans le groupe **`lldap_password_manager`** (il peut
   alors changer les mots de passe sans être administrateur de l'annuaire), et lui donner un mot de passe **identique au contenu du fichier
   `secrets/ldap_password`** d'Authelia, écrit sans retour à la ligne (`printf '%s'`). Pour désactiver la réinitialisation de mot de passe par Authelia
   (`password_reset.disable: true`), un compte du groupe `lldap_strict_readonly` suffit.
5. **Utilisateurs** : pour chacun, identifiant (`uid`), nom et surtout l'**e-mail, obligatoire et unique**. Authelia accepte à la connexion l'e-mail OU
   l'identifiant ; le site rattache la personne à son compte existant par l'e-mail. Créer un groupe `administrateurs` (nom exact utilisé par la politique
   d'autorisation du point 5) et y mettre les administrateurs : c'est ce groupe qui déclenche le double facteur obligatoire.
6. **Réserver l'écriture à l'administration.** Celui qui peut modifier l'e-mail d'un utilisateur de l'annuaire peut prendre le compte du site
   correspondant : seuls les administrateurs de l'annuaire doivent y écrire, et les utilisateurs ne doivent pas pouvoir changer leur propre e-mail.
7. **Ne pas publier le port LDAP.** Si un annuaire LDAP distant est préféré (par exemple un NAS), le joindre uniquement par un réseau privé, en `ldaps://`,
   avec un certificat valide, et adapter l'`address` d'Authelia (point 2) ; l'implémentation `lldap` d'Authelia convient aux deux cas.
8. Contrôle : après le démarrage d'Authelia (point 2), `docker logs authelia` ne doit signaler aucune erreur de connexion LDAP. Un mot de passe du compte de
   service différent de celui du fichier `ldap_password` produit `invalid credentials` ; un nom d'hôte erroné (`ldap` au lieu de `lldap`) produit un échec de
   résolution de nom qui fait redémarrer Authelia en boucle.

## 2. Authelia sur le VPS (4.39 ou plus récent)

Fichiers de départ : `compose.exemple.yml` et `configuration.exemple.yml`.

1. Créer un dossier, par exemple `/opt/authelia/`, avec `config/` et `secrets/` (droits restreints : `chmod 700 secrets`).
2. Générer les secrets, un fichier chacun dans `secrets/` (droits `0400`), jamais dans le dépôt. Avec l'image d'Authelia (un appel par secret) :
   `docker run --rm authelia/authelia:4.39.28 authelia crypto rand --length 64 --charset alphanumeric` pour `jwt_reset_password` (à fournir même si la
   réinitialisation est désactivée), `session`, `storage_encryption_key`, `oidc_hmac` ; `ldap_password` est le mot de passe du compte `authelia` et
   `smtp_password` celui du SMTP. La clé privée de signature OpenID Connect :
   `docker run --rm -v "$PWD/secrets:/out" authelia/authelia:4.39.28 authelia crypto pair rsa generate --bits 4096 --directory /out`
   puis renommer `secrets/private.pem` en `secrets/oidc_jwks_rsa.pem` (et supprimer `public.pem`, inutile). (`openssl rand -hex 64` et
   `openssl genrsa -out oidc_jwks_rsa.pem 4096` conviennent aussi.) Le tag `4.39.28` était la dernière 4.39 connue à la rédaction : vérifiez-le avec
   `docker pull authelia/authelia:4.39.28`, sinon prenez la dernière 4.39.x.
3. Copier `configuration.exemple.yml` vers `config/configuration.yml` et renseigner : DN de base LDAP (remplacer `CHANGER_MOI` par le vôtre, le même que
   `LLDAP_LDAP_BASE_DN`), adresse `ldap://lldap:3890` (nom du conteneur lldap), nom du groupe des administrateurs, SMTP. Points à connaître :
   - **Identifiant et groupes** : `implementation: lldap` fournit les filtres adaptés. La connexion accepte l'e-mail ou l'identifiant (`uid`), et les groupes
     sont lus par l'attribut `member`. Si un autre annuaire LDAP est utilisé, vérifier les classes d'objets et les attributs réels avec un `ldapsearch`,
     et ne pas mettre `mail` comme `username` : le groupe des administrateurs ne serait alors jamais trouvé et le double facteur ne leur serait **jamais
     exigé**, sans erreur visible.
   - **Mots de passe** : avec l'exemple fourni, `password_reset.disable` et `password_change.disable` valent `false`, ce qui suppose le compte de service dans le
     groupe `lldap_password_manager` (point 1). Pour les désactiver, les mettre à `true` et réduire le compte à `lldap_strict_readonly`.
   - **Redémarrage** : Authelia ne relit sa configuration qu'au redémarrage (`docker compose restart authelia`) : `docker compose up -d` seul ne la
     recharge pas si le conteneur n'a pas changé.
   - **Sessions** : le cookie est limité au portail `auth.logicielpourtous.com` (à vérifier avec la documentation d'Authelia de votre version, 4.39) ; il n'y a
     pas de `default_redirection_url` (inutile ici, et elle doit appartenir au domaine du cookie). « Se souvenir de moi » est désactivé (`remember_me: -1`) : la
     déconnexion n'étant que locale (point 7), une session longue sur un poste partagé resterait ouverte ; on peut accepter une durée courte si le
     confort prime, au prix de ce risque.
   - Les règles `access_control` ne servent pas ici : l'accès des clients est réglé par `authorization_policies`.
   - **Notifications** : l'enrôlement du double facteur (TOTP) demande un code envoyé par le notifier (e-mail de l'utilisateur). Pour les premiers tests sans SMTP,
     utiliser `notifier.filesystem` (`filename: '/config/notification.txt'`, page de documentation `.../configuration/notifications/file/`) et lire le code dans ce fichier ;
     un seul fournisseur à la fois. Revenir à SMTP ensuite.
4. **Un client confidentiel par serveur.** Pour chaque serveur (Maître, VPS, puis chaque serveur ajouté) :
   - choisir un `client_id` propre (`site-maitre`, `site-vps`, ...) ;
   - générer un secret aléatoire long, le noter pour le serveur concerné, et en calculer l'**empreinte** :
     `docker run --rm authelia/authelia:4.39.28 authelia crypto hash generate pbkdf2 --variant sha512 --random --random.length 72 --random.charset rfc3986`
     (la commande affiche le secret en clair et son empreinte : l'empreinte `$pbkdf2-sha512$...` va dans `client_secret` du fichier
     de configuration ; le secret en clair va uniquement dans les propriétés du serveur concerné, point 4) ;
   - `redirect_uris` : exactement `https://<adresse-publique-du-serveur>/login/oauth2/code/authelia` (pour le Maître :
     `https://master.logicielpourtous.com/login/oauth2/code/authelia`). **Si un même site est joint par plusieurs adresses** (par exemple l'adresse publique de
     l'application ET celle du Maître sur la même instance), la liste doit contenir **chaque** adresse de retour : Authelia refuse la connexion sur un hôte
     absent de la liste (`redirect_uri ... did not match` dans `docker logs authelia`). Lors d'une modification, **ajouter** une adresse sans remplacer les autres ;
   - `scopes` : `openid`, `email`, `profile` ;
   - PKCE exigé : `require_pkce: true` et `pkce_challenge_method: 'S256'`. Le site envoie PKCE `S256` pour le fournisseur `authelia` (résolveur de requêtes d'autorisation dédié) ;
     contrôlez-le au premier essai : si Authelia refuse l'autorisation pour une raison de PKCE, la requête n'envoie pas `code_challenge` ;
   - consentement préconfiguré : `consent_mode: 'implicit'` (clients de confiance, pas d'écran de consentement) ;
   - par défaut le jeton d'identité ne contient pas l'e-mail (Authelia le sert par `userinfo`) : la politique `claims_policies.site.id_token` de l'exemple y place
     `email`, `email_verified`, `name` et `preferred_username`, et chaque client la référence (`claims_policy: 'site'`) ;
   - **`email_verified` est toujours à vrai côté Authelia**, sans vérification réelle de l'adresse, quel que soit l'utilisateur. La vérification d'e-mail du site ne
     protège donc pas ici : **la confiance repose entièrement sur le contrôle des écritures dans l'annuaire** (point 1 : écriture réservée à l'administration,
     `mail` non modifiable par l'utilisateur, pas d'écriture du compte de service sur `mail`).
5. **Double facteur obligatoire pour les administrateurs** : la politique d'autorisation `site` de l'exemple exige `two_factor` pour le groupe LDAP
   des administrateurs et `one_factor` pour les autres. Chaque administrateur enregistre son application TOTP à sa première connexion.
6. Lancer : `docker compose up -d`, puis `docker compose logs authelia` : aucune erreur de configuration ni de connexion LDAP.
7. Bonne pratique : **sauvegarder `config/`** (configuration et base SQLite) et un exemplaire chiffré des secrets, hors du VPS ; garder la
   limitation d'essais (`regulation`) activée ; ne jamais exposer le port 9091 autrement que par le Nginx (l'exemple l'attache à `127.0.0.1`).

## 3. Nginx du VPS

Fichier de départ : `nginx-auth.exemple.conf`.

1. Obtenir un certificat pour `auth.logicielpourtous.com` (par exemple avec certbot) et pour `master.logicielpourtous.com`.
2. Installer le bloc du portail `auth.logicielpourtous.com` : proxy vers `127.0.0.1:9091`, redirection HTTP -> HTTPS.
3. **En-têtes transmis** : `Host`, `X-Forwarded-Proto`, `X-Forwarded-Host`, `X-Forwarded-For`. Le site construit l'adresse de retour OpenID Connect
   à partir de la requête (`server.forward-headers-strategy=native`) : sans ces en-têtes, il annoncerait `http://` ou un mauvais hôte et
   Authelia refuserait le retour. Cela vaut **aussi pour `master.logicielpourtous.com`** (bloc fourni, avec le port réel du Maître) et pour
   chaque autre serveur du site placé derrière un Nginx.
4. Tailles et délais : `client_max_body_size` (1 Mo suffit pour le portail ; 50 Mo pour les serveurs du site, comme
   `spring.servlet.multipart.max-request-size`), `proxy_connect_timeout` court, `proxy_read_timeout` adapté.
5. `nginx -t`, puis recharger Nginx. Contrôle : `https://auth.logicielpourtous.com/.well-known/openid-configuration` doit répondre en JSON,
   avec `"issuer": "https://auth.logicielpourtous.com"`.

## 4. Propriétés du site, serveur par serveur

Ces valeurs peuvent aussi se régler dans l'écran `/admin/sso-config` (point 4 bis) ; ce qui y est enregistré prime sur ce point, qui donne les valeurs **par défaut**. Détail complet : `docs/exemples/authelia/proprietes-site.exemple.md`. Valeurs en variables d'environnement du serveur (les secrets ne sont jamais écrits dans
un fichier du dépôt). **Deux noms équivalents existent** : (1) `AUTHELIA_CLIENT_ID`, `AUTHELIA_CLIENT_SECRET`, `AUTHELIA_ISSUER_URI`,
`MAITRE_URL_PUBLIQUE`, valables si vous **décommentez** les lignes correspondantes de `application.properties.example` (copiées dans votre
`application.properties`) ; (2) `SPRING_SECURITY_OAUTH2_CLIENT_*` et `APP_AUTH_AUTHELIA_*`, qui fonctionnent sans modifier le fichier. Dans le
conteneur, utilisez **une seule** de ces deux formes (la forme (1), lignes décommentées, est la plus lisible) et ne les mélangez pas :

**Chaque serveur (Maître et secondaires)** :

- `spring.security.oauth2.client.registration.authelia.client-id` : le `client_id` de CE serveur ;
- `spring.security.oauth2.client.registration.authelia.client-secret` : le secret en clair de CE serveur ;
- `spring.security.oauth2.client.provider.authelia.issuer-uri` : `https://auth.logicielpourtous.com`.

Les trois sont nécessaires : tant qu'une seule est vide, la connexion par Authelia est absente et le site se comporte comme avant.
(Variables équivalentes : `SPRING_SECURITY_OAUTH2_CLIENT_REGISTRATION_AUTHELIA_CLIENT_ID`, `..._CLIENT_SECRET`,
`SPRING_SECURITY_OAUTH2_CLIENT_PROVIDER_AUTHELIA_ISSUER_URI`.) Garder `server.forward-headers-strategy=native`.

**Authelia doit être configuré sur CHAQUE serveur cible** (Maître, VPS, serveurs de partenaires et de clients) : un serveur vers lequel l'aiguillage renvoie
un utilisateur mais dont les propriétés Authelia sont absentes affiche « momentanément indisponible ».

**Sur le Maître en plus** :

- `app.auth.authelia.issuer-uri` : `https://auth.logicielpourtous.com` (le Maître vérifie ainsi les jetons d'identité des serveurs secondaires) ;
- `app.auth.authelia.maitre-url-publique` : `https://master.logicielpourtous.com` (adresse où sont renvoyées les sociétés hébergées par le
  Maître lui-même).

**Page « Fédération » du Maître (`/intra/licence/federation`)**, pour chaque serveur secondaire enrôlé :

- renseigner l'**URL publique** (`https://<adresse-publique-du-serveur>`), c'est là que l'aiguillage renvoie l'utilisateur ;
- renseigner l'**identifiant client OpenID Connect** : le même `client_id` que dans Authelia pour ce serveur (champ `oidc_client_id`). Le
  Maître n'accepte les jetons d'un serveur que si leur destinataire est cet identifiant.

Redémarrer chaque serveur après modification des propriétés.

## 4 bis. Réglages du compte unique dans l'écran d'administration

Les réglages du compte unique se font dans l'écran **`/admin/sso-config`**, section « Compte unique (Authelia) », réservé au rôle `ROLE_ADMIN` du
serveur concerné (chaque serveur a ses propres réglages). Ils sont enregistrés en base (secret chiffré), **appliqués sans redémarrage**, et
**la base prime** : les propriétés et variables d'environnement du point 4 restent des valeurs **par défaut**, utilisées pour un champ laissé vide.
Pour revenir à la valeur de l'environnement, vider le champ et enregistrer.

**Champs de l'écran**

| Champ | Ce qu'il contrôle |
|---|---|
| Adresse d'Authelia | L'`issuer-uri` : adresse https du portail (`https://auth.logicielpourtous.com`). Sert à la connexion, au lien « Mot de passe oublié ? » et à la déconnexion. |
| Identifiant du client | Le `client_id` de CE serveur dans Authelia (`site-maitre`, `site-vps`...). |
| Adresse publique de ce serveur | L'adresse où les utilisateurs atteignent CE serveur (`https://app.logicielpourtous.com`). L'adresse de retour déclarée dans Authelia en est déduite : `<adresse publique>/login/oauth2/code/authelia`. Cette valeur n'a pas d'équivalent par variable d'environnement. |
| Adresse de retour après déconnexion (facultative) | Où ramener le navigateur après la déconnexion d'Authelia. Si elle est vide, elle est **déduite de l'adresse publique** (`https://app.logicielpourtous.com/login?logout`) ; une valeur explicite l'emporte. Mêmes règles que le point 7 : https, dans le domaine parent du portail. |
| Adresse publique du Maître (Maître seulement) | Équivalent de `app.auth.authelia.maitre-url-publique` (point 4). |
| Secret du client (écriture seule) | Jamais affiché. Vide = inchangé. L'indicateur « Secret : défini / non défini » donne seulement l'état. Le bouton « Effacer le secret » le supprime. |

Le badge « Configuré » apparaît quand l'adresse d'Authelia, l'identifiant et le secret sont tous disponibles (base ou environnement).

### Ajouter un serveur au compte unique

1. Sur le serveur à ajouter, ouvrir `/admin/sso-config` en `ROLE_ADMIN`.
2. Renseigner « Adresse d'Authelia », « Identifiant du client » et « Adresse publique de ce serveur », puis « Enregistrer ».
3. **Avertissement : générer un secret remplace tout de suite le secret actif.** Pour un serveur déjà branché, la connexion par le compte unique
   **échoue** tant que l'empreinte n'est pas collée dans Authelia et qu'Authelia n'est pas redémarré. La page `/login/secours` (point 5 bis)
   reste disponible : en avoir noté l'adresse avant de commencer.
4. Cliquer « Générer un secret client ». Le secret est enregistré chiffré sans être affiché ; la réponse montre **une seule fois** un bloc à coller
   dans la liste `clients:` de la configuration d'Authelia. Il contient l'empreinte (`$pbkdf2-sha512$...`), jamais le secret. Le copier tout de suite :
   il ne sera plus affiché (en cas de perte, générer à nouveau).
5. Coller le bloc dans `clients:` de `config/configuration.yml` sur le VPS (en conservant la politique `site` et la `claims_policy` du point 2).
6. Facultatif : contrôler l'empreinte avec l'outil d'Authelia, par exemple
   `authelia crypto hash validate --password '<mot de passe du client>' -- '<empreinte>'`. La syntaxe est à confirmer avec la version installée
   (`authelia crypto hash validate --help`) ; le secret en clair n'étant pas affiché, ce contrôle n'est possible qu'avec un secret saisi par vous.
7. Redémarrer Authelia (`docker compose restart authelia`), puis `docker compose logs authelia` : aucune erreur de configuration.
8. Revenir sur `/admin/sso-config` et cliquer « Tester la connexion à Authelia », puis essayer une vraie connexion (point 10).
9. Côté Maître, déclarer le serveur dans la page « Fédération » (point 4).

Variante : saisir soi-même un secret dans le champ « Secret du client » (en calculant l'empreinte avec la commande du point 2) ; le champ est en écriture seule.

### Bouton « Tester la connexion à Authelia »

Il interroge `<adresse d'Authelia>/.well-known/openid-configuration` et affiche seulement un résultat : joignable, injoignable, réponse inattendue
(l'adresse répond mais ce n'est pas Authelia) ou adresse refusée. Garde-fous : https obligatoire, délai de 3 secondes, aucune redirection suivie,
corps de réponse jamais affiché, et refus des adresses IP littérales, des noms locaux et des noms qui désignent une adresse locale, privée ou réservée.
Le test exige donc une adresse publique, sur le port 443.
C'est pourquoi l'action est réservée à l'administrateur et ne renvoie jamais le contenu de la réponse.

### Si une valeur erronée empêche la connexion

1. Ouvrir `/login/secours` (adresse à noter dans le gestionnaire de mots de passe : aucun lien n'y mène en cas de panne) et se connecter avec le compte
   administrateur local (point 5).
2. Ouvrir `/admin/sso-config`, corriger le champ erroné (ou vider le champ pour revenir à la valeur de l'environnement), « Enregistrer » : c'est appliqué
   immédiatement. En cas de doute sur le secret, regénérer et refaire la procédure ci-dessus.

### Ce qui reste à faire

- **Étape 2** : distribuer les réglages **non secrets** depuis la page « Fédération » du Maître vers les serveurs distants. Le **secret restera local**
  à chaque serveur. Tant qu'elle n'existe pas, les réglages se font serveur par serveur dans `/admin/sso-config`.
- **Retour sur le site après déconnexion** : exige le cookie de session d'Authelia élargi à `logicielpourtous.com` (`session.cookies[].domain`), avec son
  avertissement : voir le point 7, « Retour sur le site dans le même onglet ».

## 5. Compte administrateur local de secours (Maître)

Les administrateurs passent au LDAP (avec double facteur). Pour ne jamais être enfermé dehors si Authelia, le LDAP ou le VPS est en panne,
**un compte administrateur local reste sur le Maître** :

1. Créer (ou conserver) un compte local avec le rôle `ROLE_ADMIN` sur le Maître, avec une adresse e-mail dédiée (distincte de celle des
   administrateurs du LDAP).
2. Lui donner un mot de passe fort et unique (gestionnaire de mots de passe, au moins 20 caractères), conservé hors ligne.
3. Usage rare : uniquement en cas de panne de la connexion unique. Le formulaire local est la page `/login/secours` (adresse à noter dans le gestionnaire de mots de passe, car aucun lien ne la propose en cas d'erreur 502 du Nginx).
4. Le tester régulièrement (par exemple chaque trimestre et après chaque mise à jour du site) : connexion par `/login/secours`, accès à
   l'administration.

## 5 bis. Pages de connexion

Quand le fournisseur `authelia` est configuré (les trois propriétés du point 4), la page `/login` propose le compte unique par défaut :

- un grand bouton « Se connecter » (vers `/oauth2/authorization/authelia`), le texte « Vous utilisez le compte unique de Logiciel pour tous. » et un lien
  « Mot de passe oublié ? » vers le portail Authelia. L'adresse du lien est l'`issuer-uri` de la configuration (jamais celle de la requête) ; si elle
  n'est pas en `https`, le lien n'est pas affiché. Les boutons Google/Microsoft restent affichés s'ils sont configurés, sous le bouton principal ;
- le formulaire local (identifiant, mot de passe, « se souvenir de moi », captcha) n'est **pas rendu** sur `/login` ;
- pas de redirection automatique vers Authelia (évite les boucles et la reconnexion immédiate après une déconnexion).

**Adresse de secours `/login/secours`** (publique) : elle affiche le formulaire local, avec l'avertissement « Connexion de secours réservée aux comptes
locaux ». C'est le recours du compte administrateur local du point 5 (panne d'Authelia, du LDAP ou du VPS). Le formulaire poste sur `POST /login` avec
un champ caché `secours=1` : un échec (identifiants ou captcha) revient sur `/login/secours?error`, sinon sur `/login?error`. Quand Authelia est
indisponible, `/login?error=authelia` affiche « Le compte unique est momentanément indisponible » avec un lien discret « Connexion de secours ».

Un lien discret « Connexion de secours » est toujours affiché sous le bouton quand Authelia est configuré (inscription, réinitialisation et boutique
continuent à renvoyer vers `/login`, avant le chantier 4). Sans configuration Authelia, rien ne change : `/login` garde le formulaire local.

## 5 ter. Administrateurs fédérés (serveurs enrôlés)

Pour qu'une même personne soit administrateur sur plusieurs serveurs sans recréer un compte à chaque fois, la liste des administrateurs est tenue
sur le Maître et appliquée automatiquement aux serveurs enrôlés.

1. **Où les saisir** : sur le Maître, dans la fiche du compte de licence (`/intra/licence/comptes`, section « Administrateurs fédérés du compte »).
   Ajouter ou retirer les adresses e-mail une par une.
2. **Case par serveur** : dans la même fiche, chaque serveur du compte a une case « Administrateurs fédérés » (bouton Activer / Désactiver).
   Seuls les serveurs dont la case est cochée reçoivent la liste.
3. **Délai** : chaque serveur enrôlé relit la liste peu après son démarrage, puis toutes les **10 minutes**. Un ajout ou un retrait peut donc
   mettre jusqu'à 10 minutes à apparaître. Le Maître ne se synchronise pas sur lui-même.
4. **Comptes sans mot de passe** : un compte créé par cette synchronisation n'a pas de mot de passe utilisable ; il s'ouvre uniquement par la
   connexion unique (Authelia). Un compte existant qui reçoit le rôle administrateur devient lui aussi ouvert seulement par la connexion unique.
   Les administrateurs fédérés ne s'authentifient que par Authelia : la connexion Google, le mot de passe local et les sessions ou jetons
   ouverts autrement ne leur donnent pas accès. Après une promotion, la personne se reconnecte donc par le compte unique.
   Le retrait d'une adresse retire le rôle ; un compte créé par la synchronisation est alors désactivé (jamais supprimé).
   Si l'adresse revient dans la liste (case du serveur réactivée, portée élargie, adresse ajoutée de nouveau), ce compte est **réactivé**
   avec son rôle à la synchronisation suivante. Seuls les comptes que la synchronisation a elle-même créés puis désactivés sont réactivés ;
   un compte désactivé par quelqu'un d'autre reste désactivé.
5. **`/login/secours` inchangé** : le compte local de secours (point 5, et page `/login/secours` du point 5 bis) et la page `/login/secours` ne sont pas concernés. Ils continuent de
   fonctionner comme avant, y compris quand la liste est vide ou illisible.
6. **Portée** : par défaut, un administrateur fédéré est valable sur **tous** les serveurs du compte. Dans la même fiche, on peut le limiter à
   certains serveurs (« Certains serveurs » puis les cases à cocher). Seuls des serveurs du compte sont acceptés. Décocher un serveur retire
   l'administrateur de la liste de ce serveur : à la synchronisation suivante, le rôle lui est retiré là-bas.

Si le Maître est injoignable ou renvoie une liste invalide, le serveur enrôlé ne change rien et réessaie au passage suivant.

## 6. Migration des comptes existants vers le LDAP

Principe (outil d'export à venir) :

- export des comptes **sans mot de passe** ; l'identifiant LDAP est l'e-mail ;
- mot de passe : avec l'option (a) du point 1 (par défaut), l'administration le définit dans le LDAP et le transmet par un canal sûr ; avec l'option (b),
  chaque personne le définit via le lien de réinitialisation d'Authelia envoyé par e-mail ;
- tant qu'un compte n'est pas dans le LDAP, la connexion locale continue de fonctionner comme avant.

En attendant l'outil, on peut créer les premiers utilisateurs à la main dans le LDAP (point 1), avec le même e-mail que leur compte du site.

## 7. Comportements à connaître

- **Rattachement par e-mail** : la connexion par Authelia ouvre le compte du site **déjà existant** portant le même e-mail (sans tenir compte des
  majuscules). Aucun compte n'est créé à partir d'une identité externe. Message identique dans tous les refus : « Connexion impossible avec ce compte. »
- **E-mail vérifié obligatoire** pour tous les fournisseurs OpenID Connect (Authelia, Google). Il n'y a pas de connexion Microsoft par cette voie.
- **Déconnexion** : le site ferme sa propre session, puis un utilisateur connecté par le compte unique arrive sur la page `/deconnecte`
  (« Vous êtes déconnecté du site. »). Cette page propose, avec un avertissement pour les postes partagés, le lien « Fermer aussi la session du
  compte unique » qui ouvre la page de déconnexion du portail (`<issuer-uri>/logout`) dans un **nouvel onglet**. L'adresse de ce lien vient
  uniquement de la configuration (`spring.security.oauth2.client.provider.authelia.issuer-uri`, en https obligatoire), jamais de la requête ; elle
  n'est affichée que pour une session venue d'Authelia. Les comptes locaux, Google et Microsoft se déconnectent comme avant (retour à
  `/login?logout`), de même si le portail n'est pas configuré ou pas en https. La session Authelia reste donc ouverte tant que l'utilisateur ne
  clique pas sur ce lien (ou jusqu'à son expiration). La déconnexion unique complète, sans clic supplémentaire, viendra avec Authelia 4.40
  (déconnexion OpenID Connect, non publiée à ce jour).
  Marqueur de session : une connexion réussie par Authelia pose l'attribut de session `COMPTE_UNIQUE` (jamais pour un compte local, Google ou
  Microsoft). Un compte à plusieurs sociétés voit son authentification OAuth2 remplacée au choix de société ; le marqueur est conservé à ce moment
  et lu par un `LogoutHandler` dédié (avant l'invalidation de la session), si bien que la déconnexion mène aussi à `/deconnecte?sso=1`. Il ne
  donne aucun droit : il sert seulement à choisir cette page publique.
  **Retour sur le site dans le même onglet (optionnel)** : variable par serveur `APP_AUTH_AUTHELIA_RETOUR_DECONNEXION` (propriété
  `app.auth.authelia.retour-deconnexion`), par exemple `https://master.logicielpourtous.com/login?logout` ou
  `https://app.logicielpourtous.com/login?logout`. Si elle est renseignée et valide, la déconnexion d'un compte unique envoie le navigateur, dans le
  **même onglet**, vers `<issuer-uri>/logout?rd=<retour encodé>` : Authelia ferme sa session puis ramène l'utilisateur sur le site, sans page
  intermédiaire. Le retour doit être une adresse https, sans identifiants intégrés ni fragment, dont l'hôte est le domaine parent du portail ou l'un de
  ses sous-domaines (portail `auth.logicielpourtous.com` : parent `logicielpourtous.com`). Sinon la propriété est ignorée (avertissement dans le
  journal, sans secret) et le comportement ci-dessus (page `/deconnecte?sso=1`, conservée en repli) s'applique. Le retour ne vient jamais de la requête.
  **Côté Authelia**, Authelia n'accepte `rd` que si l'hôte appartient au domaine de son cookie de session : il faut donc dans la configuration
  d'Authelia `session.cookies[].domain: 'logicielpourtous.com'` (`authelia_url` reste `https://auth.logicielpourtous.com`).
  **Avertissement** : ce cookie élargi est envoyé à **tous les sous-domaines** de `logicielpourtous.com` ; ne l'élargir que si tous sont de confiance.
  Les serveurs sur un **autre nom de domaine** ne sont pas couverts : Authelia refuse `rd` et affiche son propre portail. La syntaxe et le
  comportement exacts de `rd` sont à **vérifier au premier essai** (non confirmés par la documentation officielle).
- **Authelia ou LDAP indisponible** : seule la connexion locale fonctionne. Si le site n'a pas encore pu joindre Authelia, le bouton renvoie à la page
  de connexion avec le message « momentanément indisponible ». Une fois la découverte d'Authelia mise en cache (après une première connexion réussie),
  une panne ultérieure mène le bouton vers une erreur de passerelle du Nginx (502) : seul le formulaire local, `/login/secours`, reste utilisable. Dans ce cas aucun lien vers cette page n'est affiché : les administrateurs doivent connaître l'adresse `/login/secours` (à noter dans leur gestionnaire de mots de passe).
- **Comptes non synchronisés entre serveurs** : si le compte d'une personne n'existe pas sur le serveur cible, le navigateur peut tourner en boucle de
  redirection (symptôme `ERR_TOO_MANY_REDIRECTS`). Cause : compte absent sur le serveur cible ; remède : créer ou déménager le compte (point 6).
- **Plusieurs sociétés / serveurs** : une personne appartenant à plusieurs sociétés voit une page de choix ; une seule destination
  entraîne la redirection directe vers `/oauth2/authorization/authelia` du serveur concerné (route `/connexion/aiguillage` côté serveur
  secondaire ; `POST /api/licence/aiguillage` côté Maître, réservé aux serveurs de licence actifs authentifiés par leur clé).
- **Double facteur** : exigé par Authelia pour le groupe des administrateurs ; la politique se règle par groupe et par client dans la
  configuration d'Authelia.

## 8. Retour arrière

Retirer (ou vider) les trois propriétés `spring.security.oauth2.client.*.authelia.*` d'un serveur, et `app.auth.authelia.issuer-uri` sur le
Maître, puis redémarrer : le bouton disparaît, l'aiguillage est désactivé, et la connexion locale seule (plus Google si configuré)
fonctionne exactement comme avant. Rien n'est à défaire dans la base. Côté infrastructure, arrêter Authelia (`docker compose down`)
ne casse pas la connexion locale.

## 9. Tests de base avant de brancher le site

À faire avant d'ajouter la moindre propriété Authelia au site (ordre conseillé : après les points 1 à 3, avant le point 10).

1. **Annuaire, depuis le réseau du compose** : lldap doit tourner (`docker compose ps`) et `docker logs lldap` ne doit montrer aucune erreur. Authelia le joint par son nom
   de conteneur : un nom erroné (`ldap` au lieu de `lldap`) se voit tout de suite dans `docker logs authelia` (échec de résolution de nom, redémarrage en boucle).
2. **Validation de la configuration** : `docker compose run --rm authelia authelia validate-config --config /config/configuration.yml` ne doit signaler aucune erreur
   (la commande ne teste pas la connexion LDAP ni SMTP ; confirmez-la avec `authelia validate-config --help` si elle diffère dans votre version).
3. **Démarrage et journaux** : `docker compose up -d`, puis `docker compose logs authelia` : pas d'erreur de configuration, ni de connexion au LDAP ou au SMTP.
4. **Navigateur** : ouvrir `https://auth.logicielpourtous.com`, se connecter avec l'utilisateur de test (e-mail ou `uid`). Pour un administrateur, enregistrer le TOTP (le code
   d'enrôlement arrive par le notifier). Contrôler qu'un membre du groupe `administrateurs` se voit bien demander le second facteur.
5. `https://auth.logicielpourtous.com/.well-known/openid-configuration` répond en JSON avec le bon `issuer` (point 3).


## 10. Vérification pas à pas

Commencer avec UN utilisateur et UN serveur (le Maître), avant d'étendre.

1. Dans le LDAP : un utilisateur de test avec `mail` identique à celui d'un compte existant du site (non administrateur pour ce premier essai).
2. Authelia : `https://auth.logicielpourtous.com` s'affiche en HTTPS ; l'utilisateur de test s'y connecte (et enregistre son TOTP s'il est administrateur).
3. Sur le Maître, ajouter les trois propriétés et `app.auth.authelia.*`, redémarrer. La page de connexion affiche le bouton
   « Se connecter ».
4. Cliquer : redirection vers `auth.logicielpourtous.com`, saisie de l'identifiant et du mot de passe, puis retour sur
   `https://master.logicielpourtous.com/login/oauth2/code/authelia` et arrivée dans le site (choix de société si plusieurs appartenances).
5. Essais de refus attendus : un utilisateur LDAP sans compte du site, ou dont l'e-mail n'existe pas, voit « Connexion impossible avec ce compte. » ;
   aucun compte n'est créé.
6. Arrêter Authelia un instant : si une connexion par Authelia a déjà réussi depuis le démarrage du site, le bouton mène à une erreur de
   passerelle du Nginx (502), pas au message « momentanément indisponible » (qui n'apparaît que si le site n'a pas encore joint Authelia). Seul le
   formulaire local, `/login/secours`, reste utilisable (aucun lien n'y mène dans ce cas : connaître l'adresse). Redémarrer Authelia.
7. Étendre : ajouter le client du VPS (Authelia, propriétés du VPS, puis URL publique et identifiant client dans la page « Fédération »).
   Un utilisateur dont la société est hébergée ailleurs, qui se connecte via le VPS, doit être renvoyé vers le bon serveur sans retaper son
   mot de passe.
8. Tester le compte administrateur local de secours (point 5) avant de passer les administrateurs au LDAP.

## Annuaire lldap : creation et invitation des identites (Maitre)

Le Maitre cree les identites dans lldap via son API GraphQL (client `LldapClient`, actif seulement si l'adresse de lldap, l'identifiant et le mot de passe de service sont renseignes, et si le serveur est le Maitre). Ces trois valeurs se reglent **depuis l'ecran d'administration** (voir plus bas) ou, par defaut, par les variables d'environnement `LLDAP_URL`, `LLDAP_SERVICE_USER`, `LLDAP_SERVICE_PASSWORD` (jamais dans le depot ; compte de service lldap autorise a creer des utilisateurs).

Seul le Maître crée des identités : un serveur enrôlé demande la création d'un compte au Maître (`POST /api/licence/comptes`, authentifié
par la clé de licence du serveur) puis relit l'état de sa demande (`GET /api/licence/comptes/{id}`). Une adresse inconnue de lldap y est
créée puis invitée ; une adresse déjà connue reçoit une demande d'acceptation.

### Prérequis côté lldap

1. **Compte de service** : créer dans lldap un utilisateur dédié au Maître, membre du groupe `lldap_admin` (c'est le seul groupe de lldap qui
   peut créer des utilisateurs). Ne pas réutiliser un compte de personne, **ni le compte de service d'Authelia** : le compte du Maître est
   **dédié au Maître** et distinct de celui d'Authelia (droits très différents). Mot de passe long et unique, conservé dans le gestionnaire de mots
   de passe, jamais dans le dépôt.
2. **SMTP de lldap** : l'invitation envoyée à une nouvelle identité est le **lien de réinitialisation du mot de passe de lldap**, envoyé par
   lldap lui-même. Il faut donc, dans la configuration de lldap, le serveur SMTP (`LLDAP_SMTP_OPTIONS__SERVER`, `__PORT`, `__FROM`,
   `__SMTP_ENCRYPTION`, et les identifiants SMTP s'il en faut) et `LLDAP_SMTP_OPTIONS__ENABLE_PASSWORD_RESET=true`. Le réglage `http_url` de
   lldap (variable `LLDAP_HTTP_URL`) doit être son adresse publique (c'est elle qui figure dans le lien du mail). Un nom de variable inexact
   est ignoré par lldap sans erreur : vérifier ces noms dans la documentation de la version installée. Vérifier une fois à la main, depuis l'interface de lldap,
   qu'une réinitialisation de mot de passe envoie bien le mail.
3. **Envoi de mails du Maître** : le mail de demande d'acceptation (adresse déjà connue) est envoyé par le site lui-même, avec la
   configuration d'envoi de mails déjà utilisée par le Maître.

### Réglage depuis l'écran d'administration (Maître uniquement)

Page `/admin/lldap-config`, accessible par la tuile **« Annuaire (lldap) »** de la page d'accueil, réservée à l'**ADMIN Serveur** du Maître
(absente sur un serveur enrôlé). Elle permet de régler l'adresse, l'identifiant et le mot de passe du compte de service, sans modifier le fichier
d'environnement ni redémarrer le conteneur : la modification est prise en compte immédiatement.

- **La base prime sur l'environnement.** Les variables `LLDAP_URL`, `LLDAP_SERVICE_USER` et `LLDAP_SERVICE_PASSWORD` restent de simples **valeurs par
  défaut** : pour chaque champ, la valeur enregistrée en base est utilisée si elle existe, sinon celle de l'environnement. L'écran indique, champ par
  champ, la provenance de la valeur utilisée.
- **Champ vide = retour à l'environnement** : enregistrer un champ vide supprime la valeur de la base pour ce champ.
- **Mot de passe en écriture seule** : il n'est jamais réaffiché. Il est enregistré **chiffré en base** avec la clé de chiffrement du serveur. Un
  bouton permet de l'effacer.
- **Changement d'origine** (schéma, hôte ou port de l'adresse) : un **nouveau mot de passe est exigé dans la même requête**, afin qu'un mot de passe
  déjà enregistré ne soit jamais envoyé à une autre adresse. De même, si l'annuaire d'environnement a une autre origine que celle de la base, le
  mot de passe d'environnement n'est pas utilisé avec l'adresse de la base. Effacer l'adresse enregistrée est refusé dans le cas où le mot de
  passe en base serait alors présenté à l'origine de l'environnement, si celle-ci diffère.
- **« Tester »** agit sur la **configuration enregistrée**, pas sur les champs en cours de saisie : enregistrer d'abord, tester ensuite.
- **Clé de chiffrement changée** : le mot de passe enregistré devient illisible et doit être **ressaisi**. En attendant, l'annuaire est indisponible
  (réponse `503` aux demandes de création de compte), sans autre effet sur le site.
- **Confiance** : l'administrateur qui règle l'adresse de l'annuaire doit être de confiance, au même titre que la personne qui a accès au fichier
  d'environnement du serveur.

### Variables d'environnement (Maître uniquement)

Valeurs **par défaut**, utilisées pour les champs que l'écran ci-dessus n'a pas renseignés. À mettre **seulement sur le Maître**, dans le fichier
d'environnement du conteneur du site (jamais dans `application.properties` ni dans le dépôt). Les trois lignes `app.lldap.*=${LLDAP_…:}` de
`application.properties.example`, actives dans l'image publiée, lisent ces variables ; vides par défaut :

| Variable | Propriété | Contenu |
|---|---|---|
| `LLDAP_URL` | `app.lldap.url` | adresse interne de lldap, `http` ou `https` avec un hôte ; par exemple `http://127.0.0.1:17170` quand le conteneur du site tourne en réseau hôte sur le NAS, à côté de lldap |
| `LLDAP_SERVICE_USER` | `app.lldap.service-user` | identifiant du compte de service ci-dessus |
| `LLDAP_SERVICE_PASSWORD` | `app.lldap.service-password` | son mot de passe |

Une modification de ces variables demande de redémarrer le conteneur ; une modification faite à l'écran, non. Les serveurs enrôlés n'ont besoin
d'aucune de ces variables.

**Sans configuration** (ni écran ni variables, ou si l'une des trois valeurs est vide), le client lldap n'est pas créé : toute demande **valide** de création de compte reçoit la
réponse `503` (indisponible, à réessayer), et rien d'autre ne change (connexion, administrateurs fédérés, pages existantes fonctionnent comme
avant). Même `503` si l'envoi de mails du Maître n'est pas configuré, ou si lldap ou l'envoi est injoignable. Une demande invalide reçoit
toujours `400` (corps mal formé) ou `200` avec le statut `REFUSEE`, et un serveur qui dépasse sa limite horaire d'adresses reçoit `429`.
Un `503` persistant alors que la configuration semble renseignée : vérifier d'abord l'écran `/admin/lldap-config` (valeurs et provenance, mot de
passe défini, bouton « Tester »), puis, pour les variables, leur présence dans l'environnement du conteneur (noms exacts) et le redémarrage du site.

### Opérations lldap utilisées

Les opérations ci-dessous viennent de la documentation officielle de lldap (schéma GraphQL) et de ses discussions publiques : elles doivent
être **vérifiées sur l'instance réelle lors du premier essai** (point « Essai de bout en bout » ci-dessous).

Operations utilisees (d'apres le schema GraphQL officiel de lldap, a confirmer sur une instance reelle) :

- Jeton : `POST /auth/simple/login` avec `{"username","password"}`, reponse `{"token", "refreshToken"}` ; jeton envoye en `Authorization: Bearer`.
- Recherche par e-mail : `users(filters:{eq:{field:"mail", value:$v}}){id email}` sur `POST /api/graphql`. Le nom de champ `mail` est le point le moins certain ; la comparaison finale est faite cote Maitre sans tenir compte de la casse.
- Creation : `createUser(user:{id, email, displayName})` (`CreateUserInput`), sans mot de passe. L'identifiant (`id`) choisi est l'e-mail en minuscules (a confirmer : lldap doit accepter ce format).
- Invitation : `POST /auth/reset/step1/{uid}`, corps vide (route du code source de lldap, non documentee officiellement ; lldap ne l'enregistre qu'en POST) ; lldap envoie alors lui-meme l'e-mail de reinitialisation. Il faut activer cote lldap `smtp_options.enable_password_reset=true` (variable `LLDAP_SMTP_OPTIONS__ENABLE_PASSWORD_RESET`) avec le serveur SMTP (`SERVER`, `PORT`, `FROM`, `SMTP_ENCRYPTION`). Si l'utilisateur n'existe pas, lldap n'envoie rien et ne le signale pas.
- A verifier sur une instance reelle : la casse du filtre `eq` sur `mail` (le Maitre envoie l'adresse en minuscules ; si lldap compare en respectant la casse, une adresse stockee en casse mixte ne serait pas trouvee).
- Le lien place par lldap dans l'e-mail de reinitialisation utilise son reglage `http_url` (variable `LLDAP_HTTP_URL`), qui doit etre l'adresse publique de lldap.
- `app.lldap.url` doit etre une adresse interne absolue `http` ou `https` avec un hote (sinon le demarrage echoue) ; le client n'est cree que si l'URL, l'utilisateur et le mot de passe de service sont tous renseignes.
- lldap n'a pas de notion de compte desactive : `actif` vaut toujours `true`.

### Essai de bout en bout (adresse jetable)

À faire une fois les prérequis en place, avec **une adresse e-mail jetable** dont on lit la boîte (jamais l'adresse d'une vraie personne),
un serveur enrôlé actif et une société de ce serveur. Noter au fur et à mesure les écarts avec les opérations décrites ci-dessus.

**Déclencher la demande.** L'étape 1 ne branche aucun écran (voir plus bas) : la demande part de `CreationCompteDistante` sur le serveur
enrôlé, qui appelle `POST /api/licence/comptes` sur le Maître avec un corps JSON `{"email", "nom", "societeId", "role"}` (rôle parmi
`ROLE_COLLABORATEUR`, `ROLE_GESTIONNAIRE`, `ROLE_USER`, `ROLE_CLIENT`, et admis pour ce type de serveur). Tant qu'aucun écran ne l'appelle,
on peut contrôler la partie Maître seule en envoyant cette requête depuis le serveur enrôlé, avec sa clé de licence (en-tête
`X-Licence-Api-Key`) ; un tel appel manuel ne crée rien sur le serveur enrôlé. Les points marqués **(à partir de l'étape 3)** ne se
vérifient qu'une fois un écran branché sur `CreationCompteDistante`.

1. **Adresse inconnue** : la réponse est `{"statut": "INVITATION_ENVOYEE", ...}`.
   - Dans lldap : un utilisateur a été créé, d'identifiant l'adresse en minuscules, sans mot de passe. Contrôler aussi que la recherche par
     adresse le retrouve (rejouer la même demande : pas de deuxième utilisateur).
   - Sur le Maître : un compte local sans droit existe à cette adresse (il sert à se connecter à la page d'acceptation).
   - **(À partir de l'étape 3)** Sur le serveur enrôlé : le compte local existe, **inactif**, « invitation en attente », ouvert seulement par
     la connexion unique.
   - La boîte jetable reçoit le **mail de lldap** (lien de réinitialisation) ; le suivre et définir le mot de passe.
   - **(À partir de l'étape 3)** Se connecter sur le serveur enrôlé par « Se connecter » (Authelia) avec cette adresse : la première
     connexion **active** le compte local. Une connexion par un autre moyen (formulaire local, Google) ne l'active pas.
   - Rejouer la demande dans les 15 minutes : pas de nouveau mail.
2. **Adresse déjà connue** (rejouer avec la même adresse jetable depuis un **autre** serveur enrôlé, ou une autre société) : la réponse est
   `{"statut": "ACCEPTATION_DEMANDEE", "rattachementId": ...}` et **aucun** nouvel utilisateur n'est créé dans lldap.
   - La boîte jetable reçoit le **mail de demande d'acceptation** envoyé par le Maître, avec un lien `/compte/acceptation/…`.
   - Ouvrir le lien : la page, sur le Maître, exige d'être connecté **par Authelia avec cette même adresse** (le Maître a créé pour cela un
     compte local sans droit à cette adresse). Connecté autrement (formulaire local, autre adresse), la page répond « demande introuvable ».
   - Accepter : `GET /api/licence/comptes/{id}` passe à `EN_ATTENTE_ACTIVATION`. **(À partir de l'étape 3)** Au passage suivant de la
     tâche planifiée du serveur enrôlé (peu après le démarrage, puis toutes les 10 minutes), le compte local est créé (ou reçoit
     l'appartenance à la société).
   - Refaire l'essai avec « Refuser », par une nouvelle demande pour une autre société (le même serveur convient tant qu'aucun refus n'a
     eu lieu ; c'est seulement après un refus qu'il ne peut plus solliciter cette personne pendant 30 jours) : l'état passe à `REFUSE`.
     **(À partir de l'étape 3)** Le serveur enrôlé abandonne sa demande, aucun compte n'est créé.
   - Le lien ne sert qu'une fois, et une demande sans réponse **expire au bout de 7 jours** (état `EXPIRE`, contrôlé toutes les heures
     par le Maître) : le lien affiche alors « demande introuvable ».
3. **Nettoyage** : supprimer l'utilisateur jetable dans l'interface de lldap, le compte local sans droit créé à cette adresse sur le
   **Maître**, et le compte local d'essai sur le(s) serveur(s) enrôlé(s) s'il existe.

### Comptes de secours locaux

Les comptes de secours locaux (`/login/secours`, point 5) restent **hors de cette règle** : ils ne passent pas par lldap. Ils doivent
utiliser une adresse **distincte de toute identité lldap** ; le Maître refuse d'ailleurs de créer une identité pour l'adresse d'un compte
local du Maître qui n'est pas celui d'une identité.

### Ce que l'étape 1 ne change pas

L'étape 1 pose le mécanisme (Maître, lldap, page d'acceptation, demande depuis un serveur enrôlé) mais **ne branche aucun écran existant** :
les cinq points de création de comptes actuels (administrateurs fédérés, équipe du portail, inscription publique d'un client, premier
gestionnaire d'une société, écran des utilisateurs de l'intranet) créent toujours leurs comptes comme avant. Ils seront branchés à
l'étape 3 du chantier.
