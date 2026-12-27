package com.logicielpourtous.site.features.commun;

/**
 * Widget public déclaré par un plugin actif.
 *
 * @param idGlobal {@code <plugin>:<id>}, identifiant unique sur le serveur
 * @param plugin nom du plugin
 * @param id identifiant du widget dans le plugin
 * @param libelle texte brut (à échapper à l'affichage)
 * @param urlAffichage {@code /pub/<plugin><cheminAffichage>} : adresse du fragment HTML, validée
 * @param envoi vrai si le widget reçoit des envois (il déclare un chemin d'envoi)
 */
public record WidgetPublicActif(String idGlobal, String plugin, String id, String libelle, String urlAffichage,
		boolean envoi) {
}
