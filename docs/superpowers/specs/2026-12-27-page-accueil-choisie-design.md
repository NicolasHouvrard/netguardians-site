# Page d'accueil choisie par chaque utilisateur (sous-projet 3, premier morceau)

Premier morceau du sous-projet 3 de la refonte « fiches clients par partenaire » (voir
`2026-12-14-fiche-societe-coeur-design.md`). Les deux autres morceaux (fiche client recomposée, espace client
recomposé) viendront après, avec de vrais plugins contributeurs. Conception courte du 2026-12-27.

## Intention

Un partenaire (ou tout utilisateur) arrive sur le site avec la grille de tuiles ; il peut désigner **une** tuile comme
« ma page d'accueil » (un plugin, ou un écran du cœur). À la connexion suivante il arrive directement dessus.

## Ce que l'utilisateur a décidé

- Choix **personnel** (pas imposé par la société) ; le choix par société pourra se greffer plus tard sur la même colonne.
- Peut viser **toute tuile visible** de l'utilisateur, plugin ou écran de base du cœur.
- Redirection **seulement juste après la connexion** ; le lien « Accueil » ouvre toujours la grille.
- Approche retenue : colonne sur le compte (comme `mode_affichage`), étoile sur les tuiles.

## Conception

1. **Données** : migration V39, `users.page_accueil VARCHAR(255)` nullable (adresse de la tuile). Interface
   `commun.PageAccueilCompte` (lire/enregistrer/retirer), implémentée par `user` comme `ModeAffichageCompte`.
2. **Choix** : une étoile sur chaque tuile de la grille `/accueil` ; `POST /mon-compte/page-accueil` (CSRF, corps :
   `url` de la tuile, ou vide pour retirer) ; l'adresse n'est acceptée que si elle figure EXACTEMENT parmi les tuiles
   visibles de l'utilisateur (`apps.tuiles()` ∪ `apps.tuilesClient()`), sinon 400 ; réponse HTMX qui rafraîchit la
   grille avec l'étoile à jour. Une seule tuile choisie à la fois (remplace la précédente).
3. **Redirection** : mon choix du concepteur, différent de « dans le gestionnaire de connexion » : au moment de la
   connexion, la session n'a pas encore le contexte qui sert à calculer les tuiles. Le gestionnaire
   (`CustomTenantSuccessHandler.destinationApresConnexion`, point commun de toutes les connexions, SSO et sélecteur de
   société compris) pose seulement un drapeau de session `ACCUEIL_APRES_CONNEXION` et renvoie `/accueil` comme
   aujourd'hui. `AccueilController` consomme le drapeau (une seule fois) : si le compte a une page choisie ET qu'elle
   figure toujours parmi ses tuiles visibles, redirection 302 vers elle ; sinon la grille s'affiche. Une requête
   HTMX ou avec `?q=`/`?espace=` ne redirige jamais.
4. **Un seul choix** pour les deux espaces (partenaire et client) : les adresses de tuiles sont distinctes, la liste
   blanche est l'union des deux grilles. (Mon choix : plus simple que deux colonnes, sans perte.)

## Sécurité / échec fermé

- Jamais d'adresse libre : stockée seulement si exactement une tuile visible ; revérifiée à chaque redirection
  (droit retiré, plugin désinstallé ⇒ grille). Aucune redirection ouverte possible.
- Pas de boucle : la destination n'est jamais `/accueil` lui-même (tuile exclue) et le drapeau est consommé d'abord.
- Écriture protégée par CSRF, identité lue de la session (jamais d'identifiant d'utilisateur dans la requête).
- Une erreur de lecture du choix ou des tuiles donne la grille, jamais une erreur serveur.

## Hors périmètre

Choix par société/manager ; fiche client recomposée ; espace client recomposé ; ordre ou masquage des tuiles.

## Laissé au réalisateur

Apparence exacte de l'étoile (classes du thème, accessible au clavier avec libellé « Définir comme ma page d'accueil »
/ « Retirer »), nom exact des classes de test, texte du drapeau de session.
