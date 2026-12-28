package com.logicielpourtous.site.plugins.demandes;

import java.time.Clock;
import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Fabrique des références lisibles {@code D-AAAA-NNNNNN}. L'unicité sous concurrence vient de la séquence de la base
 * ({@link DemandeRepository#prochainNumeroReference()}) : jamais d'un « dernier numéro + 1 » calculé en mémoire. L'année
 * vient d'une horloge injectable (tests sans attente).
 */
@Component
public class ReferenceDemande {

	private final DemandeRepository demandes;

	private final Clock horloge;

	@Autowired
	public ReferenceDemande(DemandeRepository demandes) {
		this(demandes, Clock.systemUTC());
	}

	public ReferenceDemande(DemandeRepository demandes, Clock horloge) {
		this.demandes = demandes;
		this.horloge = horloge;
	}

	/** Prochaine référence, par exemple {@code D-2026-000123} (numéro complété à 6 chiffres, jamais tronqué au-delà). */
	public String suivante() {
		long numero = demandes.prochainNumeroReference();
		return String.format("D-%04d-%06d", LocalDate.now(horloge).getYear(), numero);
	}

}
