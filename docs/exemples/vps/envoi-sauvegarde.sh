#!/bin/bash
# Met a disposition les sauvegardes chiffrees pour la copie hors du serveur, dans un dossier DETENU PAR ROOT que le compte
# dedie (« sauvegarde », sans mot de passe utilisable, cle SSH restreinte) peut seulement LIRE. Le compte ne possede pas ce dossier :
# il ne peut ni y creer de lien symbolique, ni remplacer un fichier, ni detourner les operations faites ici en root.
# Installation : /usr/local/sbin/envoi-sauvegarde.sh (chmod 700), cron apres la sauvegarde (voir docs/exploitation-vps.md).
set -euo pipefail
S=/home/ubuntu/sauvegardes; E=/srv/envoi-sauvegarde
install -d -o root -g sauvegarde -m 0750 "$E"
for f in "$S"/*.gpg; do
  # uniquement de vrais fichiers reguliers : jamais de lien symbolique
  [ -f "$f" ] && [ ! -L "$f" ] || continue
  install -p -o root -g sauvegarde -m 0640 -- "$f" "$E/"
done
find "$E" -maxdepth 1 -type f -name '*.gpg' -mtime +7 -delete
echo "envoi OK $(date +%F)"
