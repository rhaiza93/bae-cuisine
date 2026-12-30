#!/system/bin/sh
# Bae best bae cuisine : accès root toujours accordé (demande du propriétaire, 25/11/2026).
# Magisk efface les autorisations des applis à chaque démarrage sur cet Android 6 ; ceci remet celle de app.toque, seule.
# notification=0 : sans le message « a obtenu les droits super-utilisateur » à chaque fois. logging=0, comme
# setup-root.sh : le journal su de Magisk ne se lit que dans l'appli Magisk, hors d'atteinte sur ce robot, et chaque
# appel su l'éveillerait (tablette de 1 Go) ; Bae inscrit ses propres actions root dans son journal.
# À placer dans /data/adb/service.d/ (droits 755). Pour annuler : supprimer ce fichier.
#
# La règle est écrite tout de suite puis toutes les 5 s pendant 2 min : Bae demande le root avant la fin du
# démarrage, juste après que Magisk a effacé les autorisations (retour et correctif de rerem8433).
#
# Signature (APP-N5) : la règle vise un UID, donc n'importe quelle appli installée sous le nom app.toque. Avant de
# l'écrire, le certificat du paquet installé (lu dans /data/system/packages.xml, texte sur Android 6 et 8.1) est
# comparé à celui que Bae a enregistré dans /data/adb/bae-cert (dossier de root seul). Bae n'y écrit son certificat
# qu'après avoir vérifié que CE script le lit à l'identique (`ASH_STANDALONE=1 /data/adb/magisk/busybox sh bae-root.sh cert`, le shell qui le lance au démarrage) : un lecteur qui se tromperait
# sur ce robot ne peut donc pas priver la vraie Bae du root. Règle prudente : on ne refuse que quand les deux
# certificats sont connus ET différents ; un doute laisse le comportement d'avant.
# Une réinstallation de Bae signée par une AUTRE clé (changement de clé du projet) doit effacer /data/adb/bae-cert :
# tools/install-robot.ps1 et .sh l'effacent à chaque installation (Bae réenregistre le sien à son démarrage), et la
# désinstallation par l'outillage l'efface avec ce script (Get-UninstallCleanup, tools/robot-model.ps1).
X=/data/system/packages.xml
EXPECTED=/data/adb/bae-cert
cert() {
  i=$(sed -n '/<package name="app\.toque"/,/<\/package>/p' "$X" 2>/dev/null | grep -o '<cert index="[0-9]*"' | head -n 1 | grep -o '[0-9][0-9]*')
  [ -n "$i" ] || return 0
  grep -o "<cert index=\"$i\" key=\"[0-9a-f]*\"" "$X" 2>/dev/null | head -n 1 | sed 's/.*key="//; s/"$//'
}
if [ "$1" = cert ]; then cert; exit 0; fi
if [ -s "$EXPECTED" ]; then
  C=$(cert)
  E=$(cat "$EXPECTED" 2>/dev/null)
  if [ -n "$C" ] && [ -n "$E" ] && [ "$C" != "$E" ]; then
    echo "$(date): app.toque n'est pas signé par le certificat enregistré : root NON accordé" >> /data/adb/bae-root.log
    exit 0
  fi
fi
# stat donne l'uid avant que le gestionnaire de paquets soit prêt.
U=$(stat -c %u /data/data/app.toque 2>/dev/null)
[ -n "$U" ] || exit 0
(
  n=0
  while [ $n -lt 25 ]; do
    magisk --sqlite "REPLACE INTO policies (uid,policy,until,logging,notification) VALUES($U,2,0,0,0)" >/dev/null 2>&1
    n=$((n + 1))
    [ $n -lt 25 ] && sleep 5
  done
) &

# Ouverture au démarrage, même après un « forcer l'arrêt » : Android n'envoie alors pas BOOT_COMPLETED à Bae.
# Respecte le réglage « Ouvrir Bae au démarrage » (bootLaunch).
(
  while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done
  sleep 25
  P=/data/data/app.toque/shared_prefs/toque.xml
  grep -q 'name="bootLaunch" value="false"' "$P" 2>/dev/null && exit 0
  ps | grep -q ' app\.toque$' && exit 0
  am start -n app.toque/.ui.MainActivity >/dev/null 2>&1
) &
