# Lancer la plateforme de plugins en local

Note courte pour essayer la plateforme de plugins (sous-projet 1) sur un poste de dev. Spec :
`docs/superpowers/specs/2026-11-12-plugins-design.md`.

> ## ⚠ UN JAR DE PLUGIN S'EXÉCUTE AVEC TOUS LES PRIVILÈGES DE LA JVM
>
> Tout `.jar` chargé est exécuté dans le processus du cœur **avec tous ses privilèges** : base (DataSource du cœur),
> secrets, système de fichiers, réseau. Depuis le sous-projet 2, **seuls les jars signés** (`<jar>.sig`, Ed25519) par
> une clé de `src/main/resources/plateforme/cles-publiques.properties` sont installés (installation, démarrage,
> tirage). Le mode `signature-obligatoire=false` (ci-dessous) désactive cette protection : développement seulement.
> Procédure de signature et de publication : `docs/plateforme-plugins-publication.md`.

## Activer

La plateforme est **désactivée par défaut** : sans la propriété, aucun bean, aucune route
`/api/plateforme/**` ni `/api/plugins/**` (le cœur se comporte comme avant).

Dans `application-local.properties` (ou par variable d'environnement `PLATEFORME_ACTIF=true`) :

```properties
app.plateforme.actif=true
app.plateforme.repertoire-plugins=plugins        # relatif au répertoire de lancement
app.plateforme.delai-drainage-ms=30000
app.plateforme.version-coeur=0.0.0               # comparée à coeur-min / coeur-max des manifestes
app.plateforme.signature-obligatoire=false       # DEVELOPPEMENT LOCAL SEULEMENT, voir ci-dessous
```

### Mode `signature-obligatoire=false` (développement seulement)

Par défaut (`true`) un jar sans `.sig` valide d'une clé du cœur est `REFUSE`. Les clés livrées dans le dépôt sont des
clés de développement sans clé privée : **aucun jar réel n'est donc acceptable en local** sans passer en `false`.
Avec `false`, les jars sont installés **sans aucune vérification** et le cœur journalise un avertissement net au
démarrage. Ne **jamais** le mettre à `false` en production. (Le dépôt du Maître, lui, vérifie toujours la signature à
la publication, quelle que soit cette propriété.) Pour signer pour de vrai : `docs/plateforme-plugins-publication.md`.

`nettoyage-actif` (toujours `true`) et `diagnostic-fuites` (voir plus bas) sont décrits dans
`application.properties.example`.

## Déposer un plugin

1. Créer le dossier `plugins/` à la racine du projet (là où l'application est lancée).
2. Y copier le jar du plugin (`plugin.properties` à la racine du jar : `nom`, `version`, `mise-a-jour`, ...).
3. Démarrer l'application : pour chaque plugin (regroupement par `nom` du manifeste, le nom de fichier ne compte
   pas), **seule la plus haute version** présente (comparaison semver : `1.10.0 > 1.9.0`, `1.5.0 > 1.5.0-rc1`) est
   démarrée ; les versions inférieures sont ignorées (INFO). Deux jars portant la même plus haute version, ou un jar
   illisible, sont journalisés (WARN) et ignorés. Un jar refusé ou en échec n'est jamais bloquant ; un refus pour
   dépendance pas encore active est retenté après les autres. Les copies réellement chargées sont dans
   `<repertoire-plugins>.work` (dossier frère du répertoire des plugins, privé, purgé au démarrage ; avant le
   sous-projet 2 c'était `plugins/.work/` : l'ancien dossier est à supprimer à la main).

**Désinstaller n'est pas persistant** : `DELETE /api/plateforme/plugins/{nom}` arrête le plugin mais **laisse son
jar** dans `plugins/`. Au prochain redémarrage, le plugin revient. Pour le retirer durablement, supprimer (ou
déplacer) aussi ses jars du répertoire.

### Paquet du plugin : espace réservé

Le `paquet` du manifeste (et la classe `configuration`) ne doit **pas** être dans les paquets du cœur : est refusé
(`REFUSE`) tout paquet égal à `com.logicielpourtous.site`, commençant par `com.logicielpourtous.site.`, ou englobant
(`com`, `com.logicielpourtous`), **sauf** l'espace réservé aux plugins `com.logicielpourtous.site.plugins.<plugin>`
(par exemple `com.logicielpourtous.site.plugins.facturation`). Un paquet tiers (`com.exemple.facturation`) est
accepté. En plus, le routage d'un plugin ne publie jamais un contrôleur chargé par le chargeur du cœur.

Pour installer ou mettre à jour **à chaud** sans redémarrer : déposer le nouveau jar dans `plugins/` puis appeler
l'API d'administration.

## API d'administration (compte `ROLE_ADMIN`, jeton JWT)

| Méthode | Route | Effet |
|---|---|---|
| `GET` | `/api/plateforme/plugins` | `[{nom, version, etat}]`, `etat` = `ACTIF` ou `MAINTENANCE` (mise à jour en cours) |
| `POST` | `/api/plateforme/plugins/installer` corps `{"fichier":"mon-plugin-1.2.0.jar"}` | installe / met à jour ; renvoie `{statut, plugin, version, raisons, interruptionMs}` (`statut` : `OK`, `REFUSE`, `ECHEC`, `ANNULE`) |
| `DELETE` | `/api/plateforme/plugins/{nom}` | désinstalle (204 ; 404 si inconnu) ; le schéma `plugin_<nom>` est conservé |
| `GET` | `/api/plateforme/fuites[?pression=true]` | `{retires, toujoursVivants, etiquettesVivantes, metaspaceMo}` |
| `GET` | `/api/plateforme/metaspace` | `{metaspaceMo, seuilMo, redemarrageRecommande}` (ADMIN, sur **tout** serveur : le Metaspace est celui de la JVM locale ; vaut 0/faux jusqu'à la première mesure, au plus 60 s après le démarrage) |
| `POST` | `/api/plateforme/depot` (multipart `jar` + `sig`) | **Maître seulement** : publie un jar signé, voir `docs/plateforme-plugins-publication.md` |
| `GET` | `/api/plateforme/depot` | **Maître seulement** : catalogue publié |
| `GET` | `/api/plateforme/serveurs-etat[?limite=n]` | **Maître seulement** : dernier statut rapporté par serveur et par plugin |

> **`installer` répond HTTP 200 même pour `REFUSE`, `ECHEC` et `ANNULE`** (le code HTTP dit que la demande a été
> traitée, pas qu'elle a réussi). Décision : **tout appelant** (distribution côté Maître, interface
> d'administration du serveur, scripts) **DOIT lire `statut`** et agir en conséquence (afficher les `raisons`,
> ne pas considérer la version comme déployée, remonter l'état au Maître). Seul `OK` signifie « nouvelle version
> active » ; `ANNULE` signifie « l'ancienne version tourne toujours ».

`fichier` est un **nom** de fichier du répertoire des plugins : `/`, `\` ou `..` → 400 ; fichier absent → 404.
Sans jeton → 401 ; compte non administrateur → 403. Les routes du plugin sont servies sous
`/api/plugins/<nom>/...` pour tout compte authentifié.

## Contributions aux écrans des autres

Un plugin peut ajouter des éléments à un écran hôte (cœur ou autre plugin) en déclarant des `ext.N` dans son manifeste.
Le format `ext.N=<emplacement>|<libellé>|<chemin>|<droit>|<ordre>` est **inchangé** ; seul le nom de l'emplacement
porte le type de contribution : `<page>.<type>`.

| Type | Contribution attendue |
| --- | --- |
| `bandeau` | un indicateur dans le bandeau d'état de l'écran |
| `onglets` | le contenu d'un onglet (chargé à la demande) |
| `boutons` | un ou des boutons d'action |
| `widgets` | une carte de tableau de bord |

Emplacements branchés aujourd'hui : `client.fiche.bandeau`, `client.fiche.onglets` et `client.fiche.boutons` sur la
fiche du plugin `clients`, et `accueil.widgets` sur la page d'accueil du cœur. L'emplacement `produit` viendra plus tard. Dans le chemin, `{id}` est
remplacé par l'identifiant de l'entité de l'écran (numérique, sinon l'élément est omis) ; un chemin sans `{id}` ne
dépend pas de l'entité (cas du widget d'accueil).

Emplacements de la page d'**une demande** (déclarés dans le SDK, appelés par le détail du plugin `demandes`, `{id}` =
identifiant de la demande) : `demande.fiche.bandeau`, `demande.fiche.onglets` et `demande.fiche.boutons`. C'est là que
viendront se brancher d'autres plugins (devis, intervention, commande) ; la route re-contrôle toujours le droit et
l'appartenance de la demande au partenaire de l'utilisateur.

### Contrats fournis par un plugin

Un plugin peut **fournir** un contrat du SDK : il suffit qu'un bean du type de l'interface existe dans le contexte du
plugin (par exemple une classe `@Component` qui implémente `DemandesContrat`). Le registre du cœur le repère par
`getBeansOfType` dans chaque génération active et le publie derrière un proxy stable ; un consommateur reçoit toujours
ce proxy, jamais l'implémentation, et obtient `ContratIndisponibleException` (503) quand aucun fournisseur n'est actif.
Le type du contrat appartient au cœur ou au SDK, jamais à un plugin. Le fournisseur doit **re-contrôler lui-même** le
droit et l'appartenance à partir de l'identité de la requête (jamais d'un identifiant d'utilisateur passé en paramètre).
Exemple : `DemandesContrat` (créer une demande, lister les dernières demandes d'un client, compter les demandes en
cours, vérifier par `demande(id)` qu'une demande appartient bien au partenaire de l'utilisateur courant), fourni par le plugin `demandes` ; refus par `SecurityException` sans détail, saisie invalide par
`IllegalArgumentException`, `limite` bornée à 50, canal de création limité à `TELEPHONE` ou `COURRIEL`.

Un plugin peut aussi **consommer** les contrats fournis par le cœur. `PartenairePrincipalContrat.societeId()` (lecture
seule, sans identité, utilisable hors requête et donc depuis un widget public anonyme) donne la société du partenaire
principal du serveur, ou vide s'il n'y en a pas (aucun, choix ambigu, partenaire bloqué, ou société sans la capacité
partenaire, comme la société globale d'un serveur Maître) ; il ne lève jamais d'exception.
Le plugin `demandes` s'en sert pour rattacher les demandes du formulaire web.

### Droits livrés par migration

Les droits d'un plugin (`demandes.lire`, `demandes.creer`, `demandes.traiter`, `demandes.client`) ne sont **pas** créés par le
plugin : ils sont livrés par une migration du **cœur** (V40), qui les ajoute aux modèles de droits des nouveaux partenaires
et clients et aux plafonds des sociétés existantes, sans rien retirer. Conséquence pour le déploiement : **déployer d'abord
le cœur qui contient la migration, puis installer le jar du plugin** ; sans elle, personne n'a ces droits et le plugin
refuse tout. Le détail est dans `plugins-demandes/README.md`.

### Créer un partenaire depuis la fiche d'un client (`ConversionPartenaireContrat`)

Le cœur fournit `ConversionPartenaireContrat.convertir(clientSocieteId, email, nom, raisonSociale)` : il transforme une société
cliente du partenaire appelant en partenaire (capacité PARTENAIRE, tenant et schéma propres, premier gestionnaire désigné par
`email`). L'adresse doit être celle d'un **membre existant et actif** de la société du client : le cœur ne crée
jamais de compte sur ce chemin et ignore `nom` (paramètre conservé pour la compatibilité) ; adresse inconnue, membre d'une
autre société ou compte inactif donnent le même `REFUSE`. Le contrat ne reçoit **aucun identifiant de partenaire** : l'appelant est la société de la session, et seul un
client **direct** de cette société peut être converti. Tout refus (droit absent, client d'un autre, déjà partenaire, saisie
invalide) donne la même réponse `REFUSE`, sans détail ; le détail reste au journal du serveur. À appeler hors de toute
transaction du cœur.

- **Droit `partenaires.creer`** : il commande l'emplacement `client.fiche.boutons` du plugin `partenaires` et le contrat
  lui-même. Il n'est jamais dans le modèle de départ d'un nouveau partenaire : le Maître l'accorde partenaire par partenaire
  (`GestionPartenairesContrat.autoriserCreationPartenaires`, interrupteur de l'écran des partenaires). La racine (société
  globale activée, voir `docs/exploitation-vps.md`, « Déclarer la racine ») le reçoit à l'activation. On ne peut accorder ce
  droit qu'à un partenaire dont le parent le détient lui-même ; les droits d'un nouveau partenaire sont inclus dans ceux de
  son parent (modèle de départ ∩ plafond du parent).
- **Retrait du droit** : il n'agit que sur le partenaire visé. Les sous-partenaires déjà créés restent en place, avec leurs
  capacités et leurs droits (pas de cascade vers les fils).
- **Ordre de déploiement** : chaque serveur tire automatiquement le jar publié sur le Maître. Cœurs de **tous** les serveurs en v1.48 d'abord
  (v1.47 avant, là où il n'est pas déployé), puis seulement publication du jar `partenaires` 1.2.1 signé. `coeur-min` ne protège de rien tant que
  `PLATEFORME_VERSION_COEUR` (`version-coeur`) n'est pas renseignée (`0.0.0` par défaut). L'ancien écran « Créer un partenaire » disparaît avec la
  version 1.2.1 ; la création passe par le bouton « En faire un partenaire » de la fiche d'un client.
- Après le déploiement : déclarer la racine sur le Maître, puis accorder `partenaires.creer` aux partenaires concernés.

### Contrat de la route

- La route renvoie un **fragment HTML**, jamais un document complet.
- Elle compose avec les composants du cœur (`socle/fragments/composants.html`) : `bandeau-element(libelle, valeur,
  etat, lien)`, `carte-widget(titre, corps)` et `etat-vide(texte)`. Aucun CSS, script ni couleur en dur : le thème
  reste celui du cœur.
- États d'un indicateur : `neutre`, `succes`, `attention`, `danger`.
- Le lien d'un indicateur est une adresse du site : elle commence par `/`, jamais par `//` ni `/\`, et ne contient ni antislash, ni
  espace ; sinon il est ignoré.
- Elle ne répond qu'aux requêtes HTMX ordinaires : `HX-Request: true`, sans `HX-Boosted` ni
  `HX-History-Restore-Request`.

### Échec fermé

Une réponse en erreur retire le bandeau ou le widget de l'écran ; pour les boutons et les onglets, l'écran affiche
« Indisponible ». Aucun toast n'est montré. htmx 1.9 ne remplace pas le contenu d'une réponse 4xx : un refus métier
(limite atteinte, saisie invalide) doit donc répondre **200 avec le message dans le panneau**.

### Sécurité

Le filtre par droit appliqué à l'affichage n'est **pas** une protection : il ne fait que masquer l'élément. Chaque
route re-contrôle le droit et le rattachement de l'entité à la société du partenaire courant (lue dans l'identité,
jamais dans la requête), avec la même réponse 404 pour une entité inconnue ou appartenant à un autre partenaire.

### Test de conformité

Le test de gabarits du plugin appelle `ConformiteContribution.violations(gabarit, Emplacements.Type.X)` et attend une
liste vide. Pour vérifier le rendu avec les **vrais** fragments du cœur, le `pom.xml` du plugin peut déclarer des
`testResources` qui copient `slots.html` et `composants.html` (et, pour un widget public, `widget-public.html`) du
répertoire `src/main/resources/templates/socle/fragments` du cœur vers `gabarits-test/socle/fragments` (`targetPath`) ;
voir `plugins-notes/pom.xml` pour le modèle. Pour un widget public, ce bloc est à **ajouter** : ni `clients` ni `notes`
n'ont encore de widget public.

Le plugin `notes` (`plugins-notes`) est le **modèle** à imiter ; il n'est pas publié.

### Ajouter un nouvel emplacement ou contrat

1. Ajouter la constante dans `Emplacements` (SDK) et, si besoin, dans `CONNUS` ; le nom doit finir par un type connu.
2. Faire appeler le fragment d'emplacement (`slots.html`) par l'écran hôte, avec l'identifiant d'entité s'il y en a un.
3. Documenter ici le contrat de la route si un nouveau type de fragment est attendu.

## Widgets publics

Un plugin peut fournir un bloc affichable sur une **page publique** (éditeur de pages), y compris avec un formulaire
d'envoi, pour des visiteurs **anonymes**. Le cœur garde le contrôle : liste blanche de chemins, jeton signé, limites de
débit, conteneur HTMX construit par le cœur.

### Déclaration (`pub.N`)

Dans le manifeste du plugin, une ligne par widget, numérotée sans trou à partir de 1 :

```
pub.1=<id>|<libellé>|<cheminAffichage>[|<cheminEnvoi>]
```

- `id` : `^[a-z][a-z0-9-]{0,39}$`, unique dans le plugin. Dans l'éditeur le widget apparaît sous `<plugin>:<id>`
  (ex. `essai:formulaire`).
- `libellé` : 1 à 60 caractères, sans caractère de contrôle ni `<`, `>`.
- `cheminAffichage` (GET, rend le fragment) et `cheminEnvoi` (POST, **4e champ optionnel** ; absent = widget en lecture
  seule, tout POST est refusé en 404) : 200 caractères au plus, commencent par `/`, segments `A-Z a-z 0-9 _ - .`
  séparés par `/`, sans barre finale, sans `..` (nulle part), sans segment commençant par un point, sans variable ni paramètre. Le
  chemin d'envoi diffère du chemin d'affichage. Un chemin ne sert qu'une fois dans le plugin (casse ignorée).
- Toute clé `pub.*` hors numérotation, ou toute valeur invalide, fait refuser le manifeste.

Le contrôleur correspondant porte l'annotation `@WidgetPublic` **sur la classe** : il est alors monté sous
`/pub/<plugin>/…` et **jamais** sous `/p/<plugin>/…` (un contrôleur sans l'annotation n'est jamais joignable sous
`/pub`, même si un chemin le désigne). Seuls les couples méthode + chemin déclarés sont servis ; tout autre accès
(chemin, méthode, adresse « piégée ») donne un 404 identique. Le cœur n'ouvre jamais `/p/` à un anonyme à cause d'un
widget public.

### Contrat du plugin

- Les requêtes sont **anonymes** : ni identité, ni société, ni tenant, ni session (aucun cookie n'est posé, les
  réponses sont `Cache-Control: no-store`). Ne rien en attendre.
- **Valider soi-même tout ce que le plugin reçoit** : le cœur ne contrôle ni les valeurs, ni le sens des champs.
- **Répondre 200 avec le message dans le fragment**, y compris pour une erreur de saisie : htmx ne remplace pas la
  cible sur un 4xx/5xx.
- Le fragment est inséré par htmx dans la page : le formulaire envoie **par htmx**, jamais par un envoi classique. Dans
  le `<form>` : `th:attr="hx-post=${urlEnvoiPublic}"` (ou `th:hx-post="${urlEnvoiPublic}"`), `hx-target="this"`,
  `hx-swap="outerHTML"`, **sans `action` ni `th:action`** (`th:action` ferait quitter la page vers un fragment nu et
  ajouter le jeton CSRF de session, donc une session et un cookie), et
  `<th:block th:replace="~{socle/fragments/widget-public :: champs}"></th:block>` (jeton `_jeton` émis par le cœur et
  champ piège `site_web`, masqué, qui doit rester vide). `urlEnvoiPublic` est vide pour un widget sans chemin d'envoi.
- Pour **réafficher le formulaire** après un envoi (message d'erreur de saisie, par exemple), répondre par la vue du
  formulaire : le cœur fournit alors un jeton neuf (`jetonPublic`) et `urlEnvoiPublic`, comme à l'affichage. L'âge
  minimal court depuis l'émission de ce jeton : un renvoi dans les 2 secondes est refusé (`trop-rapide`) et le fragment de
  refus du cœur (« Envoi refusé. Rechargez la page puis réessayez. ») remplace alors le formulaire (`hx-swap="outerHTML"`),
  saisie comprise. Une erreur de saisie se corrige donc en plus de 2 secondes ; pour garder la saisie, le plugin peut
  réafficher un formulaire dont le message d'erreur est séparé et ciblé par un `hx-target` distinct.
- Ne produire que des **fragments** : pas de document complet, pas de `<script>` ni de `<style>`.
- Ne pas compter sur `/p/` : ces routes exigent une session ouverte.
- Même un visiteur qui a une session ouverte est vu **sans identité** par le plugin sur `/pub` (le cœur vide le
  contexte de sécurité avant le plugin) ; la réponse ne porte pas l'étiquette interne `X-Plugin`.
- Pas de traitement asynchrone sur `/pub` à ce jour : si le plugin en utilise un, le cœur ne recontrôle ni ne recompte
  l'envoi à la reprise (seul le premier passage l'est).
- Une exception du plugin donne un 503 sans détail ; le cœur retire de lui-même tout contexte de tenant du thread.

### Ce que le cœur refuse avant le plugin

Un envoi (POST) refusé reçoit une réponse **neutre : HTTP 200**, un fragment d'alerte fourni par le cœur et l'en-tête
`X-Widget-Refus`. Le plugin n'est pas appelé. Ordre des contrôles : taille, jeton, champ piège, débit.

| `X-Widget-Refus` | Cas | Texte |
|---|---|---|
| `taille` | corps de plus de 16 Ko (avec ou sans `Content-Length`, lecture bornée) | Envoi refusé. Rechargez la page puis réessayez. |
| `jeton-absent` | champ `_jeton` manquant | idem |
| `jeton-invalide` | signature fausse, ou jeton d'un autre widget ou plugin | idem |
| `jeton-expire` | jeton plus vieux que la durée de vie | idem |
| `trop-rapide` | envoi avant l'âge minimal du jeton | idem |
| `debit` | limite d'envois atteinte (avec `Retry-After`, en secondes) | Trop d'envois, réessayez plus tard. |

Champ piège rempli (jeton valide) : **200 vide**, sans `X-Widget-Refus` et sans consommer de quota (le robot
n'apprend rien). Le jeton reste réutilisable pendant sa durée de vie : il n'est pas à usage unique.

### Réglages

Dans `application.properties` (voir `application.properties.example`) :

| Propriété | Défaut | Rôle |
|---|---|---|
| `app.plateforme.widget-public.limite-par-heure` | 10 | envois acceptés par heure, par adresse (IPv6 : par /64) et par widget |
| `app.plateforme.widget-public.limite-par-bloc-48-par-heure` | 30 | idem par bloc IPv6 /48 (pas d'équivalent IPv4) |
| `app.plateforme.widget-public.limite-globale-par-heure` | 200 | plafond global par widget, toutes adresses confondues |
| `app.plateforme.widget-public.duree-vie-heures` | 2 | durée de validité du jeton |
| `app.plateforme.widget-public.age-min-secondes` | 2 | âge minimal du jeton avant envoi |
| `app.plateforme.widget-public.taille-max` | 16384 | taille maximale du corps (octets) |

Les compteurs sont locaux à l'instance et perdus au redémarrage. Seuls les envois qui ont passé la taille, le jeton et le
piège consomment du quota : un robot sans jeton ne bloque pas une adresse partagée.

**Plafond global** : au-delà du plafond global d'un widget, les envois sont refusés jusqu'à la fin de l'heure. Le cœur
écrit alors un avertissement `WARN` « plafond global atteint pour <plugin>:<id> » (au plus une fois par minute et par
widget, sans adresse) : l'exploitation surveille cet avertissement.

### Adresse source derrière le proxy

La clé de débit est l'adresse que calcule le serveur, jamais un en-tête lu par le code. Réglage requis :
`server.forward-headers-strategy=native`. Sans ce réglage, l'adresse vue est celle du relais (tous les visiteurs
partagent alors une seule limite). Avec `native`, Tomcat n'accepte `X-Forwarded-For` **que d'un relais déclaré** ;
vérifier `server.tomcat.remoteip.internal-proxies` : les plages par défaut incluent les réseaux privés et Tailscale.
nginx doit **transmettre** `X-Forwarded-For` (`proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`).
**À vérifier avant de publier un widget public.**

### Clé du jeton

Le jeton est un HMAC dérivé du secret serveur `app.jwt.secret` (clé = HMAC du secret avec le libellé `widget-public`),
sans stockage ni session. En production, le garde de démarrage refuse déjà les secrets par défaut ; hors production la
valeur par défaut est tolérée avec un avertissement, un secret vide est refusé partout. Changer le secret invalide les
jetons émis (les formulaires ouverts doivent être rechargés).

### Ce que le cœur ne fait PAS

- Aucune validation métier : contenu, format, doublons, e-mail, etc. relèvent du plugin.
- Aucune société, aucun compte, aucun tenant : le plugin ne sait pas « qui » envoie.
- Aucun captcha : seuls le jeton, le champ piège, l'âge minimal, la taille et le débit protègent l'envoi.

### Éditeur de pages, maintenance, désinstallation

Les widgets des plugins **actifs** apparaissent dans l'éditeur sous `<plugin>:<id>`. Le rendu public place un conteneur
HTMX construit par le cœur (`hx-get` vers le chemin d'affichage, rien de fourni par le plugin n'y est inséré tel quel).
Pendant une **maintenance** du plugin, la page reste rendue sans erreur (conteneur caché) et le chemin d'affichage
répond **503 + `Retry-After: 2`** ; à la fin de la maintenance le widget revient. Si le plugin est **désinstallé** (ou
l'identifiant inconnu), la page affiche simplement un conteneur caché ; le chemin répond 404. En production, un 404
réel qui passe par la page d'erreur du cœur (`/error`) peut créer une session : cette particularité vient de cette page
d'erreur, pas du widget.

### Tester le plugin

- Gabarits : `ConformiteContribution.violationsWidgetPublic(gabarit)` doit renvoyer une liste vide (mêmes interdits que
  les emplacements ; un gabarit avec `<form` doit inclure `widget-public :: champs`, envoyer par `hx-post` lié à `urlEnvoiPublic` et ne pas employer `th:action`).
- Rendu avec le **vrai** fragment du cœur : le `pom.xml` du plugin copie `widget-public.html` dans ses `testResources`
  (même bloc que pour `slots.html` et `composants.html`, répertoire `socle/fragments`).
- Le scénario complet du cœur est dans `WidgetsPublicsBoutEnBoutTest` (page, fragment, envoi, refus, maintenance).

### Liste de contrôle avant publication d'un widget public

1. `server.forward-headers-strategy=native` présent dans la configuration de production.
2. nginx transmet `X-Forwarded-For` (et le relais est bien dans les relais de confiance de Tomcat).
3. `app.jwt.secret` fort et propre au serveur (pas de valeur par défaut).
4. Une **première soumission réelle** depuis la page publique de production : réponse du plugin affichée, un seul appel.
5. La limite testée depuis **deux réseaux** différents : la 11e soumission d'un réseau est refusée (`debit`) sans gêner
   l'autre.

## Points d'attention

- **Transactions : pas de transaction commune entre le cœur et un plugin.** Chaque plugin JPA a son propre
  gestionnaire de transaction et sa propre connexion ; une transaction du cœur et une transaction du plugin sont
  indépendantes (deux connexions du pool peuvent être tenues pendant une imbrication : surveiller la taille du pool).
  Conséquences : un contrat fourni par un plugin doit être appelé **hors de toute transaction du cœur** (annuler la
  transaction du cœur n'annule pas l'écriture du plugin) ; quand le plugin rappelle un contrat du cœur, celui-ci
  ouvre sa propre transaction du cœur (ou rejoint celle du cœur déjà ouverte), jamais celle du plugin ; un accès JDBC direct d'un plugin ne rejoint pas sa
  transaction JPA (passer par l'`EntityManager`, y compris pour les requêtes natives).
- **Migrations** : seules les migrations `db/plugin/<nom>/V<n>__*.sql` au premier niveau sont acceptées ; tout
  autre `.sql` (sous-dossier, `R__`, `U__`, `B__`) fait **refuser** le jar (règle R14). Elles vont dans le schéma
  `plugin_<nom>`, avec un historique Flyway propre au plugin (jamais celui du cœur).
- **Transaction unique** : toutes les migrations en attente d'une installation sont jouées dans **une seule
  transaction** (Flyway `group(true)`) pour pouvoir tout annuler en cas d'échec. Conséquence : pas de
  `CREATE INDEX CONCURRENTLY` (ni autre instruction interdite en transaction) dans une migration de plugin.
- **À chaud ou cœur** : `mise-a-jour=chaud` dans le manifeste permet la mise à jour sans redémarrage (courte
  maintenance : 503 + `Retry-After` sur `/api/plugins/<nom>/**`, drainage des requêtes en vol, retour à
  l'ancienne version si la nouvelle échoue). Une migration destructrice, une montée de version MAJEURE ou
  `mise-a-jour=coeur` exigent un redémarrage : l'installation à chaud est alors refusée (`REFUSE`) quand une
  version est déjà active ; déposer le jar et redémarrer.
- **Test de fuite** : `?pression=true` n'a d'effet que si `app.plateforme.diagnostic-fuites=true` (remplit le tas
  jusqu'à `OutOfMemoryError` pour effacer les références souples : brutal, à ne jamais activer en production).
  Sans elle, le rapport se fait avec de simples GC et peut compter à tort des versions comme vivantes.
- **Tests hors CI** : les tests d'intégration de la plateforme (`*IT`, dont `FuiteMemoireIT`) et les tests qui
  démarrent un plugin réel ont besoin du PostgreSQL local (`application-local.properties`) ; ils ne tournent pas
  dans la CI aujourd'hui. Les lancer un par un :
  `mvn -B -q -Dskip.npm -Dskip.installnodenpm -Dtest=<Classe> test`.
- **Contrat indisponible** : quand une route de plugin appelle un contrat sans fournisseur actif (fournisseur
  absent, en maintenance ou retiré), le cœur répond **503 + `Retry-After: 2`** (`ContratIndisponibleException`).
  Un plugin consommateur peut exposer le proxy du registre comme bean du type contrat : il n'est jamais pris pour
  un fournisseur.

## Distribution, tirage et volumes persistants

- **Rien n'est publié par GitHub/GHCR pour les jars** : l'image du cœur ne contient aucun plugin. Le jar signé est
  publié au Maître (`POST /api/plateforme/depot`) et chaque serveur le tire toutes les
  `app.plateforme.intervalle-tirage-ms` (10 min, premier tirage un intervalle après le démarrage). Le tireur installe
  aussi un plugin **absent** localement. Le tirage travaille dans `<repertoire-plugins>/.tirage`.
- **Volumes persistants** : `app.plateforme.repertoire-plugins` (tous les serveurs) et
  `app.plateforme.depot-maitre` (Maître, dossier privé distinct, ni contenu dans ni contenant le répertoire des plugins
  ou le dossier de travail) doivent être sur un volume qui survit aux redéploiements blue-green. **Le paquet NAS
  (`nas-package/lib/docker_bootstrap.sh`, `preparer_options_application`) les monte** : `<données>/plateforme-plugins`
  -> `/var/lib/site/plugins` (`APP_PLATEFORME_REPERTOIREPLUGINS`, **tous les rôles**, car le tireur installe aussi sur
  PARTNER/CLIENT) et `<données>/plateforme-depot` -> `/var/lib/site/depot-plugins` (`APP_PLATEFORME_DEPOTMAITRE`,
  **Maître seulement**), propriétaire uid 10001, mode 0700. Le **dossier de travail** reste **local au conteneur**
  (`APP_PLATEFORME_REPERTOIRETRAVAIL=/tmp/plateforme-travail`, jamais sur un montage : blue et green le partageraient et
  la purge au démarrage de la nouvelle couleur supprimerait les copies que l'ancienne a encore chargées). **Un Maître
  déjà installé** doit recevoir la nouvelle version du paquet puis une bascule blue-green pour que ces montages existent
  (les jars et le dépôt déjà présents dans le conteneur actuel ne sont pas migrés : republier). Comme le repère de
  redémarrage, le montage du dépôt n'est posé que si `nas_est_maitre` (nom d'hôte `logipourtous`) : un Maître d'un autre
  nom n'aurait ni dépôt persistant ni repère (limite connue, non corrigée).
- **PARTNER/CLIENT** : ils tirent du Maître (`app.plateforme.master-url`, vide = `app.licence.master-url`, en
  `https://`) avec la clé API de licence de l'installation enrôlée. Ils n'ont **ni dépôt, ni redémarrage de nuit
  automatique** (l'Agent de déploiement ne sait que « déployer une version ») : leur repère Metaspace est écrit dans
  leur dossier de données et lisible par `GET /api/plateforme/metaspace` sur eux ; **le Maître le voit aussi** : chaque
  rapport d'état qu'ils lui envoient joint leur mesure (`metaspaceMo`, `seuilMo`, `redemarrageRecommande`), exposée par
  `GET /api/plateforme/serveurs-etat` (champ `metaspace`). La mesure n'est remontée qu'avec un rapport (donc après une
  tentative d'installation) : lire `rapporteLe` pour savoir de quand elle date ; `null` = serveur sans mesure ou mesure
  invalide (ignorée par le Maître). Le redémarrage reste à faire à la main sur ces serveurs.

## Metaspace et redémarrage de nuit (Maître seulement)

- Tout serveur à plateforme active mesure son Metaspace toutes les `intervalle-surveillance-ms` (60 s). Au-dessus de
  `metaspace-seuil-mo` (512 Mo), il écrit le repère `<repertoire-donnees>/redemarrage-recommande` (JSON
  `metaspaceMo`, `seuilMo`, `depuis`) et journalise un WARN. Le repère ne déclenche rien tout seul.
- **Sur le Maître (NAS) seulement**, le paquet installe un minuteur systemd (`site-redemarrage-nuit.timer`, toutes les
  10 minutes) qui appelle `redemarrage-nuit.sh`. Le script ne fait rien hors de la fenêtre **03:00-04:00, heure
  locale du NAS** (`REDEMARRAGE_HEURE_DEBUT`/`REDEMARRAGE_HEURE_FIN`) ; dedans, si le repère existe, il relance la
  **même version** en blue-green et supprime le repère. Si la nouvelle instance n'est pas saine, l'ancienne continue de
  servir et le repère est conservé (nouvel essai la nuit suivante).
- **Il faut `app.plateforme.actif=true` sur le Maître** : sans cela, rien n'écrit le repère.
- **Un Maître déjà installé** doit recevoir la nouvelle version du paquet **puis** un redémarrage blue-green : le
  montage du dossier du repère (`<dossier parent>/plateforme` monté sur `/var/lib/site/plateforme`, avec
  `APP_PLATEFORME_REPERTOIREDONNEES`) n'est ajouté qu'au démarrage d'un conteneur par le nouveau paquet.
  Sans ce montage le repère reste dans le conteneur, invisible du NAS.

## Avant de l'activer en production

La plateforme est prête pour des essais locaux ; en production, traiter d'abord :

1. **Signature des jars** : fait au sous-projet 2 ; les clés de production (`prod-2026-11-a` et la clé de secours
   `prod-2026-11-b`) sont dans le cœur depuis le 2026-11-18 ; `signature-obligatoire` doit rester à `true`.
2. **Répertoire des plugins et dépôt du Maître persistants** : voir « Distribution, tirage et volumes persistants »
   (montages fournis par le paquet NAS, voir ce chapitre).
3. **Metaspace** : ne **pas** fixer `-XX:MaxMetaspaceSize` sans marge ; chaque génération charge ses classes, et
   une fuite résiduelle ferait tomber le cœur entier au lieu d'être visible dans le rapport de fuites.
4. **Pool de connexions partagé et `prepareThreshold`** : les plugins utilisent le pool Hikari du cœur. Un DDL de
   plugin à chaud peut casser des requêtes préparées en cache (`cached plan must not change result type`).
   Décider : `prepareThreshold=0` (ou `autosave=conservative`) sur pgjdbc, ou un pool par plugin.
5. **Test de fuite hors CI** : `FuiteMemoireIT` et les autres `*IT` de la plateforme ne tournent pas en CI (base
   locale requise). Les faire tourner en CI avant toute mise en production.
6. **`@ControllerAdvice` des plugins ignorés** : les résolveurs d'exceptions sont ceux du cœur ; un
   `@ControllerAdvice` déclaré dans un plugin n'est pas pris en compte (seuls les `@ExceptionHandler` des
   contrôleurs du plugin eux-mêmes le sont).
7. **Identité, tenant et autorisations sur `/api/plugins/**` non définis** (prérequis du sous-projet 3) :
   **tout compte authentifié, y compris un compte CLIENT**, peut appeler les API d'un plugin. Il n'existe pas
   encore de contrat d'identité/tenant pour les plugins. En attendant, chaque plugin doit déclarer
   `@EnableMethodSecurity` dans son contexte et protéger ses méthodes (`@PreAuthorize`).
8. **Statut de l'installation** : tous les appelants de `installer` doivent lire `statut` (HTTP 200 même en cas
   d'échec, voir plus haut).
9. **Désinstallation non persistante** : retirer aussi le jar du répertoire (voir plus haut). Le tireur ne réinstalle **pas** la même version d'un plugin désinstallé (plancher = version vue active en mémoire + jars présents sur disque) : il revient avec une version plus haute publiée au Maître, ou si le jar est retiré du répertoire et que le processus redémarre ; pour le retirer durablement, retirer aussi le plugin du dépôt du Maître.
