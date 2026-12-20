#!/bin/bash
# 通过 USB 只读核对当前安装及无线状态，不改变会话。
set -euo pipefail
cd "$(dirname "$0")"
device=(adb -d)
if [[ -n ${ANDROID_SERIAL:-} ]]; then device=(adb -s "$ANDROID_SERIAL"); fi
root() { "${device[@]}" shell "su -M -c 'cd /data/local/tmp/awdl && $*'"; }
compare_file() {
    local want found
    want=$(shasum -a 256 "$1" | cut -d' ' -f1)
    found=$(root "sha256sum $2" | cut -d' ' -f1)
    [[ "$want" = "$found" ]] || { echo "文件不一致 $1" >&2; exit 1; }
}
apk=$("${device[@]}" shell pm path home.ace.drop | sed -n '1s/^package://p')
[[ "$apk" =~ ^/data/app/[a-zA-Z0-9_~.=/+-]+/base\.apk$ ]]
compare_file build/AceDrop.apk "$apk"
compare_file build/daily.name daily.name
compare_file ../ace5.sh ace5.sh
compare_file radio.sh radio.sh
compare_file resident.sh resident.sh
compare_file ../dist/owly owly
compare_file ../dist/nlvendor nlvendor
compare_file ../dist/qca_cld3_kiwi_v2-awdl.ko qca_cld3_kiwi_v2-awdl.ko
compare_file build/95-acedrop.sh /data/adb/service.d/95-acedrop.sh
echo "安装文件一致"
permissions=$("${device[@]}" shell dumpsys package home.ace.drop)
for p in POST_NOTIFICATIONS BLUETOOTH_CONNECT BLUETOOTH_ADVERTISE; do
    grep -Fq "android.permission.$p: granted=true" <<<"$permissions" || { echo "缺少权限 $p"; exit 1; }
done
root 'test -f /data/adb/acedrop.lock && ! flock -n 0 </data/adb/acedrop.lock' || { echo "守护锁未持有"; exit 1; }
echo "通知和蓝牙权限正常，守护锁已持有"
if root 'test -f /data/user/0/home.ace.drop/shared_prefs/nearby.xml && grep -q "name=\"home\"" /data/user/0/home.ace.drop/shared_prefs/nearby.xml'; then
    grep -Fq "android.permission.BLUETOOTH_SCAN: granted=true" <<<"$permissions" || { echo "待命缺少扫描权限"; exit 1; }
    svc=$("${device[@]}" shell dumpsys activity services home.ace.drop/.Standby)
    grep -q 'isForeground=true' <<<"$svc" || { echo "智能待命未运行，请查看应用"; exit 1; }
    echo "已指定接入点，待命前台服务运行中"
fi
root 'iw dev wlan0 link | grep -E "freq:|Not connected" || true'
root 'if [ -f mobile.owner ] && [ "$(cut -d" " -f1 mobile.owner)" = "$(cat /proc/sys/kernel/random/boot_id)" ]; then
    if [ -f mobile.ready ]; then
        sh resident.sh health && echo "投送会话运行中，AWDL 状态正常"
    else
        echo "正在切换无线状态，请稍后复查"
        exit 2
    fi
else
    test -d /sys/module/qca_cld3_kiwi_v2 &&
    test ! -e fast.net && test ! -e fast.swap &&
    test ! -e /sys/class/net/awdl0 && test ! -e /sys/class/net/awdlmon0 &&
    ! grep -q " /odm/bin/wlan_ko_insmod.sh " /proc/1/mountinfo &&
    echo "待命，无投送接口和临时挂载，panic_on_oops=$(cat /proc/sys/kernel/panic_on_oops)" || exit 1
    if [ -f /sys/module/qca_cld3_kiwi_v2/parameters/awdl_enable ]; then
        grep -qx 0 /sys/module/qca_cld3_kiwi_v2/parameters/awdl_enable || exit 1
        echo "快速模式，定制驱动已加载，AWDL 已关闭"
    else echo "原厂模式"; fi
    if [ -e /data/adb/acedrop.enabled ]; then echo "已启用开机准备"; fi
fi'
