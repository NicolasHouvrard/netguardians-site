package com.logicielpourtous.site.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Migration V24 (reduction au socle, vague 4) : les tables, colonnes et modeles de courriel des modules retires
 * disparaissent, celles du socle restent intactes, le script est rejouable et ne touche aucune cle etrangere entre
 * tables conservees, et le callback beforeEachMigrate ne recree plus rien de ce qui est supprime. Toutes les
 * modifications faites par les tests (DDL compris) sont annulees avec la transaction.
 */
@SpringBootTest
@Transactional
class MigrationV24Test {

    /** Les 75 tables sans entite supprimees par la V24. */
    static final List<String> TABLES_SUPPRIMEES = List.of(
            // Vague 0
            "admin_modules", "intra_widgets", "intra_dashboards", "dashboard_module_links", "dashboard_widget_layouts",
            "user_dashboard_configs", "pages", "category", "team_request_types",
            // Vague 1
            "blog_posts", "booking_configs", "booking_config_open_days", "mail_campaigns", "social_network_configs",
            "social_posts", "social_post_targets", "stock_items", "stock_movements", "chat_conversations",
            "chat_messages", "client_integrations",
            // Vague 2
            "crm_opportunities", "prospect_activities", "commercial_objectives", "quotes", "quote_lines",
            "ticket_routing_rules",
            // Vague 3
            "requests", "comments", "time_entries", "ticket_attachments", "mail_messages", "subscriptions",
            "subscription_plans", "subscription_categories", "ninja_one_config", "interventions",
            "intervention_applications", "intervention_images", "appointments", "partner_esns", "accounting_accounts",
            "accounting_batches", "accounting_entries", "accounting_entry_lines", "accounting_journals", "fiscal_years",
            "qonto_accounting_mappings", "qonto_config", "qonto_transactions", "stripe_accounting_mappings",
            "stripe_transactions", "invoices", "invoice_lines", "supplier_invoices", "vat_rates", "payment_configs",
            "shop_pricing_rules", "shop_configs", "shop_orders", "shop_order_lines", "shop_price_history",
            "shop_products", "shop_vendors", "orders", "order_lines", "products", "product_categories",
            "supplier_products", "platform_connectors", "sync_logs", "subscription_requests", "sync_conflicts",
            "sync_outbox_entries", "sync_versions_connues");

    /** Les 47 tables du socle, que la V24 ne touche pas (hors lignes de mail_templates et colonnes de customers). */
    static final List<String> TABLES_CONSERVEES = List.of(
            "administrateur_federe", "administrateur_federe_local", "administrateur_federe_serveur", "appartenances",
            "appartenances_roles", "audit_logs", "comptes_licence", "contacts", "creation_compte_en_attente",
            "customers", "demandes_changement_partenaire", "demandes_societe_connue", "etat_licence_locale",
            "identite_compte", "identite_creation_en_cours", "jetons_client", "journal_acces_partenaire",
            "journal_actions_maitre", "licence_serveurs", "liens_clients", "mail_accounts", "mail_templates",
            "menu_items", "modele_droits_partenaire", "ordres_deploiement", "page_blocks", "parametres_federation",
            "partenaires_etat", "plafonds_client", "plateforme_etat_serveur", "public_pages", "rattachement_compte",
            "reglages_compte_unique", "reglages_manager", "roles", "secondary_servers", "site_settings", "sites",
            "societe_capacites", "societes_identites", "team_members", "teams", "tenants", "theme_journal",
            "theme_reglages", "users", "users_roles");

    /** Les 20 colonnes retirees de customers. */
    static final List<String> COLONNES_SUPPRIMEES = List.of(
            "prospect_source", "assigned_commercial_id", "assigned_team_id", "estimated_value", "expected_close_date",
            "prospect_notes", "lost_reason", "ninja_organization_id", "is_supplier", "supplier_api_type",
            "supplier_api_key", "supplier_api_url", "supplier_api_client_id", "supplier_customer_number",
            "supplier_country_code", "supplier_last_sync_at", "is_esn", "default_hourly_rate", "is_prospect",
            "prospect_status");

    private static final List<String> TYPES_RESTANTS =
            List.of("PASSWORD_RESET", "REGISTRATION_CONFIRMATION", "DEMANDE_RATTACHEMENT");
    private static final List<String> TYPES_RETIRES = List.of("BOOKING_CONFIRMATION", "BOOKING_CANCELLATION",
            "TICKET_CREATED", "TICKET_REPLY", "INVOICE_SENT", "QUOTE_SENT");
    private static final List<String> TABLES_LICENCE = List.of("comptes_licence", "etat_licence_locale",
            "jetons_client", "licence_serveurs", "secondary_servers");

    private static final String V24 = "db/migration/V24__reduction_socle_suppression_tables.sql";
    private static final String CALLBACK = "db/migration/beforeEachMigrate.sql";

    @Autowired private JdbcTemplate jdbc;
    @Autowired @Qualifier("initDatabase") private CommandLineRunner initDatabase;

    private static String script(String chemin) throws Exception {
        return new String(new ClassPathResource(chemin).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    private boolean tableExiste(String table) {
        return jdbc.queryForObject("SELECT to_regclass('public.' || ?) IS NOT NULL", Boolean.class, table);
    }

    private boolean colonneExiste(String table, String colonne) {
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = ? AND column_name = ?)", Boolean.class, table, colonne);
    }

    /** Cles etrangeres dont la table source ET la table cible sont des tables conservees. */
    private int clesEtrangeresEntreTablesConservees() {
        String liste = String.join(",", TABLES_CONSERVEES.stream().map(t -> "'" + t + "'").toList());
        return jdbc.queryForObject("SELECT count(*) FROM pg_constraint c "
                + "JOIN pg_class s ON s.oid = c.conrelid JOIN pg_class d ON d.oid = c.confrelid "
                + "WHERE c.contype = 'f' AND s.relnamespace = 'public'::regnamespace "
                + "AND d.relnamespace = 'public'::regnamespace "
                + "AND s.relname IN (" + liste + ") AND d.relname IN (" + liste + ")", Integer.class);
    }

    @Test
    void migration_v24_appliquee() {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM public.flyway_schema_history WHERE version = '24' AND success",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void tables_des_modules_retires_absentes() {
        assertThat(TABLES_SUPPRIMEES).hasSize(75).doesNotHaveDuplicates();
        assertThat(TABLES_SUPPRIMEES.stream().filter(this::tableExiste).toList()).isEmpty();
    }

    @Test
    void tables_du_socle_intactes() {
        assertThat(TABLES_CONSERVEES).hasSize(47).doesNotHaveDuplicates().doesNotContainAnyElementsOf(TABLES_SUPPRIMEES);
        assertThat(TABLES_CONSERVEES.stream().filter(t -> !tableExiste(t)).toList()).isEmpty();
        // Identite legale de la fiche societe (entite Customer, V1) : conservee par la V24.
        for (String colonne : List.of("tenant_id", "is_customer", "fiscal_zone", "vat_number", "siren", "siret",
                "naf_code", "legal_form", "rcs_city")) {
            assertThat(colonneExiste("customers", colonne)).as("customers.%s", colonne).isTrue();
        }
        assertThat(COLONNES_SUPPRIMEES).hasSize(20).doesNotHaveDuplicates();
        assertThat(COLONNES_SUPPRIMEES.stream().filter(c -> colonneExiste("customers", c)).toList()).isEmpty();
    }

    @Test
    void modeles_de_courriel_restreints() {
        String definition = jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'mail_templates_type_check' AND conrelid = 'public.mail_templates'::regclass",
                String.class);
        for (String type : TYPES_RESTANTS) {
            assertThat(definition).contains("'" + type + "'");
        }
        for (String type : TYPES_RETIRES) {
            assertThat(definition).doesNotContain("'" + type + "'");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public.mail_templates "
                + "WHERE type NOT IN ('PASSWORD_RESET', 'REGISTRATION_CONFIRMATION', 'DEMANDE_RATTACHEMENT')",
                Integer.class)).isZero();
    }

    @Test
    void rejeu_de_la_v24_sans_erreur() throws Exception {
        String v24 = script(V24);
        assertThatCode(() -> jdbc.execute(v24)).doesNotThrowAnyException();
        assertThatCode(() -> jdbc.execute(v24)).doesNotThrowAnyException();

        tables_des_modules_retires_absentes();
        tables_du_socle_intactes();
        modeles_de_courriel_restreints();
    }

    @Test
    void v24_sur_une_base_deployee() throws Exception {
        String v24 = script(V24);
        // Base v1.37 en miniature : tables retirees avec cles etrangeres vers et depuis le socle, grand objet,
        // colonnes retirees avec contrainte, modele de courriel d'un type retire.
        jdbc.execute("CREATE TABLE public.products (id BIGINT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE public.stock_items (id BIGINT PRIMARY KEY, "
                + "product_id BIGINT REFERENCES public.products (id))");
        jdbc.execute("CREATE TABLE public.requests (id BIGINT PRIMARY KEY, "
                + "customer_id BIGINT REFERENCES public.customers (id), "
                + "created_by_user_id BIGINT REFERENCES public.users (id))");
        jdbc.execute("CREATE TABLE public.comments (id BIGINT PRIMARY KEY, content OID)");
        Long grandObjet = jdbc.queryForObject("SELECT lo_from_bytea(0, 'essai'::bytea)", Long.class);
        jdbc.update("INSERT INTO public.comments (id, content) VALUES (1, ?)", grandObjet);
        jdbc.execute("ALTER TABLE public.customers ADD COLUMN is_supplier BOOLEAN, "
                + "ADD COLUMN prospect_status VARCHAR(255) CONSTRAINT customers_prospect_status_check "
                + "CHECK (prospect_status IN ('NOUVEAU'))");
        Long fiche = jdbc.queryForObject("INSERT INTO public.customers (companyname, active, is_supplier, "
                + "prospect_status) VALUES ('Fiche essai V24', true, true, 'NOUVEAU') RETURNING id", Long.class);
        jdbc.update("INSERT INTO public.requests (id, customer_id) VALUES (1, ?)", fiche);
        jdbc.execute("ALTER TABLE public.mail_templates DROP CONSTRAINT IF EXISTS mail_templates_type_check");
        jdbc.update("INSERT INTO public.mail_templates (type, subject, html_body) VALUES ('QUOTE_SENT', 's', 'h')");
        int clesAvant = clesEtrangeresEntreTablesConservees();

        jdbc.execute(v24);

        for (String table : List.of("products", "stock_items", "requests", "comments")) {
            assertThat(tableExiste(table)).as(table).isFalse();
        }
        assertThat(jdbc.queryForObject("SELECT companyname FROM public.customers WHERE id = ?", String.class, fiche))
                .isEqualTo("Fiche essai V24");
        assertThat(colonneExiste("customers", "is_supplier")).isFalse();
        assertThat(colonneExiste("customers", "prospect_status")).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_catalog.pg_largeobject_metadata WHERE oid = ?",
                Integer.class, grandObjet)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public.mail_templates WHERE type = 'QUOTE_SENT'",
                Integer.class)).isZero();
        assertThat(clesEtrangeresEntreTablesConservees()).isEqualTo(clesAvant);
    }

    @Test
    void callback_ne_recree_aucune_table_retiree() throws Exception {
        String callback = script(CALLBACK);
        assertThatCode(() -> jdbc.execute(callback)).doesNotThrowAnyException();

        for (String table : List.of("sync_conflicts", "sync_outbox_entries", "sync_versions_connues", "requests")) {
            assertThat(tableExiste(table)).as(table).isFalse();
        }
        for (String table : TABLES_LICENCE) {
            assertThat(tableExiste(table)).as(table).isTrue();
        }
    }

    @Test
    void initialisation_au_demarrage() {
        assertThatCode(() -> initDatabase.run()).doesNotThrowAnyException();
    }
}
