# Réduction du site — vague 4 « migration V24 et nettoyage final » : plan d'implémentation

> **Pour les agents :** sous-compétence REQUISE : superpowers:subagent-driven-development (recommandé) ou
> superpowers:executing-plans, tâche par tâche. Les étapes utilisent des cases à cocher (`- [ ]`).

**But :** supprimer de la base les tables, colonnes et lignes que plus aucun code ne lit depuis les vagues 0 à 3, par une
migration Flyway **V24 directe** (`DROP TABLE IF EXISTS … CASCADE`, `DROP COLUMN IF EXISTS`, `DELETE` des lignes
orphelines), puis retirer les derniers restes : valeurs d'énumération sans ligne, script de démarrage qui recréerait
des tables, branche de connexion Angular, scripts SQL manuels, propriétés et commentaires périmés. Après chaque tâche,
le site compile, démarre (base neuve et base déployée) et passe ses tests.

**Consigne du propriétaire (2026-12-14) :** « la base est vide ». Les contrôles du Maître et du VPS le confirment
(toutes les tables du bloc à 0 ligne, sauf des tables de référence : `subscription_categories` 8, `vat_rates` 6,
`shop_pricing_rules` 1, `ninja_one_config` 0 ou 1). Stratégie retenue : **la plus simple**, une V24 directe, sans
conception en deux temps ni garde-fou de confirmation table par table. Le minimum de prudence gardé : une sauvegarde
`pg_dump` de 30 secondes avant la mise à jour de chaque serveur, l'essai de la V24 sur la base d'essai semée et sur
une base neuve (rejouée deux fois), et une procédure de retour arrière.

**Périmètre vérifié (inventaire réel au 2026-12-14, branche `reduction-vague-4` = `main` 57180e8 = v1.37) :**
359 fichiers Java sous `src/main/java`, 97 gabarits, 207 fichiers de test. 122 tables créées par `V1`…`V23` et
`beforeEachMigrate.sql` ; 42 tables portées par un `@Table` + 2 tables de jointure (`team_members`, `users_roles`,
`appartenances_roles`, `administrateur_federe_serveur` par `@JoinTable`/`@CollectionTable`) + 1 table lue en SQL natif
(`identite_creation_en_cours`, `IdentiteCompteRepository`) = **47 tables conservées**. Les **75 autres** n'ont plus
aucune entité, aucune requête native et aucun script de démarrage qui les lise (recherche dans `src/main/java`,
`src/main/resources`, `plugins-*`, `plugins-sdk`, `agent`, `nas-package`, `.github`, `Dockerfile`, `outils`). Toutes
les tables qu'avait la v1.26 (avant la réduction) figurent dans les migrations : aucune table « créée par Hibernate
seulement » n'a été oubliée. `plugins-*` et le SDK ne créent aucune table ; les plugins ont leurs propres schémas
`plugin_<nom>` (`plateforme/DemarreurContexte.java:49`) ; les tenants ont leurs schémas `p_xxx` avec une seule table
`contacts` (`commun/TenantManagementService.java:56-62`). La V24 ne nomme que des objets `public.` : elle ne touche
ni aux uns ni aux autres.

**Architecture :** une seule migration, `V24__reduction_socle_suppression_tables.sql`, écrite **en entier dans ce plan**
(tâche 2), exécutée par Flyway dans une transaction au démarrage de la nouvelle version. Elle est rejouable : chaque
instruction est en `IF EXISTS` ou précédée de sa suppression. Les tests qui écrivaient en SQL brut dans des tables
supprimées sont adaptés **avant** (tâche 1), pour rester verts avant et après. Le code qui ne servait qu'aux lignes
supprimées part **avec** la V24 ou **après** (tâches 2 à 4). Un test de migration, `MigrationV24Test`, prouve l'état final, le rejeu, et
l'effet sur une base « déployée » reconstituée en miniature ; l'essai complet se fait en tâche 6 sur la base d'essai
`site_essai_maj` semée (75 tables) et sur une base neuve.

**Pile :** Spring Boot 4 / Java 25, Spring Modulith (`ModularityTests`), Thymeleaf + HTMX, Flyway (PostgreSQL 18,
`hbm2ddl.auto=update` réel, forcé par `MultiTenantJpaConfiguration:61`), JUnit 5 + MockMvc.

**Conception (autorité) :** `docs/superpowers/specs/2026-12-07-reduction-socle-design.md` (décision 9, vague 4,
« Vérification à chaque vague »). Reports des vagues précédentes : plans `2026-12-07-…-vague-0.md` (corrections 1-2,
tâches 7, 8, 9, 10), `2026-12-09-…-vague-1.md` (Hypothèses), `2026-12-10-…-vague-2.md` (Conséquences, correction 8),
`2026-12-11-…-vague-3.md` (Hypothèses, Conséquences « À reprendre en vague 4 ») et
`.superpowers/sdd/2026-12-11-reduction-socle-vague-3/{final-review,task-7-report,progress}.md`.

## Stratégie de migration : pourquoi une V24 directe

| Option | Principe | Pour | Contre |
|---|---|---|---|
| **A. V24 directe (retenue)** | `DROP TABLE IF EXISTS … CASCADE` des 75 tables, `DROP COLUMN IF EXISTS` des 20 colonnes, `DELETE` des 6 types de modèles de courriel, en une migration | Une seule migration, rejouable, lisible ; l'état final est atteint en une mise à jour ; rien ne reste à faire plus tard | Irréversible sans sauvegarde : compensé par le `pg_dump` de 30 s (section Sauvegarde) |
| B. En deux temps (V24 renomme en `_a_supprimer_*`, V25 supprime plus tard) | Données conservées en base une version de plus | Retour arrière sans restauration | Deux migrations, une version « intermédiaire » à tester et à déployer partout, et des tables renommées que personne ne relit : complexité sans objet sur des bases vides |
| C. Garde-fou « refuser de supprimer une table non vide sans confirmation » | Bloc `DO` qui lève une erreur si `count(*) > 0` sauf réglage | Empêche une perte par surprise | Bloquerait la mise à jour sur les tables de référence semées (`vat_rates`…), demanderait un réglage par serveur ; inutile puisque les serveurs ont été vérifiés et que la sauvegarde existe |

`CASCADE` ne supprime aucune ligne d'une autre table : seulement des objets qui **dépendent** d'une table supprimée
(clé étrangère posée sur une autre table, vue). L'inventaire de V1-V23 n'en contient aucun hors des 75 (les 114 clés
étrangères de V1 et les 18 de V2-V23 ont été relevées : toutes les clés **vers** une table supprimée partent d'une
table supprimée). La requête V-2 (section « À vérifier sur les serveurs ») contrôle qu'un serveur ancien n'en a pas
d'autre.

## Contraintes globales

- Branche `reduction-vague-4` uniquement. Ne pas changer de branche. **L'implémenteur ne pousse jamais** : le
  contrôleur pousse, et la CI GitHub (`.github/workflows/tests.yml`, suite complète d'environ 5 min, base **neuve**
  `postgres:18`) doit être verte en fin de vague.
- **Aucune migration existante (V1 à V23) n'est modifiée** (sommes de contrôle enregistrées sur les bases en service).
  Seuls `V24__reduction_socle_suppression_tables.sql` (créé) et `beforeEachMigrate.sql` (callback non versionné,
  sans somme de contrôle) changent.
- La V24 ne cite que des noms qualifiés `public.` (V1 vide le `search_path` de la session ; et les schémas `p_xxx`
  et `plugin_<nom>` ne doivent jamais être touchés). Aucune séquence `${…}` dans le fichier (Flyway la prendrait pour
  une variable).
- Machine de 8 Go : **une seule commande Maven à la fois**, jamais pendant qu'une application tourne. Tests classe par
  classe : `bash C:/Users/nicolas/AppData/Local/Temp/claude/df95b24992a8a743/8bd9262f-e4a1-42ce-8c85-806ff83f2ba4/scratchpad/run.sh <Classe>`
  (au plus 5 classes par tâche, plus `ModularityTests`, qui compile aussi tout le code de test). La CI lance la suite
  complète. Vérifier la **sortie** (`Tests run:`, `BUILD SUCCESS`), pas seulement le code retour.
- **La base locale des tests** (celle de `run.sh`, configurée dans le fichier local) reçoit la V24 au premier
  `run.sh` qui suit la tâche 2 : c'est voulu. Ne jamais lancer une application sur `site_essai_maj` en dehors de la
  tâche 6.
- Dépôt public : aucun secret, aucune faiblesse non corrigée décrite. Messages de commit en français, préfixe
  `refactor:`/`test:`/`chore:`/`feat:`. Ne jamais afficher `application.properties` ni `application-local.properties`
  (fichiers locaux non suivis) : on n'y fait que des comptes (`grep -c`).
- Tests supprimés, **liste fermée** : `config/DemarrageTablesMetierAbsentesTest.java` (classe entière, tâche 2 ; ses deux
  intentions passent dans `MigrationV24Test`) ; méthodes `RepriseRegistreServiceTest.uneFichePartnerEsns_nEstPasReprise`
  et `RapportDoublonsServiceTest.uneFichePartnerEsns_nEstPlusLue` (tâche 1 : leur prémisse, une ligne `partner_esns`,
  ne peut plus exister) ; `CustomTenantSuccessHandlerSelectionTest.enAttente_depuisAngular_aucunJetonNiRedirectionAngular`,
  `CustomTenantSuccessHandlerSelectionTest.depuisAngular_urlAngularAvecJeton`,
  `ChoixSocieteControllerTest.choisir_apresUneConnexionDepuisAngular_renvoieAAngularAvecUnJetonDeLaSociete` (tâche 3).
  Tout autre test rouge se corrige ; il ne se supprime pas.
- Rôles : les 8 rôles semés par `DataInitializer` restent. Aucun rôle n'est supprimé par la V24 (voir V-7).
- Chemins Java sous `src/main/java/com/logicielpourtous/site/`, tests sous `src/test/java/com/logicielpourtous/site/`,
  ressources sous `src/main/resources/`.

## Inventaire : ce que la V24 supprime et ce qui reste

### Tables supprimées (75)

| Vague du code | Tables |
|---|---|
| 0 (menu, tableaux de bord, CMS `site`, types de demande des équipes) — 9 | `admin_modules`, `intra_widgets`, `intra_dashboards`, `dashboard_module_links`, `dashboard_widget_layouts`, `user_dashboard_configs`, `pages`, `category`, `team_request_types` |
| 1 (feuilles) — 12 | `blog_posts`, `booking_configs`, `booking_config_open_days`, `mail_campaigns`, `social_network_configs`, `social_posts`, `social_post_targets`, `stock_items`, `stock_movements`, `chat_conversations`, `chat_messages`, `client_integrations` |
| 2 (crm, ticketing) — 6 | `crm_opportunities`, `prospect_activities`, `commercial_objectives`, `quotes`, `quote_lines`, `ticket_routing_rules` |
| 3 (bloc cyclique) — 48 | `requests`, `comments`, `time_entries`, `ticket_attachments`, `mail_messages`, `subscriptions`, `subscription_plans`, `subscription_categories`, `ninja_one_config`, `interventions`, `intervention_applications`, `intervention_images`, `appointments`, `partner_esns`, `accounting_accounts`, `accounting_batches`, `accounting_entries`, `accounting_entry_lines`, `accounting_journals`, `fiscal_years`, `qonto_accounting_mappings`, `qonto_config`, `qonto_transactions`, `stripe_accounting_mappings`, `stripe_transactions`, `invoices`, `invoice_lines`, `supplier_invoices`, `vat_rates`, `payment_configs`, `shop_pricing_rules`, `shop_configs`, `shop_orders`, `shop_order_lines`, `shop_price_history`, `shop_products`, `shop_vendors`, `orders`, `order_lines`, `products`, `product_categories`, `supplier_products`, `platform_connectors`, `sync_logs`, `subscription_requests`, `sync_conflicts`, `sync_outbox_entries`, `sync_versions_connues` |

Remarques :
- `admin_modules`, `intra_widgets`, `dashboard_module_links` (que la conception demandait de « nettoyer ») et
  `intra_dashboards` n'ont plus d'entité depuis la vague 0 : on les **supprime entièrement** plutôt que d'en retirer
  des lignes (décision D2).
- `comments.content` est une colonne `oid` (grand objet PostgreSQL, V1 l. 515) : supprimer la table laisserait les
  grands objets orphelins dans `pg_largeobject`. La V24 les libère d'abord (`lo_unlink`).
- Les séquences de ces tables leur appartiennent (identités, ou `OWNED BY` pour `admin_modules` et `category`) : elles
  partent avec elles. Les index et contraintes CHECK aussi. V1-V23 ne contiennent ni vue, ni fonction, ni type, ni
  déclencheur.
- Les données personnelles de `subscription_requests` (candidatures ESN, M-6 de la vague 3) disparaissent avec la V24 ;
  elles restent dans la sauvegarde (voir sa durée de conservation, D9).

### Colonnes supprimées de `customers` (20)

- Vague 2 (7) : `prospect_source`, `assigned_commercial_id`, `assigned_team_id`, `estimated_value`,
  `expected_close_date`, `prospect_notes`, `lost_reason`.
- Vague 3 (13) : `ninja_organization_id`, `is_supplier`, `supplier_api_type`, `supplier_api_key`, `supplier_api_url`,
  `supplier_api_client_id`, `supplier_customer_number`, `supplier_country_code`, `supplier_last_sync_at`, `is_esn`,
  `default_hourly_rate`, `is_prospect`, `prospect_status`.
- Contraintes CHECK supprimées avec elles : `customers_prospect_source_check`, `customers_prospect_status_check`,
  `customers_supplier_api_type_check` (supprimées explicitement d'abord ; `DROP COLUMN` les emporterait de toute
  façon, y compris sous un autre nom sur une base ancienne). Aucune n'est `NOT NULL`, aucune n'a d'index ni de clé
  étrangère (V1 l. 650-693, 3127, 4706).

### Lignes supprimées dans des tables conservées

- `mail_templates` : toutes les lignes dont `type` n'est pas `PASSWORD_RESET`, `REGISTRATION_CONFIRMATION` ou
  `DEMANDE_RATTACHEMENT` (soit `BOOKING_CONFIRMATION`, `BOOKING_CANCELLATION`, `TICKET_CREATED`, `TICKET_REPLY`,
  `INVOICE_SENT`, `QUOTE_SENT`), puis la contrainte `mail_templates_type_check` posée par V23 est remplacée par la
  liste des 3 types restants (décision D3).
- Rien d'autre n'est supprimé automatiquement.

### Ce qui reste (à ne pas toucher)

- **Les 47 tables du socle :** `administrateur_federe`, `administrateur_federe_local`, `administrateur_federe_serveur`,
  `appartenances`, `appartenances_roles`, `audit_logs`, `comptes_licence`, `contacts`, `creation_compte_en_attente`,
  `customers`, `demandes_changement_partenaire`, `demandes_societe_connue`, `etat_licence_locale`, `identite_compte`,
  `identite_creation_en_cours`, `jetons_client`, `journal_acces_partenaire`, `journal_actions_maitre`,
  `licence_serveurs`, `liens_clients`, `mail_accounts`, `mail_templates`, `menu_items`, `modele_droits_partenaire`,
  `ordres_deploiement`, `page_blocks`, `parametres_federation`, `partenaires_etat`, `plafonds_client`,
  `plateforme_etat_serveur`, `public_pages`, `rattachement_compte`, `reglages_compte_unique`, `reglages_manager`,
  `roles`, `secondary_servers`, `site_settings`, `sites`, `societe_capacites`, `societes_identites`, `team_members`,
  `teams`, `tenants`, `theme_journal`, `theme_reglages`, `users`, `users_roles` ; plus `flyway_schema_history`.
- **`customers.tenant_id`** : sans champ dans l'entité `Customer`, mais **lue en SQL** (`auth/InscriptionSocieteService:360`,
  `auth/RepriseRegistreService:198`, `identite/RapportDoublonsService:51`). Elle reste, avec sa clé étrangère.
- `customers.is_customer`, `fiscal_zone` (+ `customers_fiscal_zone_check`), `vat_number` et l'identité légale.
- `tenants.is_esn`, `is_client`, `is_vendor` (champs de `commun.Tenant`, modèle des tenants, décision D7).
- `mail_accounts.imap_*` et `last_checked` (champs mappés de `MailAccount`, décision D8).
- Les lignes `societes_identites` avec `fiche_type = 'partner_esns'` (décision D4).
- `menu_items`, `page_blocks`, `public_pages` qui citeraient une route retirée : **information seulement** (requête S-8
  du script de vérification, à corriger dans l'éditeur), aucune suppression automatique.
- `site_settings` : aucune colonne ni ligne propre à un module (les colonnes `social_*` sont les liens du pied de page).
- Les schémas `p_xxx` (tenants : `contacts`) et `plugin_<nom>` (plugins, avec leur propre `flyway_schema_history_<nom>`).

## Hypothèses vérifiées : ce qui lit encore ces tables et colonnes

| Élément | Constat | Traitement |
|---|---|---|
| `beforeEachMigrate.sql` | Callback exécuté **avant chaque migration en attente**. Il crée sur une base neuve les tables de licence (`comptes_licence`, `etat_licence_locale`, `jetons_client`, `licence_serveurs`, `secondary_servers` : nécessaires à V2, V3, V19, V21) **et** `sync_conflicts`, `sync_outbox_entries`, `sync_versions_connues` + 2 colonnes de `requests` (l. 117-179). Sans retouche, il **recréerait les trois tables `sync_*` avant la V25** sur toute base, et le commentaire l. 132 cite un script supprimé. Aucune migration V2-V23 ne lit `sync_*` ni `requests` (vérifié). | **Tâche 2** : retirer les blocs `sync_conflicts`, `sync_outbox_entries`, `sync_versions_connues` et le bloc `requests` ; garder les cinq tables de licence ; réécrire l'en-tête. Base neuve : V1 crée les 75 tables, la V24 les supprime (coût négligeable). Base déployée en V23 : le callback ne fait rien avant la V24 (tout existe déjà). |
| `config/DataInitializer.java` | Ne touche plus aucune table supprimée (vagues 1-3) : seulement `users`, `users_roles`, `roles`, `page_blocks`. Le commentaire l. 45-46 parle encore de « tables des modules métier ». | Tâche 4 : commentaire seulement. |
| `team/TeamController.java:81-87` | Purge `team_request_types` avant de supprimer une équipe, si la table existe (`to_regclass`). Code mort après la V24. `jdbcTemplate` ne sert qu'à cela. | **Tâche 2** : retirer la purge, le champ et le paramètre `JdbcTemplate` (et ses imports). |
| `mail.MailTemplateType` / `MailTemplateService` | 9 valeurs ; 6 sans émetteur depuis les vagues 1-3. `MailTemplateController.list` crée et **enregistre** une ligne par défaut pour chaque valeur absente, et charge toutes les lignes en `@Enumerated(STRING)` : une ligne d'un type retiré ferait échouer l'écran. | **Même commit (tâche 2)** : la V24 supprime les lignes et resserre la contrainte, et l'énumération perd ses 6 valeurs et le service ses 6 corps. Séparer les deux laisserait un commit rouge : entre la V24 et l'énumération, l'écran essaierait d'enregistrer les 6 modèles et la contrainte le refuserait (`ModulesRetiresVague3Test.socle_intact` attend 200) ; dans l'ordre inverse, une ligne d'un type retiré ferait échouer le chargement. La contrainte resserrée protège aussi la nouvelle version contre une ligne que l'ancienne recréerait pendant la bascule bleu-vert. |
| Tests en SQL brut sur des tables supprimées | `InscriptionNonVerifieeTest` (`requests` l. 163-168, 289-310, 576-579 ; `client_integrations` l. 509-522 ; `crm_opportunities` l. 524-537) ; `RepriseRegistreServiceTest:49,66,111-116,160-168` (`partner_esns`) ; `RapportDoublonsServiceTest:46-49,98-104` ; `CreationCompteDistanteTest:178-190` ; `TeamEcransTest:81-92` (`team_request_types`) ; `FicheClientEcransTest:125` (`customers.is_supplier`) ; `DemarrageTablesMetierAbsentesTest` (masque `requests`, `interventions`, `shop_orders`, `payment_configs`, `vat_rates`). | Tâche 1 (adaptation qui garde le sens de chaque test), tâche 2 (`TeamEcransTest`, suppression de `DemarrageTablesMetierAbsentesTest`). |
| `auth/InscriptionSocieteService.referencesPossibles` (l. 466-492) | Découvre les références dans le catalogue PostgreSQL à chaque appel (clés étrangères + noms de colonnes usuels `commercial_id`, `assigned_commercial_id`, `technician_id`…), limité au schéma `public`. Après la V24, ces noms usuels n'existent plus dans `public`, mais la règle reste générique et sans coût. | **Conservée** (décision D10). Les tests de `liberer` utilisent une table d'essai créée par le test (tâche 1). |
| `plateforme.ReferencesEntrantes` | Lit le catalogue : ne voit simplement plus les tables supprimées. | Rien. |
| Liaison des sociétés `societes_identites.fiche_type = 'partner_esns'` | Plus relues ni reprises depuis la vague 0 (libellé = nom du tenant propriétaire). Dix clés étrangères pointent vers `societes_identites` (V5-V22). | **Lignes conservées** (D4) ; seuls les tests qui créaient une vraie ligne `partner_esns` changent. |
| `CustomTenantSuccessHandler` / `ChoixSocieteController` | Branche morte « connexion venue d'Angular » (cookie `oauth_origin=angular`, attribut de session `ORIGINE_ANGULAR_EN_ATTENTE`, propriété `app.angular.login-redirect`, défaut `/app/login`, application supprimée en vague 0). | **Tâche 3** (décision D6). |
| `MultiTenantJpaConfiguration:59-61` | Force `hibernate.hbm2ddl.auto=update` ; `spring.jpa.hibernate.ddl-auto=validate` de l'exemple est sans effet (EMF construit à la main). `update` ne supprime jamais une table ni une colonne (mais, mesuré en tâche 6, il aligne le type/la longueur de 23 colonnes existantes sur les entités) : il ne gêne pas la V24 et ne recrée rien (aucune entité ne vise les tables supprimées). | Analyse et décision D5 ci-dessous ; tâche 4 = commentaires vrais ; mesure en tâche 6. |
| Scripts manuels | `migration-reconciliation.sql` (comptabilité : `qonto_transactions`, `accounting_entries`…), `migration-fix-duplicates.sql` (table `pages`) : aucune référence (code, CI, image, paquet NAS). `reset-prod-data.sql` est déjà parti (vague 0). | Tâche 4 : supprimés. |
| Propriétés | `app.angular.login-redirect` (tâche 3) ; `spring.sql.init.mode=always` (plus aucun script `spring.sql.init` depuis la vague 3 : tâche 4) ; commentaires `app.sync.*`, `application-sync-*.properties`, `RestSyncClient` dans `application-licence-client.properties:8-22,44-47`, `application-licence-partenaire.properties:8,24,41-43`, `application-licence-mp.properties:6-7` (tâche 4). `shop.base-url` **reste** (lue par `pages.SitemapController`). `ingram.*`, `mindee`, `gemini`, `stripe`, `shop.name` : déjà partis des fichiers suivis. Le fichier local `application.properties` garde quelques clés inconnues (comptées en vague 3) : ignorées, sans effet. | Tâches 3 et 4. |
| Javadocs et journaux de `licence` | Décrivent encore le moteur de synchronisation des tickets comme présent : `EtatLicenceLocale:17-21,55-58`, `LicenceBootstrap:22,38,47,67-68,246` et **le message de journal l. 208-210** (« configurez app.sync.master-url… », consigne devenue fausse), `LicenceClient:34,43,48`, `LicenceDecouverteScheduler:21-22,30,52`, `LicenceServeur:94`, `SecondaryServer:66`, `LicenceCles:13`. | Tâche 4 (texte seulement ; noms de classes et contrat réseau inchangés). |
| Écran des comptes de messagerie (M-5 de la vague 3) | `templates/intra/mail/accounts.html:92-97` : « Dernière vérif. / Jamais vérifié », plus jamais mis à jour depuis la fin de la relève. | Tâche 4 : bloc retiré (champs IMAP gardés, D8). |

### Réglage Hibernate (`update` forcé) : analyse et décision D5

- **Constat.** `MultiTenantJpaConfiguration` construit l'EMF à la main et pose `hibernate.hbm2ddl.auto=update` avec un
  commentaire qui dit le contraire (« Désactiver ddl-auto est CRUCIAL… »). Les propriétés `spring.jpa.*` de l'exemple,
  dont `ddl-auto=validate`, ne s'appliquent pas à cet EMF.
- **Effet aujourd'hui.** Au démarrage, Hibernate ajoute dans `public` toute table ou colonne d'une entité qui manque ;
  il ne supprime rien mais aligne le type et la longueur de 23 colonnes existantes (mesure de la tâche 6). Sur la CI (base neuve), il peut donc masquer une colonne qu'aucune migration ne
  crée ; sur un serveur, il « répare » sans le dire. Les schémas `p_xxx` ne sont pas concernés (les entités sont dans
  `public`, et l'outil de schéma travaille sur la connexion par défaut).
- **Passer à `validate` maintenant** rendrait la validation réelle, mais : (1) tout écart de type entre une entité et
  une colonne héritée (par exemple `varchar` contre `text`, `integer` contre `bigint`, colonnes créées autrefois par
  Hibernate puis reprises par le `pg_dump` de V1) empêcherait le démarrage de la nouvelle couleur sur un serveur, alors
  que la CI (base neuve, colonnes créées par V1) ne le verrait pas forcément ; (2) toute colonne qu'une version
  passée n'a créée que par `update` manquerait sur une base neuve ; (3) cela ajoute un second changement risqué au
  démarrage dans la vague qui supprime déjà des tables.
- **Décision recommandée (D5) : laisser `update` en vague 4, rendre les commentaires vrais, et mesurer.** La tâche 6
  compare le schéma d'une base construite **par les seules migrations** (rejouées à la main) à celui d'une base neuve
  démarrée par l'application : la différence est exactement ce que `update` ajoute. Si elle est vide, le passage à
  `validate` devient un petit chantier séparé (une ligne + un test de validation du schéma + un essai sur la copie de
  chaque base). Sinon, la différence donne la migration à écrire avant ce passage.

## Review Focus

Les 5 risques les plus probables :
1. **Liste des suppressions (tâche 2).** Aucune table ni colonne encore lue ne doit partir : surtout `customers.tenant_id`
   (lue en SQL, sans champ dans l'entité), `users_roles`, `appartenances_roles`, `administrateur_federe_serveur`,
   `team_members`, `identite_creation_en_cours`, `secondary_servers`. Vérifier les 75 noms contre le tableau, et que
   `MigrationV24Test.tables_du_socle_intactes` liste bien les 47. `CASCADE` ne doit emporter aucune clé étrangère d'une
   table conservée : test `v24_sur_une_base_deployee` + requête V-2 sur chaque serveur.
2. **Base neuve et callback (tâche 2).** Une base neuve (CI) doit passer V1 → V24 ; `beforeEachMigrate.sql` ne doit plus
   rien créer qui soit supprimé ensuite, sinon les tables `sync_*` reviendraient avant chaque migration future.
   Preuves : CI verte, `MigrationV24Test.callback_ne_recree_aucune_table_retiree`, base neuve de la tâche 6.
3. **Lignes et énumération dans le même commit (tâche 2).** `MailTemplateType` perd ses valeurs dans le commit de la V24 ; la
   contrainte resserrée empêche qu'une ligne d'un type retiré revienne. L'écran `/intra/mail/templates` doit répondre
   200 avec 3 modèles (test `ModelesCourrielSocleTest`), sur base neuve et sur base déployée.
4. **Tests adaptés et connexion (tâches 1 et 3).** Les tests de `liberer` doivent garder leurs deux chemins (clé
   étrangère déclarée, nom de colonne usuel sans contrainte) et rester discriminants ; la sortie de la branche Angular
   ne doit changer aucune autre destination de connexion (sélecteur de société, changement de mot de passe, accueil,
   cookie court inchangé).
5. **Sauvegarde et retour arrière (tâche 6 et sections finales).** Les commandes `pg_dump`/`psql` données au
   propriétaire doivent avoir été **exécutées** telles quelles sur la base d'essai (sauvegarde, vérification,
   restauration dans une base jetable, restauration réelle), et la v1.37 doit démarrer sur une base passée en V24
   (Flyway ignore une migration « future ») : c'est ce qui rend le retour arrière sans restauration possible.

## Pré-vol : fichiers partagés entre tâches (exécution séquentielle obligatoire)

| Fichier | Tâches | Zones |
|---|---|---|
| `src/main/resources/application.properties.example` | 3, 4 | 3 : bloc `app.angular.login-redirect` (l. 58-62) ; 4 : `spring.sql.init.mode`, commentaire du schéma (l. 73-85) |
| `features/auth/CustomTenantSuccessHandler.java`, `ChoixSocieteController.java` | 3 seulement | |
| `features/auth/InscriptionNonVerifieeTest.java` | 1 seulement | |
| `src/test/java/.../config/MigrationV24Test.java` | 2 (création) | |
| `db/migration/beforeEachMigrate.sql`, `V24__…sql` | 2 seulement | |
| `outils/verifier-avant-mise-a-jour.sh` | 5 seulement | |

Ordre imposé : 1 → 2 → 3 → 4 → 5 → 6. La tâche 1 doit précéder la tâche 2 (sinon des tests deviennent rouges). Les
tâches 3, 4 et 5 sont indépendantes entre elles.

---

### Task 1: mesure de départ ; les tests du socle n'écrivent plus dans des tables qui vont partir

Les tests gardent exactement ce qu'ils prouvent, sans dépendre d'une table de module. Ils sont verts avant et après la
V24 : la tâche 2 n'a plus à y toucher.

**Fichiers :**
- Modifier : `src/test/java/com/logicielpourtous/site/features/auth/InscriptionNonVerifieeTest.java`
  - Remplacer les insertions dans `requests`, `client_integrations` et `crm_opportunities` par une **table d'essai
    propre au test**, `public.essai_references_liberation`, créée en `@BeforeEach` et supprimée en `@AfterEach`
    **après** le nettoyage des lignes :
    ```sql
    CREATE TABLE IF NOT EXISTS public.essai_references_liberation (
        id                     BIGSERIAL PRIMARY KEY,
        customer_id            BIGINT REFERENCES public.customers (id),
        created_by_user_id     BIGINT REFERENCES public.users (id),
        customerid             BIGINT,
        assigned_commercial_id BIGINT
    )
    ```
    (`DROP TABLE IF EXISTS public.essai_references_liberation` à la fin de `nettoyer()`.)
  - `requete(customerId, createurId)` insère dans cette table (`customer_id`, `created_by_user_id`) ; le champ
    `requetes` et la boucle de nettoyage visent cette table. Nom du champ et de l'aide : `references`/`reference(…)`.
  - `liberer_clientAvecUneDemande_jamaisLibere` et `liberer_utilisateurReferenceAilleurs_jamaisLibere` : inchangés hors
    appel (chemin « clé étrangère déclarée » vers `customers` et vers `users`, ce dernier aussi couvert par le motif
    `%_user_id`).
  - `liberer_clientAvecUneIntegration_jamaisLibere` → insère `customerid` (chemin « nom usuel sans clé étrangère »,
    comme `client_integrations.customerid`). `liberer_compteCommercialDUneOpportunite_jamaisLibere` → insère
    `assigned_commercial_id` (nom usuel sans clé étrangère vers `users`). Garder les noms des méthodes ; mettre à jour
    leurs commentaires (« colonne sans contrainte, comme l'ancienne `client_integrations.customerid` »).
- Modifier : `src/test/java/com/logicielpourtous/site/features/auth/RepriseRegistreServiceTest.java` : supprimer
  `uneFichePartnerEsns_nEstPasReprise`, l'aide `esn(…)` et le champ `esns` (et sa ligne de nettoyage). Garder
  `uneLigneDeRegistreHeritePartnerEsns_resteTelleQuelleEtProtegeLaSociete` (elle n'insère rien dans `partner_esns`).
- Modifier : `src/test/java/com/logicielpourtous/site/features/identite/RapportDoublonsServiceTest.java` : supprimer
  `uneFichePartnerEsns_nEstPlusLue` et l'aide `esn(…)`.
- Modifier : `src/test/java/com/logicielpourtous/site/features/user/CreationCompteDistanteTest.java`
  (`une_ligne_heritee_partner_esns_prend_le_nom_du_tenant_proprietaire`) : ne plus insérer dans `partner_esns` ;
  poser `fiche_type = 'partner_esns', fiche_id = 987654321` (identifiant sans ligne : c'est exactement l'état après la
  V24). Le test garde son assertion.
- Modifier : `src/test/java/com/logicielpourtous/site/features/customers/FicheClientEcransTest.java:125` :
  `UPDATE customers SET is_customer = false WHERE id = ?` (sans `is_supplier`).

- [ ] **Étape 1 : mesure de départ** (HEAD, avant toute modification ; chiffres consignés pour la tâche 6), **avec
  `clean`** :
  ```bash
  cd C:/Users/nicolas/Desktop/springboot/site-depot-neuf
  git ls-files src/main/java | wc -l; git ls-files src/main/resources/templates | wc -l; git ls-files src/test/java | wc -l
  export JAVA_HOME="C:\Users\nicolas\scoop\apps\temurin25-jdk\current"; export MAVEN_OPTS=-Xmx512m
  ~/.m2/wrapper/dists/apache-maven-3.9.9/3477a4f1/bin/mvn -B -o -q -Dskip.npm=true -DskipTests clean package
  ls -l target/site-0.0.1-SNAPSHOT.jar
  cp target/site-0.0.1-SNAPSHOT.jar <scratchpad>/essai-maj/site-v137.jar
  ```
  Attendu : **359 Java, 97 gabarits, 207 tests** ; jar ≈ 115 350 815 o (référence de la vague 3). Le jar copié est le
  **témoin v1.37** de la tâche 6 (retour arrière sans restauration).
- [ ] **Étape 2 : modifier** les cinq tests.
- [ ] **Étape 3 : vérifier**
  - `grep -nE "partner_esns \(|INTO (requests|client_integrations|crm_opportunities|partner_esns|team_request_types)|is_supplier" src/test/java -r` :
    seule reste `TeamEcransTest` (`team_request_types`, tâche 2).
  - Lancer `run.sh InscriptionNonVerifieeTest`, `run.sh RepriseRegistreServiceTest`, `run.sh RapportDoublonsServiceTest`,
    `run.sh CreationCompteDistanteTest`, `run.sh FicheClientEcransTest` : verts.
  - **Discrimination** (à consigner) : commenter provisoirement l'insertion de `liberer_clientAvecUneIntegration_jamaisLibere`
    → le test échoue (la ligne serait libérée) ; remettre l'insertion. Pas de commit de cet essai.
- [ ] **Étape 4 : commit** — `test: les tests du socle n'ecrivent plus dans les tables des modules retires`.

---

### Task 2: migration V24, modèles de courriel, callback de démarrage, test de migration

**Fichiers :**
- Créer : `src/main/resources/db/migration/V24__reduction_socle_suppression_tables.sql` (contenu exact ci-dessous).
- Modifier : `src/main/resources/db/migration/beforeEachMigrate.sql` : supprimer les blocs `sync_conflicts`,
  `sync_outbox_entries` (et son commentaire l. 132), `sync_versions_connues` et toute la partie « Colonnes absentes de V1
  sur une table existante » (`requests`). Garder `comptes_licence`, `etat_licence_locale`, `jetons_client`,
  `licence_serveurs`, `secondary_servers` tels quels. En-tête : il ne complète plus que les tables du module licence
  (et le registre local des serveurs) qu'il manque à V1 ; ajouter : « Les tables des modules retirés (synchronisation
  des tickets, colonnes de `requests`) ne sont plus créées : la V24 les supprime, et un callback qui les recréerait les
  ferait revenir avant chaque migration future. » Renommer la section « Module synchronisation » en « Registre local
  des serveurs (module licence) ».
- Modifier : `src/main/java/com/logicielpourtous/site/features/team/TeamController.java` : supprimer la purge de
  `team_request_types` (l. 81-87), le champ `jdbcTemplate`, son paramètre de constructeur et l'import `JdbcTemplate`.
- Modifier : `src/test/java/com/logicielpourtous/site/features/team/TeamEcransTest.java` : la méthode
  `suppression_d_une_equipe_ayant_encore_des_lignes_team_request_types` devient `suppression_d_une_equipe` (même
  scénario sans l'insertion SQL ; mêmes assertions). Retirer `jdbcTemplate` s'il devient inutile.
- Supprimer : `src/test/java/com/logicielpourtous/site/config/DemarrageTablesMetierAbsentesTest.java` (liste fermée).
- Créer : `src/test/java/com/logicielpourtous/site/config/MigrationV24Test.java`.
- Modifier (**même commit**, voir Hypothèses) : `features/mail/MailTemplateType.java` : garder `PASSWORD_RESET`,
  `REGISTRATION_CONFIRMATION`, `DEMANDE_RATTACHEMENT` (mêmes libellés et variables) ; supprimer les 6 autres.
- Modifier : `features/mail/MailTemplateService.java` : supprimer les 6 `case` correspondants de `buildDefault` et les
  6 constantes `BOOKING_CONFIRMATION_HTML`, `BOOKING_CANCELLATION_HTML`, `TICKET_CREATED_HTML`, `TICKET_REPLY_HTML`,
  `INVOICE_SENT_HTML`, `QUOTE_SENT_HTML` (l. 99-260 environ). Le `switch` reste exhaustif.
- Créer : `src/test/java/com/logicielpourtous/site/features/mail/ModelesCourrielSocleTest.java`
  (`@SpringBootTest @AutoConfigureMockMvc @Transactional`, compte ADMIN comme `ModulesRetiresVague3Test.compte`) :
  `liste_des_modeles_du_socle` : ADMIN, GET `/intra/mail/templates` → 200 ; le corps contient « Réinitialisation du
  mot de passe », « Validation de l'adresse email », « Demande de rattachement à une société » et ne contient ni
  « Confirmation de réservation », ni « Nouveau ticket créé », ni « Facture envoyée », ni « Devis envoyé ».
- Ne pas toucher : `MailTemplateController` (il itère sur `values()` : il ne verra plus que 3 types), les gabarits
  `intra/mail/templates/*` (génériques).

**Contenu exact de la V24** (l'implémenteur le recopie ; seules les mises en forme de commentaires peuvent varier) :

```sql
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
```

Contrôle par commande du contenu (étape 3) : la liste des tables du fichier est exactement celle de l'inventaire.

**Interfaces de `MigrationV24Test`** (`@SpringBootTest @Transactional`, `JdbcTemplate`, `@Qualifier("initDatabase")
CommandLineRunner`) :
- Constantes `TABLES_SUPPRIMEES` (les 75 noms), `TABLES_CONSERVEES` (les 47 noms), `COLONNES_SUPPRIMEES` (les 20).
  Aide `script(String chemin)` qui lit une ressource du classpath (comme `IdentitesSchemaTest:64`).
- `migration_v24_appliquee` : `flyway_schema_history` contient `version = '24'` avec `success`.
- `tables_des_modules_retires_absentes` : `to_regclass('public.' || t)` est NULL pour les 75.
- `tables_du_socle_intactes` : non NULL pour les 47 ; `customers.tenant_id`, `is_customer`, `fiscal_zone` présentes
  (`information_schema.columns`) ; aucune des 20 colonnes ne l'est.
- `modeles_de_courriel_restreints` : `pg_get_constraintdef` de `mail_templates_type_check` contient les 3 types restants
  et aucun des 6 retirés ; aucune ligne d'un type retiré.
- `rejeu_de_la_v24_sans_erreur` : `jdbc.execute(script V24)` deux fois, sans exception ; les assertions précédentes
  restent vraies.
- `v24_sur_une_base_deployee` : dans la transaction du test, reconstituer en miniature une base v1.37 :
  `CREATE TABLE public.products (id BIGINT PRIMARY KEY)`, `public.stock_items (id BIGINT PRIMARY KEY, product_id BIGINT REFERENCES public.products (id))`,
  `public.requests (id BIGINT PRIMARY KEY, customer_id BIGINT REFERENCES public.customers (id), created_by_user_id BIGINT REFERENCES public.users (id))`,
  `public.comments (id BIGINT PRIMARY KEY, content OID)` avec une ligne `lo_from_bytea(0, 'essai'::bytea)` ;
  `ALTER TABLE public.customers ADD COLUMN is_supplier BOOLEAN, ADD COLUMN prospect_status VARCHAR(255) CONSTRAINT customers_prospect_status_check CHECK (prospect_status IN ('NOUVEAU'))` ;
  une fiche `customers` (insérée en SQL, `is_supplier = true`, `prospect_status = 'NOUVEAU'`) référencée par une ligne
  `requests` ; relâcher la contrainte de `mail_templates` et insérer une ligne `QUOTE_SENT`. Relever le nombre de clés
  étrangères **entre tables conservées** (`pg_constraint`, `contype = 'f'`, source et cible dans `TABLES_CONSERVEES`).
  Exécuter le script V24. Attendu : les tables recréées ont disparu ; la fiche existe toujours avec son nom ; les deux
  colonnes ont disparu ; le grand objet n'existe plus (`pg_largeobject_metadata`) ; plus de ligne `QUOTE_SENT` ; même
  nombre de clés étrangères entre tables conservées.
- `callback_ne_recree_aucune_table_retiree` : `jdbc.execute(script beforeEachMigrate.sql)` sans exception ; ensuite
  `sync_conflicts`, `sync_outbox_entries`, `sync_versions_connues`, `requests` restent absentes, et les cinq tables de
  licence présentes.
- `initialisation_au_demarrage` : `initDatabase.run()` sans exception (reprend l'intention de l'ancien
  `DemarrageTablesMetierAbsentesTest`).

- [ ] **Étape 1 : test qui échoue** — écrire `MigrationV24Test` (sans la V24) ; `run.sh MigrationV24Test` :
  `migration_v24_appliquee`, `tables_des_modules_retires_absentes`, `modeles_de_courriel_restreints`,
  `callback_ne_recree_aucune_table_retiree` échouent ; le script V24 introuvable fait échouer les deux tests de rejeu.
  Écrire aussi `ModelesCourrielSocleTest` ; `run.sh ModelesCourrielSocleTest` : FAIL (le corps liste les 9 modèles).
- [ ] **Étape 2 : créer** la V24, **modifier** le callback, `TeamController`, `TeamEcransTest`, `MailTemplateType`,
  `MailTemplateService`, **supprimer** `DemarrageTablesMetierAbsentesTest`.
- [ ] **Étape 3 : vérifier**
  - Liste exacte : `grep -oE "public\.[a-z_]+" src/main/resources/db/migration/V24__reduction_socle_suppression_tables.sql | sed 's/public\.//' | sort -u`
    puis retirer `customers`, `mail_templates`, `comments` (cités hors `DROP TABLE`) et comparer aux 75 noms du tableau
    (`comm` sur deux listes triées) : aucune différence. `comments` figure bien dans le `DROP`.
  - `grep -nE "sync_|requests|sync-id-backfill" src/main/resources/db/migration/beforeEachMigrate.sql` : vide.
  - `grep -rn "team_request_types" src/main/java src/test/java` : vide.
  - `grep -rnE "BOOKING_|TICKET_CREATED|TICKET_REPLY|INVOICE_SENT|QUOTE_SENT" src/main src/test plugins-*/src --include=*.java --include=*.html` :
    vide (seuls V1, V23 et la V24 les citent, en SQL).
  - Lancer `run.sh MigrationV24Test`, `run.sh ModelesCourrielSocleTest`, `run.sh TeamEcransTest`,
    `run.sh ModulesRetiresVague3Test` (son `socle_intact` ouvre `/intra/mail/templates`), `run.sh NotificationRattachementTest`,
    `run.sh ModularityTests` : verts. Le journal du premier lancement montre « Migrating schema "public" to version "24" »
    sur la base locale des tests.
- [ ] **Étape 4 : commit** — `feat: migration V24, suppression des tables, colonnes et modeles de courriel des modules retires`.

---

### Task 3: fin de la branche de connexion Angular

Décision D6. L'intranet Angular (`/app`) n'existe plus depuis la vague 0 ; la branche « connexion venue d'Angular »
renvoie vers une adresse qui n'existe plus. On la retire avec sa propriété. **Le cookie court posé pour les
administrateurs et le personnel n'est pas touché ici** (voir D6 et « Conséquences »).

**Fichiers :**
- Modifier : `features/auth/CustomTenantSuccessHandler.java` : supprimer la constante `ORIGINE_ANGULAR_EN_ATTENTE`
  (et sa javadoc l. 30-35), le champ `@Value("${app.angular.login-redirect…}") angularLoginRedirect` (et sa javadoc
  l. 44-48), la lecture du cookie `oauth_origin` (`fromAngular`, l. 96-98), le bloc `if (fromAngular) {…}` du
  sélecteur (l. 118-122), le paramètre `depuisAngular` de `destinationApresConnexion` et la branche qui renvoyait
  `angularLoginRedirect + "?token=…"` (l. 164-168) ; mettre à jour la javadoc de la méthode. Si `hasCookie` et
  `clearCookie` n'ont plus d'appelant, les supprimer aussi. **Aucune autre destination ne change** (sélecteur,
  `/change-password`, `/accueil`, cookie court).
- Modifier : `features/auth/ChoixSocieteController.java:106-133` : supprimer `depuisAngular` et la lecture de
  l'attribut de session ; adapter l'appel à `destinationApresConnexion` et le commentaire l. 131.
- Modifier : `src/main/resources/application.properties.example:58-62` : supprimer le bloc « Angular intranet » et la
  propriété `app.angular.login-redirect`.
- Modifier : `src/test/java/com/logicielpourtous/site/features/auth/CustomTenantSuccessHandlerSelectionTest.java` :
  supprimer `enAttente_depuisAngular_aucunJetonNiRedirectionAngular` et `depuisAngular_urlAngularAvecJeton` (liste
  fermée), le `ReflectionTestUtils.setField(handler, "angularLoginRedirect", …)` (l. 67) ; adapter les appels à
  `destinationApresConnexion` (un argument de moins).
- Modifier : `src/test/java/com/logicielpourtous/site/features/auth/ChoixSocieteControllerTest.java` : supprimer
  `choisir_apresUneConnexionDepuisAngular_renvoieAAngularAvecUnJetonDeLaSociete` (liste fermée) et le champ
  `angularLoginRedirect` (l. 69-70) ; commentaire l. 162 : « Jeton court portant la société choisie ».
- Ne pas toucher : le nom du bean `angularApiFilterChain` de `SecurityConfig` (simple nom ; le renommer est hors
  périmètre), le cookie `_intra_jwt` et ses tests, `JwtTokenProvider`, `MobileAuthController`.
- Fichier local `application.properties` : sa ligne `app.angular.login-redirect` éventuelle devient une clé inconnue,
  ignorée ; aucune retouche nécessaire (ne pas l'afficher).

- [ ] **Étape 1 : test qui échoue** — dans `CustomTenantSuccessHandlerSelectionTest`, ajouter
  `uneConnexionMarqueeAngular_arriveSurAccueil` : compte d'une seule société, cookie `oauth_origin=angular` sur la
  requête → la redirection est `/accueil` (aujourd'hui : l'adresse Angular avec jeton). `run.sh CustomTenantSuccessHandlerSelectionTest` : FAIL.
- [ ] **Étape 2 : modifier** selon la liste.
- [ ] **Étape 3 : vérifier** — `grep -rniE "angular|oauth_origin|ORIGINE_ANGULAR|login-redirect" src/main src/test --include=*.java --include=*.html --include=*.example --include=*.properties | grep -v "angularApiFilterChain"` :
  vide (le fichier local non suivi n'est compté que par `grep -c`, jamais affiché). Lancer
  `run.sh CustomTenantSuccessHandlerSelectionTest`, `run.sh ChoixSocieteControllerTest`,
  `run.sh ConnexionParDefautAutheliaTest`, `run.sh AuthApiAppartenanceTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `refactor: fin de la branche de connexion Angular`.

---

### Task 4: scripts, propriétés et commentaires orphelins

Tâche de nettoyage sans comportement nouveau (sauf l'affichage de l'écran des comptes de messagerie).

**Fichiers (liste fermée) :**
1. Supprimer : `src/main/resources/migration-reconciliation.sql`, `src/main/resources/migration-fix-duplicates.sql`
   (vérifier d'abord `git grep -n "migration-reconciliation\|migration-fix-duplicates" -- . ':!docs' ':!.superpowers'` : vide).
2. `src/main/resources/application.properties.example` : supprimer `spring.sql.init.mode=always` (l. 77) ; réécrire le
   commentaire l. 78-85 : « Base neuve/vide : tout le schéma vient de Flyway (`db/migration`). V1 (pg_dump d'une base en
   service) crée le schéma de départ ; le callback `beforeEachMigrate.sql` complète les tables du module licence qui lui
   manquent ; V2… s'appliquent ensuite ; la V24 supprime les tables des modules retirés. Aucun script `spring.sql.init`. » ;
   au-dessus de `spring.jpa.hibernate.ddl-auto=validate` : « Sans effet : l'EntityManagerFactory est construite par
   `MultiTenantJpaConfiguration`, qui impose `update` (voir sa javadoc). »
3. `config/MultiTenantJpaConfiguration.java:59-61` : remplacer le commentaire faux par un commentaire vrai (D5) :
   `update` ajoute les tables et colonnes manquantes d'une entité dans `public`, ne supprime ni ne modifie rien ; le
   schéma vient de Flyway ; le passage à `validate` est un chantier distinct (mesure de la vague 4). **Valeur inchangée.**
4. `config/DataInitializer.java:45-46` : commentaire « Retire la contrainte CHECK des types de blocs de page
   (`ddl-auto=update` ne la met pas à jour quand l'énumération s'étend). » ; la ligne `page_blocks` reste.
5. `src/main/resources/application-licence-client.properties`, `application-licence-partenaire.properties`,
   `application-licence-mp.properties` : commentaires seulement. Tout ce qui décrit `app.sync.*`, `RestSyncClient`,
   `SyncOutboxScheduler`, `application-sync-*.properties` ou « faire circuler une vraie Request » est réécrit au présent :
   l'enrôlement (`POST /api/sync/enroll`) et la clé stockée dans `etat_licence_locale` restent ; le moteur de
   synchronisation des tickets a été retiré en v1.37. Aucune clé active n'est modifiée (vérifier
   `git diff -U0 | grep '^[+-][a-z]'` : vide).
6. `features/licence/LicenceBootstrap.java:208-210` : message « Licence obtenue (et inscription auprès du partenaire),
   redémarrez ce serveur pour l'appliquer. » (sans consigne `app.sync.*`). Javadocs l. 22, 38, 47, 67-68, 246.
7. Javadocs (texte seulement) : `features/licence/EtatLicenceLocale.java:17-21,55-58`, `LicenceClient.java:34,43,48`,
   `LicenceDecouverteScheduler.java:21-22,30,52`, `LicenceServeur.java:94`, `SecondaryServer.java:66`,
   `LicenceCles.java:13`. Règle : une phrase qui présente `RestSyncClient`, `SyncOutboxScheduler`, `RequestSyncApplier`
   ou `features.sync` comme présents devient « l'ancien moteur de synchronisation des tickets (retiré en v1.37) » ou
   disparaît si elle n'apporte plus rien. Aucun `{@link}` vers une classe absente. Noms de champs, de colonnes, d'URL
   et d'en-têtes inchangés (contrat réseau).
8. `templates/intra/mail/accounts.html:92-97` : supprimer le bloc « Dernière vérif. / Jamais vérifié ». Les champs IMAP
   restent (D8).
- Ne pas toucher : `shop.base-url` ; `InscriptionSocieteService` (liste des noms usuels, D10) ; `commun/Tenant.java`
  (D7) ; `customers/PublicCustomerController.java:29` (protection inoffensive, laissée) ; tests et javadocs de
  `src/test` (texte historique, dont `EndToEndLicenceTest` `@Disabled`).

- [ ] **Étape 1 :** pas de test rouge (nettoyage) ; noter les sorties des recherches de l'étape 3 **avant** modification.
- [ ] **Étape 2 : modifier** selon la liste.
- [ ] **Étape 3 : vérifier**
  - `grep -rnE "RestSyncClient|SyncOutboxScheduler|RequestSyncApplier|features\.sync|app\.sync\.|application-sync-|sync-id-backfill|spring\.sql\.init" src/main` :
    vide, sauf les mentions explicitement historiques (« retiré en v1.37 ») ; consigner chaque ligne restante.
  - `ls src/main/resources/*.sql` : aucun fichier.
  - Lancer `run.sh LicenceBootstrapTest`, `run.sh SocleDroitsIntraTest` (rend `/intra/mail/accounts`),
    `run.sh CsrfGabaritsTest`, `run.sh ModularityTests` : verts.
- [ ] **Étape 4 : commit** — `chore: scripts SQL manuels, proprietes et commentaires orphelins retires`.

---

### Task 5: script de vérification des serveurs étendu à la V24

Le script `outils/verifier-avant-mise-a-jour.sh` (lecture seule) a servi en vague 3. On lui ajoute ce qui concerne la
V24 et l'on fait afficher, à la fin, la commande de sauvegarde à copier.

**Fichiers :**
- Modifier : `outils/verifier-avant-mise-a-jour.sh`
  - En-tête : « avant une mise à jour (vague 4 : migration V24) ». Les sections existantes restent telles quelles (après
    la V24, leurs requêtes rapportent « table absente : rien à vérifier », ce qui est correct).
  - Variable `TABLES_V24` (les 75 noms, une chaîne `'a','b',…`) et `TABLES_CONNUES` (les 122 de V1-V23 + callback, plus
    `flyway_schema_history`), définies une fois.
  - Nouvelle section `titre 'V24 - Suppression des tables des modules retires'`, avec les requêtes V-1 à V-9 de la
    section « À vérifier sur les serveurs » (mêmes textes), et les verdicts : V-1 lignes > 0 → `INFO` (« ces lignes
    seront supprimées ; elles restent dans la sauvegarde ») ; V-2 ou V-3 non vides → `TRAITER` (« envoyez-moi ce
    résultat avant la mise à jour ») ; V-4 à V-9 → `INFO`.
  - Fin du script (résumé) : afficher les trois lignes de la commande de sauvegarde de la section « Sauvegarde avant
    la mise à jour » (texte, jamais exécutées par le script).
  - Aucune colonne de secret n'est sélectionnée ; aucune valeur de variable d'environnement n'est affichée.

- [ ] **Étape 1 : essai avant modification** — sur la base d'essai locale, en lecture seule :
  `VERIF_SAUTER_DOCKER=1 VERIF_PSQL="psql -X -d site_essai_maj -At" bash outils/verifier-avant-mise-a-jour.sh > <scratchpad>/essai-maj/v4t6-avant.txt`
  (variables de connexion de `essai-maj/env.sh`, jamais affichées).
- [ ] **Étape 2 : modifier** le script.
- [ ] **Étape 3 : vérifier** — `bash -n outils/verifier-avant-mise-a-jour.sh` ; relancer comme à l'étape 1
  (`v4t6-apres.txt`) : la section V24 apparaît, V-1 liste les 75 tables avec leurs volumes, V-2 et V-3 sont vides, aucune
  erreur de requête ; les autres sections sont identiques à `v4t6-avant.txt`. Si une seconde base au schéma V24 existe
  déjà (après la tâche 6, `site_essai_neuve`), relancer dessus : toutes les requêtes V24 rendent « table absente » ou 0.
- [ ] **Étape 4 : commit** — `chore: verification des serveurs avant la V24 et commande de sauvegarde`.

---

### Task 6: contrôle de fin de vague (sans code nouveau)

Tout se fait sur des bases **locales** (`site_essai_maj`, `site_essai_neuve`, `site_essai_flyway`,
`site_essai_restauration`), jamais sur un serveur. Une seule JVM lourde à la fois, arrêtée par son PID ; pas de Maven
pendant qu'une application tourne. Lanceur : `essai-maj/lancer.ps1` (base `site_essai_maj` en dur, port 8197, profil
local, `APP_ROLE=MASTER`, plateforme désactivée) ; pour les autres bases, en faire une copie
`essai-maj/lancer-base.ps1` avec un paramètre `-Base` (scratchpad uniquement). Variables de connexion :
`essai-maj/env.sh` (jamais affichées).

- [ ] **Étape 1 : recherches finales**
  - `grep -rnwE "$(paste -sd'|' <liste des 75 tables>)" src/main/java src/main/resources/templates src/main/resources/static plugins-*/src agent/src nas-package .github Dockerfile` :
    vide (hors `db/migration`).
  - Les outils « liens morts » des vagues 1, 2 et 3 (plans correspondants) : vides.
  - `ls src/main/resources/db/migration` : V1…V24 + `beforeEachMigrate.sql`.
- [ ] **Étape 2 : jar d'arrivée et mesures** — commandes de la tâche 1, étape 1 (avec `clean`) ; copier le jar en
  `essai-maj/site-vague4.jar`. Attendu : **359 Java**, **97 gabarits**, **208 tests** (207 + `MigrationV24Test` +
  `ModelesCourrielSocleTest` − `DemarrageTablesMetierAbsentesTest`). Consigner taille du jar, nombre de classes, et
  vérifier dans le jar : `db/migration/V24__reduction_socle_suppression_tables.sql` présent,
  `migration-reconciliation.sql` et `migration-fix-duplicates.sql` absents.
- [ ] **Étape 3 : semis** — `essai-maj/v4t6-semis.sql` (une transaction, `ON_ERROR_STOP`, données synthétiques, secrets
  factices évidents, rien qui appelle l'extérieur) : **au moins une ligne dans chacune des 75 tables**. Les 48 de la
  vague 3 en ont déjà (`v3t7-semis.sql`, `v3t7-semis-correctif-temoin.sql`) : semer les 27 des vagues 0 à 2 (colonnes
  adaptées aux contraintes réelles : CHECK d'énumérations, clés étrangères vers `customers`, `users`, `teams`,
  `sites`, `tenants`, `admin_modules`, `intra_dashboards`, `products`…), plus : une ligne `mail_templates` pour chacun
  des 6 types retirés qui manquerait (la contrainte V23 les accepte), une fiche `customers` avec les 7 colonnes
  commerciales remplies (la fiche id 4 a déjà les 13 autres), un tenant `p_essaiv4` avec son schéma, sa table
  `contacts` (forme de `TenantManagementService`) et une ligne, et un grand objet de plus dans `comments`. Relever
  `essai-maj/v4t6-avant.txt` : nombre de lignes des 75 tables, des 47 conservées et de `p_essaiv4.contacts`, nombre de
  grands objets (`pg_largeobject_metadata`), valeurs de la fiche (sauf la clé), `pg_dump -s` (`v4t6-schema-avant.sql`).
- [ ] **Étape 4 : sauvegarde de la base d'essai semée, avec les commandes données au propriétaire** (forme locale : `psql`
  et `pg_dump` du poste au lieu de `docker exec site-postgres`, mêmes options) :
  `pg_dump -d site_essai_maj --clean --if-exists > essai-maj/v4t6-sauvegarde.sql` ; contrôles de la section
  « Sauvegarde » (taille, dernière ligne « PostgreSQL database dump complete », nombre de `CREATE TABLE`) ; essai de
  restauration dans `site_essai_restauration` (`createdb`, `psql -v ON_ERROR_STOP=1 -q < …`, compte des tables,
  `dropdb`). Consigner chaque sortie. C'est la preuve que la procédure du propriétaire fonctionne.
- [ ] **Étape 5 : base déployée, deux démarrages de la branche** — démarrer `site-vague4.jar` (journal : « Migrating
  schema "public" to version "24" », puis « Started ») ; relever ; arrêter ; redémarrer (journal : « Schema "public"
  is up to date ») ; relever. Attendu :
  - les 75 tables absentes, les 20 colonnes absentes, aucune ligne de type retiré dans `mail_templates`, plus aucun grand
    objet des commentaires semés ;
  - les 47 tables conservées ont les **mêmes nombres de lignes** qu'avant (sauf `audit_logs`, qui reçoit les connexions,
    et `mail_templates`) ; la fiche semée existe, avec son nom et ses colonnes conservées ; `p_essaiv4.contacts`
    inchangé ;
  - `pg_dump -s` après le 1er et après le 2e démarrage : **identiques** (hors jeton `\restrict`) ;
  - journal sans exception ; seuls les WARN/ERROR connus (`HHH000247`, contrainte de `licence_serveurs`,
    `open-in-view`, `GitHubReleaseClient` sans dépôt).
  - Écrans (administrateur connecté par le formulaire) : `/accueil`, `/intra/users`, `/intra/teams` (supprimer une
    équipe d'essai sans membre → redirection, plus d'erreur), `/intra/customers` et la fiche semée (l'enregistrer sans
    changement), `/intra/mail/templates` (3 modèles), `/intra/mail/accounts`, `/intra/licence/serveurs` → 200 ;
    anonyme `/`, `/register`, `/sitemap.xml` → 200.
- [ ] **Étape 6 : rejeu de la V24 à la main, deux fois** — `psql -d site_essai_maj -v ON_ERROR_STOP=1 -f src/main/resources/db/migration/V24__reduction_socle_suppression_tables.sql`
  deux fois : aucune erreur (seulement des `NOTICE … does not exist, skipping`) ; `pg_dump -s` identique à l'étape 5.
- [ ] **Étape 7 : retour arrière sans restauration (témoin v1.37)** — démarrer `essai-maj/site-v137.jar` sur la base
  migrée : il démarre (Flyway ne retente pas une migration « future » : consigner la ligne du journal) ;
  `/intra/customers`, `/intra/teams`, `/accueil` → 200 ; `/intra/mail/templates` → **consigner le code** (attendu :
  erreur, l'ancienne version veut recréer les 6 modèles et la contrainte le refuse ; c'est la limite documentée dans
  « Retour arrière »). Arrêter.
- [ ] **Étape 8 : retour arrière avec restauration** — restaurer `v4t6-sauvegarde.sql` dans `site_essai_maj` avec la
  commande du propriétaire (forme locale) ; contrôler : les 75 tables reviennent avec **les lignes semées** (comptes
  identiques à `v4t6-avant.txt`), les 20 colonnes et les valeurs de la fiche reviennent, `flyway_schema_history`
  s'arrête à 23 ; démarrer le témoin v1.37 : `/intra/mail/templates` → 200. Arrêter. Enfin, redémarrer une fois
  `site-vague4.jar` sur cette base restaurée : la V24 s'applique à nouveau sans erreur (état final de la base d'essai :
  migrée, à consigner).
- [ ] **Étape 9 : base neuve** — `createdb site_essai_neuve` ; démarrer `site-vague4.jar` dessus (`lancer-base.ps1`) :
  « Successfully applied 24 migrations » ; 47 tables + `flyway_schema_history` dans `public` ; 2e démarrage :
  `pg_dump -s` identique ; `/accueil`, `/intra/mail/templates` → 200 (créer l'administrateur comme le fait le lanceur,
  ou se limiter aux pages anonymes si aucun compte n'existe : consigner). Comparer les tables et colonnes
  (`information_schema.columns`, schéma `public`) de `site_essai_neuve` et de `site_essai_maj` migrée : consigner toute
  différence et son origine (attendu : aucune table de plus ni de moins).
- [ ] **Étape 10 : mesure pour la décision D5** — `createdb site_essai_flyway` ; appliquer **à la main**, dans l'ordre,
  pour chaque fichier `V1` … `V24` : `beforeEachMigrate.sql` puis le fichier (`psql -v ON_ERROR_STOP=1 -f`) ;
  `pg_dump -s site_essai_flyway` contre `pg_dump -s site_essai_neuve` : la différence est ce que `update` ajoute.
  Consigner (« vide » ou la liste des tables/colonnes). Supprimer ensuite `site_essai_flyway`.
- [ ] **Étape 11 :** `run.sh ModularityTests` vert ; le contrôleur pousse la branche ; la CI GitHub (base neuve, suite
  complète) doit être verte — vérifier dans le journal `Tests run:` et `BUILD SUCCESS`.
- [ ] **Étape 12 : mémoire et démarrage** — pendant les étapes 5 et 9, relever le temps « Started SiteApplication in »
  et le RSS 60 s après ; comparer au témoin de la vague 3 (531-545 Mo, ≈ 31-35 s) sans conclure sous la dispersion
  connue (≈ 100 Mo).
  Consigner le tout dans `.superpowers/sdd/<vague-4>/task-6-report.md` (fichier non suivi).

---

## Sauvegarde avant la mise à jour (chaque serveur, 30 secondes)

Précaution simple, à faire juste avant la mise à jour de **chaque** serveur (Maître, VPS, chaque NAS), sur le
serveur lui-même, dans un terminal. Si `sudo` n'est pas nécessaire sur ce serveur, on peut l'enlever des commandes.

```bash
# 1. Sauvegarde complete de la base (fichier dans votre dossier personnel)
umask 077; F=~/sauvegarde-site-avant-v24-$(date +%Y%m%d-%H%M).sql
sudo docker exec site-postgres pg_dump -U site -d site --clean --if-exists > "$F"
chmod 600 "$F"

# 2. Verification (trois lignes a regarder)
ls -lh "$F"                     # la taille doit etre superieure a 0
grep -c 'PostgreSQL database dump complete' "$F"   # doit afficher 1
grep -c '^CREATE TABLE' "$F"    # environ 120 avant la mise a jour
```

Essai de restauration, facultatif (1 minute, dans une base jetable, sans toucher à la vraie) :

```bash
sudo docker exec site-postgres createdb -U site essai_restauration
sudo docker exec -i site-postgres psql -U site -d essai_restauration -q -v ON_ERROR_STOP=1 < "$F"
sudo docker exec site-postgres psql -U site -d essai_restauration -Atc "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'"
sudo docker exec site-postgres dropdb -U site essai_restauration
```

La 3e commande doit afficher environ 120 ; une erreur à la 2e signifie que la sauvegarde est inutilisable : ne pas
mettre à jour, me l'envoyer. Le fichier contient toutes les données du site, y compris des réglages sensibles :
le garder dans le dossier personnel (lisible par vous seul : `chmod 600`), ne pas l'envoyer, et le supprimer après la
durée choisie (D9).

## À vérifier sur les serveurs avant déploiement (Maître, VPS, chaque NAS)

1. Lancer le script mis à jour (tâche 5) : `bash verifier-avant-mise-a-jour.sh`. Toute ligne `[TRAITER]` ou
   `[BLOQUANT]` est à m'envoyer **avant** la mise à jour. Requêtes de la section V24 (lecture seule ; `T` désigne la
   liste des 75 tables de l'inventaire, `'admin_modules', 'intra_widgets', …`) :
   - **V-1 — volume de chaque table supprimée** (information : ces lignes seront supprimées, elles restent dans la
     sauvegarde) :
     `SELECT t, (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM public.%I', t), false, true, '')))[1]::text::bigint FROM unnest(ARRAY[T]) t WHERE to_regclass('public.' || t) IS NOT NULL ORDER BY 2 DESC, 1;`
   - **V-2 — objets d'une autre table qui dépendent d'une table supprimée** (attendu : aucune ligne ; sinon `CASCADE`
     les supprimerait) :
     `SELECT n.nspname || '.' || cl.relname AS table_source, c.conname, ref.relname AS table_supprimee FROM pg_constraint c JOIN pg_class cl ON cl.oid = c.conrelid JOIN pg_namespace n ON n.oid = cl.relnamespace JOIN pg_class ref ON ref.oid = c.confrelid WHERE c.contype = 'f' AND ref.relnamespace = 'public'::regnamespace AND ref.relname = ANY (ARRAY[T]) AND NOT (n.nspname = 'public' AND cl.relname = ANY (ARRAY[T]));`
   - **V-3 — vues qui lisent une table supprimée** (attendu : aucune ligne) :
     `SELECT DISTINCT vn.nspname || '.' || v.relname FROM pg_depend d JOIN pg_rewrite r ON r.oid = d.objid JOIN pg_class v ON v.oid = r.ev_class JOIN pg_namespace vn ON vn.oid = v.relnamespace JOIN pg_class t ON t.oid = d.refobjid WHERE t.relnamespace = 'public'::regnamespace AND t.relname = ANY (ARRAY[T]) AND v.oid <> t.oid;`
   - **V-4 — fiches société dont des valeurs vont disparaître** (information) :
     `SELECT count(*) FROM public.customers WHERE coalesce(is_supplier, false) OR coalesce(is_prospect, false) OR coalesce(is_esn, false) OR num_nonnulls(ninja_organization_id, supplier_api_type, supplier_api_url, supplier_api_client_id, supplier_customer_number, supplier_country_code, supplier_last_sync_at, default_hourly_rate, prospect_status, prospect_source, assigned_commercial_id, assigned_team_id, estimated_value, expected_close_date, prospect_notes, lost_reason) > 0;`
     (sur un serveur où une de ces colonnes n'existe plus ou n'a jamais existé, la requête échoue sans risque).
   - **V-5 — modèles de courriel personnalisés qui vont disparaître** (information ; leur texte reste dans la
     sauvegarde) :
     `SELECT type, updated_at FROM public.mail_templates WHERE type NOT IN ('PASSWORD_RESET', 'REGISTRATION_CONFIRMATION', 'DEMANDE_RATTACHEMENT') ORDER BY type;`
   - **V-6 — grands objets** (information ; ceux des commentaires de tickets seront libérés) :
     `SELECT (SELECT count(*) FROM pg_largeobject_metadata) AS grands_objets, (SELECT count(*) FROM public.comments) AS commentaires;`
   - **V-7 — rôles** (information ; aucun n'est supprimé ; un rôle hors des 8 du socle est à signaler) :
     `SELECT name, type FROM public.roles ORDER BY name;`
   - **V-8 — registre : lignes héritées des anciennes fiches ESN** (information, conservées, D4) :
     `SELECT count(*) FROM public.societes_identites WHERE fiche_type = 'partner_esns';`
   - **V-9 — tables hors inventaire** (information : la V24 ne les touche pas ; à signaler pour un nettoyage ultérieur) :
     `SELECT n.nspname, c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE c.relkind = 'r' AND ((n.nspname = 'public' AND c.relname <> ALL (ARRAY[TABLES_CONNUES])) OR (n.nspname LIKE 'p\_%' AND c.relname <> 'contacts')) ORDER BY 1, 2;`
2. La section S-1 du script (variables d'environnement) reste valable et doit être sans ligne bloquante.
3. Faire la sauvegarde (section précédente) **juste avant** la mise à jour.
4. Ordre de déploiement : le **Maître** d'abord, vérifier qu'il démarre (`/accueil`, `/intra/mail/templates`), puis
   laisser le VPS et les NAS converger (`journalctl -u site-agent -f` sur le VPS). Pendant la bascule bleu-vert,
   l'ancienne couleur (v1.37) continue de servir sur la base déjà migrée : c'est sans danger (voir Retour arrière),
   sauf l'écran des modèles de courriel de l'ancienne couleur, inutilisable pendant ces quelques minutes.
5. Si la V24 échouait sur un serveur, la transaction est annulée (base inchangée), la nouvelle couleur ne démarre pas
   et l'ancienne continue ; m'envoyer le journal du conteneur de la nouvelle couleur.

## Retour arrière (revenir à la v1.37 après la V24)

Deux niveaux, du plus simple au plus complet.

1. **Sans restauration (code seulement).** La v1.37 n'a plus aucune entité sur les tables et colonnes supprimées (vague
   3) et Flyway ignore une migration « future » qu'il ne connaît pas : la v1.37 démarre sur une base passée en V24
   (prouvé en tâche 6, étape 7). On remet donc simplement la v1.37 par le même moyen que la mise à jour : sur le
   Maître, l'image v1.37 ; le VPS et les NAS convergent vers la version du Maître. Limite connue : dans la v1.37,
   l'écran `/intra/mail/templates` est en erreur (elle veut recréer les 6 anciens modèles, la contrainte de la V24 le
   refuse) ; le reste fonctionne. Les données supprimées par la V24 ne reviennent pas.
2. **Avec restauration (données comprises).** À faire seulement si l'on veut récupérer des lignes supprimées. Toute
   écriture faite **depuis** la sauvegarde (inscriptions, connexions, réglages) est perdue.
   ```bash
   sudo systemctl stop site-agent                   # l'agent ne relance plus rien pendant la restauration
   sudo docker ps --format '{{.Names}}'             # noter le conteneur site-18080 ou site-18081 en marche
   sudo docker stop site-18080 site-18081           # un message pour un conteneur absent est sans gravite
   sudo docker exec -i site-postgres psql -U site -d site -q -v ON_ERROR_STOP=1 < ~/sauvegarde-site-avant-v24-AAAAMMJJ-HHMM.sql
   sudo docker exec site-postgres psql -U site -d site -Atc "SELECT max(version::int) FROM flyway_schema_history WHERE version IS NOT NULL"
   ```
   La dernière commande doit afficher `23`. Ensuite, remettre la v1.37 (niveau 1) **avant** de redémarrer l'agent
   (`sudo systemctl start site-agent`) : sinon l'agent reconvergerait vers la version du Maître et rejouerait la V24.
   Sur un serveur qui suit le Maître (VPS, NAS), il faut donc que le Maître soit revenu en v1.37 d'abord, ou garder
   l'agent arrêté et redémarrer le conteneur v1.37 à la main. La commande de restauration a été essayée telle quelle
   (forme locale) en tâche 6, étape 8.

## Décisions à valider par le propriétaire avant l'exécution

- **D1 — V24 directe** (consigne du 2026-12-14) : une seule migration irréversible, précédée d'une sauvegarde de
  30 s par serveur ; pas de tables renommées ni de garde-fou de confirmation.
- **D2 — tables du menu historique et des tableaux de bord** : `admin_modules`, `intra_widgets`,
  `dashboard_module_links`, `intra_dashboards` (et les autres tables de la vague 0) sont **supprimées entièrement**,
  pas seulement vidées de leurs lignes de modules : plus aucun code ne les lit depuis la vague 0.
- **D3 — modèles de courriel** : les 6 modèles des modules retirés sont supprimés (un texte personnalisé est perdu,
  sauf dans la sauvegarde : V-5) et la contrainte ne garde que les 3 types du socle. Conséquence acceptée : en retour
  arrière sans restauration, l'écran des modèles de la v1.37 est en erreur.
- **D4 — registre** : les lignes `societes_identites` héritées des fiches ESN (`fiche_type = 'partner_esns'`) **restent**
  (elles protègent l'unicité des SIREN et dix tables les référencent) ; leur libellé reste le nom du tenant
  propriétaire. Autre option : les supprimer, avec une analyse des références (non recommandé dans cette vague).
- **D5 — Hibernate `update`** : laissé tel quel en vague 4, commentaires rendus vrais, mesure en tâche 6 ; passage à
  `validate` dans un petit chantier distinct si la mesure le permet.
- **D6 — connexion Angular** : la branche de redirection vers Angular et `app.angular.login-redirect` partent. Le cookie
  court posé à la connexion des administrateurs et du personnel (prévu pour l'auto-connexion d'Angular) **reste dans
  cette vague** : le retirer change plusieurs tests de connexion qui s'en servent pour vérifier le jeton ; à traiter
  avec le chantier « connexion / ADMIN-MANAGER ». Autre option : le retirer maintenant (tâche plus longue).
- **D7 — `Tenant.isEsn`, `isClient`, `isVendor`** : conservés (modèle des tenants, sans lien avec le paquet `esn` ;
  le modèle cible « une société + des capacités » les reprendra).
- **D8 — comptes de messagerie** : champs IMAP conservés (le futur plugin support pourra relever les boîtes) ; seul
  l'affichage « Dernière vérif. » disparaît.
- **D9 — conservation des sauvegardes** : proposer 30 jours, puis suppression du fichier (il contient des données
  personnelles des anciennes candidatures ESN et des réglages des modules retirés).
- **D10 — règle de libération des inscriptions** (`InscriptionSocieteService`) : la liste des noms de colonnes usuels
  reste générique et inchangée.

## Ce qui disparaît côté utilisateur (à valider par le propriétaire)

- **Données** : toutes les lignes des 75 tables (sur le Maître et le VPS : seulement les tables de référence semées,
  taux de TVA, catégories d'abonnement, règle de prix, configuration NinjaOne), les 20 colonnes de `customers`, les 6
  modèles de courriel des modules retirés, les grands objets des commentaires de tickets.
- **Écran des modèles de courriel** : 3 modèles au lieu de 9.
- **Écran des comptes de messagerie** : plus de mention « Dernière vérif. / Jamais vérifié ».
- **Connexion** : un ancien lien ou une ancienne application qui posait le cookie `oauth_origin=angular` arrive
  désormais sur l'accueil normal au lieu d'être renvoyé vers `/app/login`.
- Rien d'autre : aucun écran, aucune route ni aucun droit ne change.

## Conséquences à consigner

- **La réduction du site est terminée** côté base : le cœur ne garde que ses 47 tables. Le code et les données
  retirés restent dans l'historique git (étiquettes v1.26 à v1.37) et dans les sauvegardes `pg_dump` du jour.
- **Plus de clés étrangères bloquantes** : supprimer une fiche, un utilisateur, une équipe, un contact, un site, un
  tenant ou un compte de messagerie n'est plus empêché par des lignes de modules retirés (S-6 et M-4 de la vague 3
  levés). La suppression d'une fiche ancienne fournisseur ne donne plus d'erreur 500 pour cette raison.
- **Données personnelles des candidatures ESN** (`subscription_requests`) : supprimées de la base ; présentes dans la
  sauvegarde jusqu'à sa suppression (D9).
- **Retour arrière** : sans restauration, la v1.37 fonctionne sauf l'écran des modèles de courriel ; avec restauration,
  perte des écritures faites depuis la sauvegarde.
- **Hibernate** : la validation de schéma n'est toujours pas réelle (`update` forcé) ; mesure faite (tâche 6,
  étape 10) ; passage à `validate` = chantier distinct.
- **À reprendre plus tard** :
  - cookie court de connexion (Angular) et nom du bean `angularApiFilterChain` (chantier connexion / ADMIN-MANAGER) ;
  - `shop.base-url` à renommer en « URL publique du site » ;
  - lignes `societes_identites` héritées des fiches ESN (D4), à revoir avec le modèle cible des sociétés ;
  - champs IMAP et relève des boîtes, avec le plugin support ;
  - `Tenant.isEsn`/`isClient`/`isVendor`, avec le modèle « société + capacités » ;
  - contrat SDK « fiche société / contact » (décision 11) avant tout plugin support, facturation ou commerce ;
  - mesure mémoire sous charge sur le VPS (objectif ≈ 2 Go : au repos, l'application tient 0,5-0,65 Go).

## Corrections et précisions apportées aux reports des vagues 0 à 3

1. La conception parle de « nettoyer » `admin_modules`, `intra_widgets`, `dashboard_module_links` : ces tables n'ont
   plus d'entité depuis la vague 0 ; elles sont **supprimées** (avec `intra_dashboards`, `dashboard_widget_layouts`,
   `user_dashboard_configs`, `pages`, `category`, `team_request_types`).
2. Nombre réel : **75 tables** (9 + 12 + 6 + 48), pas « les 48 tables de la vague 3 et quelques autres ».
3. `comments.content` est un grand objet (`oid`) : la V24 doit les libérer avant de supprimer la table.
4. `customers.tenant_id` n'est pas mappée par l'entité `Customer` mais elle est lue en SQL : elle **reste**.
5. `beforeEachMigrate.sql` ne crée pas seulement `sync_*` « sur une base neuve » : il s'exécute avant **chaque**
   migration en attente ; sans retouche, il recréerait les tables `sync_*` avant la V25 sur toutes les bases.
6. `DataInitializer` ne touche plus aucune table supprimée depuis la vague 3 : seul un commentaire change.
7. `TeamController` purgeait encore `team_request_types` (vague 0) : code retiré après la V24.
8. Les tests qui écrivaient dans `partner_esns`, `requests`, `client_integrations`, `crm_opportunities`,
   `team_request_types` et `customers.is_supplier` sont adaptés **avant** la V24 (tâche 1) ; ceux de `liberer`
   utilisent une table d'essai créée par le test, ce qui garde les deux chemins de détection.
9. `MailTemplateController.list` **enregistre** les modèles manquants : resserrer la contrainte dans la V24 est ce qui
   protège la nouvelle version contre une ligne recréée par l'ancienne pendant la bascule.
10. `reset-prod-data.sql` avait déjà disparu en vague 0 ; restent `migration-reconciliation.sql` et
    `migration-fix-duplicates.sql`, supprimés ici.
