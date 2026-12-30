#!/sbin/sh
# Prepares the robot for Toque. Run it in TWRP, as root:
#   adb push Magisk-vXX.apk /tmp/magisk.apk
#   adb push boot-original.img /tmp/boot.img        (your backup of the original boot)
#   adb push %USERPROFILE%\.android\adbkey.pub /tmp/adbkey.pub   (optional)
#   adb push tools\robot\twrp-root.sh /tmp/
#   adb shell sh /tmp/twrp-root.sh
#   adb pull /tmp/magisk/new-boot.img boot-magisk.img
#
# 1. Patches the original boot with official Magisk -> /tmp/magisk/new-boot.img (nothing is
#    flashed: flash it into "boot" with SP Flash Tool afterwards).
# 2. Enables ADB in Android (/system/build.prop) and deletes /system/recovery-from-boot.p, which
#    would otherwise put the stock recovery back over TWRP. Copies of the originals: /tmp/orig.
# 3. Optionally authorizes the PC's ADB key, so no prompt is needed on the robot's screen.
T=${T:-/tmp}
die() { echo "ERROR: $*"; exit 1; }

[ -f $T/magisk.apk ] || die "$T/magisk.apk missing"
[ -f $T/boot.img ] || die "$T/boot.img missing (your original boot backup)"

echo "== 1. Magisk: patching the original boot"
rm -rf $T/magisk
mkdir -p $T/magisk/apk && cd $T/magisk || die "cannot create $T/magisk"
mkdir -p apk
unzip -o -q $T/magisk.apk -d apk || die "cannot unzip magisk.apk"
for f in boot_patch.sh util_functions.sh stub.apk; do
  cp apk/assets/$f . || die "$f missing: is this a Magisk APK?"
done
for f in magiskboot magiskinit magisk init-ld busybox; do
  cp apk/lib/armeabi-v7a/lib$f.so $f || die "lib$f.so missing: is this a Magisk APK?"
done
rm -rf apk
cp $T/boot.img boot.img
chmod 755 *
# Android 6, data not encrypted: keep the stock encryption setting, drop dm-verity.
ASH_STANDALONE=1 KEEPFORCEENCRYPT=true KEEPVERITY=false ./busybox sh ./boot_patch.sh boot.img
[ -s new-boot.img ] || die "Magisk could not patch the boot image (nothing was changed on the robot)"
rm -f boot.img stock_boot.img kernel kernel_dtb ramdisk.cpio
ls -l $T/magisk/new-boot.img

echo "== 2. System: ADB at startup, keep TWRP"
B=$(ls -d /dev/block/platform/*/by-name /dev/block/platform/*/*/by-name 2>/dev/null | head -n 1)
grep -q " /system " /proc/mounts || mount /system 2>/dev/null || mount -t ext4 $B/system /system
grep -q " /system " /proc/mounts || die "cannot mount /system"
mount -o remount,rw /system || die "cannot remount /system read-write"
[ -f /system/build.prop ] || die "/system/build.prop not found"
# /data must really be mounted, otherwise the ADB key and the USB setting would be written to RAM
grep -q " /data " /proc/mounts || mount /data 2>/dev/null || mount -t ext4 $B/userdata /data 2>/dev/null
DATA=0; grep -q " /data " /proc/mounts && DATA=1
[ $DATA = 1 ] || echo "WARNING: /data not mounted: the ADB key cannot be authorized (accept the prompt on the robot's screen)"
rm -rf $T/orig; mkdir -p $T/orig || die "cannot create $T/orig"
# Originals: the first run keeps them on the robot too, so a second run never saves an already modified copy.
# (A robot rooted before this was added keeps its real original only in system-originals on the PC.)
[ -f /system/build.prop.toque-orig ] || cp -p /system/build.prop /system/build.prop.toque-orig || die "cannot save build.prop"
cp -p /system/build.prop.toque-orig $T/orig/build.prop || die "cannot copy build.prop"
[ -f /system/recovery-from-boot.p ] && { cp -p /system/recovery-from-boot.p $T/orig/ || die "cannot save recovery-from-boot.p"; }
if [ -n "$(tail -c 1 /system/build.prop)" ]; then echo >> /system/build.prop || die "cannot write build.prop"; fi
for l in persist.service.adb.enable=1 persist.service.debuggable=1 persist.sys.usb.config=mtp,adb; do
  grep -qx "$l" /system/build.prop || echo "$l" >> /system/build.prop || die "cannot write build.prop"
  grep -qx "$l" /system/build.prop || die "$l not in build.prop"
done
tail -n 3 /system/build.prop
if [ $DATA = 1 ] && [ -f /data/property/persist.sys.usb.config ]; then
  cp -p /data/property/persist.sys.usb.config $T/orig/
  printf 'mtp,adb' > /data/property/persist.sys.usb.config || die "cannot write persist.sys.usb.config"
fi
rm -f /system/recovery-from-boot.p
[ -f /system/recovery-from-boot.p ] && die "cannot delete /system/recovery-from-boot.p (it would put the stock recovery back)"
sync

echo "== 3. ADB key of the PC"
if [ $DATA = 1 ] && [ -s $T/adbkey.pub ]; then
  mkdir -p /data/misc/adb || die "cannot create /data/misc/adb"
  [ -f /data/misc/adb/adb_keys ] && cp -p /data/misc/adb/adb_keys $T/orig/
  K=$(grep -v '^$' $T/adbkey.pub | head -n 1)
  # a second run does not add the same key again
  grep -qxF "$K" /data/misc/adb/adb_keys 2>/dev/null || echo "$K" >> /data/misc/adb/adb_keys || die "cannot write adb_keys"
  chown 1000:2000 /data/misc/adb /data/misc/adb/adb_keys
  chmod 2750 /data/misc/adb
  chmod 0640 /data/misc/adb/adb_keys
  chcon u:object_r:adb_keys_file:s0 /data/misc/adb /data/misc/adb/adb_keys 2>/dev/null
  echo "PC authorized"
else
  echo "PC key not authorized: accept the ADB prompt on the robot's screen at first start"
fi
sync
echo "== Done. Next: adb pull $T/magisk/new-boot.img boot-magisk.img"
