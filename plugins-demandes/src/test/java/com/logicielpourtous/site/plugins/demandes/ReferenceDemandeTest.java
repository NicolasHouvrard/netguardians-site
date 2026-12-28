package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReferenceDemandeTest {

	private final DoublesDemandes.DemandesEnMemoire depot = new DoublesDemandes.DemandesEnMemoire();

	@Test
	void formatAnneeCouranteEtNumeroSurSixChiffres() {
		Clock h = Clock.fixed(Instant.parse("2026-12-27T10:00:00Z"), ZoneOffset.UTC);
		ReferenceDemande r = new ReferenceDemande(depot, h);
		assertThat(r.suivante()).isEqualTo("D-2026-000001");
		assertThat(r.suivante()).isEqualTo("D-2026-000002");
		assertThat(r.suivante()).matches("D-\\d{4}-\\d{6}");
	}

	@Test
	void l_anneeSuitLHorlogeInjectee() {
		Clock h = Clock.fixed(Instant.parse("2027-01-01T00:00:01Z"), ZoneOffset.UTC);
		assertThat(new ReferenceDemande(depot, h).suivante()).startsWith("D-2027-");
	}

	@Test
	void desReferencesDistinctesSousConcurrence() throws Exception {
		ReferenceDemande r = new ReferenceDemande(depot);
		ExecutorService pool = Executors.newFixedThreadPool(16);
		try {
			List<Future<String>> taches = new ArrayList<>();
			for (int i = 0; i < 500; i++) {
				taches.add(pool.submit(r::suivante));
			}
			Set<String> vues = ConcurrentHashMap.newKeySet();
			for (Future<String> f : taches) {
				assertThat(vues.add(f.get())).as("doublon").isTrue();
			}
			assertThat(vues).hasSize(500);
		}
		finally {
			pool.shutdownNow();
			pool.awaitTermination(Duration.ofSeconds(5).toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
		}
	}

}
