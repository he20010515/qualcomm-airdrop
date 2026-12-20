#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
device=(adb -d)
if [[ -n ${ANDROID_SERIAL:-} ]]; then device=(adb -s "$ANDROID_SERIAL"); fi
[[ "$("${device[@]}" shell getprop ro.product.model)" = PKG110 ]]
[[ "$("${device[@]}" shell uname -r)" = 6.1.75-android14-OP-WILD ]]
d=/data/local/tmp/awdl
root() { "${device[@]}" shell "su -M -c '$*'"; }
src=../dist
(cd "$src" && shasum -a 256 -c SHA256SUMS)
tmp=$("${device[@]}" shell 'mktemp -d /data/local/tmp/acedrop.XXXXXXXX')
[[ "$tmp" =~ ^/data/local/tmp/acedrop\.[a-zA-Z0-9]{8}$ ]]
trap '"${device[@]}" shell "rm -rf $tmp"' EXIT
root "test ! -e $d/mobile.owner && test ! -e $d/fast.swap && test ! -d /sys/class/net/awdl0 && test ! -d /sys/class/net/awdlmon0 && test ! -L $d && mkdir -p $d && chown root:root $d && chmod 700 $d"
test -s build/daily.name
sed -e "s/@RESIDENT_HASH@/$(shasum -a 256 resident.sh | cut -d' ' -f1)/" -e "s/@RADIO_HASH@/$(shasum -a 256 radio.sh | cut -d' ' -f1)/" 95-acedrop.sh >build/95-acedrop.sh
"${device[@]}" push "$src/owly" "$src/nlvendor" "$src/qca_cld3_kiwi_v2-awdl.ko" ../ace5.sh radio.sh resident.sh build/daily.name build/95-acedrop.sh "$tmp/"
root "set -e; cd $d; umask 077; cp $tmp/* .; cp /vendor/lib/modules/qca_cld3_kiwi_v2.ko qca_cld3_kiwi_v2-stock.ko; chmod 700 *.sh owly nlvendor; chmod 600 *.ko; sh -n radio.sh; sh -n resident.sh; sh -n ace5.sh; mkdir -p inbox; sha256sum owly radio.sh"
if [[ ${1:-} != tools ]]; then
    "${device[@]}" install --no-incremental -r build/AceDrop.apk
    root "set -e; for p in POST_NOTIFICATIONS BLUETOOTH_CONNECT BLUETOOTH_ADVERTISE; do pm grant home.ace.drop android.permission.\$p; done"
fi
# Keep the watcher's hashes in sync even for a tools-only deployment.
root "set -e; mkdir -p /data/adb/service.d; cp $d/95-acedrop.sh /data/adb/acedrop.new; chmod 700 /data/adb/acedrop.new; mv /data/adb/acedrop.new /data/adb/service.d/95-acedrop.sh; nohup setsid /system/bin/sh /data/adb/service.d/95-acedrop.sh install </dev/null >/dev/null 2>&1 &"
