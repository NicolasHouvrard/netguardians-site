# Plugin `partenaires` (1.2.0)

Liste des partenaires du serveur, interrupteur du droit `partenaires.creer` (réservé au Maître) et conversion d'un client en partenaire.

- **Création** : plus d'écran « Créer un partenaire » isolé. Le bouton « En faire un partenaire » apparaît sur la fiche d'un client (emplacement
  `client.fiche.boutons`, droit `partenaires.creer`) ; il appelle `ConversionPartenaireContrat` du cœur. Seul un client direct du partenaire connecté peut
  être converti ; le contact désigné doit être un membre existant et actif de la société du client (aucun compte créé, pas de champ nom) ; tout refus affiche le même message neutre.
- **Droit `partenaires.creer`** : accordé par le Maître partenaire par partenaire (colonne de la liste) ; la racine l'a dès son activation.
- **Déploiement** : cœurs de tous les serveurs en v1.48 d'abord (v1.47 avant s'il n'est pas déployé), puis seulement publication de ce jar signé (les serveurs le
  tirent automatiquement). `coeur-min` ne protège de rien tant que `version-coeur` n'est pas renseignée. Détails : `docs/plateforme-plugins-local.md` (« Créer un partenaire depuis la fiche d'un client ») et `docs/exploitation-vps.md` (« Déclarer la racine »).
