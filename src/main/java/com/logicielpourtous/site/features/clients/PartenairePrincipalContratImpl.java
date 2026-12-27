package com.logicielpourtous.site.features.clients;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.logicielpourtous.site.sdk.PartenairePrincipalContrat;

/**
 * Fournisseur cœur du partenaire principal : le partenaire par défaut du serveur, sauf s'il est introuvable (toute
 * exception) ou bloqué. Un partenaire limité reste présent ; sans état connu, il est présent. Ne lève jamais.
 */
@Component
class PartenairePrincipalContratImpl implements PartenairePrincipalContrat {

	private final PartenaireReferentService referent;

	private final EtatPartenaireRepository etats;

	PartenairePrincipalContratImpl(PartenaireReferentService referent, EtatPartenaireRepository etats) {
		this.referent = referent;
		this.etats = etats;
	}

	@Override
	public Optional<Long> societeId() {
		try {
			Long id = referent.partenaireDefaut();
			if (id == null) {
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
