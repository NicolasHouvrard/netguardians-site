package com.logicielpourtous.site.features.clients;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.ConversionPartenaireContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Conversion d'un client en partenaire par un partenaire autorisé. L'identité vient UNIQUEMENT de
 * {@link IdentiteContrat#courante()} ; la société de session est le référent attendu. Échec fermé : toute cause de
 * refus (sans identité, sans droit, société de session non partenaire, cible inconnue ou d'un autre, déjà partenaire,
 * adresse étrangère, erreur) donne le même {@code REFUSE} ; le détail n'est écrit que dans le journal du serveur
 * (jamais d'adresse ni de raison sociale). La transaction du service garantit qu'un refus n'écrit rien.
 */
@Component
class ConversionPartenaireContratImpl implements ConversionPartenaireContrat {

	private static final Logger LOG = LoggerFactory.getLogger(ConversionPartenaireContratImpl.class);

	private static final ResultatConversion REFUSE = new ResultatConversion(Issue.REFUSE);

	private final IdentiteContrat identite;

	private final DroitsService droits;

	private final CapaciteSocieteRepository capacites;

	private final ConversionClientEnPartenaireService conversion;

	private final SocieteIdentiteRepository societes;

	ConversionPartenaireContratImpl(IdentiteContrat identite, DroitsService droits, CapaciteSocieteRepository capacites,
			ConversionClientEnPartenaireService conversion, SocieteIdentiteRepository societes) {
		this.societes = societes;
		this.identite = identite;
		this.droits = droits;
		this.capacites = capacites;
		this.conversion = conversion;
	}

	@Override
	public ResultatConversion convertir(long clientSocieteId, String email, String nom, String raisonSociale) {
		try {
			IdentiteCourante moi = identite.courante();
			if (moi == null || moi.userId() == null || moi.societeId() == null) {
				LOG.info("Conversion refusée : identité absente ou sans société de session.");
				return REFUSE;
			}
			Long session = moi.societeId();
			if (!capacites.existsBySocieteIdAndCapacite(session, TypeCapacite.PARTENAIRE)) {
				LOG.info("Conversion refusée : la société de session {} n'est pas partenaire.", session);
				return REFUSE;
			}
			Long proprietaire = societes.findById(session).map(SocieteIdentite::getProprietaireTenantId).orElse(null);
			if (!AccesEspaceClientService.tenantProprietaireCorrespond(proprietaire, moi.tenantId())) {
				LOG.info("Conversion refusée : la session de l'utilisateur {} n'est pas dans le tenant de la société {}.",
						moi.userId(), session);
				return REFUSE;
			}
			if (!droits.autorise(moi.userId(), session, ActivationRacineService.DROIT_CREER_PARTENAIRES)) {
				LOG.info("Conversion refusée : l'utilisateur {} n'a pas le droit sur la société {}.", moi.userId(),
						session);
				return REFUSE;
			}
			// Le nom est ignoré : aucun compte n'est créé, le contact doit être un membre existant et actif du client.
			conversion.convertirAvecMembreExistant(clientSocieteId, session, email, raisonSociale);
			return new ResultatConversion(Issue.CONVERTI);
		}
		catch (IllegalStateException | IllegalArgumentException e) {
			// Messages maîtrisés du cœur, sans donnée utilisateur.
			LOG.info("Conversion refusée pour la société {} : {}", clientSocieteId, e.getMessage());
			return REFUSE;
		}
		catch (Exception e) {
			// Jamais le message (il pourrait contenir une adresse e-mail) : la seule classe.
			LOG.warn("Conversion en échec pour la société {} : {}", clientSocieteId, e.getClass().getSimpleName());
			return REFUSE;
		}
	}

}
