#!/bin/bash
# Met a disposition les sauvegardes chiffrees du jour pour la copie hors du serveur, dans le dossier d'un compte dedie
# (« sauvegarde », sans mot de passe utilisable, cle SSH restreinte) qui ne voit que des fichiers chiffres.
# Installation : /usr/local/sbin/envoi-sauvegarde.sh (chmod 700), cron apres la sauvegarde (voir docs/exploitation-vps.md).
set -euo pipefail
S=/home/ubuntu/sauvegardes; E=/home/sauvegarde/envoi
cp -p "$S"/*.gpg "$E"/
chown sauvegarde:sauvegarde "$E"/*.gpg; chmod 600 "$E"/*.gpg
find "$E" -name '*.gpg' -mtime +7 -delete
echo "envoi OK $(date +%F)"
