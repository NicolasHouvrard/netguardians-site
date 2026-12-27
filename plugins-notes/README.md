# plugins-notes — plugin d'essai des emplacements enrichis

Plugin minimal qui prouve de bout en bout le mécanisme des emplacements d'extension du socle :

- `client.fiche.bandeau` : « Notes » + nombre de notes de l'utilisateur pour ce client, avec lien vers l'onglet ;
- `client.fiche.onglets` : liste des notes et formulaire d'ajout (HTMX, jeton CSRF ajouté par le socle) ;
- `accueil.widgets` : carte « Mes notes » (5 dernières notes de l'utilisateur, toutes sociétés clientes confondues).

Il sert de **modèle** à imiter pour un vrai plugin (voir `plugins-clients` pour l'architecture). Il n'est **PAS publié** :
aucun jar ni signature n'est versionné, et il n'est ajouté à aucune liste de plugins installés.

## Règles de sécurité appliquées (à reprendre dans tout plugin)

- Chaque route vérifie elle-même le droit `notes.lire` sur la société du partenaire courant (lue dans l'identité, jamais
  dans la requête) : le filtre par droit à l'affichage n'est pas une protection.
- Le client `{id}` doit être rattaché au partenaire courant ; sinon la même page 404 que pour un client inconnu.
- Identifiant validé `^[0-9]{1,15}$`, sans `;` dans l'adresse brute. Sans droit ni identité : 403 à page fixe.
- Seules les requêtes HTMX ordinaires sont servies (`HX-Request` présent, ni `HX-Boosted` ni `HX-History-Restore-Request`).
- Tout texte affiché passe par `th:text` (jamais `th:utext`) ; les fragments sont vérifiés par
  `ConformiteContribution.violations` (`GabaritsNotesTest`).

## Limites du stockage

`NotesStockage` est une mémoire de processus bornée, pour démonstration : 50 notes par (utilisateur, société cliente),
500 caractères par note, 1000 clés au plus ; refus propre (400 + message neutre) au-delà. **Les notes sont perdues à
l'arrêt et à la mise à jour à chaud du plugin.** Aucune base ni migration.

## Construire et tester

```
JAVA_HOME=<Java 25> mvn -f plugins-notes/pom.xml test
JAVA_HOME=<Java 25> mvn -f plugins-notes/pom.xml package   # produit target/notes-1.0.0.jar (non publié)
```
Les tests de rendu utilisent les vrais fragments du socle (`slots.html`, `composants.html`) copiés par le `pom.xml`.
