package com.logicielpourtous.site.sdk;

/**
 * Widget public d'un plugin, déclaré dans le manifeste par
 * {@code pub.N=id|libellé|cheminAffichage[|cheminEnvoi]}.
 *
 * <p>SÉCURITÉ : un widget public est joignable sans connexion, sous {@code /pub/<plugin>}. La route du plugin doit
 * elle-même se protéger (validation des entrées, limitation de débit), rien n'est contrôlé en amont pour elle.
 *
 * @param id identifiant du widget, {@code [a-z][a-z0-9-]{0,39}}, unique dans le plugin
 * @param libelle texte affiché dans l'éditeur de pages (rendu en texte, jamais en HTML)
 * @param cheminAffichage chemin sous {@code /pub/<plugin>} qui renvoie le fragment HTML du widget ; commence par
 *        {@code /}, sans variable ni paramètre
 * @param cheminEnvoi chemin sous {@code /pub/<plugin>} qui reçoit les envois (POST) du widget, ou {@code null} pour
 *        un widget en lecture seule ; même forme que {@code cheminAffichage}, mais différent de lui
 */
public record WidgetPublicDeclare(String id, String libelle, String cheminAffichage, String cheminEnvoi) {
}
