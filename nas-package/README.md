# nas-package — paquet DSM « site-nas »

Paquet Synology DSM (`.spk`) qui amorce un NAS dans l'architecture distribuée du projet :
connexion Headscale, détection du rôle (Maître = nom d'hôte `logipourtous`), Postgres,
Nginx local de bascule bleu-vert, Agent (service systemd, JRE embarqué) et première
instance Docker de l'application. Design : `docs/superpowers/specs/2026-11-04-paquet-synology-nas-design.md`.

> **Le Maître peut aussi tourner hors du NAS**, sur le VPS : un site en `APP_ROLE=MASTER`, avec Authelia et lldap, sans ce paquet. Voir `docs/exploitation-vps.md`
> (passage en rôle MASTER, sauvegardes, mises à jour manuelles). Ce paquet reste la voie d'installation d'un NAS comme serveur du réseau.

## Arborescence

| Chemin | Rôle |
|---|---|
| `lib/*.sh` | Bibliothèques testées (Tasks 2-9), sourcées par les scripts DSM. |
| `systemd/site-agent.service.template` | Gabarit de l'unité systemd de l'Agent (Task 8). |
| `lib/redemarrage_nuit.sh`, `systemd/site-redemarrage-nuit.{service,timer}.template`, `spk/src/scripts/redemarrage-nuit.sh` | Redémarrage de nuit du Maître (voir ci-dessous). |
| `tests/` | Harnais shell maison + tests unitaires des bibliothèques. |
| `spk/Makefile`, `spk/INFO.sh`, `spk/build-spk.sh` | Construction du `.spk`. |
| `spk/src/scripts/` | Scripts de cycle de vie DSM (+ `commun.sh`, `prestart.sh`). |
| `spk/src/wizard/install_uifile` | Assistant d'installation (saisie de la clé Headscale). |
| `spk/src/conf/privilege` | Privilèges DSM (`run-as: root`, voir « Limites connues »). |

## Valeurs fixes du projet

Écrites littéralement à un seul endroit, `spk/src/scripts/commun.sh` ; chaque
bibliothèque les reçoit en paramètre.

| Élément | Valeur | Exposition |
|---|---|---|
| Application bleu / vert | `18080` (actif initial) / `18081` | `127.0.0.1` uniquement |
| Postgres (hôte → 5432) | `15432` | `127.0.0.1` uniquement |
| Agent | `18090` | adresse Headscale du NAS uniquement |
| Nginx (écoute) | `8072` | adresse Headscale du NAS uniquement |

Si l'un des ports `18080`/`18081`/`15432`/`18090` est déjà occupé, l'installation
s'arrête sans rien démarrer (aucun port de remplacement n'est deviné : ils sont
partagés avec l'Agent).

## Données : `/volume1/site-data/`

- `postgres/` : données Postgres (monté dans le conteneur `site-postgres`) ;
- `agent/` : répertoire de travail de l'Agent et fichier de clé API licence
  (`cle-api-licence`).

Ce dossier est **hors** de tout chemin que DSM associe au cycle de vie du paquet
(`/var/packages/site-nas/`, `/volumeX/@appstore|@appdata|@apphome|@apptemp/`) :
`preinst`, `postinst`, `postupgrade` et `preuninst` refusent de continuer s'il s'y
trouvait. Il survit à une mise à jour (Postgres n'est réamorcé que si `postgres/`
n'existe pas) et à une désinstallation (seuls les conteneurs, l'unité systemd et les
fichiers Nginx sont retirés) ; une réinstallation repart de ces données. Pour
vraiment les effacer, supprimer ce dossier à la main.

Autres emplacements hors paquet : `/usr/local/etc/nginx/sites-enabled/site-nas-*.conf`
(inclus par le Nginx de DSM, survit aux mises à jour DSM), `/etc/systemd/system/site-agent.service`
et `site-agent.service.d/10-site-nas.conf`.

## Cycle de vie

| Script DSM | Action |
|---|---|
| `preinst` | Garde-fous immédiats (dossier de données, volume présent, clé ou connexion Headscale) : un refus ici annule proprement l'installation. |
| `postinst` | Les 8 étapes de la Task 10 dans l'ordre : Headscale (connexion avec la clé si besoin + réessai), Maître (réessai, sauf sur le Maître), ports, Postgres, Nginx (`nginx -t` puis un seul reload), Agent, première instance. Ne fait rien en mise à jour. |
| `start-stop-status` | `prestart` → `prestart.sh` (vérifications Headscale + Maître, sans rien réinstaller, aussi au démarrage du NAS) ; `start`/`stop` des conteneurs et de l'Agent ; `status`. |
| `preupgrade` / `postupgrade` | Rien à sauvegarder ; `postupgrade` ne réamorce Postgres que si son dossier est absent et rafraîchit l'unité de l'Agent. |
| `preuninst` / `postuninst` | Ne font rien en mise à jour ; en désinstallation, retirent services/conteneurs/fichiers Nginx, jamais les données. |

Avertissements (ports, échecs persistants, fin d'installation) : texte de fin
d'opération du Centre de paquets (`$SYNOPKG_TEMP_LOGFILE`) + journal système
(`logger -t site-nas`).

## Décisions prises dans ce paquet

### Saisie de la clé Headscale : `WIZARD_UIFILES/install_uifile`

Assistant DSM au format JSON classique (`step_title` / `items` / `subitems`, champ
`type: "password"`), convention utilisée par spksrc (`src/wizard/install_uifile`) et
documentée par Synology : la valeur de chaque `key` est exposée aux scripts
`preinst`/`postinst` comme variable d'environnement. Clé : `wizard_headscale_cle`
(préfixe `wizard_` de spksrc), lue par `postinst` dans `CLE_SAISIE`. Le champ peut
être laissé vide uniquement si le NAS est déjà connecté (réinstallation) ; `preinst`
refuse sinon. La clé n'est jamais passée en argument de commande (fichier
temporaire 0600, voir `lib/headscale.sh`). Le format « v2 » de DSM 7.2.2 (Vue +
webpack) n'a pas été retenu : il exige une chaîne de build JavaScript pour un seul
champ texte.

### `HEADSCALE_URL` : valeur du projet figée à la construction

Fournie au `make` (`HEADSCALE_URL=...`), écrite dans `scripts/constantes.sh` du
`.spk`. Identique pour tous les NAS (comme le port `8072`), jamais demandée à
l'utilisateur. Aucune valeur par défaut : le serveur Headscale sera hébergé par le
paquet VPS, pas encore construit, et deviner un domaine ferait pointer les NAS vers
un serveur inexistant ou étranger. Même discipline pour `IMAGE_OWNER`/`IMAGE_TAG`
(image `ghcr.io/<owner>/site:<tag>` de la première instance).

### `URL_MAITRE` : convention fixe, pas un champ de l'assistant

`URL_MAITRE = http://<adresse Headscale du nœud « logipourtous »>:8072`, où
l'adresse est demandée au client Tailscale lui-même (`tailscale ip -4 logipourtous`,
carte du réseau Headscale), recalculée à chaque essai du réessai.

Raisons :
- même philosophie « convention de projet plutôt que configuration par nœud » que le
  port `8072` et le nom d'hôte `logipourtous` lui-même : le Maître est un NAS comme
  les autres, installé avec ce même paquet, donc joignable par définition sur son
  adresse Headscale et ce port ;
- un champ de l'assistant serait une saisie de plus, sujette à erreur, pour une
  valeur qui n'a qu'une seule réponse correcte ;
- passer par `tailscale ip` plutôt que par le nom DNS `logipourtous` évite de
  dépendre de MagicDNS / du résolveur système de DSM ;
- recalculer l'adresse à chaque essai fait qu'un Maître pas encore visible dans le
  réseau au premier essai est rattrapé par le backoff au lieu d'échouer sur une URL
  vide.

Sur le Maître lui-même, aucune vérification n'est faite (il EST le Maître) et l'URL
transmise à son Agent est sa propre adresse Headscale sur `8072`.

### Configuration complémentaire de l'Agent

Le gabarit systemd (Task 8) ne fixe que `SERVER_ADDRESS` et `AGENT_PORT`. L'Agent
exige aussi (sans valeur par défaut côté Java) l'URL du Maître, le chemin du fichier
de clé API, le propriétaire GHCR, le fichier upstream Nginx et les ports bleu/vert
`18080`/`18081`. `postinst`/`postupgrade` écrivent donc un complément systemd
(`site-agent.service.d/10-site-nas.conf`) **avant** `installer_service_agent`, avec
les noms d'environnement canoniques Spring Boot (`APP_MAITRE_URL`,
`APP_DEPLOIEMENT_PORTBLEU`, …) et `SERVER_PORT=18090` — ils s'appliquent même si le jar
n'embarque aucun `application.properties` (fichier ignoré par git dans ce dépôt).
Il ajoute aussi `RestartSec=15` / `StartLimitIntervalSec=0` : l'Agent se lie à
l'adresse Headscale, qui peut apparaître après lui au démarrage du NAS.

### Première instance : port relu dans l'upstream

`postinst` démarre la première instance sur le port lu dans l'upstream qu'il vient
d'initialiser (= `18080` sur toute installation neuve), pour que l'instance démarrée
soit toujours celle vers laquelle Nginx relaie ; un conteneur résiduel du même nom
est retiré avant (`docker rm -f`, aucune donnée dedans).

## Construction

```bash
cd nas-package/spk
make spk SPK_ARCH=x86_64 \
  JRE_DIR=/chemin/jre-linux-x64 AGENT_JAR=/chemin/agent.jar \
  HEADSCALE_URL=https://<serveur-headscale> IMAGE_OWNER=<owner-ghcr> IMAGE_TAG=<tag>
# idem SPK_ARCH=armv8 avec un JRE linux-aarch64 ; ou make all-archs JRE_DIR_x86_64=... JRE_DIR_armv8=...
```

Produit `spk/dist/site-nas-<arch>-<version>.spk` : archive tar **POSIX ustar non
compressée** (jamais PAX — cause connue de l'erreur DSM « Invalid file format »),
membres listés explicitement, `INFO` en premier, sans préfixe `./`, propriétaire
0/0, scripts en `0755`, `checksum` d'`INFO` = MD5 de `package.tgz`. Le build refuse
les fichiers en fin de ligne CRLF (`core.autocrlf` sous Windows). Le JRE est propre
à l'architecture : un JRE minimal Linux (`jlink`) par architecture, fourni en entrée.

**Adaptation délibérée** : le `Makefile` reprend les noms de variables spksrc
(`SPK_NAME`, `SPK_VERS`, `SPK_REV`, `SPK_DEPENDS`, `WIZARDS_DIR`…) mais n'inclut pas
`mk/spksrc.spk.mk` : la chaîne spksrc n'a pas pu être installée dans l'environnement
où ce paquet a été écrit (téléchargement de code tiers bloqué), et le paquet ne
compile rien (comme l'exemple Docker officiel Synology). L'empaquetage est fait par
`build-spk.sh` avec GNU tar. Un portage dans un vrai arbre spksrc est mécanique.

## Limites connues (à trancher avant une première installation réelle)

- **Privilèges DSM 7** : les scripts doivent tourner en root (`systemctl`, `/etc/systemd`,
  `nginx -s reload`, `tailscale up`, `docker`). DSM 7 refuse d'installer un paquet
  tiers non signé par Synology qui demande `run-as: root`. Options : signature /
  dérogation Synology, ou refonte autour des « resource workers » DSM (systemd user
  unit, port config, data share, docker) — hors périmètre de ce chantier.
- **Tailscale sur DSM 7** : le paquet Tailscale tourne par défaut en mode « userspace
  networking » (pas d'interface `tailscale0`) ; une IP `100.x` n'est alors pas liable
  par Nginx/l'Agent et `curl` ne passe pas par le tunnel. Il faut activer le mode TUN
  (`tailscale configure-host`, à rejouer à chaque démarrage du NAS).
- **Nginx de DSM** : les fichiers vont dans le Nginx qui sert aussi l'interface DSM.
  Une écoute sur l'IP Headscale échoue si Nginx démarre avant Tailscale au boot.
- **Défauts relevés dans les bibliothèques déjà livrées** (non corrigés ici, hors
  fichiers de cette tâche) : `configurer_ecoute_nginx` écrit `proxy_pass` directement
  dans `server {}` (Nginx ne l'accepte que dans `location`) — `postinst` le détecte
  via `nginx -t`, retire ses fichiers et s'arrête proprement ; `demarrer_postgres`
  ne passe ni `POSTGRES_PASSWORD` ni réseau, et `demarrer_premiere_instance` ne passe
  aucune configuration (base, licence, clé API) au conteneur applicatif.
- Dépendances déclarées : `ContainerManager` (DSM ≥ 7.2) et `Tailscale` ; volume
  `/volume1` requis.
- Aucune installation sur un vrai DSM n'a encore été faite : la vérification a été
  structurelle (archive) + simulation des scripts avec commandes externes simulées.

## Relancer `installer-nas.sh` sur une installation existante

Relancer la commande d'installation du workflow sur un NAS deja installe **ne rejoue plus** le `postinst`
"installation neuve" (qui arretait Postgres et l'application et remplacait l'instance vivante, hors
bleu-vert). `installer-nas.sh` (cible `nas`) detecte une installation existante et suit le chemin que DSM
utilise en mise a jour : `SYNOPKG_PKG_STATUS=UPGRADE`, puis `preupgrade`, `preinst`, `postinst` (sort aussitot
avec 0) et `postupgrade` (rafraichit scripts, unite de l'Agent et minuteur de nuit sans toucher ni a Postgres ni
aux conteneurs). Les scripts et le contenu du paquet sont remplaces comme avant.

- **Detection** : tous ces elements doivent etre presents, sinon c'est une installation neuve (idempotente) :
  `<prefixe>/scripts/postinst` + `postupgrade` + `<prefixe>/lib`, `<donnees>/postgres`, `.postgres-password`,
  `.app-crypto-key`, `site-nas-upstream.conf`, `site-agent.service`. Une installation precedente interrompue, un
  paquet desinstalle ou une machine neuve prennent donc le chemin neuf.
- **Changer de version de l'application** : `sudo bash <prefixe>/scripts/mettre-a-jour-maitre.sh vX.Y`.
- **Forcer une installation neuve** (arrete et remplace les conteneurs, a vos risques) :
  `SITE_NAS_REINSTALLER=1 sudo -E bash installer-nas.sh <spk> <sha256>`.
- **Cible `vps`** : inchangee (son `postinst-vps.sh` n'a pas de chemin de mise a jour ; il arrete encore Postgres et
  l'application et recree la premiere instance a chaque execution). Ne le relancer que volontairement.

## Redémarrage de nuit du Maître (plateforme de plugins, SP2 Task 9)

Chaque rechargement de plugin laisse des classes dans le Metaspace ; seul un redémarrage les libère.
Au-dessus du seuil, l'application écrit le repère `redemarrage-recommande` (JSON `metaspaceMo`, `seuilMo`,
`depuis`) dans `app.plateforme.repertoire-donnees`. Sur le Maître, ce dossier est monté depuis l'hôte
(`<données>/plateforme` -> `/var/lib/site/plateforme`, variable `APP_PLATEFORME_REPERTOIREDONNEES`, voir
`preparer_options_application`), donc le repère est visible du NAS et survit aux bascules.

- **Minuteur** : `site-redemarrage-nuit.timer` (toutes les 10 minutes, 10 minutes après le démarrage) lance
  `redemarrage-nuit.sh`. Installé par `postinst` / `postupgrade` **uniquement si `nas_est_maitre`** (nom
  d'hôte `logipourtous`), retiré par `preuninst`. Un échec d'installation du minuteur n'est pas bloquant.
- **Décision dans le script** : sans repère, ou hors de la fenêtre locale `[REDEMARRAGE_HEURE_DEBUT,
  REDEMARRAGE_HEURE_FIN[` (défaut 3 -> 4, heures entières 0-23, fenêtre à cheval sur minuit acceptée, ex.
  23 -> 2 ; valeur invalide = rien et avertissement), rien n'est fait. Ces variables sont surchargeables
  dans l'environnement de l'unité (drop-in systemd).
- **Action** : lit le tag de l'image du conteneur actif (`docker inspect`), appelle `mettre_a_jour_maitre <tag>`
  (bascule bleu-vert : la nouvelle instance doit être saine avant la bascule Nginx), puis supprime le repère
  **seulement en cas de succès**. En cas d'échec l'ancienne instance sert toujours et le repère reste.
- **Verrou** : répertoire `<données>/.redemarrage-nuit.lock` (pid dedans ; un verrou d'un processus mort est repris).

### Mise à jour manuelle du Maître : détermination du port actif (incident v1.7)

`determiner_port_actif` (commun.sh) remplace l'usage direct de `port_actif_nginx` dans
`mettre_a_jour_maitre` et le redémarrage de nuit. Fichier upstream lisible : il fait foi (avertissement
si ce conteneur est arrêté alors que l'autre tourne). Fichier absent/illisible : un seul conteneur
`site-18080`/`site-18081` en marche = l'actif ; aucun = installation neuve (BLEU) ; les deux = ambigu,
refus. En plus, `mettre_a_jour_maitre` refuse (sans rien toucher) si `site-<port inactif>` est en
marche : plus jamais de `docker rm -f` sur l'instance qui sert.

### Mises à jour automatiques : chaque serveur suit la version du Maître

**Principe.** Toutes les 10 minutes, et à chaque réveil, l'Agent de chaque serveur compare la version de
l'application en place à celle que publie le Maître (`GET /api/licence/version-cible`) et bascule (bleu/vert) si
elles diffèrent. Les ordres de déploiement et les réveils existent toujours (ils accélèrent la convergence). La
release GitHub ne déclenche plus rien d'indispensable : elle annonce la version. Le Maître, lui, ne converge pas
vers lui-même : `ecrire_complement_agent` ajoute `APP_AGENT_CONVERGENCE_ACTIVE=false` à son complément systemd
(`10-site-nas.conf`) ; il se met à jour à la main.

**Nouvelle procédure de mise à jour.**

1. Poser le tag, puis attendre la CI (publication de l'image et construction du paquet).
2. Mettre à jour le Maître à la main : `sudo bash /usr/local/site-nas/scripts/mettre-a-jour-maitre.sh vX.Y`.
3. Les autres serveurs suivent seuls en 10 à 20 minutes (cycle de 10 minutes, plus le démarrage de la nouvelle
   instance : jusqu'à 10 minutes de fenêtre de santé).
4. Publier la release quand on le souhaite (simple annonce).

**Pause après échec.** Si une bascule échoue (instance qui ne devient pas saine, Nginx en échec), l'Agent ne
retente pas la même version avant 30 minutes. Message du journal à rechercher :
`sudo journalctl -u site-agent --no-pager | grep "prochain essai"` (« la version X est mise en pause apres cet
echec, prochain essai apres … »).

**Interrupteur.** On peut désactiver la convergence sans changer de jar : voir « Désactiver la convergence sans
changer de jar » plus bas.

**Garde `APP_VERSION`.** L'image porte son numéro de version (variable `APP_VERSION`, propriété `app.version`).
Avec `APP_VERSION=` (valeur vide) dans `app.env` du Maître, il publie une version `null` : les serveurs ne
convergent plus et reviennent aux seuls ordres de déploiement. Une image sans numéro de version (ancienne image,
poste de développement) se comporte de même.

#### Mettre à jour l'Agent sur un serveur déjà installé

**Procédure NAS (paquet DSM, y compris le Maître)**

```text
1. Récupérer l'artefact « site-nas-armv8 » de l'exécution « Construire le paquet NAS » du tag (onglet Actions),
   le copier sur le NAS avec installer-nas.sh.
2. En SSH, lancer la commande affichée dans le résumé de cette exécution (elle vérifie les sommes SHA-256).
   Sur une installation existante, l'installateur suit le chemin « mise à jour » : il remplace
   /usr/local/site-nas/agent/agent.jar et les scripts, réécrit la configuration de l'Agent, puis redémarre
   le service site-agent. Il ne touche ni à Postgres ni aux conteneurs de l'application.
3. Si la sortie contient « la configuration de l'Agent n'a pas pu etre rafraichie » (écrit sans accents par l'installateur) : sudo systemctl restart site-agent
4. Vérifier : sudo journalctl -u site-agent -n 50 --no-pager | grep "version du Maitre"
   → la ligne « suivi de la version du Maitre actif » (« desactive » sur le Maître, c'est voulu).
Retour arrière : relancer installer-nas.sh avec le .spk de la version précédente (même chemin « mise à jour »).
```

**Procédure VPS (Ubuntu)** — **ne jamais relancer `installer-nas.sh` sur le VPS** (il recréerait l'application) :

```bash
# 1. Copier agent.jar (artefact « site-nas-armv8 » de l'exécution du tag) sur le VPS, puis contrôler sa somme
#    avec celle affichée dans le résumé de l'exécution GitHub :
sha256sum agent.jar
#    Si la somme diffère, ne pas continuer : recopier le fichier (copie interrompue ou mauvais artefact).
# 2. Sauvegarde de l'Agent actuel, puis remplacement par renommage (le processus en cours garde l'ancien fichier) :
sudo cp -p /usr/local/site-nas/agent/agent.jar /usr/local/site-nas/agent/agent.jar.precedent
sudo install -o root -g root -m 0644 agent.jar /usr/local/site-nas/agent/agent.jar.nouveau
sudo mv /usr/local/site-nas/agent/agent.jar.nouveau /usr/local/site-nas/agent/agent.jar
# 3. Redémarrage, jamais pendant une bascule : dans le journal ci-dessous, une bascule est en cours si la dernière
#    ligne « Agent : » date de moins de 15 minutes et n'annonce pas « bascule reussie » ou un échec ; dans ce cas, attendre :
sudo journalctl -u site-agent -n 20 --no-pager
sudo systemctl restart site-agent
# 4. Vérification
sudo journalctl -u site-agent -n 50 --no-pager | grep "version du Maitre"
# Retour arrière :
sudo mv /usr/local/site-nas/agent/agent.jar.precedent /usr/local/site-nas/agent/agent.jar && sudo systemctl restart site-agent
```

#### Désactiver la convergence sans changer de jar

NAS ou VPS :

```bash
printf '[Service]\nEnvironment=APP_AGENT_CONVERGENCE_ACTIVE=false\n' | sudo tee /etc/systemd/system/site-agent.service.d/20-convergence.conf
sudo systemctl daemon-reload && sudo systemctl restart site-agent
# Réactiver : sudo rm /etc/systemd/system/site-agent.service.d/20-convergence.conf, puis les deux mêmes commandes.
```

(`postupgrade` ne réécrit que `10-site-nas.conf` : `20-convergence.conf` survit aux mises à jour du paquet et prime
sur le premier, l'ordre alphabétique faisant foi.)
