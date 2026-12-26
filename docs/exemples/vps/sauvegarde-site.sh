#!/bin/bash
# Sauvegarde quotidienne chiffree du Maitre (base, Authelia + lldap, cles du site).
# Installation : /usr/local/sbin/sauvegarde-site.sh (chmod 700), declenchement par /etc/cron.d (voir docs/exploitation-vps.md).
# Aucun secret ici : la phrase de passe est lue dans un fichier reserve a root (jamais dans le depot).
set -euo pipefail
D=$(date +%F); R=/home/ubuntu/sauvegardes; P=/root/.sauvegarde-phrase
umask 077; mkdir -p "$R"
chiffrer() { gpg --batch --yes --pinentry-mode loopback --passphrase-file "$P" --symmetric --cipher-algo AES256 -o "$1"; }

docker exec site-postgres sh -c 'pg_dump -U "$POSTGRES_USER" -Fc site' | chiffrer "$R/site-$D.dump.gpg"
tar czf - -C /home/ubuntu authelia | chiffrer "$R/authelia-$D.tgz.gpg"
# Le dossier postgres (fichiers bruts de la base en marche) est exclu : la vraie sauvegarde de la base est le pg_dump.
tar czf - --exclude=site-data/postgres -C /var/lib site-data | chiffrer "$R/site-data-$D.tgz.gpg"

# garde-fou : une sauvegarde vide est une erreur
for f in "$R"/*-$D.*.gpg; do [ -s "$f" ] || { echo "VIDE: $f" >&2; exit 1; }; done
find "$R" -name '*.gpg' -mtime +7 -delete
find -P "$R" -maxdepth 1 -type f -name '*.gpg' -exec chown ubuntu:ubuntu {} + -exec chmod 600 {} +
echo "OK $D"
