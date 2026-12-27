package com.logicielpourtous.site.features.plateforme;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;

/** Horloge d'essai qu'on avance à la main : aucun {@code sleep} dans les tests. */
final class HorlogeMutable extends Clock {

	private final AtomicLong decalageMs = new AtomicLong();

	private final Instant depart = Instant.now();

	void avancer(Duration duree) {
		decalageMs.addAndGet(duree.toMillis());
	}

	@Override
	public ZoneId getZone() {
		return ZoneId.of("UTC");
	}

	@Override
	public Clock withZone(ZoneId zone) {
		return this;
	}

	@Override
	public Instant instant() {
		return depart.plusMillis(decalageMs.get());
	}

}
