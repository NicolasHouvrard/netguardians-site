package com.logicielpourtous.site.plugins.demandes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Limiteur de créations de demandes par utilisateur connecté : au plus {@code parHeure} (20 par défaut) sur une fenêtre
 * glissante d'une heure. En mémoire de processus, UNE instance par serveur (comme le limiteur des widgets publics : une
 * mise à jour à chaud du plugin le remet à zéro). Mémoire bornée : au plus {@code parHeure} instants par utilisateur et
 * {@code utilisateursMax} utilisateurs ; quand la table est pleine, les entrées expirées sont purgées, et s'il n'y a
 * toujours pas de place un NOUVEL utilisateur est refusé (échec fermé : la mémoire ne grossit jamais). L'horloge est
 * injectable.
 */
@Component
public class LimiteurCreations {

	static final int PAR_HEURE_DEFAUT = 20;

	static final int UTILISATEURS_MAX_DEFAUT = 10_000;

	private static final Duration FENETRE = Duration.ofHours(1);

	private final Clock horloge;

	private final int parHeure;

	private final int utilisateursMax;

	private final Map<Long, ArrayDeque<Instant>> parUtilisateur = new HashMap<>();

	@Autowired
	public LimiteurCreations() {
		this(Clock.systemUTC(), PAR_HEURE_DEFAUT, UTILISATEURS_MAX_DEFAUT);
	}

	public LimiteurCreations(Clock horloge, int parHeure, int utilisateursMax) {
		if (parHeure < 1 || utilisateursMax < 1) {
			throw new IllegalArgumentException("Limites invalides");
		}
		this.horloge = horloge;
		this.parHeure = parHeure;
		this.utilisateursMax = utilisateursMax;
	}

	/** Compte une création pour cet utilisateur ; faux (rien compté) si le quota de l'heure est atteint ou la table pleine. */
	public synchronized boolean tenter(long userId) {
		Instant maintenant = horloge.instant();
		Instant limite = maintenant.minus(FENETRE);
		ArrayDeque<Instant> instants = parUtilisateur.get(userId);
		if (instants == null) {
			if (parUtilisateur.size() >= utilisateursMax) {
				purger(limite);
				if (parUtilisateur.size() >= utilisateursMax) {
					return false;
				}
			}
			instants = new ArrayDeque<>();
			parUtilisateur.put(userId, instants);
		}
		while (!instants.isEmpty() && !instants.peekFirst().isAfter(limite)) {
			instants.pollFirst();
		}
		if (instants.size() >= parHeure) {
			return false;
		}
		instants.addLast(maintenant);
		return true;
	}

	/** Nombre d'utilisateurs suivis (tests de la borne mémoire). */
	synchronized int taille() {
		return parUtilisateur.size();
	}

	private void purger(Instant limite) {
		parUtilisateur.values().removeIf(q -> q.isEmpty() || !q.peekLast().isAfter(limite));
	}

}
