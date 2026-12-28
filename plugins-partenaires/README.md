# Plugin `partenaires` (1.2.0)

Liste des partenaires du serveur, interrupteur du droit `partenaires.creer` (réservé au Maître) et conversion d'un client en partenaire.

- **Création** : plus d'écran « Créer un partenaire » isolé. Le bouton « En faire un partenaire » apparaît sur la fiche d'un client (emplacement
  `client.fiche.boutons`, droit `partenaires.creer`) ; il appelle `ConversionPartenaireContrat` du cœur. Seul un client direct du partenaire connecté peut
  être converti ; tout refus affiche le même message neutre.
- **Droit `partenaires.creer`** : accordé par le Maître partenaire par partenaire (colonne de la liste) ; la racine l'a dès son activation.
- **Déploiement** : cœur v1.47 (droits V40) s'il n'est pas déployé, puis cœur v1.48, puis ce jar signé. `coeur-min` reste à `0.0.0` : l'ordre repose sur la
  procédure. Détails : `docs/plateforme-plugins-local.md` (« Créer un partenaire depuis la fiche d'un client ») et `docs/exploitation-vps.md` (« Déclarer la racine »).
