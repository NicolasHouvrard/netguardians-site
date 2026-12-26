#!/bin/bash
# Mise a jour manuelle du site (Maitre) : sudo maj-site.sh vX.Y[.Z] [-y]
# Telecharge l'image AVANT d'arreter quoi que ce soit, sauvegarde, remplace le conteneur, attend la sante (10 minutes au plus)
# et revient a l'ancien conteneur en cas d'echec. Installation : /usr/local/sbin/maj-site.sh (chmod 700).
# A adapter : proprietaire de l'image, noms des dossiers et de la base, port. Aucun secret ici (les secrets sont des fichiers montes).
set -euo pipefail
[ "$(id -u)" -eq 0 ] || { echo "À lancer avec sudo." >&2; exit 1; }
V="${1:-}"; OUI="${2:-}"
[[ "$V" =~ ^v[0-9]+\.[0-9]+(\.[0-9]+)?$ ]] || { echo "Usage : sudo maj-site.sh vX.Y[.Z] [-y]" >&2; exit 1; }
IMG="ghcr.io/nicolashouvrard/site:$V"; N=site-18080; ANC=site-18080-ancien; D=/var/lib/site-data
LOG=/var/log/maj-site.log
journal() { echo "$(date '+%F %T') $*" | tee -a "$LOG"; }

ACTUELLE=$(docker inspect "$N" --format '{{.Config.Image}}')
[ "$ACTUELLE" != "$IMG" ] || { echo "Déjà en $V."; exit 0; }
journal "Mise à jour $ACTUELLE -> $IMG"

# 1. rien n'est arrete tant que l'image n'est pas telechargee
docker pull "$IMG"
[ "$(df --output=avail -BG / | tail -1 | tr -dc 0-9)" -ge 3 ] || { echo "Moins de 3 Go libres." >&2; exit 1; }

# 2. confirmation
if [ "$OUI" != "-y" ]; then
  read -r -p "Remplacer $ACTUELLE par $IMG (coupure d'environ 3 minutes) ? [o/N] " R
  [ "$R" = "o" ] || { echo "Abandon."; exit 1; }
fi

# 3. sauvegarde obligatoire
/usr/local/sbin/sauvegarde-site.sh

# 4. echange du conteneur
OPTS=(-d --name "$N" --network host --restart unless-stopped
  -v "$D/.app-db-password:/run/secrets-app/DATABASE_PASSWORD:ro"
  -v "$D/.app-jwt-secret:/run/secrets-app/app.jwt.secret:ro"
  -v "$D/.app-crypto-key:/run/secrets-app/app.crypto.key:ro"
  -v "$D/.app-crypto-salt:/run/secrets-app/app.crypto.salt:ro"
  --env-file "$D/app.env"
  -v "$D/plateforme-plugins:/var/lib/site/plugins"
  -v "$D/plateforme-depot:/var/lib/site/depot-plugins"
  -e APP_PLATEFORME_DEPOTMAITRE=/var/lib/site/depot-plugins
  -e SERVER_PORT=18080 -e SERVER_ADDRESS=127.0.0.1
  -e SPRING_CONFIG_IMPORT=configtree:/run/secrets-app/ -e SPRING_PROFILES_ACTIVE=prod
  -e DATABASE_URL=jdbc:postgresql://127.0.0.1:15432/site -e DATABASE_USERNAME=site)
docker stop "$N"
docker rm -f "$ANC" 2>/dev/null || true
docker rename "$N" "$ANC"
docker run "${OPTS[@]}" "$IMG"

# 5. attente de la sante (10 minutes au plus), sinon retour arriere
OK=0
for i in $(seq 1 60); do
  sleep 10
  [ "$(docker inspect -f '{{.State.Running}}' "$N" 2>/dev/null || echo false)" = "true" ] || break
  if curl -sf --max-time 5 http://127.0.0.1:18080/actuator/health | grep -q '"status":"UP"'; then OK=1; break; fi
done
if [ "$OK" -ne 1 ]; then
  journal "ÉCHEC : le nouveau site ne répond pas, retour arrière."
  docker logs --tail 30 "$N" 2>&1 | tee -a "$LOG" > /dev/null || true
  docker rm -f "$N" || true
  docker rename "$ANC" "$N"
  docker start "$N"
  journal "Ancien conteneur remis ($ACTUELLE). Si des migrations avaient déjà été appliquées, restaurer la base depuis la sauvegarde du jour avant de réessayer."
  exit 1
fi
journal "OK : $IMG en service."
