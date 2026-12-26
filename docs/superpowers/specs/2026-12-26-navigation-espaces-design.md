# Navigation entre les espaces et barre commune

Date : 2026-12-26. Chantier de la refonte « affichage » (sous-projet 3 de la refonte « fiches clients par partenaire »,
après `2026-12-14-fiche-societe-coeur-design.md`). Il précède le plugin « demandes » et les widgets de plugins.

## Intention

Le propriétaire a trois espaces : **public**, **client** (relié à son partenaire), **partenaire et admin**. La navigation
est compliquée **pour l'utilisateur** : depuis `/accueil`, rien ne permet de revenir facilement au site public ni à son
espace client. Il veut que tout utilisateur connecté passe d'un clic d'un espace à l'autre, et que l'aspect soit
**homogène** partout, y compris sur les pages publiques.

## État actuel (relevé dans le code)

- Cinq gabarits Thymeleaf coexistent : `layout.html` (public et connexion, 24 écrans), `intra-layout.html` (26),
  `admin-layout.html` (9), `espace-layout.html` (7, avec son menu `espace/nav`) et `socle/layout.html` (6 écrans : `/accueil`
  et les écrans des plugins). Les quatre premiers utilisent la barre Bootstrap `header/all :: navbar` ; le socle a sa propre
  barre `socle/fragments/topbar` (grille d'applications, marque, menu du module) dont la partie droite
  (`socle-topbar-fin`) est **vide**.
- `/accueil` n'affiche que la grille d'applications, un champ de recherche et deux liens (Mon compte, Déconnexion).
- La barre publique affiche le menu du site (`mainMenuItems`, avec sous-menus), le nom du site, et selon l'état de
  connexion `header/connected` ou `header/public`.
- Les droits d'accès par zone existent : `/espace/**` (ADMIN, CLIENT, GESTIONNAIRE), `/intra/**` et `/admin/**` (ADMIN), `/p/**`
  (connecté), pages publiques ouvertes. Les plugins déclarent leurs tuiles par zone (`ZoneNavigation` : PUBLIQUE, CLIENT,
  PARTENAIRE, ADMIN).

## Objectifs

1. Une **barre commune** à tous les écrans, publics et connectés, qui reprend le socle (grille d'applications, marque,
   menu du module) et ajoute à droite :
   - un menu **« Espaces »** dont chaque entrée n'apparaît que si la personne a le droit d'y entrer :
     **Site public**, **Mon espace client**, **Espace de mes clients** ;
   - un menu **de compte** (Mon compte, Déconnexion), qui remplace les deux liens du bas de `/accueil`.
2. **« Espace de mes clients »** mène à une **page à part** (choix du propriétaire : une page, pas un sous-menu) : la liste des
   clients de la personne, qui est **déjà** celle du plugin `clients` (`/p/clients/liste`). L'entrée ne s'affiche que si ce
   plugin est actif et que la personne y a droit. Choisir un client ouvre **la fiche du client côté partenaire** (décision du
   propriétaire, 2026-12-26), avec la journalisation d'accès déjà en place (droit `clients.entrer`). **L'espace tel que le client
   le voit** n'est pas dans ce chantier : il viendra avec la recomposition de l'espace client sur les sociétés ; le menu est
   fait pour l'accueillir (une entrée de plus).
3. La barre publique conserve ce que l'ancienne montrait : nom du site, menu du site avec ses sous-menus, lien de
   connexion pour un visiteur anonyme (sans grille d'applications) ; pour une personne connectée, le menu « Espaces » et le menu
   de compte.
4. **Migration des gabarits au fil de l'eau** (décision du propriétaire) : la barre est greffée sur les anciens gabarits
   d'abord ; chaque écran passe au gabarit du socle quand on touche son plugin ou son module. Aucune échéance pour supprimer
   les anciens gabarits.

## Non-objectifs

- Réécrire les 40 écrans existants dans ce chantier.
- Les widgets et indicateurs de plugins, le plugin « demandes » : chantiers suivants, qui s'appuieront sur cette barre.
- **L'espace tel que le client le voit**, ouvert par son partenaire : il suppose un pont entre l'ancien espace client
  (`/espace`, fondé sur les fiches `Customer`) et les sociétés, et de nouvelles règles de sécurité. Chantier à part.
- Les restrictions de l'admin sur les clients des partenaires secondaires (« à voir plus tard », décision antérieure du
  propriétaire : ne pas les inventer).
- Un nouveau modèle de droits : on lit les droits existants.

## Anti-objectifs (échec même si « ça marche »)

- Un lien vers un espace que la personne n'a pas le droit d'ouvrir, ou un lien qui fait entrer dans l'espace d'un client
  qui n'est pas le sien. **Le menu ne protège rien** : chaque route reste protégée par sa propre règle d'accès (même rappel
  que pour les extensions de plugins).
- Montrer à quelqu'un l'existence d'un espace qui lui est fermé.
- Casser l'affichage des écrans existants en mélangeant les anciennes et les nouvelles feuilles de style.
- Une barre publique qui perd le menu du site ou la connexion.

## Approches envisagées

- **A. Tout d'un coup** : barre et réécriture des 40 écrans. Résultat cohérent mais chantier énorme, risque de casser des
  écrans peu regardés. Écartée.
- **B. Par étapes, espace par espace** : barre d'abord, greffée sur les anciens gabarits, puis migration progressive.
- **C. Barre seule** : la barre sans jamais migrer les écrans. Laisse les cinq gabarits.

**Choix du propriétaire : B, avec une migration des écrans « au fur et à mesure » (au moment où l'on touche leur plugin).**
La barre est étendue aux pages publiques pour l'homogénéité.

## Conception

### Étape 0 : essai de coexistence (avant tout le reste)

Charger la nouvelle barre dans un ancien gabarit et vérifier que les écrans de l'intranet, de l'espace client, de
l'administration et du public s'affichent encore correctement. C'est le risque majeur du chantier.

- **Critère de réussite** : comparaison visuelle de **cinq écrans types** (un par ancien gabarit, plus `/accueil`), avant et
  après, sans changement de mise en page de leur contenu (les couleurs et polices de base suivent désormais le thème, voir « Apparence règle tout le site »).
- **Parade prévue** : séparer de `socle.css` une feuille **propre à la barre** (`barre.css`), dont toutes les règles sont cadrées sous
  `.socle-topbar` (classe déjà en place), et ne **pas** charger dans les anciens gabarits le reste de `socle.css`. Le thème
  réglable (`theme.css`) **est** chargé : il ne contient que des variables `:root{ --socle-… }`, que les anciens écrans
  n'utilisent pas, donc leur contenu ne change pas, et la barre y a les couleurs du thème réglé par l'administrateur (précision
  apportée en écrivant le plan ; la première rédaction disait de ne pas le charger).
- **Constat sur l'espace client** : `/espace` redirige vers `/accueil` (il n'y a plus de tableau de bord de l'espace client). « Mon
  espace client » mène donc à `/accueil?espace=client`, qui n'affiche que les applications de la zone CLIENT ; le filtre est une
  petite addition à l'accueil, sans aucun changement de droit.
- Les anciens gabarits chargent Bootstrap 5.3 depuis un CDN avec Font Awesome ; le socle charge des feuilles locales
  (`bootstrap.min.css`, `bootstrap-icons`). L'essai tranche quelle source l'emporte dans un écran ancien, sans charger deux
  versions de Bootstrap dans la même page. Les icônes de la barre sont des `bi-*` : s'assurer que `bootstrap-icons` est
  chargé dans chaque ancien gabarit.

### La barre commune

Un seul fragment, `socle/fragments/topbar`, étendu avec la droite de la barre. Il reçoit :
- les tuiles d'applications (déjà fournies par `AppsAdvice`, attribut `apps`), **pour une personne connectée seulement** ;
- **les espaces accessibles** : une liste de `{libelle, adresse}` calculée côté serveur pour la personne courante ;
- le menu public (`mainMenuItems`) pour l'espace public.

Les anciens gabarits remplacent leur `header/all :: navbar` par ce fragment ; les menus latéraux propres (par exemple
`espace/nav`) restent tant que leur écran n'est pas migré. Les fragments `header/connected` et `header/public` sont
supprimés **quand les quatre gabarits ont adopté la barre**.

**Contenu selon l'état** :
- **Visiteur anonyme** : nom du site (lien vers `/`), menu du site avec ses sous-menus, lien « Se connecter » ; pas de grille
  d'applications, pas de menu « Espaces ».
- **Connecté** : grille d'applications, nom du module actif (lien vers `/accueil`), menu « Espaces », menu de compte.
- **Écran de sélection de société** (session non encore résolue) : ni espaces, ni tuiles, seulement le menu de compte.

### Calcul des espaces accessibles

Un service du cœur, **sans état et en lecture seule**, renvoie la liste des espaces de la personne courante. Il lit
l'identité par `IdentiteContrat#courante()` (jamais la requête) et les droits par les contrats publics du SDK (pas par les
services internes de `features/clients`), **une seule fois par requête** (même principe paresseux qu'`AppsAdvice`). Règles :
- **Mes applications** (ajout de la relecture finale) : pour tout connecté hors sélection de société, vers `/accueil`, en tête de
  liste : l'ancien bouton « Mon Espace » avait disparu de la barre publique, et il fallait deux clics pour revenir à l'accueil.
- **Site public** : toujours.
- **Mon espace client** : **règle réellement appliquée** : la personne a un rôle CLIENT ou GESTIONNAIRE et n'a pas ROLE_ADMIN,
  c'est-à-dire la même condition que les applications de l'espace client de l'accueil (`Apps#tuilesClient()`), de sorte que la
  barre et la grille de `/accueil?espace=client` restent cohérentes. **Écart avec la première rédaction** : elle promettait
  l'entrée à un partenaire client de son partenaire principal ; il la voit seulement si ses rôles dans la société active
  comprennent CLIENT ou GESTIONNAIRE. À confirmer en conditions réelles ; c'est un écart de fermeture, pas d'ouverture.
- **Espace de mes clients** : si le plugin `clients` est **actif** et que la personne a la capacité PARTENAIRE et le droit
  `clients.lire` ; l'adresse est la liste du plugin (`/p/clients/liste`). Le plugin absent, en maintenance ou refusé :
  l'entrée n'existe pas.
- **Administrateur serveur (Maître)** : mêmes règles que les autres ; ses écrans de gestion passent par la grille d'applications.
- Toute erreur, identité absente ou session en cours de sélection de société donne une liste vide : **échec fermé**.

### « Espace de mes clients » : la fiche du client

Aucune page nouvelle : la liste est celle du plugin `clients` (`/liste`), la fiche côté partenaire est celle du plugin
(`/fiche`), et l'accès est journalisé par la route d'entrée existante (droit `clients.entrer`). Ce chantier ne fait que
**rendre ce parcours atteignable** depuis la barre. L'espace tel que le client le voit est hors périmètre (voir les
non-objectifs).

### Menu de compte

Reprend les liens actuels : **Mon compte**, **Changer de société** (affiché quand la personne a plusieurs sociétés,
comme aujourd'hui) et **Déconnexion** (un `POST` avec jeton CSRF). Il remplace les deux liens du bas de `/accueil`.

## Sécurité

- Le menu est une aide à la navigation, pas un contrôle d'accès : toutes les routes gardent leurs règles (`SecurityConfig`,
  `FicheAcces`).
- La liste des espaces est calculée côté serveur à chaque requête ; le navigateur ne décide de rien.
- La liste et la fiche des clients restent celles du plugin `clients`, qui applique la règle d'appartenance ; ce chantier n'ajoute aucune lecture de données.
- Aucun lien ne sort du site : les adresses viennent de la configuration, jamais de paramètres de requête.


## Tests attendus

- Chaque profil (visiteur anonyme, client, gestionnaire, partenaire, administrateur, administrateur serveur sur le Maître)
  voit exactement ses entrées, aucune de plus.
- Un client ne voit jamais l'entrée « Espace de mes clients » ; avec le plugin `clients` désactivé, personne ne la voit.
- Un administrateur sans société cliente ne voit pas « Mon espace client » ; un partenaire client de son principal le voit.
- Défaillance du calcul : barre affichée sans le menu « Espaces », jamais d'erreur 500.
- Pendant la sélection de société : ni espaces ni tuiles.
- Les cinq gabarits (public, intra, admin, espace, socle) affichent la barre ; les écrans existants gardent leurs tests.
- Mobile : la barre reste utilisable (menu replié), accessible au clavier.

## Découpage proposé (pour le plan)

1. Essai de coexistence des styles (étape 0) ; résultat consigné dans le plan.
2. Service des espaces accessibles et barre commune (droite de la barre, menu de compte, état anonyme), `/accueil` mis à jour.
3. Greffe de la barre sur les quatre anciens gabarits, public compris ; suppression des anciennes barres une fois les quatre faits.
La migration des écrans vers `socle/layout.html` n'est pas une tâche de ce chantier : elle se fait avec les plugins.

## À trancher plus tard / laissé au réalisateur

- Libellés exacts et icônes du menu « Espaces ».
- Mise en page mobile de la barre publique (menu du site replié).
- L'espace tel que le client le voit, ouvert par son partenaire (chantier à part, voir les non-objectifs).

## Apparence règle tout le site (décision du propriétaire, 2026-12-26)

Le module **Apparence** règle les couleurs et les polices de tout le site. La barre suit déjà le thème (variables `--socle-*`). Pour que le
contenu des anciens écrans le suive aussi, une feuille « pont » (`pont-theme.css`, cadrée sous `body.avec-barre`) règle les variables CSS de
Bootstrap 5.3 à partir des réglages de base du thème : police, taille du texte, couleurs de texte, de fond, de bordure et principale, arrondis,
bouton principal. Les `@font-face` passent dans une feuille partagée (`polices.css`). **Limites assumées** : les couleurs écrites en dur
(`style.css`, styles en ligne) et les utilitaires Bootstrap à triplets RGB ne suivent pas le thème ; ils le suivront à mesure que les écrans
migrent vers le socle. Les mises en page ne changent pas. C'est la tâche 5 du plan.

## Ce que les tests ne prouvent pas (à regarder à l'œil après déploiement)

Rendu des cinq écrans types (un public, `/intra/customers`, `/admin/sso-config`, `/espace/profile`, `/accueil`) sans changement de mise en page de
leur contenu ; menus déroulants de la barre (alignement à droite, ouverture au clic, au-dessus du contenu et sous les modales) ; affichage mobile
(menu public replié, boutons réduits aux icônes) et navigation au clavier ; mélange de couleurs des anciens écrans avec le thème (fond, police,
liens, bouton principal) ; parcours des trois entrées du menu « Espaces » ; pages d'erreur 403 et 404 vues par un connecté ; aperçu de l'écran
Apparence ; sélection de société.
