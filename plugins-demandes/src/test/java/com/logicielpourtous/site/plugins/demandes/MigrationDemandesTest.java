package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Lecture statique de la migration V1 : schéma, contraintes et interdits (règle R14, aucune clé vers le cœur). */
class MigrationDemandesTest {

	private static final String SQL = lire();

	private static String lire() {
		try (InputStream in = MigrationDemandesTest.class
			.getResourceAsStream("/db/plugin/demandes/V1__demandes.sql")) {
			if (in == null) {
				throw new IllegalStateException("V1__demandes.sql absent du classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/** SQL sans commentaires de ligne, en minuscules, espaces normalisés. */
	private static String nu() {
		return SQL.replaceAll("--[^\n]*", "").toLowerCase().replaceAll("\\s+", " ");
	}

	/** Corps (entre parenthèses) de la création de table donnée. */
	private static String table(String nom) {
		Matcher m = Pattern.compile("create table plugin_demandes\\." + nom + " \\((.*?)\\);").matcher(nu());
		assertThat(m.find()).as("CREATE TABLE plugin_demandes." + nom).isTrue();
		return m.group(1);
	}

	@Test
	void lesDeuxTablesDansLeSchemaDuPlugin() {
		assertThat(nu()).contains("create table plugin_demandes.demande (").contains("create table plugin_demandes.message (");
		// Aucune table créée hors du schéma du plugin.
		Matcher m = Pattern.compile("create table (?!plugin_demandes\\.)").matcher(nu());
		assertThat(m.find()).isFalse();
	}

	@Test
	void colonnesEtLongueursDeDemande() {
		String d = table("demande");
		assertThat(d).contains("reference varchar(20) not null unique");
		assertThat(d).contains("partenaire_societe_id bigint not null");
		assertThat(d).contains("client_societe_id bigint,");
		assertThat(d).contains("demandeur_nom varchar(200)");
		assertThat(d).contains("demandeur_email varchar(254)");
		assertThat(d).contains("demandeur_telephone varchar(40)");
		assertThat(d).contains("titre varchar(200) not null");
		assertThat(d).contains("description varchar(10000) not null");
		assertThat(d).contains("type varchar(50) not null");
		for (String c : new String[] { "canal", "priorite", "statut" }) {
			assertThat(d).as(c).containsPattern(c + " varchar\\(\\d+\\) not null");
		}
		assertThat(d).contains("cree_par_user_id bigint,");
		assertThat(d).contains("assigne_user_id bigint,");
		assertThat(d).contains("cree_le timestamptz not null");
		assertThat(d).contains("maj_le timestamptz not null");
		// verrou optimiste : une mise à jour concurrente périmée échoue au lieu d'écraser
		assertThat(d).contains("version bigint not null default 0");
	}

	@Test
	void colonnesEtLongueursDeMessage() {
		String m = table("message");
		assertThat(m).contains("demande_id bigint not null");
		assertThat(m).containsPattern("visibilite varchar\\(\\d+\\) not null");
		assertThat(m).contains("auteur_user_id bigint,");
		assertThat(m).contains("auteur_nom varchar(200)");
		assertThat(m).contains("contenu varchar(5000) not null");
		assertThat(m).contains("cree_le timestamptz not null");
	}

	@Test
	void contraintesCheckSurLesValeurs() {
		// type : forme souple (extensible, validé par le service), pas de liste fermée.
		assertThat(SQL).contains("type ~ '^[A-Z][A-Z0-9_]{0,49}$'");
		assertThat(SQL).doesNotContain("type IN (");
		assertThat(SQL).contains("canal IN ('TELEPHONE', 'SITE_WEB', 'ESPACE_CLIENT', 'COURRIEL')");
		assertThat(SQL).contains("statut IN ('NOUVELLE', 'EN_COURS', 'TERMINEE', 'ANNULEE')");
		assertThat(SQL).contains("priorite IN ('BASSE', 'NORMALE', 'HAUTE', 'URGENTE')");
		assertThat(SQL).contains("visibilite IN ('PUBLIC', 'PRIVE')");
	}

	@Test
	void sequenceDeReference() {
		assertThat(nu()).contains("create sequence plugin_demandes.demande_reference_seq");
	}

	@Test
	void lesIndexDemandes() {
		String s = nu();
		assertThat(s).contains("create index demande_partenaire_statut_idx on plugin_demandes.demande (partenaire_societe_id, statut)");
		assertThat(s).contains("create index demande_client_idx on plugin_demandes.demande (client_societe_id)");
		assertThat(s).contains("create index demande_assigne_idx on plugin_demandes.demande (assigne_user_id)");
		assertThat(s).contains("create index message_demande_idx on plugin_demandes.message (demande_id)");
	}

	@Test
	void aucuneCleVersLeCoeurEtPasDeCascade() {
		String s = nu();
		// Seule référence permise : message -> demande, dans le schéma du plugin.
		Matcher m = Pattern.compile("references ([a-z_.]+)").matcher(s);
		int n = 0;
		while (m.find()) {
			n++;
			assertThat(m.group(1)).isEqualTo("plugin_demandes.demande");
		}
		assertThat(n).isEqualTo(1);
		assertThat(s).doesNotContain("on delete").doesNotContain("cascade");
	}

	@Test
	void aucuneInstructionDestructiveNiNonTransactionnelle() {
		String s = nu();
		assertThat(s).doesNotContainPattern("\\bdelete\\b").doesNotContainPattern("\\bdrop\\b")
			.doesNotContainPattern("\\btruncate\\b").doesNotContain("concurrently").doesNotContainPattern("\\bvacuum\\b");
	}

}
