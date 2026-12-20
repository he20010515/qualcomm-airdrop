#!/bin/bash
# 在 Mac 上调用。多设备时指定 ANDROID_SERIAL，始终使用 USB。
set -euo pipefail
cd "$(dirname "$0")"
if [[ -n ${ANDROID_SERIAL:-} ]]; then adb_cmd=(adb -s "$ANDROID_SERIAL"); else adb_cmd=(adb -d); fi
D=/data/local/tmp/awdl
root() { "${adb_cmd[@]}" shell "su -c 'cd $D && $*'"; }
ctl() { root "sh ace5.sh $*"; }
case "${1:-}" in
  install)
    [[ $("${adb_cmd[@]}" shell getprop ro.product.model) == PKG110 ]]
    [[ $("${adb_cmd[@]}" shell uname -r) == 6.1.75-android14-OP-WILD ]]
    (cd dist && shasum -a 256 -c SHA256SUMS)
    "${adb_cmd[@]}" shell "su -c 'test ! -e /sys/module/qca_cld3_kiwi_v2/parameters/awdl_status && mkdir -p $D && chmod 700 $D'"
    tmp=$("${adb_cmd[@]}" shell 'mktemp -d /data/local/tmp/ace5.XXXXXXXX')
    [[ "$tmp" =~ ^/data/local/tmp/ace5\.[a-zA-Z0-9]{8}$ ]]
    trap '"${adb_cmd[@]}" shell "rm -rf $tmp"' EXIT
    "${adb_cmd[@]}" push dist/owly dist/nlvendor dist/qca_cld3_kiwi_v2-awdl.ko ace5.sh "$tmp/"
    root "set -e; cp $tmp/* .; cp /vendor/lib/modules/qca_cld3_kiwi_v2.ko qca_cld3_kiwi_v2-stock.ko; chmod 700 owly nlvendor ace5.sh; chmod 600 qca_cld3_kiwi_v2-*.ko"
    "${adb_cmd[@]}" install -r -g dist/BleWake.apk
    ;;
  start|receive|status|accept|decline|restore) ctl "$1" ;;
  log) root 'tail -15 rx.log' ;;
  send)
    [[ "$2" =~ ^[a-zA-Z0-9_./-]+$ ]] || { echo "请输入手机上的文件路径，限英文、数字、点、斜杠、下划线和连字符"; exit 1; }
    mac=$(ifconfig awdl0 | awk '/ether /{print $2}')
    [[ "$mac" =~ ^([[:xdigit:]]{2}:){5}[[:xdigit:]]{2}$ ]]
    ctl send "$mac" "$2"
    ;;
  uninstall-ble) "${adb_cmd[@]}" uninstall home.ace.blewake ;;
  *) echo "install | start | receive | log | accept | decline | send <手机文件> | status | restore | uninstall-ble"; exit 2 ;;
esac
