package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class LimiteurCreationsTest {

	/** Horloge manuelle : aucun sleep dans les tests. */
	static final class HorlogeManuelle extends Clock {

		private Instant maintenant = Instant.parse("2026-12-27T10:00:00Z");

		void avancer(Duration d) {
			maintenant = maintenant.plus(d);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return maintenant;
		}

	}

	@Test
	void parDefautVingtCreationsParHeure() {
		LimiteurCreations l = new LimiteurCreations();
		for (int i = 0; i < 20; i++) {
			assertThat(l.tenter(1L)).as("création " + i).isTrue();
		}
		assertThat(l.tenter(1L)).isFalse();
	}

	@Test
	void NCreationsParHeureEtParUtilisateur() {
		HorlogeManuelle h = new HorlogeManuelle();
		LimiteurCreations l = new LimiteurCreations(h, 3, 100);
		assertThat(l.tenter(1L)).isTrue();
		assertThat(l.tenter(1L)).isTrue();
		assertThat(l.tenter(1L)).isTrue();
		assertThat(l.tenter(1L)).isFalse();
		// un autre utilisateur a son propre quota
		assertThat(l.tenter(2L)).isTrue();
	}

	@Test
	void laFenetreGlisseAvecLHorloge() {
		HorlogeManuelle h = new HorlogeManuelle();
		LimiteurCreations l = new LimiteurCreations(h, 2, 100);
		assertThat(l.tenter(1L)).isTrue();
		h.avancer(Duration.ofMinutes(30));
		assertThat(l.tenter(1L)).isTrue();
		assertThat(l.tenter(1L)).isFalse();
		h.avancer(Duration.ofMinutes(31)); // la première création a plus d'une heure
		assertThat(l.tenter(1L)).isTrue();
		assertThat(l.tenter(1L)).isFalse();
		h.avancer(Duration.ofHours(2));
		assertThat(l.tenter(1L)).isTrue();
	}

	@Test
	void unRefusNeCompteJamaisCommeUneCreation() {
		HorlogeManuelle h = new HorlogeManuelle();
		LimiteurCreations l = new LimiteurCreations(h, 1, 100);
		assertThat(l.tenter(1L)).isTrue();
		for (int i = 0; i < 50; i++) {
			h.avancer(Duration.ofMinutes(1));
			assertThat(l.tenter(1L)).isFalse();
		}
		h.avancer(Duration.ofMinutes(11)); // 61 minutes après la seule création comptée
		assertThat(l.tenter(1L)).isTrue();
	}

	@Test
	void laMemoireEstBorneeEtLesEntreesExpireesSontPurgees() {
		HorlogeManuelle h = new HorlogeManuelle();
		LimiteurCreations l = new LimiteurCreations(h, 5, 3);
		assertThat(l.tenter(1L)).isTrue();
		assertThat(l.tenter(2L)).isTrue();
		assertThat(l.tenter(3L)).isTrue();
		assertThat(l.taille()).isEqualTo(3);
		// table pleine et rien d'expiré : un nouvel utilisateur est refusé (échec fermé), la table ne grossit pas
		assertThat(l.tenter(4L)).isFalse();
		assertThat(l.taille()).isEqualTo(3);
		// un utilisateur déjà suivi reste servi
		assertThat(l.tenter(1L)).isTrue();
		// une heure plus tard, la purge libère la place
		h.avancer(Duration.ofMinutes(61));
		assertThat(l.tenter(4L)).isTrue();
		assertThat(l.taille()).isEqualTo(1);
	}

	@Test
	void desLimitesInvalidesSontRefusees() {
		assertThatThrownBy(() -> new LimiteurCreations(Clock.systemUTC(), 0, 10))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new LimiteurCreations(Clock.systemUTC(), 10, 0))
			.isInstanceOf(IllegalArgumentException.class);
	}

}
