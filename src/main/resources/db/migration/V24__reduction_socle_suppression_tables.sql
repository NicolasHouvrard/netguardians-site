-- V24 : reduction du site au socle (vague 4). Supprime les tables, colonnes et lignes que plus aucun code ne lit
-- depuis les vagues 0 a 3 (spec 2026-12-07, decision 9). IRREVERSIBLE : sauvegarde pg_dump avant la mise a jour.
-- Rejouable : chaque instruction est en IF EXISTS ou precedee de sa suppression. Noms qualifies public. : les schemas
-- des tenants (p_xxx) et des plugins (plugin_<nom>) ne sont jamais touches.

-- 1) Grands objets des commentaires de tickets (colonne oid) : liberes avant la table, sinon orphelins.
DO $v24$
BEGIN
    IF to_regclass('public.comments') IS NOT NULL THEN
        PERFORM pg_catalog.lo_unlink(c.content)
        FROM (SELECT DISTINCT content FROM public.comments WHERE content IS NOT NULL) c
        WHERE EXISTS (SELECT 1 FROM pg_catalog.pg_largeobject_metadata m WHERE m.oid = c.content);
    END IF;
END
$v24$;

-- 2) Modeles de courriel des modules retires ; la contrainte ne garde que les types restants.
DELETE FROM public.mail_templates
WHERE type NOT IN ('PASSWORD_RESET', 'REGISTRATION_CONFIRMATION', 'DEMANDE_RATTACHEMENT');
ALTER TABLE public.mail_templates DROP CONSTRAINT IF EXISTS mail_templates_type_check;
ALTER TABLE public.mail_templates ADD CONSTRAINT mail_templates_type_check CHECK (type::text = ANY (ARRAY[
    'PASSWORD_RESET', 'REGISTRATION_CONFIRMATION', 'DEMANDE_RATTACHEMENT']::text[]));

-- 3) Fiche societe : champs prospect et commerciaux (vague 2), fournisseur, NinjaOne, ESN, taux horaire (vague 3).
--    customers.tenant_id RESTE (lue en SQL par l'inscription et le registre).
ALTER TABLE public.customers DROP CONSTRAINT IF EXISTS customers_prospect_source_check;
ALTER TABLE public.customers DROP CONSTRAINT IF EXISTS customers_prospect_status_check;
ALTER TABLE public.customers DROP CONSTRAINT IF EXISTS customers_supplier_api_type_check;
ALTER TABLE public.customers
    DROP COLUMN IF EXISTS prospect_source,
    DROP COLUMN IF EXISTS assigned_commercial_id,
    DROP COLUMN IF EXISTS assigned_team_id,
    DROP COLUMN IF EXISTS estimated_value,
    DROP COLUMN IF EXISTS expected_close_date,
    DROP COLUMN IF EXISTS prospect_notes,
    DROP COLUMN IF EXISTS lost_reason,
    DROP COLUMN IF EXISTS ninja_organization_id,
    DROP COLUMN IF EXISTS is_supplier,
    DROP COLUMN IF EXISTS supplier_api_type,
    DROP COLUMN IF EXISTS supplier_api_key,
    DROP COLUMN IF EXISTS supplier_api_url,
    DROP COLUMN IF EXISTS supplier_api_client_id,
    DROP COLUMN IF EXISTS supplier_customer_number,
    DROP COLUMN IF EXISTS supplier_country_code,
    DROP COLUMN IF EXISTS supplier_last_sync_at,
    DROP COLUMN IF EXISTS is_esn,
    DROP COLUMN IF EXISTS default_hourly_rate,
    DROP COLUMN IF EXISTS is_prospect,
    DROP COLUMN IF EXISTS prospect_status;

-- 4) Tables sans entite. CASCADE n'emporte que des objets dependants (cles etrangeres, vues), jamais des lignes
--    d'une autre table ; V1-V23 n'en ont aucun hors de cette liste.
-- Vague 0 : menu historique, tableaux de bord, ancien CMS, types de demande des equipes.
DROP TABLE IF EXISTS public.dashboard_module_links, public.intra_widgets, public.dashboard_widget_layouts,
    public.intra_dashboards, public.user_dashboard_configs, public.admin_modules, public.pages, public.category,
    public.team_request_types CASCADE;
-- Vague 1 : blog, reservation, campagnes, reseaux sociaux, stock, discussion, integrations.
DROP TABLE IF EXISTS public.blog_posts, public.booking_config_open_days, public.booking_configs,
    public.mail_campaigns, public.social_post_targets, public.social_posts, public.social_network_configs,
    public.stock_movements, public.stock_items, public.chat_messages, public.chat_conversations,
    public.client_integrations CASCADE;
-- Vague 2 : crm et routage des tickets.
DROP TABLE IF EXISTS public.quote_lines, public.quotes, public.prospect_activities, public.crm_opportunities,
    public.commercial_objectives, public.ticket_routing_rules CASCADE;
-- Vague 3 : support, abonnements, NinjaOne, interventions, rendez-vous, ESN, comptabilite, facturation, achats,
-- boutique, commandes, catalogue, fournisseurs, connecteurs, paiement, TVA, synchronisation, inscription ESN.
DROP TABLE IF EXISTS public.comments, public.time_entries, public.ticket_attachments, public.mail_messages,
    public.requests, public.subscriptions, public.subscription_plans, public.subscription_categories,
    public.ninja_one_config, public.intervention_applications, public.intervention_images, public.interventions,
    public.appointments, public.partner_esns, public.accounting_entry_lines, public.accounting_entries,
    public.accounting_batches, public.accounting_journals, public.accounting_accounts, public.fiscal_years,
    public.qonto_accounting_mappings, public.qonto_transactions, public.qonto_config,
    public.stripe_accounting_mappings, public.stripe_transactions, public.invoice_lines, public.invoices,
    public.supplier_invoices, public.vat_rates, public.payment_configs, public.shop_pricing_rules,
    public.shop_configs, public.shop_order_lines, public.shop_orders, public.shop_price_history,
    public.shop_products, public.shop_vendors, public.order_lines, public.orders, public.products,
    public.product_categories, public.supplier_products, public.platform_connectors, public.sync_logs,
    public.subscription_requests, public.sync_conflicts, public.sync_outbox_entries, public.sync_versions_connues
    CASCADE;
