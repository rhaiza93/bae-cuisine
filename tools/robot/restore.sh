#!/system/bin/sh
# Gives control back to the stock Monsieur Cuisine app (run as root on the robot).
# Usage: sh restore.sh <stock package> [stock home activity]
#   Connect SKMC 1200 : de.silpion.mc2
#   Smart   SKMS 1200 : com.tecpal.device.mc30 com.tecpal.device.activity.MainActivity
# The package is NOT guessed here: Bae disabled the motor service of the package of *this* robot,
# so re-enabling the other robot's package would leave the stock app unable to cook.
# The home activity is optional: set-home-activity finds the home activity of a bare package.
# Bae is DISABLED here, not removed, so /data/adb/bae-cert is left alone on purpose: as long as
# bae-root.sh stays in service.d, that record is what keeps it from giving root to another app
# installed later as app.toque. Removing Bae for good (restore-robot.ps1 -Uninstall) deletes
# bae-root.sh, its Magisk policy and bae-cert together (Get-UninstallCleanup in robot-model.ps1).
P="$1"
H="$2"
if [ -z "$P" ]; then
  echo "restore.sh: missing the stock app package name (Connect: de.silpion.mc2, Smart: com.tecpal.device.mc30). Nothing was changed."
  exit 2
fi
# Judged by the OUTPUT of `pm path`, not by its exit code: some Android builds exit 0 for a package
# that is not installed, and a false "installed" here would re-enable nothing.
if [ -z "$(pm path "$P" 2>/dev/null)" ]; then
  echo "restore.sh: package '$P' is not installed on this robot: it is probably the other model's stock app. Nothing was changed."
  exit 2
fi
BB=""
for b in /data/adb/magisk/busybox /sbin/.magisk/busybox/busybox /system/xbin/busybox /system/bin/busybox; do
  if [ -x "$b" ]; then BB="$b"; break; fi
done
am force-stop app.toque
pm enable "$P" >/dev/null 2>&1
for c in $(dumpsys package "$P" | $BB grep -oE '[A-Za-z0-9_./$]*HardwareMachineService' | $BB sort -u); do
  case "$c" in
    */*) pm enable "$c" ;;
    *) pm enable "$P/$c" ;;
  esac
done

# The home screen goes back to the stock app BEFORE Bae is disabled. The other order is how a robot
# with no Home button becomes unusable: a disabled app.toque that is still the home app leaves the
# boot with no home at all. If the home cannot be handed back, Bae stays enabled and we stop here.
#
# `cmd package set-home-activity` does not exist on every Android (the Connect, on Android 6, does
# not have it). There, the home is not readable either, and disabling app.toque is itself what gives
# the home back: the stock app becomes the only app left declaring HOME. So an unreadable home is a
# warning, while a home still reading app.toque is a refusal.
#
# The anti-lockout net is NOT removed before the handover is confirmed: a failed restore is exactly
# when it is still needed. It goes away only once the home reads the stock app.
if [ -n "$H" ]; then TARGET="$P/$H"; else TARGET="$P"; fi
cmd package set-home-activity "$TARGET" >/dev/null 2>&1
R=$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1)
case "$R" in
  "$P"|"$P"/*)
    rm -f /data/adb/service.d/bae-home.sh
    rm -f /data/data/app.toque/files/bae-alive
    echo "Home screen back to $R, anti-lockout net removed."
    ;;
  app.toque|app.toque/*)
    echo "restore.sh: the home app is still '$R' instead of '$P'. Bae was left ENABLED on purpose: disabling it while it is the home app can leave the robot with no home screen at all, and it has no Home button. The anti-lockout net (/data/adb/service.d/bae-home.sh) was left in place for the same reason: it is what gets the robot back if Bae does not start. The motor is already back to the stock app; set the home app yourself (cmd package set-home-activity $TARGET) and run this again."
    exit 2
    ;;
  *)
    rm -f /data/adb/service.d/bae-home.sh
    rm -f /data/data/app.toque/files/bae-alive
    echo "restore.sh: this robot does not say which app is its home screen (no 'cmd package resolve-activity'). Disabling Bae leaves the stock app as the only app declaring HOME, which is how it was before Bae."
    ;;
esac

pm disable app.toque >/dev/null 2>&1
echo "Stock app restored ($P). Restart the robot."
