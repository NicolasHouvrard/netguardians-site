package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;

/**
 * Une demande ne se supprime jamais (aucune méthode de suppression, même héritée) et ne se lit jamais sans son
 * partenaire (pas de {@code findById}/{@code count} nus : piège d'accès croisé).
 */
class DepotsSansSuppressionTest {

	private static final List<Class<?>> DEPOTS = List.of(DemandeRepository.class, MessageRepository.class);

	/** Accès nus interdits : ils lisent sans borne de partenaire. */
	private static final Set<String> NUS = Set.of("findById", "findAll", "findAllById", "count", "existsById",
			"getById", "getReferenceById", "getOne", "findOne");

	private static List<String> noms(Class<?> d) {
		return Arrays.stream(d.getMethods()).map(Method::getName).toList();
	}

	@Test
	void ilsNeSontPasDesDepotsCrudComplets() {
		for (Class<?> d : DEPOTS) {
			assertThat(Repository.class.isAssignableFrom(d)).as(d.getSimpleName()).isTrue();
			assertThat(CrudRepository.class.isAssignableFrom(d)).as(d.getSimpleName()).isFalse();
			assertThat(JpaRepository.class.isAssignableFrom(d)).isFalse();
		}
	}

	@Test
	void aucuneMethodeDeSuppression() {
		for (Class<?> d : DEPOTS) {
			assertThat(noms(d)).as(d.getSimpleName()).noneMatch(n -> n.toLowerCase().startsWith("delete")
					|| n.toLowerCase().startsWith("remove") || n.toLowerCase().contains("deleteall"));
			assertThat(noms(d)).as(d.getSimpleName()).contains("save");
		}
	}

	@Test
	void aucuneLectureNueSansPartenaire() {
		for (Class<?> d : DEPOTS) {
			assertThat(noms(d)).as(d.getSimpleName()).doesNotContainAnyElementsOf(NUS);
		}
	}

	@Test
	void toutAccesAuxDemandesPorteLePartenaire() {
		for (Method m : DemandeRepository.class.getMethods()) {
			if (m.getName().equals("save") || m.getName().equals("flush")
					|| m.getName().equals("prochainNumeroReference")) {
				continue; // enregistrement, vidage du contexte ; séquence (aucune donnée de demande lue)
			}
			assertThat(m.getName()).as("méthode lisant des demandes").contains("PartenaireSocieteId");
			assertThat(m.getParameterCount()).as(m.getName()).isGreaterThanOrEqualTo(2);
		}
	}

	@Test
	void lesMessagesN_ontQueDeuxLecturesNommeesParLeurPorteeEtDeuxComptages() {
		List<String> lectures = Arrays.stream(MessageRepository.class.getMethods())
			.map(Method::getName)
			.filter(n -> !n.equals("save"))
			.sorted()
			.toList();
		assertThat(lectures).containsExactly("compterJournalSature", "compterMessagesDeLaDemande",
				"compterMessagesHorsJournal",
				"messagesDeLaDemandePourLePartenaire", "messagesPublicsDeLaDemande");
		for (Method m : MessageRepository.class.getMethods()) {
			if (!m.getName().equals("save")) {
				assertThat(m.getParameterTypes()).as(m.getName()).containsExactly(Long.class);
			}
			if (m.getName().startsWith("compter")) {
				assertThat(m.getReturnType()).as(m.getName()).isEqualTo(long.class); // aucun contenu lu
			}
		}
	}

	@Test
	void laLectureClientFigeLaVisibilitePublic() throws Exception {
		Query q = MessageRepository.class.getMethod("messagesPublicsDeLaDemande", Long.class)
			.getAnnotation(Query.class);
		assertThat(q).isNotNull();
		assertThat(q.value()).contains("PUBLIC").doesNotContain("PRIVE");
	}

	@Test
	void aucuneRequeteModifiante() {
		for (Class<?> d : DEPOTS) {
			for (Method m : d.getMethods()) {
				assertThat(m.isAnnotationPresent(Modifying.class)).as(d.getSimpleName() + "." + m.getName()).isFalse();
				Query q = m.getAnnotation(Query.class);
				if (q != null) {
					assertThat(q.value().toLowerCase()).as(m.getName()).doesNotContain("delete").doesNotContain("update");
				}
			}
		}
	}

	@Test
	void leTypeEstUneChaineExtensible() throws Exception {
		assertThat(Demande.class.getDeclaredField("type").getType()).isEqualTo(String.class);
		assertThat(Demande.class.getMethod("getType").getReturnType()).isEqualTo(String.class);
		// La liste des valeurs de base reste disponible pour le service.
		assertThat(Arrays.stream(TypeDemande.values()).map(Enum::name))
			.containsExactly("ASSISTANCE", "DEVIS", "INTERVENTION", "COMMANDE", "AUTRE");
	}

}
