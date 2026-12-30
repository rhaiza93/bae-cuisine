#!/bin/sh
# Installe Bae best bae cuisine sur un Monsieur Cuisine déjà rooté (Magisk) et joignable par ADB, depuis Linux ou
# macOS : mêmes étapes que tools/install-robot.ps1 (idée de rerem8433), sur l'un ou l'autre robot.
#
# Le root lui-même :
#   - Connect SKMC 1200 SEULEMENT : le script Linux de Toque (Wuki60/MrCuisineVibeConnect, tools/setup/toque-setup.sh,
#     étapes prepare → backup → own-twrp → flash-twrp → root → flash-root → android). Script externe, non audité ici,
#     sans les contrôles Connect/Smart de tools/setup/toque-setup.ps1.
#   - Smart SKMS 1200 : JAMAIS ce script externe (les adresses de partition du Connect détruiraient un Smart). Le
#     root du Smart se fait à la main (docs/INSTALLATION-SMART.fr.md) ; ensuite seulement, ce script-ci, avec l'IP
#     du robot (l'USB n'apparaît pas sous Android sur ce modèle).
#
# Usage : sh tools/install-robot.sh [BaeCuisine-X.Y.Z.apk] [IP du robot]
#   sans APK : télécharge la dernière version publiée sur GitHub (vérifiée par le SHA256SUMS de la version s'il existe).
#   SERIAL=<numéro adb> : choisit l'appareil quand plusieurs sont branchés (sinon : l'IP, ou le seul appareil vu).

# Même reconnaissance que tools/robot-model.ps1 et BoardModel.detect : un modèle doit être reconnu positivement.
# Affiche le paquet de l'appli d'origine, ou rien si le robot est ambigu (on refuse alors, on ne devine pas).
stock_package() {
  m=$(printf '%s' "$1" | tr 'A-Z' 'a-z' | tr -d ' \r')
  p=$(printf '%s' "$2" | tr 'A-Z' 'a-z' | tr -d ' \r')
  h=$(printf '%s' "$3" | tr 'A-Z' 'a-z' | tr -d ' \r')
  smart=0; connect=0
  if [ "$m" = spm288 ] || [ "$p" = mt8167 ] || [ "$h" = mt8167 ]; then smart=1; fi
  if [ "$p" = mt6580 ] || [ "$h" = mt6580 ]; then connect=1; fi
  if [ $smart = 1 ] && [ $connect = 0 ]; then echo com.tecpal.device.mc30; fi   # Smart SKMS 1200
  if [ $connect = 1 ] && [ $smart = 0 ]; then echo de.silpion.mc2; fi           # Connect SKMC 1200
  return 0
}
# Activité d'accueil de l'appli d'origine, quand elle a vraiment été vue sur le robot (comme Get-StockHomeActivity).
stock_home() {
  if [ "$1" = com.tecpal.device.mc30 ]; then echo com.tecpal.device.activity.MainActivity; fi
  return 0
}
# « . tools/install-robot.sh test » ne charge que les fonctions (tests hors ligne).
[ "${1:-}" = test ] && return 0 2>/dev/null

set -eu
cd "$(dirname "$0")/.."
APK="${1:-}"
IP="${2:-}"
ADB="${ADB:-adb}"
SERIAL="${SERIAL:-}"
die() { echo "ÉCHEC : $*"; exit 1; }
command -v "$ADB" >/dev/null 2>&1 || die "adb introuvable : installez android-tools / platform-tools (apt install adb, brew install android-platform-tools)."
sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

if [ -z "$APK" ]; then
  APK="${TMPDIR:-/tmp}/BaeCuisine-latest.apk"
  REL=$(curl -fsSL https://api.github.com/repos/rhaiza93/bae-cuisine/releases/latest) || die "GitHub injoignable."
  URL=$(printf '%s' "$REL" | grep -o '"browser_download_url": *"[^"]*BaeCuisine-[^"]*\.apk"' | head -n 1 | sed 's/.*"\(https[^"]*\)"/\1/')
  [ -n "$URL" ] || die "Dernière version introuvable sur GitHub."
  SUMS=$(printf '%s' "$REL" | grep -o '"browser_download_url": *"[^"]*/SHA256SUMS"' | head -n 1 | sed 's/.*"\(https[^"]*\)"/\1/')
  echo "Téléchargement de $URL"
  curl -fL -o "$APK" "$URL" || { rm -f "$APK"; die "téléchargement interrompu."; }
  # Empreinte publiée avec la version : écarte un fichier tronqué ou remplacé en chemin. Elle vient du même endroit
  # que l'APK : elle ne remplace pas la signature, qu'Android vérifie lui-même à chaque mise à jour.
  if [ -n "$SUMS" ]; then
    NAME=${URL##*/}
    WANT=$(curl -fsSL "$SUMS" | awk -v n="$NAME" '$2 == n || $2 == "*" n { print $1 }' | head -n 1)
    [ -n "$WANT" ] || { rm -f "$APK"; die "SHA256SUMS de la version ne cite pas $NAME : APK écarté."; }
    [ "$(sha256 "$APK")" = "$WANT" ] || { rm -f "$APK"; die "l'APK téléchargé ne correspond pas à SHA256SUMS : APK effacé."; }
    echo "Empreinte SHA-256 conforme à SHA256SUMS."
  else
    echo "ATTENTION : cette version ne publie pas de SHA256SUMS ; APK non vérifié avant l'installation (Android vérifie sa signature)."
  fi
fi
[ -f "$APK" ] || die "APK introuvable : $APK"

# Toujours une seule cible (-s) : robot vu en USB et en Wi-Fi, ou un téléphone branché en plus, et adb refuserait.
if [ -n "$IP" ]; then
  "$ADB" connect "$IP:5555"
  [ -n "$SERIAL" ] || SERIAL="$IP:5555"
fi
if [ -z "$SERIAL" ]; then
  LIST=$("$ADB" devices | tr -d '\r' | awk 'NR > 1 && $2 == "device" { print $1 }')
  N=$(printf '%s\n' "$LIST" | grep -c . || true)
  [ "$N" -ge 1 ] || die "aucun appareil adb prêt. Branchez le câble (Connect) ou donnez l'IP du robot (Smart : Wi-Fi seulement)."
  [ "$N" -eq 1 ] || die "plusieurs appareils adb ($(printf '%s' "$LIST" | tr '\n' ' ')) : donnez l'IP du robot, ou SERIAL=<numéro>."
  SERIAL=$LIST
fi
a() { "$ADB" -s "$SERIAL" "$@"; }
echo "Robot : $SERIAL"

ROOT=$(a shell "su -c 'id -u'" 2>/dev/null | tr -d '\r' || true)
if [ "$ROOT" != "0" ]; then
  echo "Pas d'accès root. Magisk doit être installé, et « Shell » autorisé dans Magisk > Superutilisateur."
  echo "Accès refusé une fois par erreur ? adb shell am start -n com.topjohnwu.magisk/.ui.MainActivity, onglet Superutilisateur, révoquer « Shell », puis relancer."
  exit 1
fi

echo "Installation de Bae…"
OUT=$(a install -r "$APK" 2>&1 || true)
echo "$OUT"
case "$OUT" in *Success*) ;; *) die "adb install n'a pas réussi." ;; esac
# Android relance l'appli aussitôt après l'installation, sous le filtre `quicken` qu'elle vient de poser : on coupe
# cette relance, pour que le seul démarrage soit celui de la fin, sur du code natif (voir install-robot.ps1).
a shell "am force-stop app.toque" >/dev/null 2>&1 || true
for f in restore.sh:toque-restore.sh setup-root.sh:toque-setup-root.sh bae-root.sh:bae-root.sh set-home.sh:bae-set-home.sh adbd-veilleur.sh:adbd-veilleur.sh; do
  a push "tools/robot/${f%%:*}" "/data/local/tmp/${f#*:}" >/dev/null || die "copie de tools/robot/${f%%:*} sur le robot impossible."
done

# Compilation native : Android 8.1 (Smart) installe sous `quicken`, et l'interpréteur du MT8167 y lit des constantes
# de texte comme `null` : l'appli plante à l'ouverture d'un écran (mesuré, même APK : plante sous quicken, s'ouvre
# sous speed). Sautée en deçà d'Android 7 (API 24, le Connect) : la commande n'y existe pas et tout est déjà natif.
# Version illisible : on TENTE (le silence est le seul mauvais résultat).
SDK=$(a shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r ' || true)
case "$SDK" in ''|*[!0-9]*) echo "NOTE : version d'Android illisible ($SDK) ; compilation native tentée quand même."; SDK=-1 ;; esac
if [ "$SDK" -lt 0 ] || [ "$SDK" -ge 24 ]; then
  OUT=$(a shell "cmd package compile -f -m speed app.toque" 2>&1 || true)
  FILTRE=$(a shell "dumpsys package app.toque | grep compilation_filter" 2>&1 || true)
  case "$FILTRE" in
    *"compilation_filter=speed]"*) echo "Compilée en code natif (compilation_filter=speed)." ;;
    *) echo "ATTENTION : compilation native impossible ($OUT). Sur ce robot l'appli peut planter à l'ouverture d'un écran ;"
       echo "            lancez : adb shell cmd package compile -f -m speed app.toque" ;;
  esac
fi

# adb shell d'Android 6 ne rend pas le code de sortie distant : on le fait écrire.
OUT=$(a shell "su -c 'sh /data/local/tmp/toque-setup-root.sh; echo exit=\$?'" 2>&1 | tr -d '\r' || true)
echo "$OUT"
case "$OUT" in *exit=0*) ;; *) die "setup-root.sh a échoué sur le robot (busybox ou autorisation Magisk pour Bae)." ;; esac
# Magisk oublie les autorisations à chaque démarrage sur cet Android 6 : bae-root.sh redonne le root à app.toque seul,
# et ouvre Bae au démarrage même après un « forcer l'arrêt ».
OUT=$(a shell "su -c 'mkdir -p /data/adb/service.d && cp /data/local/tmp/bae-root.sh /data/adb/service.d/bae-root.sh && chmod 755 /data/adb/service.d/bae-root.sh && echo installed'" 2>&1 || true)
case "$OUT" in *installed*) ;; *) die "installation de bae-root.sh impossible : $OUT" ;; esac
# bae-root.sh ne donne le root qu'au certificat enregistré dans /data/adb/bae-cert. L'APK installé ici est le choix du
# propriétaire et peut porter une autre clé (après un `adb uninstall`, ou un changement de clé) : l'enregistrement est
# effacé, et Bae réécrit le sien à son prochain démarrage. Pas de comparaison avant : packages.xml, où le robot lit le
# certificat installé, peut n'être écrit par Android que quelques secondes après l'installation.
OUT=$(a shell "su -c 'rm -f /data/adb/bae-cert && echo cleared'" 2>&1 || true)
case "$OUT" in *cleared*) ;; *) die "effacement de /data/adb/bae-cert impossible : $OUT" ;; esac

# Écran d'accueil : Bae déclare aussi category.HOME, donc sans choix le robot s'arrêterait au démarrage sur
# « quelle appli d'accueil ? ». Ce script ne fait PAS de Bae l'accueil : il garde l'appli d'origine.
PROPS=$(a shell "getprop ro.product.model; getprop ro.board.platform; getprop ro.hardware" 2>/dev/null | tr -d '\r' || true)
STOCK=$(stock_package "$(printf '%s\n' "$PROPS" | sed -n 1p)" "$(printf '%s\n' "$PROPS" | sed -n 2p)" "$(printf '%s\n' "$PROPS" | sed -n 3p)")
HOME_APP=$(a shell "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME" 2>&1 || true)
case "$HOME_APP" in
  *ResolverActivity*)
    if [ -n "$STOCK" ]; then
      a shell "su -c 'sh /data/local/tmp/bae-set-home.sh $STOCK $(stock_home "$STOCK")'" || true
    else
      echo "ATTENTION : robot reconnu ni comme un Connect ni comme un Smart, et aucune appli d'accueil choisie : au prochain"
      echo "            démarrage il demandera « quelle appli d'accueil ? ». Choisissez l'appli d'origine."
    fi ;;
esac
a shell "am force-stop app.toque" >/dev/null 2>&1 || true
a shell am start -n app.toque/.ui.MainActivity >/dev/null 2>&1 || true
# L'adbd d'Android 6 ne sert qu'un client Wi-Fi à la fois : adbd-veilleur.sh le relance si un client disparu le bloque.
OUT=$(a shell "su -c 'cp /data/local/tmp/adbd-veilleur.sh /data/adb/service.d/adbd-veilleur.sh && chmod 755 /data/adb/service.d/adbd-veilleur.sh && echo installed'" 2>&1 || true)
case "$OUT" in *installed*) ;; *) die "installation de adbd-veilleur.sh impossible : $OUT" ;; esac

echo
echo "Bae tourne. Sur le robot :"
echo "  1. Réglages > Machine > Machine réelle > Appliquer (premier essai : bol VIDE)."
if [ "$STOCK" = de.silpion.mc2 ]; then
  echo "  2. Bae s'ouvre désormais seule au démarrage du robot (la section Démarrage ne s'applique pas à ce robot)."
else
  echo "  2. Réglages > Avancé > Démarrage : « Ouvrir Bae au démarrage du robot » (une fois Bae essayée)."
fi
if [ "$STOCK" = com.tecpal.device.mc30 ]; then
  echo "  (Smart) Robot > Entretien > « Peser le bol vide » : DEUX pesées, bol VIDE en place, d'abord SANS couvercle,"
  echo "          puis couvercle verrouillé, bouchon compris (Bae enchaîne la seconde : ne vous arrêtez pas à la"
  echo "          première). Tant qu'elles ne sont pas faites, la balance affiche « — » et le téléphone refuse de chauffer."
fi
echo "  3. Réglages > Recettes Lidl > Synchroniser."
echo "Pour tout défaire : tools\\restore-robot.ps1 (Windows)."
