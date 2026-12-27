package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logicielpourtous.site.support.BaseDeDonneesDeTest;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/**
 * Le plugin « demandes » 1.0.0 : le VRAI jar (construit par {@code mvn -q -f plugins-demandes/pom.xml package}) installé
 * par le {@link PluginManager} dans un cœur minimal, sur la vraie base locale. C'est le premier plugin réel à avoir sa
 * propre base : on vérifie la migration (schéma {@code plugin_demandes}), le contexte JPA du plugin ({@code validate}
 * contre le schéma migré), l'enregistrement et la relecture par les dépôts (chargés par le chargeur du plugin, donc par
 * réflexion), l'arrêt puis la réinstallation (migration non rejouée) et l'absence de fuite de chargeur.
 *
 * <p>Ne tourne pas en CI (le jar doit être construit avant) ; échoue clairement si le jar est absent.
 */
class PluginDemandesIT {

	static final Path JAR = Path.of("plugins-demandes", "target", "demandes-1.0.0.jar");

	private static final String PAQUET = "com.logicielpourtous.site.plugins.demandes.";

	@Configuration
	@EnableWebMvc
	static class CoeurWeb {

		@Bean
		RoutagePlugins routagePlugins() {
			return new RoutagePlugins();
		}

	}

	private Path dossier;

	private HikariDataSource ds;

	private JdbcTemplate jdbc;

	private AnnotationConfigWebApplicationContext coeur;

	private PlateformeProperties proprietes;

	private PluginManager manager;

	@BeforeEach
	void preparer() throws Exception {
		if (!Files.isRegularFile(JAR)) {
			throw new IllegalStateException("Jar du plugin demandes introuvable : " + JAR.toAbsolutePath()
					+ ". Construisez-le d'abord : mvn -q -f plugins-demandes/pom.xml package");
		}
		dossier = Files.createTempDirectory("plugin-demandes-it");
		BaseDeDonneesDeTest base = BaseDeDonneesDeTest.courante();
		ds = new HikariDataSource();
		ds.setJdbcUrl(base.url());
		ds.setUsername(base.utilisateur());
		ds.setPassword(base.motDePasse());
		ds.setMaximumPoolSize(4);
		jdbc = new JdbcTemplate(ds);
		// Schéma jetable du plugin (son historique Flyway y vit aussi) : repartir d'un état vierge.
		jdbc.execute("DROP SCHEMA IF EXISTS plugin_demandes CASCADE");
		coeur = new AnnotationConfigWebApplicationContext();
		coeur.setServletContext(new MockServletContext());
		coeur.register(CoeurWeb.class);
		coeur.refresh();
		proprietes = new PlateformeProperties();
		proprietes.setRepertoirePlugins(dossier.resolve("plugins").toString());
		proprietes.setVersionCoeur("1.0.0");
		proprietes.setDelaiDrainageMs(10_000);
		proprietes.setDiagnosticFuites(true);
		// La signature n'est pas l'objet de ce test (voir PluginManagerSignatureIT).
		proprietes.setSignatureObligatoire(false);
		manager = new PluginManager(proprietes, new ClesPubliques(JarDePluginDeTest.clesDeTest()),
				new DemarreurContexte(ds, coeur), coeur.getBean(RoutagePlugins.class), new ContratRegistre(),
				new ReferencesEntrantes(ds), ds, new NettoyeurFuites(coeur, proprietes));
	}

	@AfterEach
	void apres() throws Exception {
		try {
			for (String nom : List.copyOf(manager.actifs().keySet())) {
				manager.desinstaller(nom);
			}
			coeur.close();
		}
		finally {
			try {
				jdbc.execute("DROP SCHEMA IF EXISTS plugin_demandes CASCADE");
				ds.close();
			}
			finally {
				try (Stream<Path> s = Files.walk(dossier)) {
					for (Path f : s.sorted(Comparator.reverseOrder()).toList()) {
						Files.deleteIfExists(f);
					}
				}
			}
		}
	}

	private void installerOk() throws IOException {
		Path copie = dossier.resolve("jars").resolve("demandes-1.0.0.jar");
		Files.createDirectories(copie.getParent());
		Files.copy(JAR, copie, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		ResultatInstallation r = manager.installer(copie);
		assertThat(r.statut()).as(r.raisons().toString()).isEqualTo(ResultatInstallation.Statut.OK);
	}

	private int compter(String sql, Object... args) {
		return jdbc.queryForObject(sql, Integer.class, args);
	}

	/** Accès par réflexion aux classes du plugin (chargeur du plugin) : les dépôts et entités ne sont pas sur le classpath du cœur. */
	private static final class Plugin {

		final ClassLoader chargeur;

		final ConfigurableApplicationContext ctx;

		Plugin(PluginGeneration gen) {
			this.chargeur = gen.loader;
			this.ctx = gen.contexte;
		}

		Class<?> classe(String nom) throws Exception {
			return chargeur.loadClass(PAQUET + nom);
		}

		@SuppressWarnings({ "unchecked", "rawtypes" })
		Object valeur(String enumNom, String valeur) throws Exception {
			return Enum.valueOf((Class) classe(enumNom), valeur);
		}

		Object depot(String nom) throws Exception {
			return ctx.getBean(classe(nom));
		}

		Object appeler(Object cible, String methode, Object... args) throws Exception {
			for (Method m : cible.getClass().getMethods()) {
				if (m.getName().equals(methode) && m.getParameterCount() == args.length) {
					try {
						return m.invoke(cible, args);
					}
					catch (java.lang.reflect.InvocationTargetException e) {
						if (e.getCause() instanceof Exception ex) {
							throw ex;
						}
						throw e;
					}
				}
			}
			throw new NoSuchMethodException(methode);
		}

		Object nouvelleDemande(String reference, long partenaire, String titre) throws Exception {
			return classe("Demande")
				.getConstructor(String.class, Long.class, String.class, String.class, classe("CanalDemande"))
				.newInstance(reference, partenaire, titre, "Description de " + titre, valeur("CanalDemande", "SITE_WEB"));
		}

		Object nouveauMessage(Object demande, String visibilite, String contenu) throws Exception {
			return classe("Message").getConstructor(Long.class, classe("VisibiliteMessage"), String.class)
				.newInstance(appeler(demande, "getId"), valeur("VisibiliteMessage", visibilite), contenu);
		}

	}

	private Plugin plugin() {
		return new Plugin(manager.actifs().get("demandes"));
	}

	@Test
	void la_migration_cree_le_schema_et_le_contexte_jpa_valide() throws Exception {
		installerOk();

		assertThat(manager.actifs()).containsKey("demandes");
		assertThat(compter("SELECT count(*) FROM information_schema.tables WHERE table_schema = 'plugin_demandes' "
				+ "AND table_name IN ('demande', 'message')")).isEqualTo(2);
		assertThat(compter("SELECT count(*) FROM pg_sequences WHERE schemaname = 'plugin_demandes' "
				+ "AND sequencename = 'demande_reference_seq'")).isEqualTo(1);
		assertThat(compter("SELECT count(*) FROM plugin_demandes.flyway_schema_history_demandes WHERE success AND type = 'SQL'")).isEqualTo(1);
		// Aucune clé étrangère ne sort du schéma du plugin.
		assertThat(compter("""
				SELECT count(*) FROM pg_constraint c
				JOIN pg_namespace n ON n.oid = c.connamespace
				JOIN pg_class cible ON cible.oid = c.confrelid
				JOIN pg_namespace nc ON nc.oid = cible.relnamespace
				WHERE c.contype = 'f' AND n.nspname = 'plugin_demandes' AND nc.nspname <> 'plugin_demandes'""")).isZero();
		// Les dépôts existent dans le contexte du plugin (donc l'EMF a validé les entités contre le schéma).
		Plugin p = plugin();
		assertThat(p.depot("DemandeRepository")).isNotNull();
		assertThat(p.depot("MessageRepository")).isNotNull();
	}

	@Test
	void une_demande_et_un_message_s_enregistrent_et_se_relisent() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object demandes = p.depot("DemandeRepository");
		Object messages = p.depot("MessageRepository");

		long n1 = (Long) p.appeler(demandes, "prochainNumeroReference");
		long n2 = (Long) p.appeler(demandes, "prochainNumeroReference");
		assertThat(n2).isGreaterThan(n1);

		Object d = p.appeler(demandes, "save", p.nouvelleDemande("D-2026-%06d".formatted(n1), 7L, "Imprimante en panne"));
		Long id = (Long) p.appeler(d, "getId");
		assertThat(id).isNotNull();
		assertThat(p.appeler(d, "getStatut")).hasToString("NOUVELLE");
		assertThat(p.appeler(d, "getPriorite")).hasToString("NORMALE");
		assertThat(p.appeler(d, "getCreeLe")).isNotNull();

		p.appeler(messages, "save", p.nouveauMessage(d, "PUBLIC", "Bonjour, c'est urgent"));
		p.appeler(messages, "save", p.nouveauMessage(d, "PRIVE", "Note interne"));

		// Relecture par le partenaire propriétaire ; un autre partenaire ne voit rien.
		Object relue = ((java.util.Optional<?>) p.appeler(demandes, "findByIdAndPartenaireSocieteId", id, 7L)).orElseThrow();
		assertThat(p.appeler(relue, "getTitre")).isEqualTo("Imprimante en panne");
		assertThat(p.appeler(relue, "getReference")).isEqualTo("D-2026-%06d".formatted(n1));
		assertThat((java.util.Optional<?>) p.appeler(demandes, "findByIdAndPartenaireSocieteId", id, 8L)).isEmpty();

		Set<Object> toutes = Set.copyOf(List.of(p.valeur("VisibiliteMessage", "PUBLIC"), p.valeur("VisibiliteMessage", "PRIVE")));
		List<?> vuParLePartenaire = (List<?>) p.appeler(messages, "findByDemandeIdAndVisibiliteInOrderByCreeLeAscIdAsc", id, toutes);
		List<?> vuParLeClient = (List<?>) p.appeler(messages, "findByDemandeIdAndVisibiliteInOrderByCreeLeAscIdAsc", id,
				Set.of(p.valeur("VisibiliteMessage", "PUBLIC")));
		assertThat(vuParLePartenaire).hasSize(2);
		assertThat(vuParLeClient).hasSize(1);
		assertThat(p.appeler(vuParLeClient.get(0), "getContenu")).isEqualTo("Bonjour, c'est urgent");

		Set<Object> actives = Set.of(p.valeur("StatutDemande", "NOUVELLE"), p.valeur("StatutDemande", "EN_COURS"));
		assertThat(p.appeler(demandes, "countByPartenaireSocieteIdAndStatutIn", 7L, actives)).isEqualTo(1L);
		assertThat(p.appeler(demandes, "countByPartenaireSocieteIdAndStatutIn", 8L, actives)).isEqualTo(0L);

		// Vu par SQL : les valeurs sont stockées telles quelles, dans le schéma du plugin.
		assertThat(jdbc.queryForObject("SELECT statut FROM plugin_demandes.demande WHERE id = ?", String.class, id))
			.isEqualTo("NOUVELLE");
		assertThat(compter("SELECT count(*) FROM plugin_demandes.message WHERE demande_id = ?", id)).isEqualTo(2);
	}

	@Test
	void la_base_refuse_les_valeurs_hors_liste_et_la_suppression_d_une_demande_avec_messages() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object d = p.appeler(p.depot("DemandeRepository"), "save", p.nouvelleDemande("D-2026-900001", 7L, "T"));
		p.appeler(p.depot("MessageRepository"), "save", p.nouveauMessage(d, "PUBLIC", "x"));
		Long id = (Long) p.appeler(d, "getId");

		assertThatThrownBy(() -> jdbc.update("UPDATE plugin_demandes.demande SET statut = 'BIDON' WHERE id = ?", id))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM plugin_demandes.demande WHERE id = ?", id))
			.isInstanceOf(DataIntegrityViolationException.class);
		// Référence unique.
		assertThatThrownBy(() -> p.appeler(p.depot("DemandeRepository"), "save",
				p.nouvelleDemande("D-2026-900001", 7L, "Doublon"))).isInstanceOf(Exception.class);
	}

	@Test
	void arret_puis_reinstallation_sans_rejouer_la_migration_et_sans_perdre_les_donnees() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object d = p.appeler(p.depot("DemandeRepository"), "save", p.nouvelleDemande("D-2026-900002", 7L, "Persistante"));
		Long id = (Long) p.appeler(d, "getId");
		String installeLe = jdbc.queryForObject(
				"SELECT installed_on::text FROM plugin_demandes.flyway_schema_history_demandes WHERE success AND type = 'SQL'", String.class);

		assertThat(manager.desinstaller("demandes")).isTrue();
		assertThat(manager.actifs()).doesNotContainKey("demandes");
		// La désinstallation conserve le schéma et les données.
		assertThat(compter("SELECT count(*) FROM plugin_demandes.demande")).isEqualTo(1);

		installerOk();
		assertThat(compter("SELECT count(*) FROM plugin_demandes.flyway_schema_history_demandes WHERE success AND type = 'SQL'"))
			.isEqualTo(1);
		assertThat(jdbc.queryForObject(
				"SELECT installed_on::text FROM plugin_demandes.flyway_schema_history_demandes WHERE success AND type = 'SQL'",
				String.class)).isEqualTo(installeLe);
		Plugin p2 = plugin();
		assertThat(((java.util.Optional<?>) p2.appeler(p2.depot("DemandeRepository"), "findByIdAndPartenaireSocieteId", id,
				7L)).orElseThrow()).isNotNull();
	}

	@Test
	void cinq_reinstallations_aucune_fuite_de_chargeur() throws Exception {
		installerOk();
		for (int i = 0; i < 5; i++) {
			Plugin p = plugin();
			Object d = p.appeler(p.depot("DemandeRepository"), "save",
					p.nouvelleDemande("D-2026-91%04d".formatted(i), 7L, "Fuite " + i));
			p.appeler(p.depot("MessageRepository"), "save", p.nouveauMessage(d, "PUBLIC", "m" + i));
			installerOk(); // même version : remplace la génération
		}
		Plugin dernier = plugin();
		dernier.appeler(dernier.depot("DemandeRepository"), "count");

		RapportFuites rapport = manager.rapportFuites(true);

		assertThat(rapport.retires()).isEqualTo(5);
		assertThat(rapport.toujoursVivants()).as("générations encore vivantes : %s", rapport.etiquettesVivantes())
			.isZero();
	}

}
