#!/usr/bin/env bash
# =============================================================================
# verifier-avant-mise-a-jour.sh
#
# Controle en LECTURE SEULE d'un serveur (Maitre, VPS ou NAS) avant une mise a
# jour (vague 4 de la reduction du site : migration V24). Il trouve tout seul : le conteneur de
# l'application (site-18080 ou site-18081), la base (conteneur site-postgres),
# le fichier de reglages app.env et les reglages de l'agent systemd.
#
# Il ne modifie RIEN, n'affiche AUCUN mot de passe, jeton ou cle (seuls les NOMS
# des variables d'environnement sont affiches, jamais leur valeur). A la fin, il
# AFFICHE (sans jamais l'executer) la commande de sauvegarde a lancer a la main.
#
# Utilisation (sur le serveur, en ligne de commande) :
#     bash verif.sh
#
# Variables d'environnement facultatives, POUR LES TESTS LOCAUX UNIQUEMENT :
#   VERIF_PSQL          si definie, remplace la commande psql par defaut
#                       ("docker exec -i site-postgres psql -U site -d site -At").
#                       Exemple : VERIF_PSQL="psql -X -h localhost -U moi -d essai -At"
#                       (la commande doit lire la requete sur son entree standard).
#   VERIF_SAUTER_DOCKER=1   saute la detection de docker et les controles de
#                       l'environnement des conteneurs.
# =============================================================================

set -u

# --- Couleurs : seulement si la sortie est un terminal -----------------------
if [ -t 1 ]; then
  C_ROUGE=$'\033[31m'; C_ORANGE=$'\033[33m'; C_VERT=$'\033[32m'; C_BLEU=$'\033[36m'; C_FIN=$'\033[0m'
else
  C_ROUGE=''; C_ORANGE=''; C_VERT=''; C_BLEU=''; C_FIN=''
fi

NB_BLOQUANT=0
NB_TRAITER=0
NB_VERIFIER=0
NB_INFO=0
NB_OK=0

# --- Affichage ----------------------------------------------------------------
titre() {
  printf '\n-------------------------------------------------------------------------------\n'
  printf '%s\n' "$1"
  printf -- '-------------------------------------------------------------------------------\n'
}

# verdict TYPE TITRE [PHRASE] ; TYPE = OK | TRAITER | BLOQUANT | VERIFIER | INFO
verdict() {
  local etiq couleur
  case "$1" in
    OK)       etiq='[OK]';               couleur=$C_VERT;   NB_OK=$((NB_OK + 1)) ;;
    TRAITER)  etiq='[A TRAITER AVANT]';  couleur=$C_ORANGE; NB_TRAITER=$((NB_TRAITER + 1)) ;;
    BLOQUANT) etiq='[BLOQUANT]';         couleur=$C_ROUGE;  NB_BLOQUANT=$((NB_BLOQUANT + 1)) ;;
    VERIFIER) etiq='[A VERIFIER]';       couleur=$C_ORANGE; NB_VERIFIER=$((NB_VERIFIER + 1)) ;;
    *)        etiq='[INFORMATION]';      couleur=$C_BLEU;   NB_INFO=$((NB_INFO + 1)) ;;
  esac
  printf '%s%s%s %s\n' "$couleur" "$etiq" "$C_FIN" "$2"
  if [ -n "${3:-}" ]; then
    printf '%s\n' "$3" | fold -s -w 74 | sed 's/^/    /'
  fi
}

# Affiche (indente, 15 lignes au plus) le resultat de la derniere requete.
details() {
  if [ -n "$R" ]; then
    printf '%s\n' "$R" | head -n 15 | sed 's/^/        /'
  fi
}

# --- Requetes (lecture seule) -------------------------------------------------
# q lit la requete sur son entree standard (document ici entre apostrophes),
# puis positionne : R (resultat), ERREUR (0/1), ABSENTE (1 si table absente),
# MSG (premiere ligne d'erreur).
q() {
  local sql sortie
  sql=$(cat)
  sortie=$(printf '%s
' "$sql" | "${PSQL[@]}" 2>&1)
  R=$sortie
  ERREUR=0; ABSENTE=0; MSG=''
  if printf '%s
' "$sortie" | grep -qE '^(ERROR|ERREUR|FATAL|psql: error|psql: erreur)'; then
    ERREUR=1
    MSG=$(printf '%s
' "$sortie" | grep -E '^(ERROR|ERREUR|FATAL|psql: error|psql: erreur)' | head -n 1)
    if printf '%s' "$sortie" | grep -qiE 'does not exist|n.existe pas|undefined_table'; then
      ABSENTE=1
    fi
    R=''
  else
    # On retire les messages d'information eventuels de psql (NOTICE, etc.).
    R=$(printf '%s
' "$sortie" | grep -vE '^(NOTICE|AVERTISSEMENT|WARNING)')
  fi
}

# Retourne 0 (vrai) si la requete est inutilisable, apres avoir affiche le verdict.
# Table absente : pas une erreur. Autre erreur : a verifier.
requete_inutilisable() {
  if [ "$ERREUR" -eq 1 ]; then
    if [ "$ABSENTE" -eq 1 ]; then
      verdict OK "$1" "Une table (ou une colonne) concernee n'existe pas sur ce serveur : il n'y a rien a verifier ici."
    else
      verdict VERIFIER "$1" "La requete a echoue (${MSG}). Envoyez-moi cette ligne telle quelle."
    fi
    return 0
  fi
  return 1
}

# Somme de la 2e colonne des lignes dont la 1re colonne correspond a l'expression.
somme_si() {
  printf '%s\n' "$R" | awk -F'|' -v re="$1" '$1 ~ re { s += $2 } END { print s + 0 }'
}

# --- Inventaire de la V24 (une seule fois) -------------------------------------
# Les 75 tables que la migration V24 supprime.
TABLES_V24="'admin_modules','intra_widgets','intra_dashboards','dashboard_module_links','dashboard_widget_layouts',
'user_dashboard_configs','pages','category','team_request_types','blog_posts','booking_configs','booking_config_open_days',
'mail_campaigns','social_network_configs','social_posts','social_post_targets','stock_items','stock_movements',
'chat_conversations','chat_messages','client_integrations','crm_opportunities','prospect_activities',
'commercial_objectives','quotes','quote_lines','ticket_routing_rules','requests','comments','time_entries',
'ticket_attachments','mail_messages','subscriptions','subscription_plans','subscription_categories','ninja_one_config',
'interventions','intervention_applications','intervention_images','appointments','partner_esns','accounting_accounts',
'accounting_batches','accounting_entries','accounting_entry_lines','accounting_journals','fiscal_years',
'qonto_accounting_mappings','qonto_config','qonto_transactions','stripe_accounting_mappings','stripe_transactions',
'invoices','invoice_lines','supplier_invoices','vat_rates','payment_configs','shop_pricing_rules','shop_configs',
'shop_orders','shop_order_lines','shop_price_history','shop_products','shop_vendors','orders','order_lines','products',
'product_categories','supplier_products','platform_connectors','sync_logs','subscription_requests','sync_conflicts',
'sync_outbox_entries','sync_versions_connues'"

# Les 47 tables du socle, qui restent, et la table de Flyway.
TABLES_SOCLE="'administrateur_federe','administrateur_federe_local','administrateur_federe_serveur','appartenances',
'appartenances_roles','audit_logs','comptes_licence','contacts','creation_compte_en_attente','customers',
'demandes_changement_partenaire','demandes_societe_connue','etat_licence_locale','identite_compte',
'identite_creation_en_cours','jetons_client','journal_acces_partenaire','journal_actions_maitre','licence_serveurs',
'liens_clients','mail_accounts','mail_templates','menu_items','modele_droits_partenaire','ordres_deploiement',
'page_blocks','parametres_federation','partenaires_etat','plafonds_client','plateforme_etat_serveur','public_pages',
'rattachement_compte','reglages_compte_unique','reglages_manager','roles','secondary_servers','site_settings','sites',
'societe_capacites','societes_identites','team_members','teams','tenants','theme_journal','theme_reglages','users',
'users_roles','flyway_schema_history'"

# Toutes les tables connues de V1 a V23 (75 + 47) et la table de Flyway.
TABLES_CONNUES="$TABLES_V24,$TABLES_SOCLE"

# =============================================================================
printf 'VERIFICATION AVANT MISE A JOUR (lecture seule : rien n'"'"'est modifie)\n'
printf 'Date : %s\n' "$(date '+%Y-%m-%d %H:%M')"

# --- (1) Detection : sudo, docker, conteneurs ---------------------------------
titre 'Detection du serveur'

SUDO=''
if [ "$(id -u)" -ne 0 ] && [ -z "${VERIF_SAUTER_DOCKER:-}" ]; then
  if command -v sudo >/dev/null 2>&1; then
    SUDO='sudo'
  else
    printf 'Attention : vous n'"'"'etes pas administrateur (root) et sudo est absent.\n'
    printf 'Certaines lectures peuvent echouer.\n'
  fi
fi

CONTENEUR_APP=''
if [ -z "${VERIF_SAUTER_DOCKER:-}" ]; then
  if ! command -v docker >/dev/null 2>&1; then
    printf '\n[BLOQUANT] La commande "docker" est introuvable sur ce serveur.\n'
    printf 'Ce script doit etre lance sur le serveur lui-meme (Maitre, VPS ou NAS).\n'
    printf 'Rien n'"'"'a ete verifie. Envoyez-moi ce message.\n'
    exit 2
  fi
  LISTE_CONTENEURS=$($SUDO docker ps --format '{{.Names}}' 2>&1)
  if [ $? -ne 0 ]; then
    printf '\n[BLOQUANT] Impossible de lister les conteneurs (docker a repondu une erreur).\n'
    printf 'Reponse de docker : %s\n' "$(printf '%s' "$LISTE_CONTENEURS" | head -n 1)"
    printf 'Rien n'"'"'a ete verifie. Envoyez-moi ce message.\n'
    exit 2
  fi
  if ! printf '%s\n' "$LISTE_CONTENEURS" | grep -qx 'site-postgres'; then
    printf '\n[BLOQUANT] Le conteneur de la base de donnees "site-postgres" ne tourne pas ici.\n'
    printf 'Rien n'"'"'a ete verifie. Envoyez-moi ce message.\n'
    exit 2
  fi
  CONTENEUR_APP=$(printf '%s\n' "$LISTE_CONTENEURS" | grep -E '^site-[0-9]+$' | head -n 1)
  printf 'Base de donnees : conteneur site-postgres (en marche)\n'
  if [ -n "$CONTENEUR_APP" ]; then
    printf 'Application     : conteneur %s (en marche)\n' "$CONTENEUR_APP"
  else
    printf 'Application     : aucun conteneur site-<numero> en marche\n'
  fi
  PSQL_TEXTE="${SUDO:+$SUDO }docker exec -i site-postgres psql -U site -d site -At"
else
  printf 'Mode test local : detection de docker sautee.\n'
  PSQL_TEXTE='psql -At'
fi

if [ -n "${VERIF_PSQL:-}" ]; then
  PSQL_TEXTE="$VERIF_PSQL"
  printf 'Commande psql remplacee par VERIF_PSQL (test).\n'
fi
read -r -a PSQL <<<"$PSQL_TEXTE"

q <<'SQL'
SELECT 1;
SQL
if [ "$ERREUR" -eq 1 ] || [ "$R" != "1" ]; then
  printf '\n[BLOQUANT] La base de donnees ne repond pas.\n'
  [ -n "$MSG" ] && printf 'Message : %s\n' "$MSG"
  printf 'Rien n'"'"'a ete verifie. Envoyez-moi ce message.\n'
  exit 2
fi
printf 'La base repond.\n'

# --- (2) S-1 : variables d'environnement --------------------------------------
titre 'S-1 - Reglages qui pourraient empecher le demarrage (noms seulement)'

MOTIF_ENV='^(export )?(SPRING_SQL_INIT[A-Z_]*|SPRING_APPLICATION_JSON|APP_SYNC_[A-Z_]+|SYNC_[A-Z_]+|MINDEE_API_KEY|SHOP_[A-Z_]+|INGRAM_[A-Z_]+|GOOGLE_DOCAI_[A-Z_]+)='

# analyser_noms SOURCE NOMS : un verdict par source, a partir de noms de variables.
analyser_noms() {
  local source=$1 noms=$2 bloquant=0 json=0 autres=''
  local n
  while IFS= read -r n; do
    [ -z "$n" ] && continue
    n=${n%=}
    case "$n" in
      SPRING_SQL_INIT_SCHEMA_LOCATIONS|SPRING_SQL_INIT_SCHEMALOCATIONS) bloquant=1 ;;
      SPRING_APPLICATION_JSON) json=1 ;;
      *) autres="${autres:+$autres, }$n" ;;
    esac
  done <<<"$noms"
  if [ "$bloquant" -eq 1 ]; then
    verdict BLOQUANT "$source : la variable SPRING_SQL_INIT_SCHEMA_LOCATIONS est presente." \
      "La nouvelle version ne demarrera pas. Il faut RETIRER cette variable avant la mise a jour. Ne mettez pas ce serveur a jour tant qu'elle est la."
  fi
  if [ "$json" -eq 1 ]; then
    verdict VERIFIER "$source : la variable SPRING_APPLICATION_JSON est presente." \
      "Elle peut contenir le meme reglage cache. Faites-la verifier avant la mise a jour."
  fi
  if [ -n "$autres" ]; then
    verdict INFO "$source : autres variables trouvees : $autres" \
      "Elles seront simplement ignorees par la nouvelle version. A retirer quand vous voulez, sans urgence."
  fi
  if [ "$bloquant" -eq 0 ] && [ "$json" -eq 0 ] && [ -z "$autres" ]; then
    verdict OK "$source : aucune variable a risque." ""
  fi
}

# a) Environnement reel du conteneur
if [ -n "${VERIF_SAUTER_DOCKER:-}" ]; then
  verdict INFO "Environnement du conteneur : controle saute (mode test local)." ""
elif [ -n "$CONTENEUR_APP" ]; then
  NOMS=$($SUDO docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$CONTENEUR_APP" 2>/dev/null \
    | grep -oE "$MOTIF_ENV" | sed 's/^export //')
  analyser_noms "Environnement reel du conteneur $CONTENEUR_APP" "$NOMS"
else
  verdict VERIFIER "Environnement du conteneur : aucun conteneur d'application (site-<numero>) ne tourne." \
    "Je n'ai pas pu verifier ses variables. Envoyez-moi cette sortie telle quelle."
fi

# b) Fichier de reglages app.env (NAS : /volume1/site-data ; VPS : /var/lib/site-data)
FICHIER_ENV=''
for dossier in "${SITE_NAS_RACINE_DONNEES:-}" /volume1/site-data /var/lib/site-data; do
  [ -z "$dossier" ] && continue
  if $SUDO test -f "$dossier/app.env" 2>/dev/null; then
    FICHIER_ENV="$dossier/app.env"
    break
  fi
done
if [ -n "$FICHIER_ENV" ]; then
  NOMS=$($SUDO grep -oE "$MOTIF_ENV" "$FICHIER_ENV" 2>/dev/null | sed 's/^export //')
  analyser_noms "Fichier de reglages $FICHIER_ENV" "$NOMS"
else
  verdict INFO "Aucun fichier de reglages app.env trouve (ni /volume1/site-data ni /var/lib/site-data)." \
    "C'est normal sur certains serveurs (le Maitre par exemple). Rien a faire."
fi

# c) Reglages systemd de l'agent
DOSSIER_AGENT=/etc/systemd/system/site-agent.service.d
if $SUDO test -d "$DOSSIER_AGENT" 2>/dev/null || $SUDO test -f /etc/systemd/system/site-agent.service 2>/dev/null; then
  NOMS=$($SUDO grep -rhoE 'SPRING_[A-Z_]+' "$DOSSIER_AGENT" /etc/systemd/system/site-agent.service 2>/dev/null | sort -u)
  analyser_noms "Reglages de l'agent (service site-agent)" "$NOMS"
else
  verdict INFO "Pas de service systemd site-agent sur ce serveur." "C'est normal sur certains serveurs. Rien a faire."
fi

# --- S-7 : stripe, vendeurs, commandes, factures ------------------------------
titre 'S-7 - Activite commerciale et comptable en cours'

T='Paiement Stripe (payment_configs)'
q <<'SQL'
SELECT type, active FROM payment_configs ORDER BY type;
SQL
if ! requete_inutilisable "$T"; then
  STRIPE=$(printf '%s\n' "$R" | awk -F'|' 'toupper($1) ~ /STRIPE/ && $2 == "t" { n++ } END { print n + 0 }')
  AUTRE=$(printf '%s\n' "$R" | awk -F'|' 'toupper($1) !~ /STRIPE/ && $2 == "t" { n++ } END { print n + 0 }')
  if [ "$STRIPE" -gt 0 ]; then
    verdict TRAITER "$T : Stripe est ACTIF." \
      "Un point d'acces de notification est configure chez Stripe. Desactivez-le dans le tableau de bord Stripe AVANT la mise a jour, sinon Stripe recevra des erreurs et reessaiera."
    details
  elif [ "$AUTRE" -gt 0 ]; then
    verdict INFO "$T : un autre moyen de paiement est actif." "Pas de Stripe actif. A savoir seulement."
    details
  else
    verdict OK "$T : aucun paiement actif."
  fi
fi

T='Vendeurs de la boutique (shop_vendors)'
q <<'SQL'
SELECT vendor_name, active FROM shop_vendors ORDER BY vendor_name;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' '$2 == "t" { n++ } END { print n + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict TRAITER "$T : $N vendeur(s) actif(s)." \
      "Un tiers appelle l'API boutique avec sa cle, et cette API va disparaitre. Prevenez-le AVANT la mise a jour."
    details
  else
    verdict OK "$T : aucun vendeur actif."
  fi
fi

T='Commandes de la boutique (shop_orders)'
q <<'SQL'
SELECT status, count(*) FROM shop_orders GROUP BY status;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' '$1 !~ /^(DELIVERED|CANCELLED|COMPLETED|REFUNDED|FAILED)$/ { s += $2 } END { print s + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict TRAITER "$T : $N commande(s) pas terminee(s)." \
      "Plus aucun ecran ne les montrera apres la mise a jour. Cloturez-les ou exportez-les AVANT."
    details
  else
    verdict OK "$T : aucune commande ouverte."
  fi
fi

T='Commandes (orders)'
q <<'SQL'
SELECT status, count(*) FROM orders GROUP BY status;
SQL
if ! requete_inutilisable "$T"; then
  N=$(somme_si '^(PENDING|CONFIRMED|IN_PROGRESS)$')
  if [ "$N" -gt 0 ]; then
    verdict TRAITER "$T : $N commande(s) ouverte(s)." \
      "Plus aucun ecran ne les montrera apres la mise a jour. Cloturez-les ou exportez-les AVANT."
    details
  else
    verdict OK "$T : aucune commande ouverte."
  fi
fi

T='Factures clients (invoices)'
q <<'SQL'
SELECT status, count(*), max(due_date) FROM invoices GROUP BY status;
SQL
if ! requete_inutilisable "$T"; then
  N=$(somme_si '^(DRAFT|SENT|OVERDUE)$')
  if [ "$N" -gt 0 ]; then
    verdict TRAITER "$T : $N facture(s) ouverte(s) (brouillon, envoyee ou en retard)." \
      "Plus aucun ecran ne les montrera apres la mise a jour. Encaissez-les, cloturez-les ou exportez-les AVANT."
    details
  else
    verdict OK "$T : aucune facture ouverte."
  fi
fi

T='Factures fournisseurs (supplier_invoices)'
q <<'SQL'
SELECT status, count(*) FROM supplier_invoices GROUP BY status;
SQL
if ! requete_inutilisable "$T"; then
  N=$(somme_si '^(DRAFT|TO_PAY)$')
  if [ "$N" -gt 0 ]; then
    verdict TRAITER "$T : $N facture(s) a payer ou en brouillon." \
      "Plus aucun ecran ne les montrera apres la mise a jour. Payez-les ou exportez-les AVANT."
    details
  else
    verdict OK "$T : aucune facture a payer."
  fi
fi

T='Abonnements (subscriptions)'
q <<'SQL'
SELECT count(*) FILTER (WHERE active) AS actifs, count(*) FILTER (WHERE active AND (enddate IS NULL OR enddate >= current_date)) AS en_cours FROM subscriptions;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' 'NR == 1 { print $2 + 0 }')
  if [ "${N:-0}" -gt 0 ]; then
    verdict INFO "$T : $N abonnement(s) en cours." \
      "Les donnees restent en base mais plus aucun ecran ne les montrera. Exportez ce dont vous avez besoin."
    details
  else
    verdict OK "$T : aucun abonnement en cours."
  fi
fi

T='Interventions a venir (interventions)'
q <<'SQL'
SELECT status, count(*) FROM interventions WHERE scheduled_start >= now() GROUP BY status;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' '{ s += $2 } END { print s + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict INFO "$T : $N a venir." "Plus aucun ecran ne les montrera. Exportez-les si besoin."
    details
  else
    verdict OK "$T : aucune intervention a venir."
  fi
fi

T='Rendez-vous a venir (appointments)'
q <<'SQL'
SELECT status, count(*) FROM appointments WHERE start_at >= now() GROUP BY status;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' '{ s += $2 } END { print s + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict INFO "$T : $N a venir." "Plus aucun ecran ne les montrera. Exportez-les si besoin."
    details
  else
    verdict OK "$T : aucun rendez-vous a venir."
  fi
fi

T='Synchronisation Qonto (qonto_config)'
q <<'SQL'
SELECT count(*) FILTER (WHERE active) AS qonto_actifs, count(*) FILTER (WHERE sync_enabled) AS qonto_synchro FROM qonto_config;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' 'NR == 1 { print ($1 + 0) + ($2 + 0) }')
  if [ "${N:-0}" -gt 0 ]; then
    verdict INFO "$T : Qonto est actif." "Cette synchronisation s'arretera apres la mise a jour. A savoir."
    details
  else
    verdict OK "$T : Qonto n'est pas actif."
  fi
fi

T='Connecteurs de plateformes (platform_connectors)'
q <<'SQL'
SELECT name, active, scheduling_enabled FROM platform_connectors ORDER BY name;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' '$2 == "t" || $3 == "t" { n++ } END { print n + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict INFO "$T : $N connecteur(s) actif(s)." "Ces synchronisations s'arretent apres la mise a jour. A savoir."
    details
  else
    verdict OK "$T : aucun connecteur actif."
  fi
fi

T='NinjaOne (ninja_one_config)'
q <<'SQL'
SELECT enabled FROM ninja_one_config;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk '$1 == "t" { n++ } END { print n + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict INFO "$T : NinjaOne est active." "Cette synchronisation s'arretera apres la mise a jour. A savoir."
  else
    verdict OK "$T : NinjaOne n'est pas active."
  fi
fi

# --- S-5 : synchronisation des tickets ----------------------------------------
titre 'S-5 - Synchronisation des tickets'

T='Envois de synchronisation en attente (sync_outbox_entries)'
q <<'SQL'
SELECT statut, count(*) FROM sync_outbox_entries GROUP BY statut;
SQL
if ! requete_inutilisable "$T"; then
  N=$(somme_si '^EN_ATTENTE$')
  if [ "$N" -gt 0 ]; then
    verdict TRAITER "$T : $N envoi(s) en attente." \
      "Ces envois vers le Maitre recevront une erreur 403 des que le Maitre sera mis a jour. Mettez a jour le Maitre d'abord, puis les autres serveurs rapidement. Ces tickets en attente seront perdus pour la synchronisation (ils restent en base locale)."
    details
  else
    verdict OK "$T : aucun envoi en attente."
  fi
fi

T='Conflits de synchronisation non resolus (sync_conflicts)'
q <<'SQL'
SELECT count(*) FROM sync_conflicts WHERE NOT resolu;
SQL
if ! requete_inutilisable "$T"; then
  N=${R:-0}
  if [ "$N" -gt 0 ] 2>/dev/null; then
    verdict TRAITER "$T : $N conflit(s)." "Reglez ces conflits (ou notez-les) AVANT la mise a jour."
  else
    verdict OK "$T : aucun conflit."
  fi
fi

# --- S-4 : inscriptions d'ESN -------------------------------------------------
titre 'S-4 - Inscriptions d'"'"'ESN'

T='Demandes d'"'"'inscription d'"'"'ESN (subscription_requests)'
q <<'SQL'
SELECT status, count(*), max(requested_at) FROM subscription_requests GROUP BY status;
SQL
if ! requete_inutilisable "$T"; then
  N=$(somme_si '^(PENDING|EN_ATTENTE)$')
  TOTAL=$(printf '%s\n' "$R" | awk -F'|' '{ s += $2 } END { print s + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict TRAITER "$T : $N demande(s) en attente." \
      "Plus aucun ecran ne permettra de les approuver. Repondez aux demandeurs AVANT la mise a jour."
    details
  elif [ "$TOTAL" -gt 0 ]; then
    verdict INFO "$T : $TOTAL demande(s) deja traitee(s)." \
      "Elles restent en base sans ecran (nom, e-mail, telephone) : donnee personnelle a purger plus tard ou a documenter."
    details
  else
    verdict OK "$T : aucune demande."
  fi
fi

# --- S-3 : courriels ----------------------------------------------------------
titre 'S-3 - Courriels'

T='Expediteur des courriels systeme (mail_accounts)'
q <<'SQL'
SELECT name, auth_type FROM mail_accounts WHERE active ORDER BY name LIMIT 1;
SQL
if ! requete_inutilisable "$T"; then
  AUTH=$(printf '%s\n' "$R" | awk -F'|' 'NR == 1 { print $2 }')
  if [ -z "$R" ]; then
    verdict INFO "$T : aucun compte de messagerie actif." \
      "Aucun courriel systeme (verification d'inscription, mot de passe) ne peut partir. Rien a faire pour la mise a jour."
  elif printf '%s' "$AUTH" | grep -qE 'OAUTH2'; then
    verdict TRAITER "$T : le compte expediteur utilise une connexion OAuth ($AUTH)." \
      "Apres la mise a jour, le jeton de ce compte ne sera renouvele qu'a l'envoi. Sur un serveur qui n'envoie aucun courriel pendant tres longtemps, il peut expirer et les courriels cesseront de partir sans message d'erreur. Prevoyez un compte SMTP pour l'expediteur, ou une reconnexion reguliere du compte OAuth."
  else
    verdict OK "$T : connexion par mot de passe (SMTP), rien a faire."
  fi
fi

T='Comptes de messagerie actifs (mail_accounts)'
q <<'SQL'
SELECT id, name, provider, auth_type, user_id, last_checked FROM mail_accounts WHERE active ORDER BY name;
SQL
if ! requete_inutilisable "$T"; then
  if [ -n "$R" ]; then
    verdict INFO "$T" "Ne DESACTIVEZ aucun compte pour arreter la releve : ils servent aussi a l'envoi."
    details
  else
    verdict OK "$T : aucun compte actif."
  fi
fi

T='Courriels recus ces 30 derniers jours (mail_messages)'
q <<'SQL'
SELECT count(*) FROM mail_messages WHERE direction = 'INBOUND' AND processed_at > now() - interval '30 days';
SQL
if ! requete_inutilisable "$T"; then
  if [ "${R:-0}" -gt 0 ] 2>/dev/null; then
    verdict INFO "$T : $R courriel(s)." \
      "Apres la mise a jour, les nouveaux courriels entrants ne seront plus lus ni transformes en tickets."
  else
    verdict OK "$T : aucun, rien a perdre."
  fi
fi

# --- S-8 : liens et pages publiques -------------------------------------------
titre 'S-8 - Liens de menu et pages publiques vers des ecrans retires'

T='Liens de menu (menu_items)'
q <<'SQL'
SELECT id, label, url FROM menu_items WHERE url ~ '/(boutique|public/demande|register/confirm)(/|$|\?)' OR url ~ '/intra/(tickets|accounting|invoices|orders|shop|products|suppliers|supplier-invoices|sync|interventions|marketplace|appointments|esns|subscriptions|devices|payment|vat-rates|registrations)(/|$|\?)' OR url ~ '/espace/devices(/|$|\?)';
SQL
if ! requete_inutilisable "$T"; then
  if [ -n "$R" ]; then
    verdict INFO "$T : des liens menent a des ecrans qui n'existeront plus." \
      "Ils menent a \"page introuvable\". Retirez-les dans l'editeur du site (avant ou juste apres la mise a jour)."
    details
  else
    verdict OK "$T : aucun lien concerne."
  fi
fi

T='Blocs de pages publiques (page_blocks)'
q <<'SQL'
SELECT p.slug, p.published, b.id FROM page_blocks b JOIN public_pages p ON p.id = b.page_id WHERE b.content ~* '(/(boutique|public/demande|register/confirm|api/stripe|api/v1/shop|espace/devices)\y|/intra/(tickets|accounting|invoices|orders|shop|products|suppliers|supplier-invoices|sync|interventions|marketplace|appointments|esns|subscriptions|devices|payment|vat-rates|registrations)\y)';
SQL
if ! requete_inutilisable "$T"; then
  if [ -n "$R" ]; then
    verdict INFO "$T : des pages contiennent des liens vers des ecrans retires." \
      "Retirez ces liens dans l'editeur du site (avant ou juste apres la mise a jour)."
    details
  else
    verdict OK "$T : aucun bloc concerne."
  fi
fi

T='Pages "boutique" et "demande" (public_pages)'
q <<'SQL'
SELECT slug, published FROM public_pages WHERE slug IN ('boutique', 'demande');
SQL
if ! requete_inutilisable "$T"; then
  PUB=$(printf '%s\n' "$R" | awk -F'|' '$1 == "boutique" && $2 == "t" { n++ } END { print n + 0 }')
  if [ "$PUB" -gt 0 ]; then
    verdict TRAITER "$T : une page publiee de slug \"boutique\" existe." \
      "Elle etait masquee par l'ancienne boutique et DEVIENDRA VISIBLE au public apres la mise a jour. Depubliez-la d'abord si vous ne voulez pas qu'elle apparaisse."
    details
  elif [ -n "$R" ]; then
    verdict INFO "$T : une page de ce nom existe (non publiee)." "Rien a faire tant qu'elle reste non publiee."
    details
  else
    verdict OK "$T : aucune page de ce nom."
  fi
fi

# --- S-2, S-6, S-9 : informations ---------------------------------------------
titre 'S-2, S-6, S-9 - Informations (ne bloquent pas)'

T='Tickets (requests)'
q <<'SQL'
SELECT status, count(*), max(createdat) FROM requests GROUP BY status ORDER BY status;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' '{ s += $2 } END { print s + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict INFO "$T : $N ticket(s) en base." \
      "Ils resteront en base mais plus aucun ecran ne les montrera. Exportez ce dont vous avez besoin avant."
    details
  else
    verdict OK "$T : aucun ticket."
  fi
fi

T='Suppressions qui seront bloquees (S-6)'
q <<'SQL'
SELECT 'fiches' AS cible, count(DISTINCT x) FROM (
    SELECT customer_id AS x FROM requests UNION ALL SELECT customer_id FROM orders UNION ALL SELECT customer_id FROM invoices
    UNION ALL SELECT customer_id FROM subscriptions UNION ALL SELECT customer_id FROM interventions
    UNION ALL SELECT customer_id FROM appointments UNION ALL SELECT customer_id FROM shop_orders
    UNION ALL SELECT customer_id FROM shop_vendors UNION ALL SELECT vendor_id FROM shop_products
    UNION ALL SELECT customer_id FROM platform_connectors UNION ALL SELECT supplier_id FROM supplier_products) a WHERE x IS NOT NULL
UNION ALL
SELECT 'utilisateurs', count(DISTINCT x) FROM (
    SELECT created_by_user_id AS x FROM requests UNION ALL SELECT assigned_to_user_id FROM requests
    UNION ALL SELECT author_id FROM comments UNION ALL SELECT author_id FROM time_entries
    UNION ALL SELECT uploaded_by_user_id FROM ticket_attachments UNION ALL SELECT assigned_to_id FROM orders
    UNION ALL SELECT created_by_id FROM invoices UNION ALL SELECT technician_id FROM interventions
    UNION ALL SELECT assigned_to_id FROM appointments) b WHERE x IS NOT NULL
UNION ALL
SELECT 'equipes', count(DISTINCT x) FROM (SELECT assigned_team_id AS x FROM requests UNION ALL SELECT team_id FROM orders) c WHERE x IS NOT NULL
UNION ALL
SELECT 'contacts', count(DISTINCT x) FROM (SELECT contact_id AS x FROM requests UNION ALL SELECT contact_id FROM appointments) d WHERE x IS NOT NULL
UNION ALL
SELECT 'sites', count(DISTINCT site_id) FROM requests WHERE site_id IS NOT NULL
UNION ALL
SELECT 'comptes de messagerie', count(DISTINCT account_id) FROM mail_messages WHERE account_id IS NOT NULL;
SQL
if [ "$ERREUR" -eq 1 ] && [ "$ABSENTE" -eq 1 ]; then
  verdict INFO "$T : non calculable ici." \
    "Une des tables concernees n'existe pas sur ce serveur (sans danger). Le calcul exact est donc impossible, ce n'est pas bloquant."
elif ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' '{ s += $2 } END { print s + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict INFO "$T : certaines fiches, utilisateurs, equipes, contacts, sites ou comptes sont encore references." \
      "Ils ne pourront plus etre supprimes (erreur 500 sur le bouton Supprimer) jusqu'a la vague 4. Rien n'est perdu : ne les supprimez simplement pas d'ici la."
    details
  else
    verdict OK "$T : aucune suppression bloquee."
  fi
fi

T='Fiches de societes concernees par la purge (customers)'
q <<'SQL'
SELECT count(*) FILTER (WHERE is_supplier) AS fournisseurs, count(*) FILTER (WHERE is_prospect) AS prospects, count(*) FILTER (WHERE is_esn) AS esn, count(*) FILTER (WHERE ninja_organization_id IS NOT NULL) AS liees_ninjaone, count(*) FILTER (WHERE is_customer = false) AS non_clientes, count(*) FILTER (WHERE is_customer = false AND NOT coalesce(is_prospect, false) AND NOT coalesce(is_esn, false)) AS masquees_aujourd_hui FROM customers;
SQL
if ! requete_inutilisable "$T"; then
  N=$(printf '%s\n' "$R" | awk -F'|' 'NR == 1 { print ($1 + 0) + ($2 + 0) + ($3 + 0) + ($4 + 0) + ($5 + 0) + ($6 + 0) }')
  if [ "${N:-0}" -gt 0 ]; then
    verdict INFO "$T : des fiches sont concernees." \
      "Colonnes dans l'ordre : fournisseurs, prospects, ESN, liees a NinjaOne, non clientes, masquees aujourd'hui. Les fiches masquees APPARAITRONT apres la mise a jour ; leur bouton Supprimer peut echouer : c'est attendu, ne rien faire."
    details
  else
    verdict OK "$T : aucune fiche concernee."
  fi
fi

# --- S-0 : tables presentes ---------------------------------------------------
titre 'S-0 - Tables presentes sur ce serveur et nombre de lignes'

T='Volume des tables'
q <<'SQL'
SELECT t, (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM public.%I', t), false, true, '')))[1]::text::bigint AS lignes
FROM unnest(ARRAY['requests','comments','time_entries','ticket_attachments','mail_messages','subscriptions','subscription_plans',
  'subscription_categories','ninja_one_config','interventions','intervention_applications','intervention_images','appointments',
  'partner_esns','accounting_accounts','accounting_batches','accounting_entries','accounting_entry_lines','accounting_journals',
  'fiscal_years','qonto_accounting_mappings','qonto_config','qonto_transactions','stripe_accounting_mappings','stripe_transactions',
  'invoices','invoice_lines','supplier_invoices','vat_rates','payment_configs','shop_pricing_rules','shop_configs','shop_orders',
  'shop_order_lines','shop_price_history','shop_products','shop_vendors','orders','order_lines','products','product_categories',
  'supplier_products','platform_connectors','sync_logs','subscription_requests','sync_conflicts','sync_outbox_entries',
  'sync_versions_connues']) t
WHERE to_regclass('public.' || t) IS NOT NULL ORDER BY 2 DESC, 1;
SQL
if ! requete_inutilisable "$T"; then
  verdict INFO "$T (table | nombre de lignes)" "Une table absente de cette liste n'a jamais existe ici."
  R=$(printf '%s\n' "$R" | head -n 60)
  printf '%s\n' "$R" | sed 's/^/        /'
fi

# --- V24 : suppression des tables des modules retires -------------------------
titre 'V24 - Suppression des tables des modules retires'

T='V-1 Volume de chaque table qui sera supprimee'
q <<SQL
SELECT t, (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM public.%I', t), false, true, '')))[1]::text::bigint
FROM unnest(ARRAY[$TABLES_V24]) t WHERE to_regclass('public.' || t) IS NOT NULL ORDER BY 2 DESC, 1;
SQL
if ! requete_inutilisable "$T"; then
  NB_TABLES=$(printf '%s\n' "$R" | grep -c '|')
  N=$(printf '%s\n' "$R" | awk -F'|' '{ s += $2 } END { print s + 0 }')
  if [ "$N" -gt 0 ]; then
    verdict INFO "$T : $NB_TABLES table(s) presente(s), $N ligne(s) au total." \
      "Ces lignes seront supprimees par la mise a jour ; elles restent dans la sauvegarde. Format : table | nombre de lignes."
    printf '%s\n' "$R" | head -n 80 | sed 's/^/        /'
  elif [ "$NB_TABLES" -gt 0 ]; then
    verdict INFO "$T : $NB_TABLES table(s) presente(s), toutes vides." "Rien ne sera perdu."
  else
    verdict OK "$T : aucune de ces tables n'existe ici (migration deja appliquee ?)."
  fi
fi

T='V-2 Objets d'"'"'une autre table qui dependent d'"'"'une table supprimee (cles etrangeres)'
q <<SQL
SELECT n.nspname || '.' || cl.relname AS table_source, c.conname, ref.relname AS table_supprimee FROM pg_constraint c JOIN pg_class cl ON cl.oid = c.conrelid JOIN pg_namespace n ON n.oid = cl.relnamespace JOIN pg_class ref ON ref.oid = c.confrelid WHERE c.contype = 'f' AND ref.relnamespace = 'public'::regnamespace AND ref.relname = ANY (ARRAY[$TABLES_V24]) AND NOT (n.nspname = 'public' AND cl.relname = ANY (ARRAY[$TABLES_V24]));
SQL
if ! requete_inutilisable "$T"; then
  if [ -n "$R" ]; then
    verdict TRAITER "$T : des tables conservees (ou d'un autre schema) pointent vers des tables supprimees." \
      "Envoyez-moi ce resultat avant la mise a jour (la suppression en cascade les emporterait)."
    details
  else
    verdict OK "$T : aucune."
  fi
fi

T='V-3 Vues qui lisent une table supprimee'
q <<SQL
SELECT DISTINCT vn.nspname || '.' || v.relname FROM pg_depend d JOIN pg_rewrite r ON r.oid = d.objid JOIN pg_class v ON v.oid = r.ev_class JOIN pg_namespace vn ON vn.oid = v.relnamespace JOIN pg_class t ON t.oid = d.refobjid WHERE t.relnamespace = 'public'::regnamespace AND t.relname = ANY (ARRAY[$TABLES_V24]) AND v.oid <> t.oid;
SQL
if ! requete_inutilisable "$T"; then
  if [ -n "$R" ]; then
    verdict TRAITER "$T : des vues dependent des tables supprimees." \
      "Envoyez-moi ce resultat avant la mise a jour."
    details
  else
    verdict OK "$T : aucune."
  fi
fi

T='V-4 Fiches societe dont des valeurs vont disparaitre (customers)'
q <<'SQL'
SELECT count(*) FROM public.customers WHERE coalesce(is_supplier, false) OR coalesce(is_prospect, false) OR coalesce(is_esn, false) OR num_nonnulls(ninja_organization_id, supplier_api_type, supplier_api_url, supplier_api_client_id, supplier_customer_number, supplier_country_code, supplier_last_sync_at, default_hourly_rate, prospect_status, prospect_source, assigned_commercial_id, assigned_team_id, estimated_value, expected_close_date, prospect_notes, lost_reason) > 0;
SQL
if ! requete_inutilisable "$T"; then
  if [ "${R:-0}" -gt 0 ] 2>/dev/null; then
    verdict INFO "$T : $R fiche(s) concernee(s)." \
      "Les colonnes fournisseur, prospect, ESN, NinjaOne et commerciales seront supprimees ; leurs valeurs restent dans la sauvegarde."
  else
    verdict OK "$T : aucune fiche concernee."
  fi
fi

T='V-5 Modeles de courriel personnalises qui vont disparaitre (mail_templates)'
q <<'SQL'
SELECT type, updated_at FROM public.mail_templates WHERE type NOT IN ('PASSWORD_RESET', 'REGISTRATION_CONFIRMATION', 'DEMANDE_RATTACHEMENT') ORDER BY type;
SQL
if ! requete_inutilisable "$T"; then
  if [ -n "$R" ]; then
    verdict INFO "$T : des modeles d'un type retire existent." \
      "Ces lignes seront supprimees ; leur texte reste dans la sauvegarde."
    details
  else
    verdict OK "$T : aucun modele d'un type retire."
  fi
fi

T='V-6 Grands objets (commentaires de tickets)'
q <<'SQL'
SELECT (SELECT count(*) FROM pg_largeobject_metadata) AS grands_objets, (SELECT count(*) FROM public.comments) AS commentaires;
SQL
if ! requete_inutilisable "$T"; then
  verdict INFO "$T : grands objets | commentaires = $R" \
    "Les grands objets des commentaires seront liberes par la migration (lo_unlink) avant la suppression de la table."
fi

T='V-6 bis Proprietaire des grands objets des commentaires'
q <<'SQL'
SELECT pg_get_userbyid(m.lomowner), count(*), (m.lomowner = (SELECT oid FROM pg_roles WHERE rolname = current_user)) FROM pg_largeobject_metadata m WHERE m.oid IN (SELECT content FROM public.comments WHERE content IS NOT NULL) GROUP BY m.lomowner ORDER BY 1;
SQL
if ! requete_inutilisable "$T"; then
  if [ -z "$R" ]; then
    verdict OK "$T : aucun grand objet rattache a un commentaire."
  else
    AUTRES=$(printf '%s\n' "$R" | awk -F'|' '$3 != "t" { s += $2 } END { print s + 0 }')
    if [ "$AUTRES" -gt 0 ]; then
      verdict TRAITER "$T : $AUTRES grand objet(s) n'appartiennent pas au role de connexion de l'application." \
        "La migration appelle lo_unlink, qui exige d'etre proprietaire du grand objet (ou super-utilisateur) : elle pourrait echouer. Envoyez-moi ce resultat avant la mise a jour. Format : proprietaire | nombre | appartient au role de connexion (t/f)."
      details
    else
      verdict INFO "$T : tous appartiennent au role de connexion de l'application." \
        "La migration pourra les liberer. Format : proprietaire | nombre | appartient au role de connexion (t/f)."
      details
    fi
  fi
fi

T='V-7 Roles (aucun n'"'"'est supprime)'
q <<'SQL'
SELECT name, type FROM public.roles ORDER BY name;
SQL
if ! requete_inutilisable "$T"; then
  HORS=$(printf '%s\n' "$R" | awk -F'|' '$1 !~ /^ROLE_(ADMIN|USER|TECHNICIEN|COMMERCIAL|MARKETING|COMPTABLE|GESTIONNAIRE|CLIENT)$/ && $1 != "" { n = n (n == "" ? "" : ", ") $1 } END { print n }')
  if [ -n "$HORS" ]; then
    verdict INFO "$T : role(s) hors des 8 du socle : $HORS" \
      "Aucun role n'est supprime par la migration. A signaler pour un nettoyage ulterieur."
  else
    verdict OK "$T : uniquement les 8 roles du socle."
  fi
  details
fi

T='V-8 Registre : lignes heritees des anciennes fiches ESN (societes_identites)'
q <<'SQL'
SELECT count(*) FROM public.societes_identites WHERE fiche_type = 'partner_esns';
SQL
if ! requete_inutilisable "$T"; then
  verdict INFO "$T : ${R:-0} ligne(s)." "Elles sont conservees par la migration."
fi

T='V-9 Tables hors inventaire'
q <<SQL
SELECT n.nspname, c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE c.relkind = 'r' AND ((n.nspname = 'public' AND c.relname <> ALL (ARRAY[$TABLES_CONNUES])) OR (n.nspname LIKE 'p\_%' AND c.relname <> 'contacts')) ORDER BY 1, 2;
SQL
if ! requete_inutilisable "$T"; then
  if [ -n "$R" ]; then
    verdict INFO "$T : des tables inconnues existent." \
      "La migration ne les touche pas. A signaler pour un nettoyage ulterieur. Format : schema | table."
    details
  else
    verdict OK "$T : aucune."
  fi
fi

# --- (4) Resume ---------------------------------------------------------------
printf '\n===============================================================================\n'
printf 'RESUME\n'
printf '===============================================================================\n'
printf '  [BLOQUANT]          : %s\n' "$NB_BLOQUANT"
printf '  [A TRAITER AVANT]   : %s\n' "$NB_TRAITER"
printf '  [A VERIFIER]        : %s\n' "$NB_VERIFIER"
printf '  [INFORMATION]       : %s\n' "$NB_INFO"
printf '  [OK]                : %s\n' "$NB_OK"
printf '\n'
if [ "$NB_BLOQUANT" -eq 0 ] && [ "$NB_TRAITER" -eq 0 ] && [ "$NB_VERIFIER" -eq 0 ]; then
  printf '%sVous pouvez mettre ce serveur a jour.%s\n' "$C_VERT" "$C_FIN"
else
  printf '%sNe mettez PAS ce serveur a jour tant que les points [BLOQUANT], [A TRAITER AVANT] et [A VERIFIER] ci-dessus ne sont pas regles.%s\n' "$C_ROUGE" "$C_FIN" | fold -s -w 78
fi
printf '\nEnvoyez-moi cette sortie en entier (elle ne contient ni mot de passe ni cle).\n'
printf '\n-------------------------------------------------------------------------------\n'
printf 'SAUVEGARDE A FAIRE JUSTE AVANT LA MISE A JOUR (texte seulement : ce script\n'
printf 'ne lance rien ; a copier et lancer a la main sur le serveur)\n'
printf -- '-------------------------------------------------------------------------------\n'
printf '%s\n' 'umask 077; F=~/sauvegarde-site-avant-v24-$(date +%Y%m%d-%H%M).sql'
printf '%s\n' 'sudo docker exec site-postgres pg_dump -U site -d site --clean --if-exists > "$F" && chmod 600 "$F"'
printf '%s\n' 'ls -lh "$F"; grep -c '"'"'PostgreSQL database dump complete'"'"' "$F"; grep -c '"'"'^CREATE TABLE'"'"' "$F"'
printf 'Attendu : taille non nulle, puis 1 (dump complete),\n'
printf 'puis environ 120 tables. Sans sudo necessaire, retirez "sudo".\n'
exit 0
