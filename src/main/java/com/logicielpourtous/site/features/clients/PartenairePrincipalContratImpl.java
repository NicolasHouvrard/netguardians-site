package com.logicielpourtous.site.features.clients;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.logicielpourtous.site.sdk.PartenairePrincipalContrat;

/**
 * Fournisseur cœur du partenaire principal : le partenaire par défaut du serveur, sauf s'il est introuvable (toute
 * exception), bloqué ou sans capacité PARTENAIRE (la société globale n'est proposée que si elle porte aussi cette capacité :
 * elle est alors le partenaire principal). Un partenaire limité reste présent ; sans état connu, il est présent. Ne lève jamais.
 */
@Component
class PartenairePrincipalContratImpl implements PartenairePrincipalContrat {

	private final PartenaireReferentService referent;

	private final EtatPartenaireRepository etats;

	private final CapaciteSocieteRepository capacites;

	PartenairePrincipalContratImpl(PartenaireReferentService referent, EtatPartenaireRepository etats,
			CapaciteSocieteRepository capacites) {
		this.referent = referent;
		this.etats = etats;
		this.capacites = capacites;
	}

	@Override
	public Optional<Long> societeId() {
		try {
			Long id = referent.partenaireDefaut();
			if (id == null || !capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.PARTENAIRE)) {
				return Optional.empty();
			}
			boolean bloque = etats.findById(id).map(e -> "BLOQUE".equals(e.getEtat())).orElse(false);
			return bloque ? Optional.empty() : Optional.of(id);
		}
		catch (Exception e) {
			return Optional.empty();
		}
	}

}
