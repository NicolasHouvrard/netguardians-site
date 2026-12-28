package com.logicielpourtous.site.plugins.demandes;

import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationPartenaire;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.FiltreListe;
import com.logicielpourtous.site.sdk.DemandesContrat;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Fournisseur du contrat {@link DemandesContrat} : bean du plugin, repéré par le registre du noyau (qui cherche, dans le
 * contexte de chaque génération active, un bean du type du contrat). Il n'ajoute AUCUNE règle : tout passe par le
 * {@link DemandeService}, qui lit l'identité de la requête en cours (jamais un paramètre : le contrat ne reçoit aucun
 * identifiant d'utilisateur ni de partenaire), contrôle le droit sur la société de cette identité PUIS le rattachement du
 * client à ce partenaire.
 *
 * <p>Erreurs, sans aucun détail (l'appelant ne distingue pas les causes) : {@link SecurityException} pour tout refus
 * (sans identité, sans droit, client inconnu ou d'un autre partenaire) ; {@link IllegalArgumentException} pour une saisie
 * invalide, à message neutre. Le refus de sécurité passe toujours avant la validation de la saisie.</p>
 *
 * <p>Canal de création : un plugin appelant ne peut créer qu'une demande {@code TELEPHONE} ou {@code COURRIEL}, comme un
 * partenaire qui la saisit ; {@code ESPACE_CLIENT} et {@code SITE_WEB} (réservés aux écrans du client et au formulaire
 * public) et toute autre valeur, y compris absente, sont refusés par {@link IllegalArgumentException}. Lecture :
 * {@code limite} est bornée à 50 ({@code < 1} refusé) ; le résumé ne contient ni message, ni description, ni coordonnées
 * du demandeur, ni assigné.</p>
 */
@Component
public class DemandesContratImpl implements DemandesContrat {

	/** Borne du nombre de résumés rendus par appel. */
	static final int LIMITE_MAX = 50;

	private final DemandeService service;

	public DemandesContratImpl(DemandeService service) {
		this.service = service;
	}

	@Override
	public ResultatCreation creerDemande(CreationDemande d) {
		CreationPartenaire saisie = d == null ? null
				: new CreationPartenaire(d.clientSocieteId(), null, null, null, d.type(), d.titre(), d.description(),
						canal(d.canal()), null);
		DemandeVue creee = traduire(() -> service.creerParPartenaire(saisie, true));
		return new ResultatCreation(creee.id(), creee.reference());
	}

	@Override
	public List<DemandeResume> demandesDuClient(long clientSocieteId, int limite) {
		// Le refus de sécurité passe AVANT la validation de la limite : une limite invalide ne révèle rien à un appelant non
		// autorisé. La lecture (d'une seule ligne) sert alors de contrôle d'accès avant de refuser la limite.
		FiltreListe filtre = new FiltreListe(null, false, clientSocieteId, null, 0, Math.max(1, Math.min(limite, LIMITE_MAX)));
		var page = traduire(() -> service.lister(filtre));
		if (limite < 1) {
			throw new IllegalArgumentException("Limite invalide.");
		}
		return page.elements()
			.stream()
			.map(v -> new DemandeResume(v.id(), v.reference(), v.titre(), v.type(),
					v.statut() == null ? null : v.statut().name(), v.creeLe()))
			.toList();
	}

	@Override
	public DemandeResume demande(long demandeId) {
		DemandeVue v = traduire(() -> service.demandePartenaire(demandeId));
		return new DemandeResume(v.id(), v.reference(), v.titre(), v.type(), v.statut() == null ? null : v.statut().name(),
				v.creeLe());
	}

	@Override
	public int compterEnCours(long clientSocieteId) {
		long n = traduire(() -> service.compterEnCours(clientSocieteId));
		return (int) Math.min(n, Integer.MAX_VALUE);
	}

	/**
	 * Canal du contrat : seuls {@code TELEPHONE} et {@code COURRIEL} existent pour un appelant ; tout le reste devient
	 * {@code null}, que le service refuse APRÈS les contrôles de droit et de rattachement.
	 */
	private static CanalDemande canal(String canal) {
		if (CanalDemande.TELEPHONE.name().equals(canal)) {
			return CanalDemande.TELEPHONE;
		}
		return CanalDemande.COURRIEL.name().equals(canal) ? CanalDemande.COURRIEL : null;
	}

	private interface Appel<T> {

		T faire();

	}

	/** Refus du service => {@link SecurityException} sans détail ; saisie invalide => {@link IllegalArgumentException}. */
	private static <T> T traduire(Appel<T> appel) {
		try {
			return appel.faire();
		}
		catch (AccesRefuse | Introuvable e) {
			throw new SecurityException("Accès refusé");
		}
		catch (DonneeInvalide e) {
			throw new IllegalArgumentException(e.getMessage());
		}
	}

}
