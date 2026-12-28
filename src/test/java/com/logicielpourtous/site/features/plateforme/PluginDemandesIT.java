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
import org.junit.jupiter.api.Assumptions;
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
 *
 * <p>Garde-fous (le test supprime le schéma {@code plugin_demandes}) : il REFUSE de tourner (hypothèse non remplie, test
 * ignoré) si le nom de la base courante ne contient pas {@code test} (insensible à la casse), et il ne supprime le
 * schéma que s'il est absent, sans table {@code demande}, ou ne contient que des demandes créées par le test (références
 * {@code D-IT-...}) ; sinon il s'ignore au départ et ne supprime rien à la fin.
 */
class PluginDemandesIT {

	static final Path JAR = Path.of("plugins-demandes", "target", "demandes-1.0.0.jar");

	private static final String PAQUET = "com.logicielpourtous.site.plugins.demandes.";

	/** Partenaire principal de la doublure du cœur ; vide : « service indisponible » pour le formulaire public. */
	static final java.util.concurrent.atomic.AtomicReference<java.util.Optional<Long>> PARTENAIRE_PRINCIPAL = new java.util.concurrent.atomic.AtomicReference<>(
			java.util.Optional.empty());

	/** Identité de la requête simulée ; vide : aucune identité (refus). */
	static final java.util.concurrent.atomic.AtomicReference<com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante> IDENTITE = new java.util.concurrent.atomic.AtomicReference<>();

	/** Droits par « utilisateur/société ». */
	static final java.util.Map<String, Set<String>> DROITS = new java.util.concurrent.ConcurrentHashMap<>();

	/** Société cliente -> société du partenaire auquel elle est rattachée (absente : client inconnu). */
	static final java.util.Map<Long, Long> PARTENAIRE_DU_CLIENT = new java.util.concurrent.ConcurrentHashMap<>();

	/** Source de données du cœur de la doublure (la même que celle du plugin, comme en production). */
	static volatile javax.sql.DataSource SOURCE_COEUR;

	/**
	 * Entité sans table propre, seulement pour que l'unité de persistance du cœur de la doublure soit valide : le cœur
	 * réel a son propre gestionnaire de transactions JPA sur le MÊME DataSource que les plugins.
	 */
	@jakarta.persistence.Entity
	@jakarta.persistence.Table(name = "pg_class", schema = "pg_catalog")
	static class EntiteDuCoeur {

		@jakarta.persistence.Id
		Long oid;

	}

	/** Contrat du cœur rendu transactionnel (gestionnaire JPA du cœur), comme le sont les services réels du cœur. */
	static <T> T transactionnel(T cible, Class<T> contrat,
			org.springframework.transaction.PlatformTransactionManager tm) {
		var usine = new org.springframework.aop.framework.ProxyFactory(cible);
		usine.setInterfaces(contrat);
		usine.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(tm,
				new org.springframework.transaction.interceptor.MatchAlwaysTransactionAttributeSource()));
		@SuppressWarnings("unchecked")
		T proxy = (T) usine.getProxy();
		return proxy;
	}

	@Configuration
	@EnableWebMvc
	static class CoeurWeb {

		@Bean(destroyMethod = "")
		javax.sql.DataSource sourceDuCoeur() {
			return SOURCE_COEUR;
		}

		@Bean
		org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean entityManagerFactory(
				javax.sql.DataSource sourceDuCoeur) {
			var emf = new org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean();
			emf.setDataSource(sourceDuCoeur);
			emf.setPersistenceUnitName("coeur-de-la-doublure");
			emf.setManagedTypes(
					org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes.of(EntiteDuCoeur.class.getName()));
			emf.setJpaVendorAdapter(new org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter());
			emf.setJpaPropertyMap(java.util.Map.of("hibernate.hbm2ddl.auto", "none"));
			return emf;
		}

		@Bean
		org.springframework.orm.jpa.JpaTransactionManager transactionManager(
				jakarta.persistence.EntityManagerFactory entityManagerFactory) {
			return new org.springframework.orm.jpa.JpaTransactionManager(entityManagerFactory);
		}

		@Bean
		RoutagePlugins routagePlugins() {
			return new RoutagePlugins();
		}

		// Contrats du cœur dont dépend le domaine du plugin (le cœur réel les fournit par son contexte parent) : doublures
		// inertes, ce test n'exerce que la persistance.
		// Identité et annuaire : doublures PROGRAMMABLES (sans identité ni droit par défaut, comme des mocks nus), pour
		// le scénario de bout en bout (voir IDENTITE, DROITS et PARTENAIRE_DU_CLIENT).
		@Bean
		com.logicielpourtous.site.sdk.IdentiteContrat identiteContrat() {
			return () -> IDENTITE.get();
		}

		@Bean
		com.logicielpourtous.site.sdk.AnnuaireClientsContrat annuaireClientsContrat(
				org.springframework.transaction.PlatformTransactionManager transactionManager) {
			var annuaire = org.mockito.Mockito.mock(com.logicielpourtous.site.sdk.AnnuaireClientsContrat.class);
			org.mockito.Mockito.when(annuaire.autorise(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
					org.mockito.ArgumentMatchers.any()))
				.thenAnswer(i -> DROITS.getOrDefault(i.getArgument(0) + "/" + i.getArgument(1), Set.of())
					.contains((String) i.getArgument(2)));
			org.mockito.Mockito.when(annuaire.fiche(org.mockito.ArgumentMatchers.any())).thenAnswer(i -> {
				Long client = i.getArgument(0);
				Long partenaire = PARTENAIRE_DU_CLIENT.get(client);
				return partenaire == null ? java.util.Optional.empty()
						: java.util.Optional.of(new com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheClient(
								new com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ClientResume(client, null, null,
										"TEST"),
								partenaire, List.of()));
			});
			return transactionnel(annuaire, com.logicielpourtous.site.sdk.AnnuaireClientsContrat.class, transactionManager);
		}

		@Bean
		com.logicielpourtous.site.sdk.PartenairePrincipalContrat partenairePrincipalContrat(
				org.springframework.transaction.PlatformTransactionManager transactionManager) {
			return transactionnel((com.logicielpourtous.site.sdk.PartenairePrincipalContrat) () -> PARTENAIRE_PRINCIPAL.get(),
					com.logicielpourtous.site.sdk.PartenairePrincipalContrat.class, transactionManager);
		}

		// Protection des envois anonymes du cœur (réelle) : sans elle, la passerelle /pub ne sert aucun POST.
		@Bean
		ProtectionWidgetPublic protectionWidgetPublic() {
			return new ProtectionWidgetPublic("secret-de-test-pour-le-formulaire-public-0123456789", 100, 1000, 1000,
					3_600_000L, 0L, 16_384L, java.time.Clock.systemUTC(), () -> null);
		}

		// Vue d'essai : écrit le nom de la vue, la référence et le jeton du modèle (les gabarits du plugin sont rendus
		// par le moteur du cœur, absent de ce cœur minimal ; leur rendu est couvert par le module du plugin).
		@Bean
		org.springframework.web.servlet.ViewResolver vueDEssai() {
			return (nom, locale) -> (model, requete, reponse) -> {
				reponse.setContentType("text/plain;charset=UTF-8");
				reponse.getWriter().write(nom + "|" + model.get("reference") + "|" + model.get("jetonPublic") + "|"
						+ model.get("erreur"));
			};
		}

	}

	private Path dossier;

	/** Plus grand identifiant de demande présent à l'installation : seules les lignes au-delà sont celles du test. */
	private long idDepart = -1;

	private HikariDataSource ds;

	private JdbcTemplate jdbc;

	private AnnotationConfigWebApplicationContext coeur;

	private PlateformeProperties proprietes;

	private PluginManager manager;

	private ContratRegistre registre;

	/** Nom de la base : dernier segment de l'URL JDBC, sans paramètres. */
	private static String nomDeBase(String url) {
		String sansParametres = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
		return sansParametres.substring(sansParametres.lastIndexOf('/') + 1);
	}

	/** Vrai si le schéma du plugin est absent, vide de demandes, ou ne contient que des demandes du test. */
	private boolean schemaSupprimableSansRisque() {
		if (compter("SELECT count(*) FROM information_schema.tables WHERE table_schema = 'plugin_demandes' "
				+ "AND table_name = 'demande'") == 0) {
			return true;
		}
		return compter("SELECT count(*) FROM plugin_demandes.demande WHERE reference NOT LIKE 'D-IT-%'") == 0;
	}

	private void supprimerSchemaSiSur() {
		if (schemaSupprimableSansRisque()) {
			jdbc.execute("DROP SCHEMA IF EXISTS plugin_demandes CASCADE");
		}
	}

	@BeforeEach
	void preparer() throws Exception {
		PARTENAIRE_PRINCIPAL.set(java.util.Optional.empty());
		IDENTITE.set(null);
		DROITS.clear();
		PARTENAIRE_DU_CLIENT.clear();
		idDepart = -1;
		BaseDeDonneesDeTest cible = BaseDeDonneesDeTest.courante();
		Assumptions.assumeTrue(nomDeBase(cible.url()).toLowerCase(java.util.Locale.ROOT).contains("test"),
				"Base non reconnue comme une base de test (son nom ne contient pas « test ») : le test ne s'exécute pas");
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
		if (!schemaSupprimableSansRisque()) {
			ds.close();
			ds = null;
			Assumptions.abort("Le schéma plugin_demandes contient des demandes qui ne viennent pas de ce test : rien n'est supprimé");
		}
		// Schéma jetable du plugin (son historique Flyway y vit aussi) : repartir d'un état vierge.
		supprimerSchemaSiSur();
		SOURCE_COEUR = ds;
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
				new DemarreurContexte(ds, coeur), coeur.getBean(RoutagePlugins.class), registre = new ContratRegistre(),
				new ReferencesEntrantes(ds), ds, new NettoyeurFuites(coeur, proprietes));
	}

	@AfterEach
	void apres() throws Exception {
		if (manager == null || ds == null) {
			return; // test ignoré au départ : rien n'a été créé
		}
		try {
			for (String nom : List.copyOf(manager.actifs().keySet())) {
				manager.desinstaller(nom);
			}
			coeur.close();
		}
		finally {
			try {
				supprimerSchemaSiSur();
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
		if (idDepart < 0) {
			idDepart = jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM plugin_demandes.demande", Long.class);
		}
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

		Object d = p.appeler(demandes, "save", p.nouvelleDemande("D-IT-%06d".formatted(n1), 7L, "Imprimante en panne"));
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
		assertThat(p.appeler(relue, "getReference")).isEqualTo("D-IT-%06d".formatted(n1));
		assertThat((java.util.Optional<?>) p.appeler(demandes, "findByIdAndPartenaireSocieteId", id, 8L)).isEmpty();

		List<?> vuParLePartenaire = (List<?>) p.appeler(messages, "messagesDeLaDemandePourLePartenaire", id);
		List<?> vuParLeClient = (List<?>) p.appeler(messages, "messagesPublicsDeLaDemande", id);
		assertThat(vuParLePartenaire).hasSize(2);
		// Un message PRIVE n'est jamais renvoyé par la lecture publique, même sur une demande qui en contient.
		assertThat(vuParLeClient).hasSize(1);
		assertThat(p.appeler(vuParLeClient.get(0), "getContenu")).isEqualTo("Bonjour, c'est urgent");
		assertThat(p.appeler(vuParLeClient.get(0), "getVisibilite")).hasToString("PUBLIC");

		// Variante par client : le client voit sa demande, un autre client non.
		p.appeler(relue, "setClientSocieteId", 70L);
		p.appeler(demandes, "save", relue);
		assertThat((java.util.Optional<?>) p.appeler(demandes, "findByIdAndPartenaireSocieteIdAndClientSocieteId", id, 7L, 70L))
			.isPresent();
		assertThat((java.util.Optional<?>) p.appeler(demandes, "findByIdAndPartenaireSocieteIdAndClientSocieteId", id, 7L, 71L))
			.isEmpty();
		assertThat((java.util.Optional<?>) p.appeler(demandes, "findByIdAndPartenaireSocieteIdAndClientSocieteId", id, 8L, 70L))
			.isEmpty();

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
		Object d = p.appeler(p.depot("DemandeRepository"), "save", p.nouvelleDemande("D-IT-900001", 7L, "T"));
		p.appeler(p.depot("MessageRepository"), "save", p.nouveauMessage(d, "PUBLIC", "x"));
		Long id = (Long) p.appeler(d, "getId");

		assertThatThrownBy(() -> jdbc.update("UPDATE plugin_demandes.demande SET statut = 'BIDON' WHERE id = ?", id))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM plugin_demandes.demande WHERE id = ?", id))
			.isInstanceOf(DataIntegrityViolationException.class);
		// Référence unique.
		assertThatThrownBy(() -> p.appeler(p.depot("DemandeRepository"), "save",
				p.nouvelleDemande("D-IT-900001", 7L, "Doublon"))).isInstanceOf(DataIntegrityViolationException.class);
	}

	private void insererAvecType(String type, long n) {
		jdbc.update("INSERT INTO plugin_demandes.demande (reference, partenaire_societe_id, titre, description, type, "
				+ "canal, priorite, statut, cree_le, maj_le) VALUES (?, 7, 't', 'd', ?, 'SITE_WEB', 'NORMALE', 'NOUVELLE', "
				+ "now(), now())", "D-IT-T%05d".formatted(n), type);
	}

	@Test
	void le_type_est_un_texte_extensible_de_forme_controlee() throws Exception {
		installerOk();

		insererAvecType("ASSISTANCE", 1);
		insererAvecType("MAINTENANCE_PREVENTIVE", 2);
		insererAvecType("A".repeat(50), 3);
		int n = 10;
		for (String refuse : new String[] { "minuscule", "1X", "", "A".repeat(51) }) {
			long ref = n++;
			assertThatThrownBy(() -> insererAvecType(refuse, ref)).as("type refusé : '%s'", refuse)
				.isInstanceOf(DataIntegrityViolationException.class);
		}
		assertThat(compter("SELECT count(*) FROM plugin_demandes.demande")).isEqualTo(3);
		// Les autres colonnes à valeurs fermées gardent leur liste.
		assertThatThrownBy(() -> jdbc.update("UPDATE plugin_demandes.demande SET canal = 'FAX'"))
			.isInstanceOf(DataIntegrityViolationException.class);
		// L'entité relit un type libre.
		Plugin p = plugin();
		Long id = jdbc.queryForObject("SELECT id FROM plugin_demandes.demande WHERE type = 'MAINTENANCE_PREVENTIVE'",
				Long.class);
		Object d = ((java.util.Optional<?>) p.appeler(p.depot("DemandeRepository"), "findByIdAndPartenaireSocieteId", id,
				7L)).orElseThrow();
		assertThat(p.appeler(d, "getType")).isEqualTo("MAINTENANCE_PREVENTIVE");
	}

	@Test
	void arret_puis_reinstallation_sans_rejouer_la_migration_et_sans_perdre_les_donnees() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object d = p.appeler(p.depot("DemandeRepository"), "save", p.nouvelleDemande("D-IT-900002", 7L, "Persistante"));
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

	// ---- requêtes réelles de la liste, comptages, verrou optimiste, séquence (jamais exécutées sur une base avant)

	private Object demande(Plugin p, String reference, long partenaire, String titre, String statut, Long client,
			Long assigne) throws Exception {
		Object d = p.nouvelleDemande(reference, partenaire, titre);
		p.appeler(d, "setStatut", p.valeur("StatutDemande", statut));
		p.appeler(d, "setClientSocieteId", client);
		p.appeler(d, "setAssigneUserId", assigne);
		return p.appeler(p.depot("DemandeRepository"), "save", d);
	}

	private org.springframework.data.domain.Page<?> rechercher(Plugin p, long partenaire, Set<Object> statuts,
			long assigne, long client, String motif, int page, int taille) throws Exception {
		return (org.springframework.data.domain.Page<?>) p.appeler(p.depot("DemandeRepository"),
				"rechercherPourPartenaireSocieteId", partenaire, statuts, assigne, client, motif,
				org.springframework.data.domain.PageRequest.of(page, taille));
	}

	private List<String> titres(Plugin p, org.springframework.data.domain.Page<?> page) throws Exception {
		List<String> t = new java.util.ArrayList<>();
		for (Object d : page.getContent()) {
			t.add((String) p.appeler(d, "getTitre"));
		}
		return t;
	}

	@Test
	void la_recherche_de_liste_s_execute_sur_la_vraie_base() throws Exception {
		installerOk();
		Plugin p = plugin();
		Set<Object> tous = new java.util.HashSet<>();
		for (String st : List.of("NOUVELLE", "EN_COURS", "TERMINEE", "ANNULEE")) {
			tous.add(p.valeur("StatutDemande", st));
		}
		demande(p, "D-IT-100001", 7L, "Imprimante", "NOUVELLE", 70L, 11L);
		demande(p, "D-IT-100002", 7L, "Réseau lent", "EN_COURS", 71L, null);
		demande(p, "D-IT-100003", 7L, "Reste 100% sûr", "TERMINEE", 70L, null);
		demande(p, "D-IT-100004", 7L, "Autre_chose", "NOUVELLE", null, 12L);
		demande(p, "D-IT-100005", 7L, "Urgent!", "NOUVELLE", null, null);
		demande(p, "D-IT-100006", 7L, "Autre chose banale", "ANNULEE", 71L, null);
		demande(p, "D-IT-100007", 8L, "Imprimante étrangère", "NOUVELLE", 80L, 11L);

		// filtres neutres : tout le partenaire 7, jamais l'autre partenaire, du plus récent au plus ancien
		var neutre = rechercher(p, 7L, tous, 0L, 0L, "%", 0, 50);
		assertThat(neutre.getTotalElements()).isEqualTo(6);
		assertThat(titres(p, neutre)).containsExactly("Autre chose banale", "Urgent!", "Autre_chose", "Reste 100% sûr",
				"Réseau lent", "Imprimante");
		assertThat(titres(p, rechercher(p, 8L, tous, 0L, 0L, "%", 0, 50))).containsExactly("Imprimante étrangère");

		// filtre client, « à moi », statuts
		assertThat(titres(p, rechercher(p, 7L, tous, 0L, 70L, "%", 0, 50))).containsExactly("Reste 100% sûr",
				"Imprimante");
		assertThat(titres(p, rechercher(p, 7L, tous, 11L, 0L, "%", 0, 50))).containsExactly("Imprimante");
		assertThat(titres(p, rechercher(p, 7L, Set.of(p.valeur("StatutDemande", "NOUVELLE")), 0L, 0L, "%", 0, 50)))
			.containsExactly("Urgent!", "Autre_chose", "Imprimante");
		assertThat(titres(p, rechercher(p, 7L, Set.of(p.valeur("StatutDemande", "NOUVELLE"),
				p.valeur("StatutDemande", "EN_COURS")), 0L, 71L, "%", 0, 50))).containsExactly("Réseau lent");

		// texte : minuscules, référence ou titre ; « % », « _ » et « ! » saisis (échappés par « ! ») ne sont pas des jokers
		assertThat(titres(p, rechercher(p, 7L, tous, 0L, 0L, "%réseau%", 0, 50))).containsExactly("Réseau lent");
		assertThat(titres(p, rechercher(p, 7L, tous, 0L, 0L, "%d-it-100005%", 0, 50))).containsExactly("Urgent!");
		assertThat(titres(p, rechercher(p, 7L, tous, 0L, 0L, "%!%%", 0, 50))).containsExactly("Reste 100% sûr");
		assertThat(titres(p, rechercher(p, 7L, tous, 0L, 0L, "%!_%", 0, 50))).containsExactly("Autre_chose");
		assertThat(titres(p, rechercher(p, 7L, tous, 0L, 0L, "%!!%", 0, 50))).containsExactly("Urgent!");
		assertThat(rechercher(p, 7L, tous, 0L, 0L, "%chose%", 0, 50).getTotalElements()).isEqualTo(2);

		// pagination avec total (la requête de comptage dérivée s'exécute aussi)
		var page0 = rechercher(p, 7L, tous, 0L, 0L, "%", 0, 4);
		var page1 = rechercher(p, 7L, tous, 0L, 0L, "%", 1, 4);
		assertThat(page0.getTotalElements()).isEqualTo(6);
		assertThat(page0.getTotalPages()).isEqualTo(2);
		assertThat(titres(p, page0)).hasSize(4);
		assertThat(titres(p, page1)).containsExactly("Réseau lent", "Imprimante");
	}

	@Test
	void la_requete_des_demandes_a_traiter_du_widget_s_execute_sur_la_vraie_base() throws Exception {
		installerOk();
		Plugin p = plugin();
		Set<Object> actives = Set.of(p.valeur("StatutDemande", "NOUVELLE"), p.valeur("StatutDemande", "EN_COURS"));
		demande(p, "D-IT-140001", 7L, "Libre", "NOUVELLE", 70L, null);
		demande(p, "D-IT-140002", 7L, "A moi", "EN_COURS", null, 11L);
		demande(p, "D-IT-140003", 7L, "A un autre", "EN_COURS", null, 12L);
		demande(p, "D-IT-140004", 7L, "Terminee", "TERMINEE", null, null);
		demande(p, "D-IT-140005", 8L, "Etrangere", "NOUVELLE", null, null);
		var page = (org.springframework.data.domain.Page<?>) p.appeler(p.depot("DemandeRepository"),
				"aTraiterPourPartenaireSocieteId", 7L, actives, 11L, org.springframework.data.domain.PageRequest.of(0, 1));
		assertThat(page.getTotalElements()).isEqualTo(2);
		assertThat(titres(p, page)).containsExactly("A moi");
		var tout = (org.springframework.data.domain.Page<?>) p.appeler(p.depot("DemandeRepository"),
				"aTraiterPourPartenaireSocieteId", 7L, actives, 11L, org.springframework.data.domain.PageRequest.of(0, 5));
		assertThat(titres(p, tout)).containsExactly("A moi", "Libre");
	}

	@Test
	void les_comptages_de_messages_et_le_vidage_du_contexte_s_executent_sur_la_vraie_base() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object d = demande(p, "D-IT-110001", 7L, "Comptes", "EN_COURS", 70L, null);
		Object autre = demande(p, "D-IT-110002", 7L, "Autre", "EN_COURS", 70L, null);
		Object messages = p.depot("MessageRepository");
		for (String contenu : List.of("a", "b")) {
			p.appeler(messages, "save", p.nouveauMessage(d, "PUBLIC", contenu));
		}
		Object note = p.nouveauMessage(d, "PRIVE", "note");
		p.appeler(note, "setAuteurNom", "Système");
		p.appeler(messages, "save", note);
		p.appeler(messages, "save", p.nouveauMessage(autre, "PUBLIC", "ailleurs"));
		Long id = (Long) p.appeler(d, "getId");
		assertThat(p.appeler(messages, "compterMessagesDeLaDemande", id)).isEqualTo(3L);
		assertThat(p.appeler(messages, "compterMessagesHorsJournal", id)).isEqualTo(2L);
		p.appeler(p.depot("DemandeRepository"), "flush");
		// Entrée « journal saturé » : comptée une fois par la requête dédiée.
		assertThat(p.appeler(messages, "compterJournalSature", id)).isEqualTo(0L);
		Object fin = p.nouveauMessage(d, "PRIVE", (String) p.classe("Message").getField("JOURNAL_SATURE").get(null));
		p.appeler(fin, "setAuteurNom", "Système");
		p.appeler(messages, "save", fin);
		assertThat(p.appeler(messages, "compterJournalSature", id)).isEqualTo(1L);
		assertThat(p.appeler(messages, "compterJournalSature", p.appeler(autre, "getId"))).isEqualTo(0L);
	}

	@Test
	void la_mise_a_jour_perimee_est_refusee_par_le_verrou_optimiste() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object depot = p.depot("DemandeRepository");
		Object d = demande(p, "D-IT-120001", 7L, "Concurrence", "TERMINEE", 70L, null);
		Long id = (Long) p.appeler(d, "getId");
		// Deux lectures du même état (deux transactions : chaque appel de dépôt est la sienne).
		Object lecture1 = ((java.util.Optional<?>) p.appeler(depot, "findByIdAndPartenaireSocieteId", id, 7L)).orElseThrow();
		Object lecture2 = ((java.util.Optional<?>) p.appeler(depot, "findByIdAndPartenaireSocieteId", id, 7L)).orElseThrow();
		// Le partenaire annule...
		p.appeler(lecture1, "setStatut", p.valeur("StatutDemande", "ANNULEE"));
		p.appeler(depot, "save", lecture1);
		// ... puis la réponse du client, partie du même état périmé, tente de rouvrir la demande.
		p.appeler(lecture2, "setStatut", p.valeur("StatutDemande", "EN_COURS"));
		assertThatThrownBy(() -> p.appeler(depot, "save", lecture2))
			.isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
		assertThat(jdbc.queryForObject("SELECT statut FROM plugin_demandes.demande WHERE id = ?", String.class, id))
			.isEqualTo("ANNULEE");
		assertThat(jdbc.queryForObject("SELECT version FROM plugin_demandes.demande WHERE id = ?", Long.class, id))
			.isGreaterThan(0L);
	}

	@Test
	void un_message_concurrent_a_une_annulation_est_refuse_par_la_base_via_marquerActivite() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object depot = p.depot("DemandeRepository");
		Object d = demande(p, "D-IT-130001", 7L, "Atomicite", "EN_COURS", 70L, null);
		Long id = (Long) p.appeler(d, "getId");
		Object reponse = ((java.util.Optional<?>) p.appeler(depot, "findByIdAndPartenaireSocieteId", id, 7L)).orElseThrow();
		Object annulation = ((java.util.Optional<?>) p.appeler(depot, "findByIdAndPartenaireSocieteId", id, 7L)).orElseThrow();
		p.appeler(annulation, "setStatut", p.valeur("StatutDemande", "ANNULEE"));
		p.appeler(depot, "save", annulation);
		// La réponse (état périmé, EN_COURS) ne change que « l'activité » : la version avance quand même, donc conflit.
		p.appeler(reponse, "marquerActivite");
		assertThatThrownBy(() -> p.appeler(depot, "save", reponse))
			.isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
		assertThat(jdbc.queryForObject("SELECT statut FROM plugin_demandes.demande WHERE id = ?", String.class, id))
			.isEqualTo("ANNULEE");
	}

	@Test
	void des_creations_concurrentes_ont_des_references_distinctes_par_la_vraie_sequence() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object references = p.depot("ReferenceDemande");
		java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
		try {
			List<java.util.concurrent.Future<String>> taches = new java.util.ArrayList<>();
			java.util.concurrent.CountDownLatch depart = new java.util.concurrent.CountDownLatch(1);
			for (int i = 0; i < 40; i++) {
				taches.add(pool.submit(() -> {
					depart.await();
					return (String) p.appeler(references, "suivante");
				}));
			}
			depart.countDown();
			Set<String> vues = new java.util.HashSet<>();
			for (java.util.concurrent.Future<String> f : taches) {
				String ref = f.get(30, java.util.concurrent.TimeUnit.SECONDS);
				assertThat(ref).matches("D-\\d{4}-\\d{6}");
				assertThat(vues.add(ref)).as("référence en double " + ref).isTrue();
			}
			assertThat(vues).hasSize(40);
			// Les enregistrer toutes passe la contrainte d'unicité (les références du test portent le préfixe D-IT-).
			int n = 0;
			for (String ref : vues) {
				demande(p, "D-IT-%06d".formatted(200000 + n++), 7L, "Concurrente " + ref, "NOUVELLE", null, null);
			}
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void le_registre_du_coeur_reconnait_le_plugin_comme_fournisseur_de_DemandesContrat() throws Exception {
		com.logicielpourtous.site.sdk.DemandesContrat proxy = registre
			.obtenir(com.logicielpourtous.site.sdk.DemandesContrat.class);
		// Avant l'installation : aucun fournisseur
		assertThatThrownBy(() -> proxy.compterEnCours(9L))
			.isInstanceOf(com.logicielpourtous.site.sdk.ContratIndisponibleException.class);

		installerOk();

		// Un seul bean du type du contrat dans le contexte du plugin (celui que le registre repere par getBeansOfType)
		assertThat(plugin().ctx.getBeansOfType(com.logicielpourtous.site.sdk.DemandesContrat.class)).hasSize(1);
		// Le proxy repond maintenant : le fournisseur est atteint (la doublure d'identite n'a pas d'identite : refus de
		// securite sans detail, jamais « contrat indisponible »)
		assertThatThrownBy(() -> proxy.compterEnCours(9L)).isInstanceOf(SecurityException.class)
			.isNotInstanceOf(com.logicielpourtous.site.sdk.ContratIndisponibleException.class);
		assertThatThrownBy(() -> proxy.demandesDuClient(9L, 1000)).isInstanceOf(SecurityException.class);
		assertThatThrownBy(() -> proxy.creerDemande(new com.logicielpourtous.site.sdk.DemandesContrat.CreationDemande(9L,
				"DEVIS", "t", "d", "COURRIEL"))).isInstanceOf(SecurityException.class);
		assertThat(compter("SELECT count(*) FROM plugin_demandes.demande")).isZero();

		// Apres l'arret du plugin : de nouveau indisponible
		assertThat(manager.desinstaller("demandes")).isTrue();
		assertThatThrownBy(() -> proxy.compterEnCours(9L))
			.isInstanceOf(com.logicielpourtous.site.sdk.ContratIndisponibleException.class);
	}

	// ---- formulaire web public : passerelle /pub du cœur (protection réelle) + vrai jar + vraie base

	private org.springframework.test.web.servlet.MockMvc passerelle() {
		return org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(coeur).build();
	}

	private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder envoiPublic(String jeton) {
		var r = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/pub/demandes/envoyer")
			.param("site_web", "")
			.param("nom", "Visiteur")
			.param("courriel", "visiteur@example.org")
			.param("telephone", "")
			.param("type", "DEVIS")
			.param("titre", "Un devis")
			.param("message", "Bonjour, un devis svp.");
		return jeton == null ? r : r.param("_jeton", jeton);
	}

	/**
	 * Les demandes de ces tests portent des références réelles : on retire UNIQUEMENT celles créées depuis l'installation
	 * (identifiant au-delà de {@code idDepart}, messages d'abord) pour garder le schéma jetable, sans jamais le vider.
	 */
	private void viderLesDemandes() {
		if (idDepart < 0) {
			return; // rien n'a été installé : rien n'a été créé
		}
		jdbc.update("DELETE FROM plugin_demandes.message WHERE demande_id > ?", idDepart);
		jdbc.update("DELETE FROM plugin_demandes.demande WHERE id > ?", idDepart);
	}

	@Test
	void le_formulaire_public_est_servi_par_la_passerelle_et_cree_une_demande_au_nom_du_partenaire_principal()
			throws Exception {
		installerOk();
		PluginGeneration gen = manager.actifs().get("demandes");
		ProtectionWidgetPublic protection = coeur.getBean(ProtectionWidgetPublic.class);
		var mvc = passerelle();
		try {
			// Affichage anonyme : la passerelle le sert et le cœur fournit un jeton au modèle.
			String vue = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.get("/pub/demandes/formulaire").requestAttr(RoutagePlugins.ATTRIBUT_GENERATION, gen))
				.andReturn().getResponse().getContentAsString();
			assertThat(vue).startsWith("plugins/demandes/formulaire|null|").doesNotContain("|null|null");

			// Envoi valide AVEC le jeton émis : demande créée au nom du partenaire principal, sans client.
			PARTENAIRE_PRINCIPAL.set(java.util.Optional.of(4242L));
			String merci = mvc.perform(envoiPublic(protection.emettre("demandes", "formulaire"))
				.requestAttr(RoutagePlugins.ATTRIBUT_GENERATION, gen)).andReturn().getResponse().getContentAsString();
			assertThat(merci).startsWith("plugins/demandes/formulaire-merci|D-");
			assertThat(compter("SELECT count(*) FROM plugin_demandes.demande")).isEqualTo(1);
			var ligne = jdbc.queryForMap("SELECT * FROM plugin_demandes.demande");
			assertThat(ligne.get("partenaire_societe_id")).isEqualTo(4242L);
			assertThat(ligne.get("client_societe_id")).isNull();
			assertThat(ligne.get("cree_par_user_id")).isNull();
			assertThat(ligne.get("canal")).isEqualTo("SITE_WEB");
			assertThat(ligne.get("statut")).isEqualTo("NOUVELLE");
			assertThat(ligne.get("demandeur_email")).isEqualTo("visiteur@example.org");
			assertThat(merci).contains((String) ligne.get("reference"));
		}
		finally {
			viderLesDemandes();
		}
	}

	@Test
	void un_envoi_public_sans_jeton_ou_avec_le_champ_piege_est_refuse_par_le_coeur_sans_rien_creer() throws Exception {
		installerOk();
		PluginGeneration gen = manager.actifs().get("demandes");
		ProtectionWidgetPublic protection = coeur.getBean(ProtectionWidgetPublic.class);
		PARTENAIRE_PRINCIPAL.set(java.util.Optional.of(4242L));
		var mvc = passerelle();
		try {
			var sansJeton = mvc.perform(envoiPublic(null).requestAttr(RoutagePlugins.ATTRIBUT_GENERATION, gen))
				.andReturn().getResponse();
			assertThat(sansJeton.getHeader("X-Widget-Refus")).isNotNull();
			assertThat(sansJeton.getContentAsString()).doesNotContain("formulaire-merci");
			var jetonInvente = mvc.perform(envoiPublic("pas-un-jeton").requestAttr(RoutagePlugins.ATTRIBUT_GENERATION, gen))
				.andReturn().getResponse();
			assertThat(jetonInvente.getHeader("X-Widget-Refus")).isNotNull();
			// Champ piège rempli : 200 vide, aucun indice pour le robot.
			var robot = mvc.perform(envoiPublic(protection.emettre("demandes", "formulaire")).param("site_web", "http://spam")
				.requestAttr(RoutagePlugins.ATTRIBUT_GENERATION, gen)).andReturn().getResponse();
			assertThat(robot.getStatus()).isEqualTo(200);
			assertThat(robot.getContentAsString()).isEmpty();
			assertThat(compter("SELECT count(*) FROM plugin_demandes.demande")).isZero();
		}
		finally {
			viderLesDemandes();
		}
	}

	@Test
	void sans_partenaire_principal_le_formulaire_public_repond_indisponible_sans_rien_creer() throws Exception {
		installerOk();
		PluginGeneration gen = manager.actifs().get("demandes");
		ProtectionWidgetPublic protection = coeur.getBean(ProtectionWidgetPublic.class);
		PARTENAIRE_PRINCIPAL.set(java.util.Optional.empty());
		try {
			var reponse = passerelle().perform(envoiPublic(protection.emettre("demandes", "formulaire"))
				.requestAttr(RoutagePlugins.ATTRIBUT_GENERATION, gen)).andReturn().getResponse();
			assertThat(reponse.getStatus()).isEqualTo(200);
			assertThat(reponse.getContentAsString()).startsWith("plugins/demandes/formulaire-indisponible|");
			assertThat(compter("SELECT count(*) FROM plugin_demandes.demande")).isZero();
		}
		finally {
			viderLesDemandes();
		}
	}

	// ---- scénario complet de bout en bout (vrai jar, vraie base, doublures d'identité et d'annuaire du cœur)

	private static final long P = 1001L, P2 = 1002L, C = 2001L, C2 = 2002L, C3 = 2003L;

	private static final long U_P = 11L, U_P2 = 12L, U_C = 21L, U_C2 = 22L, U_C3 = 23L;

	private static void en(long user, long societe, String... droits) {
		IDENTITE.set(new com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante(user, Set.of(), societe, null, null));
		DROITS.put(user + "/" + societe, Set.of(droits));
	}

	private static void aucuneIdentite() {
		IDENTITE.set(null);
	}

	private Object record(Plugin p, String nom, Object... args) throws Exception {
		for (var c : p.classe("DemandeService$" + nom).getDeclaredConstructors()) {
			if (c.getParameterCount() == args.length) {
				return c.newInstance(args);
			}
		}
		throw new NoSuchMethodException(nom);
	}

	private static List<String> contenus(Plugin p, Object detail) throws Exception {
		List<String> r = new java.util.ArrayList<>();
		for (Object m : (List<?>) p.appeler(detail, "messages")) {
			r.add((String) p.appeler(m, "contenu"));
		}
		return r;
	}

	/** Le refus « introuvable » (même classe, même message) pour un identifiant inconnu comme pour celui d'un autre. */
	private static void assertIntrouvable(Plugin p, java.util.concurrent.Callable<?> appel, Throwable temoin) {
		assertThatThrownBy(appel::call).satisfies(e -> {
			assertThat(e.getClass().getSimpleName()).isEqualTo("Introuvable");
			assertThat(e.getClass()).isEqualTo(temoin.getClass());
			assertThat(e.getMessage()).isEqualTo(temoin.getMessage());
		});
	}

	@Test
	void scenario_complet_partenaire_client_formulaire_web_et_contrat_sur_le_vrai_jar() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object service = p.depot("DemandeService");
		var contrat = registre.obtenir(com.logicielpourtous.site.sdk.DemandesContrat.class);
		PARTENAIRE_DU_CLIENT.put(C, P);
		PARTENAIRE_DU_CLIENT.put(C3, P); // autre client du MÊME partenaire
		PARTENAIRE_DU_CLIENT.put(C2, P2); // client d'un AUTRE partenaire
		try {
			// 1. Le partenaire P crée une demande téléphonique pour son client C.
			en(U_P, P, "demandes.lire", "demandes.creer", "demandes.traiter");
			Object creee = p.appeler(service, "creerParPartenaire",
					record(p, "CreationPartenaire", C, "Mme Martin", null, "01 02 03 04 05", "ASSISTANCE",
							"Imprimante bloquée", "Elle ne répond plus depuis ce matin.", p.valeur("CanalDemande", "TELEPHONE"),
							null));
			Long id = (Long) p.appeler(creee, "id");
			String reference = (String) p.appeler(creee, "reference");
			var ligne = jdbc.queryForMap("SELECT * FROM plugin_demandes.demande WHERE id = ?", id);
			assertThat(ligne.get("partenaire_societe_id")).isEqualTo(P);
			assertThat(ligne.get("client_societe_id")).isEqualTo(C);
			assertThat(ligne.get("canal")).isEqualTo("TELEPHONE");
			assertThat(ligne.get("statut")).isEqualTo("NOUVELLE");
			assertThat(ligne.get("cree_par_user_id")).isEqualTo(U_P);

			// 2. Message public puis note privée.
			p.appeler(service, "ajouterMessagePartenaire", id, p.valeur("VisibiliteMessage", "PUBLIC"), "Nous passons demain.");
			p.appeler(service, "ajouterMessagePartenaire", id, p.valeur("VisibiliteMessage", "PRIVE"), "Note interne : pièce en stock.");
			Object vuP = p.appeler(service, "detailPartenaire", id);
			assertThat(contenus(p, vuP)).contains("Nous passons demain.", "Note interne : pièce en stock.");

			// 3. Le client de C ne voit que le public ; il répond.
			en(U_C, C, "demandes.client");
			Object vuC = p.appeler(service, "detailClient", id);
			assertThat(contenus(p, vuC)).containsExactly("Nous passons demain.");
			assertThat(contenus(p, vuC)).noneMatch(c -> c.contains("interne"));
			p.appeler(service, "ajouterMessageClient", id, "Merci, je serai là.");
			assertThat(contenus(p, p.appeler(service, "detailClient", id))).containsExactly("Nous passons demain.",
					"Merci, je serai là.");
			Object liste = p.appeler(service, "listerPourClient", 0, 20);
			assertThat((List<?>) p.appeler(liste, "elements")).hasSize(1);

			// 4. Le partenaire termine ; la réponse du client la rouvre (EN_COURS).
			en(U_P, P, "demandes.lire", "demandes.creer", "demandes.traiter");
			p.appeler(service, "changerStatut", id, p.valeur("StatutDemande", "TERMINEE"));
			assertThat(jdbc.queryForObject("SELECT statut FROM plugin_demandes.demande WHERE id = ?", String.class, id))
				.isEqualTo("TERMINEE");
			en(U_C, C, "demandes.client");
			p.appeler(service, "ajouterMessageClient", id, "Finalement, ça recommence.");
			assertThat(jdbc.queryForObject("SELECT statut FROM plugin_demandes.demande WHERE id = ?", String.class, id))
				.isEqualTo("EN_COURS");

			// 5. Aucune fuite : un autre partenaire, un autre client du même partenaire, un client d'un autre partenaire.
			Throwable temoin = null;
			en(U_P2, P2, "demandes.lire", "demandes.creer", "demandes.traiter");
			try {
				p.appeler(service, "detailPartenaire", 987654321L);
			}
			catch (Exception e) {
				temoin = e;
			}
			assertThat(temoin).isNotNull();
			assertIntrouvable(p, () -> p.appeler(service, "detailPartenaire", id), temoin);
			assertIntrouvable(p, () -> p.appeler(service, "changerStatut", id, p.valeur("StatutDemande", "ANNULEE")), temoin);
			assertIntrouvable(p, () -> p.appeler(service, "ajouterMessagePartenaire", id,
					p.valeur("VisibiliteMessage", "PRIVE"), "intrus"), temoin);
			Object listeP2 = p.appeler(service, "lister", p.classe("DemandeService$FiltreListe").getMethod("tout").invoke(null));
			assertThat((List<?>) p.appeler(listeP2, "elements")).isEmpty();
			en(U_C3, C3, "demandes.client");
			assertIntrouvable(p, () -> p.appeler(service, "detailClient", id), temoin);
			assertThat((List<?>) p.appeler(p.appeler(service, "listerPourClient", 0, 20), "elements")).isEmpty();
			en(U_C2, C2, "demandes.client");
			assertIntrouvable(p, () -> p.appeler(service, "detailClient", id), temoin);
			assertIntrouvable(p, () -> p.appeler(service, "ajouterMessageClient", id, "intrus"), temoin);
			assertThat(compter("SELECT count(*) FROM plugin_demandes.message WHERE contenu LIKE '%intrus%'")).isZero();
			assertThat(jdbc.queryForObject("SELECT statut FROM plugin_demandes.demande WHERE id = ?", String.class, id))
				.isEqualTo("EN_COURS");

			// 6. Formulaire web : jeton, puis envoi valide => demande au partenaire principal, sans client.
			aucuneIdentite();
			PluginGeneration gen = manager.actifs().get("demandes");
			ProtectionWidgetPublic protection = coeur.getBean(ProtectionWidgetPublic.class);
			var mvc = passerelle();
			PARTENAIRE_PRINCIPAL.set(java.util.Optional.of(P));
			String formulaire = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.get("/pub/demandes/formulaire").requestAttr(RoutagePlugins.ATTRIBUT_GENERATION, gen))
				.andReturn().getResponse().getContentAsString();
			assertThat(formulaire).startsWith("plugins/demandes/formulaire|null|").doesNotContain("|null|null");
			String jeton = formulaire.split("\\|")[2];
			String merci = mvc.perform(envoiPublic(jeton).requestAttr(RoutagePlugins.ATTRIBUT_GENERATION, gen))
				.andReturn().getResponse().getContentAsString();
			assertThat(merci).startsWith("plugins/demandes/formulaire-merci|D-");
			var web = jdbc.queryForMap("SELECT * FROM plugin_demandes.demande WHERE canal = 'SITE_WEB'");
			assertThat(web.get("partenaire_societe_id")).isEqualTo(P);
			assertThat(web.get("client_societe_id")).isNull();
			assertThat(web.get("statut")).isEqualTo("NOUVELLE");
			assertThat(merci).contains((String) web.get("reference"));
			assertThat(compter("SELECT count(*) FROM plugin_demandes.demande WHERE canal = 'SITE_WEB'")).isEqualTo(1);
			// Le partenaire principal la voit (sans client) ; le client C ne la voit pas ; P2 non plus.
			en(U_P, P, "demandes.lire", "demandes.creer", "demandes.traiter");
			assertThat((Long) p.appeler(service, "compterEnCoursPartenaire")).isEqualTo(2L);
			en(U_C, C, "demandes.client");
			assertThat((List<?>) p.appeler(p.appeler(service, "listerPourClient", 0, 20), "elements")).hasSize(1);

			// 7. Contrat DemandesContrat (identité de la requête) : répond pour un client de P, refuse pour les autres.
			en(U_P, P, "demandes.lire", "demandes.creer", "demandes.traiter");
			var resumes = contrat.demandesDuClient(C, 10);
			assertThat(resumes).hasSize(1);
			assertThat(resumes.get(0).reference()).isEqualTo(reference);
			assertThat(resumes.get(0).statut()).isEqualTo("EN_COURS");
			assertThat(contrat.compterEnCours(C)).isEqualTo(1);
			assertThat(contrat.demande(id).reference()).isEqualTo(reference);
			en(U_P2, P2, "demandes.lire", "demandes.creer", "demandes.traiter");
			assertThatThrownBy(() -> contrat.demande(id)).isInstanceOf(SecurityException.class);
			en(U_P, P, "demandes.lire", "demandes.creer", "demandes.traiter");
			assertThatThrownBy(() -> contrat.demandesDuClient(C2, 10)).isInstanceOf(SecurityException.class);
			assertThatThrownBy(() -> contrat.compterEnCours(C2)).isInstanceOf(SecurityException.class);
			assertThatThrownBy(() -> contrat.creerDemande(new com.logicielpourtous.site.sdk.DemandesContrat.CreationDemande(
					C2, "DEVIS", "t", "d", "COURRIEL"))).isInstanceOf(SecurityException.class);
			var viaContrat = contrat.creerDemande(new com.logicielpourtous.site.sdk.DemandesContrat.CreationDemande(C,
					"DEVIS", "Devis pour un poste", "Un poste de plus.", "COURRIEL"));
			assertThat(jdbc.queryForObject("SELECT canal FROM plugin_demandes.demande WHERE id = ?", String.class,
					viaContrat.id())).isEqualTo("COURRIEL");
			assertThat(compter("SELECT count(*) FROM plugin_demandes.message WHERE demande_id = ? AND contenu LIKE '%via contrat%'",
					viaContrat.id())).isEqualTo(1);
			// Un utilisateur client n'a pas le droit partenaire : le contrat le refuse sans détail.
			en(U_C, C, "demandes.client");
			assertThatThrownBy(() -> contrat.demandesDuClient(C, 10)).isInstanceOf(SecurityException.class);
			aucuneIdentite();
			assertThatThrownBy(() -> contrat.demandesDuClient(C, 0)).isInstanceOf(SecurityException.class);

			// 8. Arrêt puis réinstallation : données intactes, migration non rejouée.
			int avant = compter("SELECT count(*) FROM plugin_demandes.demande");
			int messagesAvant = compter("SELECT count(*) FROM plugin_demandes.message");
			assertThat(manager.desinstaller("demandes")).isTrue();
			assertThatThrownBy(() -> contrat.compterEnCours(C))
				.isInstanceOf(com.logicielpourtous.site.sdk.ContratIndisponibleException.class);
			installerOk();
			assertThat(compter("SELECT count(*) FROM plugin_demandes.flyway_schema_history_demandes WHERE success AND type = 'SQL'"))
				.isEqualTo(1);
			assertThat(compter("SELECT count(*) FROM plugin_demandes.demande")).isEqualTo(avant);
			assertThat(compter("SELECT count(*) FROM plugin_demandes.message")).isEqualTo(messagesAvant);
			Plugin p2 = plugin();
			en(U_P, P, "demandes.lire", "demandes.creer", "demandes.traiter");
			assertThat(contenus(p2, p2.appeler(p2.depot("DemandeService"), "detailPartenaire", id)))
				.contains("Nous passons demain.", "Finalement, ça recommence.");
			assertThat(contrat.compterEnCours(C)).isEqualTo(2);
		}
		finally {
			viderLesDemandes();
		}
	}

	/**
	 * Les transactions du plugin et celles du cœur (deux gestionnaires JPA sur le même DataSource) s'imbriquent dans les
	 * deux sens : le plugin appelle un contrat du cœur depuis sa propre transaction (annuaire, partenaire principal), et
	 * le cœur appelle le contrat du plugin depuis une transaction du cœur.
	 */
	@Test
	void les_transactions_du_plugin_et_du_coeur_s_imbriquent_dans_les_deux_sens() throws Exception {
		installerOk();
		Plugin p = plugin();
		Object service = p.depot("DemandeService");
		var contrat = registre.obtenir(com.logicielpourtous.site.sdk.DemandesContrat.class);
		var tmCoeur = coeur.getBean(org.springframework.transaction.PlatformTransactionManager.class);
		var coeurTx = new org.springframework.transaction.support.TransactionTemplate(tmCoeur);
		PARTENAIRE_DU_CLIENT.put(C, P);
		PARTENAIRE_PRINCIPAL.set(java.util.Optional.of(P));
		try {
			en(U_P, P, "demandes.lire", "demandes.creer", "demandes.traiter");
			// Plugin -> cœur : annuaire.autorise et annuaire.fiche depuis la transaction du plugin.
			Object creee = p.appeler(service, "creerParPartenaire",
					record(p, "CreationPartenaire", C, "Mme Martin", null, "01 02 03 04 05", "ASSISTANCE", "Imprimante",
							"Elle ne répond plus.", p.valeur("CanalDemande", "TELEPHONE"), null));
			assertThat(creee).isNotNull();
			assertThat((Long) p.appeler(service, "compterEnCoursPartenaire")).isEqualTo(1L);
			// Plugin -> cœur : second contrat, PartenairePrincipalContrat, depuis la transaction du plugin (envoi public).
			PluginGeneration gen = manager.actifs().get("demandes");
			aucuneIdentite();
			String merci = passerelle()
				.perform(envoiPublic(coeur.getBean(ProtectionWidgetPublic.class).emettre("demandes", "formulaire"))
					.requestAttr(RoutagePlugins.ATTRIBUT_GENERATION, gen))
				.andReturn().getResponse().getContentAsString();
			assertThat(merci).startsWith("plugins/demandes/formulaire-merci|D-");
			// Cœur -> plugin : le contrat du plugin appelé depuis une transaction du cœur (lecture puis écriture).
			en(U_P, P, "demandes.lire", "demandes.creer", "demandes.traiter");
			Integer enCours = coeurTx.execute(s -> contrat.compterEnCours(C));
			assertThat(enCours).isEqualTo(1);
			var viaContrat = coeurTx.execute(s -> contrat.creerDemande(
					new com.logicielpourtous.site.sdk.DemandesContrat.CreationDemande(C, "DEVIS", "Un devis", "Un poste.",
							"COURRIEL")));
			assertThat(jdbc.queryForObject("SELECT canal FROM plugin_demandes.demande WHERE id = ?", String.class,
					viaContrat.id())).isEqualTo("COURRIEL");
		}
		finally {
			viderLesDemandes();
		}
	}

	@Test
	void cinq_reinstallations_aucune_fuite_de_chargeur() throws Exception {
		installerOk();
		for (int i = 0; i < 5; i++) {
			Plugin p = plugin();
			Object d = p.appeler(p.depot("DemandeRepository"), "save",
					p.nouvelleDemande("D-IT-91%04d".formatted(i), 7L, "Fuite " + i));
			p.appeler(p.depot("MessageRepository"), "save", p.nouveauMessage(d, "PUBLIC", "m" + i));
			installerOk(); // même version : remplace la génération
		}
		Plugin dernier = plugin();
		dernier.appeler(dernier.depot("DemandeRepository"), "countByPartenaireSocieteIdAndStatutIn", 7L,
				Set.of(dernier.valeur("StatutDemande", "NOUVELLE")));

		RapportFuites rapport = manager.rapportFuites(true);

		assertThat(rapport.retires()).isEqualTo(5);
		assertThat(rapport.toujoursVivants()).as("générations encore vivantes : %s", rapport.etiquettesVivantes())
			.isZero();
	}

}
