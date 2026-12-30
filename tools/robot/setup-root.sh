#!/system/bin/sh
# Run as root on the robot (tools\install-robot.ps1 does it after installing Toque).
# 1. Allows Toque in Magisk, without the on-screen prompt: that prompt closes by itself after
#    10 s and Magisk then refuses Toque for good (the robot has no way to reach Magisk's settings).
#    logging=0, notification=0: the same rule as bae-root.sh, which rewrites it at every boot. Magisk's
#    su log is only readable in the Magisk app, which this robot cannot reach, and logging each su call
#    wakes that app on a 1 GB tablet; Bae writes its own root actions in its journal.
# 2. Makes sure Magisk's busybox is in /data/adb/magisk: Toque needs it for the serial port.
# Exit 0: both done. Exit 1: read the ERROR line (the PC scripts stop on it, TOOL-N13).
U=$(stat -c %u /data/data/app.toque 2>/dev/null)
[ -n "$U" ] || { echo "ERROR: Toque is not installed"; exit 1; }
if magisk --sqlite "REPLACE INTO policies (uid,policy,until,logging,notification) VALUES($U,2,0,0,0)"; then
  echo "Toque allowed in Magisk"
else
  echo "ERROR: Magisk did not record Toque's root access (magisk --sqlite failed). Is Magisk installed and running? Toque would be refused root ('Toque s'est vu refuser les droits')."
  exit 1
fi
if [ ! -x /data/adb/magisk/busybox ]; then
  for b in /data/app/com.topjohnwu.magisk*/lib/arm*/libbusybox.so; do
    [ -f "$b" ] || continue
    mkdir -p /data/adb/magisk
    cp "$b" /data/adb/magisk/busybox && chmod 755 /data/adb/magisk/busybox
    chcon u:object_r:magisk_file:s0 /data/adb/magisk/busybox 2>/dev/null
    echo "Magisk busybox installed"
    break
  done
fi
[ -x /data/adb/magisk/busybox ] || { echo "ERROR: no busybox in /data/adb/magisk (install the Magisk app: adb install Magisk-vXX.apk)"; exit 1; }
exit 0
