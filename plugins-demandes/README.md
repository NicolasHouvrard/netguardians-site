# plugins-demandes — plugin « demandes » (squelette et persistance)

Premier plugin réel de la plateforme à avoir **sa propre base de données**. Il gère les demandes d'un client à son
partenaire (assistance, devis, intervention, commande, autre). Spec : `docs/superpowers/specs/2026-12-27-plugin-demandes-design.md`.

Cette livraison est le **socle** : manifeste, migration, entités et dépôts. Les règles métier (service, références
`D-AAAA-NNNNNN`, transitions de statut), les pages, les contributions aux fiches/accueil et le formulaire public viennent
dans les tâches suivantes ; les chemins déclarés dans `plugin.properties` ne répondent donc pas encore.

## Modèle (schéma `plugin_demandes`, migration `db/plugin/demandes/V1__demandes.sql`)

- `demande` : référence unique, `partenaire_societe_id` (propriétaire), `client_societe_id` (nul tant que non rattachée),
  coordonnées du demandeur inconnu, titre (200), description (10 000), `type`, `canal`, `priorite`, `statut`,
  `cree_par_user_id`, `assigne_user_id`, dates.
- `message` : `demande_id`, `visibilite` (`PUBLIC` ou `PRIVE`), auteur, contenu en texte brut (5 000), date.
- `type` : texte extensible (50 max), la base ne contrôle que la forme `^[A-Z][A-Z0-9_]{0,49}$` ; `TypeDemande` liste les
  valeurs de base que propose le service. `canal`, `statut`, `priorite`, `visibilite` : valeurs fermées par `CHECK`.
- Séquence `demande_reference_seq` pour des références uniques sous concurrence (le service formatera). **La référence est
  globale** (un client peut en déduire le volume de la plateforme) ; une numérotation par partenaire pourra venir.
- **Aucune clé étrangère vers le cœur** (sociétés et utilisateurs sont de simples identifiants). La clé message -> demande
  n'a pas de `ON DELETE CASCADE`.
- **Une demande ne se supprime jamais** : on l'annule (`ANNULEE`). Les dépôts n'étendent que `Repository` (via
  `DepotSansSuppression`, qui n'expose que `save`) : aucune méthode `delete*` n'existe, et aucune lecture nue
  (`findById`, `count`...) : toute lecture de demande porte `partenaireSocieteId`. Les messages n'ont que deux lectures,
  `messagesPublicsDeLaDemande` (visibilité PUBLIC figée, seule utilisable côté client) et
  `messagesDeLaDemandePourLePartenaire` (notes internes comprises, jamais pour une route client). Des tests par
  réflexion le garantissent.

## Droits

`demandes.lire` (partenaire : liste, fiche client, accueil) et `demandes.client` (espace client : « Mes demandes »).
Chaque route devra vérifier elle-même le droit et borner la lecture au partenaire de l'identité (les dépôts sont écrits
pour cela : toute requête porte `partenaireSocieteId`).

## Construire et tester

```
JAVA_HOME=<Java 25> mvn -q -f plugins-demandes/pom.xml test      # sans base de données
JAVA_HOME=<Java 25> mvn -q -f plugins-demandes/pom.xml package   # produit target/demandes-1.0.0.jar (non publié)
```

Le test d'intégration `PluginDemandesIT` (dans le cœur, **pas en CI**) installe ce jar par le `PluginManager` sur la base
locale : migration, contexte JPA (`validate`), enregistrement/relecture, réinstallation, absence de fuite de chargeur.

## Non publié

Aucun jar ni signature n'est versionné, et le plugin n'est ajouté à aucune liste de plugins installés.
