package com.logicielpourtous.site.plugins.demandes;

import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ClientResume;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheClient;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Garde d'accès du plugin : DROIT d'abord, RATTACHEMENT ensuite, avant toute lecture ou écriture de demande.
 *
 * <p>Règles (échec fermé) : l'utilisateur et la société viennent EXCLUSIVEMENT de l'identité courante, jamais d'un
 * paramètre de requête ; sans identité, ou avec une identité incomplète (utilisateur ou société absents), tout est refusé
 * ({@link AccesRefuse}) sans même interroger l'annuaire. Côté partenaire, le droit se vérifie sur la société de
 * l'identité. Côté client, il se vérifie sur la société de l'identité (droit {@code demandes.client}) ET le partenaire est
 * celui du lien de cette société cliente. Le rattachement d'un client à un partenaire se vérifie par
 * {@code annuaire.fiche(client).partenaireSocieteId()} ; toute cause d'échec (inconnu, autre partenaire, lien absent)
 * donne la MÊME {@link Introuvable}.</p>
 *
 * <p>Les valeurs retournées ({@link Partenaire}, {@link Client}) sont les seuls laissez-passer que le service accepte
 * pour lire ou écrire : il n'existe aucune autre façon d'obtenir un identifiant de société « de confiance ».</p>
 */
@Component
public class GardeAcces {

	public static final String LIRE = "demandes.lire";

	public static final String CREER = "demandes.creer";

	public static final String TRAITER = "demandes.traiter";

	public static final String CLIENT = "demandes.client";

	/** Droit du plugin clients qui protège la liste des clients d'un partenaire. */
	public static final String CLIENTS_LIRE = "clients.lire";

	private final IdentiteContrat identite;

	private final AnnuaireClientsContrat annuaire;

	public GardeAcces(IdentiteContrat identite, AnnuaireClientsContrat annuaire) {
		this.identite = identite;
		this.annuaire = annuaire;
	}

	/** Utilisateur du partenaire, avec la société du partenaire (celle de son identité) : source de toute borne de lecture. */
	public record Partenaire(long userId, long societeId) {
	}

	/** Utilisateur d'un client : sa société cliente et le partenaire auquel elle est liée. */
	public record Client(long userId, long societeId, long partenaireSocieteId) {
	}

	private record Moi(long userId, long societeId) {
	}

	/** Partenaire courant s'il a ce droit sur la société de son identité ; sinon {@link AccesRefuse}. */
	public Partenaire partenaire(String droit) {
		Moi moi = moi();
		if (!autorise(moi, droit)) {
			throw new AccesRefuse();
		}
		return new Partenaire(moi.userId(), moi.societeId());
	}

	/** Partenaire courant s'il a AU MOINS UN de ces droits ; vide sinon. Sans identité : {@link AccesRefuse}. */
	public Optional<Partenaire> partenaireAvecUnDroit(String... droits) {
		Moi moi = moi();
		for (String droit : droits) {
			if (autorise(moi, droit)) {
				return Optional.of(new Partenaire(moi.userId(), moi.societeId()));
			}
		}
		return Optional.empty();
	}

	/** Utilisateur client courant (droit {@code demandes.client} sur sa société, partenaire du lien) ; sinon {@link AccesRefuse}. */
	public Client client() {
		return clientSiDroit().orElseThrow(AccesRefuse::new);
	}

	/**
	 * Utilisateur client courant, ou vide s'il n'a pas le droit {@code demandes.client}. Si le droit est là mais que sa
	 * société n'a pas de partenaire lié : {@link AccesRefuse} (jamais de demande « sans propriétaire »).
	 */
	public Optional<Client> clientSiDroit() {
		Moi moi = moi();
		if (!autorise(moi, CLIENT)) {
			return Optional.empty();
		}
		Optional<FicheClient> fiche = fiche(moi.societeId());
		if (fiche.isEmpty() || fiche.get().partenaireSocieteId() == null) {
			throw new AccesRefuse();
		}
		return Optional.of(new Client(moi.userId(), moi.societeId(), fiche.get().partenaireSocieteId()));
	}

	/**
	 * Vérifie qu'un client est rattaché au partenaire de l'appelant et le rend ; inconnu, d'un autre partenaire, sans
	 * partenaire ou nul : la même {@link Introuvable}.
	 */
	public long clientRattache(Partenaire partenaire, Long clientSocieteId) {
		if (clientSocieteId == null) {
			throw new Introuvable();
		}
		Optional<FicheClient> fiche = fiche(clientSocieteId);
		if (fiche.isEmpty() || fiche.get().partenaireSocieteId() == null
				|| fiche.get().partenaireSocieteId() != partenaire.societeId()) {
			throw new Introuvable();
		}
		// La fiche rendue doit bien être celle demandée (défense contre un annuaire incohérent).
		if (fiche.get().resume() != null && fiche.get().resume().societeId() != null
				&& !fiche.get().resume().societeId().equals(clientSocieteId)) {
			throw new Introuvable();
		}
		return clientSocieteId;
	}

	/** Clients du partenaire (annuaire) ; liste vide si l'annuaire refuse ou ne répond pas. */
	public java.util.List<ClientResume> clientsDuPartenaire(Partenaire partenaire) {
		try {
			java.util.List<ClientResume> l = annuaire.clientsDuPartenaire(partenaire.societeId());
			return l == null ? java.util.List.of() : l;
		}
		catch (SecurityException e) {
			return java.util.List.of();
		}
	}

	private Moi moi() {
		IdentiteCourante courante;
		try {
			courante = identite.courante();
		}
		catch (IllegalStateException e) {
			throw new AccesRefuse();
		}
		if (courante == null || courante.userId() == null || courante.societeId() == null || courante.userId() <= 0
				|| courante.societeId() <= 0) {
			throw new AccesRefuse();
		}
		return new Moi(courante.userId(), courante.societeId());
	}

	private boolean autorise(Moi moi, String droit) {
		try {
			return annuaire.autorise(moi.userId(), moi.societeId(), droit);
		}
		catch (SecurityException e) {
			return false;
		}
	}

	private Optional<FicheClient> fiche(Long societeId) {
		try {
			Optional<FicheClient> fiche = annuaire.fiche(societeId);
			return fiche == null ? Optional.empty() : fiche;
		}
		catch (SecurityException e) {
			return Optional.empty();
		}
	}

}
