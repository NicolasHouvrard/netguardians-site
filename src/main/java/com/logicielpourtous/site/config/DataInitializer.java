package com.logicielpourtous.site.config;

import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
public class DataInitializer {

    @Bean
    CommandLineRunner initDatabase(RoleRepository roleRepository,
                                   JdbcTemplate jdbc) {
        return args -> {
            // ── Migrations de colonnes ────────────────────────────────────────
            // Boolean boxé → Hibernate crée la colonne nullable sans DEFAULT
            // On backfille les NULL pour les utilisateurs existants
            jdbc.execute("UPDATE public.users SET must_change_password = false WHERE must_change_password IS NULL");
            // Backfill active=true pour les comptes créés avant la colonne (valeur NULL uniquement) :
            // un compte désactivé (active = false) le reste au redémarrage.
            try {
                // Utilisateurs ESN (rôles internes) : actifs même si email_verification_token est set
                jdbc.execute("""
                    UPDATE public.users u SET active = true
                    WHERE u.active IS NULL
                    AND NOT COALESCE(u.invitation_en_attente, false)
                    AND (
                        u.email_verification_token IS NULL
                        OR EXISTS (
                            SELECT 1 FROM public.users_roles ur
                            JOIN public.roles r ON r.id = ur.role_id
                            WHERE ur.user_id = u.id AND r.type = 'ESN'
                        )
                    )
                """);
            } catch (Exception e) {
                // Fallback si les colonnes/tables n'existent pas encore
                jdbc.execute("UPDATE public.users SET active = true WHERE active IS NULL "
                        + "AND NOT COALESCE(invitation_en_attente, false)");
            }

            // Supprime les contraintes CHECK sur les enums étendus (ddl-auto=update ne les met pas à jour)
            // Les tables des modules metier peuvent etre absentes : ALTER TABLE IF EXISTS.
            // -- paquet intervention (partira avec lui)
            jdbc.execute("ALTER TABLE IF EXISTS interventions DROP CONSTRAINT IF EXISTS interventions_status_check");
            jdbc.execute("ALTER TABLE IF EXISTS interventions DROP CONSTRAINT IF EXISTS interventions_assignment_mode_check");
            jdbc.execute("ALTER TABLE IF EXISTS interventions DROP CONSTRAINT IF EXISTS interventions_billing_type_check");
            jdbc.execute("ALTER TABLE IF EXISTS interventions DROP CONSTRAINT IF EXISTS interventions_type_check");
            // -- paquet shop (partira avec lui)
            jdbc.execute("ALTER TABLE IF EXISTS shop_orders DROP CONSTRAINT IF EXISTS shop_orders_status_check");
            // -- socle
            jdbc.execute("ALTER TABLE IF EXISTS page_blocks DROP CONSTRAINT IF EXISTS page_blocks_block_type_check");
            // -- paquet social (partira avec lui)
            jdbc.execute("ALTER TABLE IF EXISTS social_network_configs DROP CONSTRAINT IF EXISTS social_network_configs_network_type_check");
            jdbc.execute("ALTER TABLE IF EXISTS social_post_targets DROP CONSTRAINT IF EXISTS social_post_targets_status_check");
            // -- paquet payment (partira avec lui) : champs chiffrés AES, varchar(255) -> TEXT si la table existe déjà
            jdbc.execute("ALTER TABLE IF EXISTS payment_configs ALTER COLUMN iban TYPE TEXT");
            jdbc.execute("ALTER TABLE IF EXISTS payment_configs ALTER COLUMN bic TYPE TEXT");
            jdbc.execute("ALTER TABLE IF EXISTS payment_configs ALTER COLUMN stripe_secret_key TYPE TEXT");
            jdbc.execute("ALTER TABLE IF EXISTS payment_configs ALTER COLUMN stripe_publishable_key TYPE TEXT");
            jdbc.execute("ALTER TABLE IF EXISTS payment_configs ALTER COLUMN stripe_webhook_secret TYPE TEXT");
            // Les taux de TVA sont semes par VatRateInitializer.
            // ── Rôles ────────────────────────────────────────────────────────
            seedRole(roleRepository, "ROLE_ADMIN",        "Administrateur",  "ESN");
            seedRole(roleRepository, "ROLE_USER",         "Utilisateur",     "ESN");
            seedRole(roleRepository, "ROLE_TECHNICIEN",   "Technicien",      "ESN");
            seedRole(roleRepository, "ROLE_COMMERCIAL",   "Commercial",      "ESN");
            seedRole(roleRepository, "ROLE_MARKETING",    "Marketing",       "ESN");
            seedRole(roleRepository, "ROLE_COMPTABLE",    "Comptable",       "ESN");
            seedRole(roleRepository, "ROLE_GESTIONNAIRE", "Gestionnaire",    "CLIENT");
            seedRole(roleRepository, "ROLE_CLIENT",       "Client",          "CLIENT");
        };
    }

    private void seedRole(RoleRepository repo, String name, String label, String type) {
        Role r = repo.findByName(name).orElseGet(Role::new);
        r.setName(name);
        r.setLabel(label);
        r.setType(type);
        repo.save(r);
    }
}
