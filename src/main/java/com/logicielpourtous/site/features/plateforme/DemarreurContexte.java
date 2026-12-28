package com.logicielpourtous.site.features.plateforme;

import com.logicielpourtous.site.sdk.ManifestePlugin;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.stereotype.Component;

/**
 * Migre le schéma d'un plugin (Flyway, historique propre) et démarre son contexte Spring enfant (EMF dédiée, non
 * multi-tenant, {@code validate}).
 */
@Component
@ConditionalOnProperty(name = "app.plateforme.actif", havingValue = "true")
public class DemarreurContexte {

	private final DataSource dataSource;

	private final ApplicationContext coeur;

	public DemarreurContexte(DataSource dataSource, ApplicationContext coeur) {
		this.dataSource = dataSource;
		this.coeur = coeur;
	}

	/**
	 * Applique les migrations du plugin dans son schéma {@code plugin_<nom>}. Les migrations en attente forment une
	 * seule transaction : si l'une échoue, PostgreSQL (DDL transactionnel) les annule toutes et l'exception de Flyway
	 * est propagée.
	 * <p>
	 * Conséquence de {@code group(true)} pour les auteurs de plugins : une instruction qui ne peut pas tourner dans une
	 * transaction ({@code CREATE INDEX CONCURRENTLY}, {@code DROP INDEX CONCURRENTLY}, {@code REINDEX ... CONCURRENTLY},
	 * {@code VACUUM}...) ne doit jamais être mélangée à des migrations transactionnelles dans un même lot en attente :
	 * Flyway refuse alors le lot (« both transactional and non-transactional migrations ») et la mise à jour est
	 * annulée (ANNULE, ancienne version relancée). Une telle migration doit être livrée seule, dans une version à elle,
	 * et seule dans son fichier.
	 */
	public ResultatMigration migrer(PluginGeneration gen, ManifestePlugin m) {
		Flyway flyway = Flyway.configure(gen.loader)
			.dataSource(dataSource)
			.schemas("plugin_" + m.nom())
			.createSchemas(true)
			.table("flyway_schema_history_" + m.nom())
			.locations("classpath:db/plugin/" + m.nom())
			// Toutes les migrations en attente dans UNE transaction : une mise à jour qui en apporte plusieurs est
			// appliquée en entier ou pas du tout (sinon les premières resteraient appliquées après un retour arrière).
			.group(true)
			.load();
		MigrateResult resultat = flyway.migrate();
		return new ResultatMigration(resultat.migrationsExecuted, resultat.targetSchemaVersion);
	}

	/**
	 * Gestionnaire de transactions JPA d'un plugin. Il ne lie pas de connexion JDBC au DataSource : le cœur a son propre
	 * gestionnaire JPA sur le même DataSource, et deux gestionnaires JPA qui se lient chacun la connexion refusent de
	 * s'imbriquer (« Pre-bound JDBC Connection found »), que le plugin appelle un contrat du cœur depuis une de ses
	 * transactions ou l'inverse. Sans cette liaison, chaque gestionnaire ne pilote que sa propre transaction JPA
	 * (connexion propre à son EntityManager) : une transaction de plugin ne partage donc pas celle du cœur. Un plugin ne
	 * doit pas attendre d'un accès JDBC direct (hors JPA) qu'il rejoigne sa transaction JPA.
	 */
	private static final class GestionnairePlugin extends JpaTransactionManager {

		@Override
		public DataSource getDataSource() {
			return null;
		}

	}

	/** Démarre le contexte enfant du plugin ; le chargeur de la génération est le chargeur de contexte pendant le refresh. */
	public ConfigurableApplicationContext demarrer(PluginGeneration gen, ManifestePlugin m) {
		AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
		ctx.setId("plugin-" + gen.etiquette());
		ctx.setParent(coeur);
		ctx.setClassLoader(gen.loader);
		ctx.registerBean("entityManagerFactory", LocalContainerEntityManagerFactoryBean.class, () -> {
			LocalContainerEntityManagerFactoryBean emf = new LocalContainerEntityManagerFactoryBean();
			emf.setDataSource(dataSource);
			emf.setPersistenceUnitName("plugin-" + gen.etiquette());
			emf.setPackagesToScan(m.paquet());
			emf.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
			emf.setJpaPropertyMap(Map.of("hibernate.default_schema", "plugin_" + m.nom(), "hibernate.hbm2ddl.auto",
					"validate"));
			return emf;
		});
		ctx.registerBean("transactionManager", JpaTransactionManager.class, () -> new GestionnairePlugin());
		Thread courant = Thread.currentThread();
		ClassLoader precedent = courant.getContextClassLoader();
		courant.setContextClassLoader(gen.loader);
		try {
			ctx.register(gen.loader.loadClass(m.configuration()));
			ctx.refresh();
		}
		catch (ClassNotFoundException e) {
			ctx.close();
			throw new IllegalStateException("Classe de configuration introuvable : " + m.configuration(), e);
		}
		catch (RuntimeException e) {
			ctx.close();
			throw e;
		}
		finally {
			courant.setContextClassLoader(precedent);
		}
		gen.contexte = ctx;
		return ctx;
	}

}
