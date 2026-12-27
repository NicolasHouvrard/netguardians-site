package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;

/** Une demande ne se supprime jamais : aucune méthode de suppression ne doit exister, même héritée. */
class DepotsSansSuppressionTest {

	private static final List<Class<?>> DEPOTS = List.of(DemandeRepository.class, MessageRepository.class);

	@Test
	void ilsNeSontPasDesDepotsCrudComplets() {
		for (Class<?> d : DEPOTS) {
			assertThat(Repository.class.isAssignableFrom(d)).as(d.getSimpleName()).isTrue();
			assertThat(CrudRepository.class.isAssignableFrom(d)).as(d.getSimpleName()).isFalse();
			assertThat(org.springframework.data.jpa.repository.JpaRepository.class.isAssignableFrom(d)).isFalse();
		}
	}

	@Test
	void aucuneMethodeDeSuppression() {
		for (Class<?> d : DEPOTS) {
			List<String> noms = Arrays.stream(d.getMethods()).map(Method::getName).toList();
			assertThat(noms).as(d.getSimpleName()).noneMatch(n -> n.toLowerCase().startsWith("delete")
					|| n.toLowerCase().startsWith("remove") || n.toLowerCase().contains("deleteall"));
			assertThat(noms).as(d.getSimpleName()).contains("save", "findById");
		}
	}

	@Test
	void aucuneRequeteModifiante() {
		for (Class<?> d : DEPOTS) {
			for (Method m : d.getMethods()) {
				assertThat(m.isAnnotationPresent(org.springframework.data.jpa.repository.Modifying.class))
					.as(d.getSimpleName() + "." + m.getName()).isFalse();
				org.springframework.data.jpa.repository.Query q = m
					.getAnnotation(org.springframework.data.jpa.repository.Query.class);
				if (q != null) {
					assertThat(q.value().toLowerCase()).as(m.getName()).doesNotContain("delete").doesNotContain("update");
				}
			}
		}
	}

}
