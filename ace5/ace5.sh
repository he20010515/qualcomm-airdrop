#!/system/bin/sh
# 仅用于 PKG110 这套 ABI。通过 USB adb shell + su 执行。
set -eu
D=/data/local/tmp/awdl
cd "$D"
export HOME="$D"
umask 077
M=qca_cld3_kiwi_v2
P=/sys/module/$M/parameters
HOOK=/odm/bin/wlan_ko_insmod.sh
STOCK=$D/$M-stock.ko
CUSTOM=$D/$M-awdl.ko
PANIC=/proc/sys/kernel/panic_on_oops
MAC=02:17:f2:60:00:03
NAME=${AWDL_NAME:-"OnePlus Ace 5"}
OFFLINE=$D/mobile.offline
fail() { echo "$*" >&2; exit 1; }
[ "$(id -u)" = 0 ] && [ "$(getprop ro.product.model)" = PKG110 ] &&
    [ "$(uname -r)" = 6.1.75-android14-OP-WILD ] || fail "需要 PKG110、匹配的内核和 root"
ours() { grep -q " /local/tmp/awdl/noop_reload.sh $HOOK " /proc/1/mountinfo; }
stock_check() {
    [ "$(sha256sum "$STOCK" | cut -d' ' -f1)" = 028d3a3c0063ba9239942573f384385da15a219ed97a886e6a821aec2b41f571 ] &&
        cmp -s "$STOCK" "/vendor/lib/modules/$M.ko" || fail "原厂回退模块不匹配"
}
wifi_wait() {
    for n in $(seq 1 25); do
        sleep 1
        if ip -4 addr show wlan0 2>/dev/null | grep -q 'inet '; then return 0; fi
    done
    return 1
}
vendor() { timeout 5 ./nlvendor "$(cat /sys/class/net/wlan0/ifindex)" "$@"; }
check_sta() {
    link=$(iw dev wlan0 link) || return 1
    if [ -f "$OFFLINE" ]; then
        echo "$link" | grep -q "Not connected" && return 0
    fi
    if echo "$link" | grep -q "freq: 2"; then return 1; fi
    echo "$link" | grep -q 'freq: 5[0-9][0-9][0-9]' || return 1
    if cmd wifi status | grep -q 'MloLink{2.4GHz[^}]*state: MLO_LINK_STATE_ACTIVE'; then return 1; fi
}
stop_radio() {
    for i in rx sta; do
        [ -f "$i.pid" ] || continue
        pid=$(cat "$i.pid")
        if [ "$(readlink "/proc/$pid/exe" || true)" = "$D/owly" ]; then kill "$pid"; fi
        rm -f "$i.pid"
    done
    sleep 1
    [ ! -e "$P/awdl_enable" ] || echo 0 > "$P/awdl_enable"
}
restore() {
    stop_radio
    if [ -e "$P/awdl_enable" ]; then
        svc wifi disable
        sleep 2
        rmmod "$M" || fail "卸载失败，请重启手机恢复"
    fi
    if [ ! -d "/sys/module/$M" ]; then insmod "$STOCK" || fail "请重启手机恢复"; fi
    if ours; then umount "$HOOK"; fi
    if ours; then fail "挂载仍存在，请重启手机恢复"; fi
    if [ -f panic.saved ]; then
        read -r boot value < panic.saved
        if [ "$boot" = "$(cat /proc/sys/kernel/random/boot_id)" ]; then echo "$value" > "$PANIC"; fi
        rm -f panic.saved
    fi
    svc wifi enable
    if [ -f "$OFFLINE" ]; then
        rm -f "$OFFLINE"
        return 0
    fi
    wifi_wait || fail "已恢复原厂模块，Wi-Fi 尚未连上"
    iw dev wlan0 link
}
wake() {
    pm path home.ace.blewake | grep -q package: || fail "未装 BLE Wake"
    am force-stop home.ace.blewake
    sleep 2
    am start -n home.ace.blewake/.MainActivity
    sleep 2
    dumpsys bluetooth_manager | grep -F home.ace.blewake >/dev/null || fail "请确认蓝牙和广播权限"
}
case "${1:-}" in
  start)
    stock_check
    [ -s "$CUSTOM" ] && [ -x owly ] && [ -x nlvendor ] || fail "缺少模块或工具"
    [ ! -e "$P/awdl_enable" ] || fail "已有实验驱动，请先 restore"
    [ ! -e /sys/class/net/awdl0 ] || fail "awdl0 已存在"
    if grep -q " $HOOK " /proc/1/mountinfo; then fail "重载脚本已有挂载，请先检查"; fi
    if ip -6 rule | grep -qE "^(100|101):" || ip -6 route show table 250 2>/dev/null | grep -q .; then
        fail "IPv6 策略表已占用"
    fi
    rm -f "$OFFLINE"
    if [ "${AWDL_MOBILE:-}" = 1 ] && iw dev wlan0 link | grep -q "Not connected"; then
        touch "$OFFLINE"
    else
        wifi_wait || fail "请先连上有 5 GHz 的 Wi-Fi"
    fi
    printf '%s %s\n' "$(cat /proc/sys/kernel/random/boot_id)" "$(cat "$PANIC")" > panic.saved
    printf '#!/system/bin/sh\nexit 0\n' >noop_reload.sh
    chmod 755 noop_reload.sh
    mount --bind "$D/noop_reload.sh" "$HOOK"
    trap 'trap - EXIT; restore; exit 1' EXIT
    ours || { umount "$HOOK"; fail "挂载未在 init 命名空间生效"; }
    echo 0 > "$PANIC"
    svc wifi disable
    sleep 2
    rmmod "$M"
    insmod "$CUSTOM"
    echo 2437 > "$P/awdl_freq"
    echo "$MAC" > "$P/awdl_mac"
    svc wifi enable
    if [ -f "$OFFLINE" ]; then
        sleep 5
        vendor 74 89:1 88:1
        vendor 105 43:0:4
        sleep 2
    else
        wifi_wait
        vendor 74 89:1 88:1
        vendor 105 43:1:4
        svc wifi disable
        sleep 2
        svc wifi enable
        wifi_wait
        sleep 3
        vendor 105 43:0:4
        sleep 2
    fi
    check_sta || fail "STA 未稳定在 5 GHz"
    echo 1 > "$P/awdl_enable"
    sleep 1
    ip link set awdlmon0 mtu 8192 up
    sleep 2
    grep -q 'up=1 .*freq=2437 .*rx_flt=1/1(1)' "$P/awdl_status"
    presence=share
    if [ "${AWDL_MOBILE:-}" = 1 ]; then presence=fixed; fi
    nohup setsid "$D/owly" standalone --presence "$presence" --monitor awdlmon0 --tap awdl0 --channel 2437 \
        --mac "$MAC" --name "$NAME" </dev/null >sta.log 2>&1 &
    echo $! >sta.pid
    sleep 2
    ip -6 addr show awdl0 | grep -q 'fe80::17:f2ff:fe60:3/'
    check_sta
    iw dev wlan0 link
    cat "$P/awdl_status"
    trap - EXIT
    ;;
  receive)
    check_sta || fail "请检查 5 GHz 连接"
    [ -d /sys/class/net/awdl0 ] || fail "先 start"
    if [ -s rx.pid ] && [ "$(readlink "/proc/$(cat rx.pid)/exe" || true)" = "$D/owly" ]; then fail "接收端已启动"; fi
    mkdir -p recv
    rm -f ask.fifo
    mkfifo ask.fifo
    nohup setsid "$D/owly" receive --iface awdl0 --name "$NAME" --dir recv \
        --reannounce 1 <>ask.fifo >rx.log 2>&1 &
    echo $! >rx.pid
    sleep 1
    cat rx.log
    kill -0 "$(cat rx.pid)"
    ;;
  accept|decline)
    tail -1 rx.log | grep -q 'accept? ' || fail "没有待确认请求"
    if [ "$1" = accept ]; then answer=y; else answer=n; fi
    timeout 2 sh -c "echo $answer > ask.fifo"
    ;;
  send)
    check_sta || fail "请检查 5 GHz 连接"
    [ -d /sys/class/net/awdl0 ] || fail "先 start"
    [ -f "$3" ] || fail "请指定文件"
    trap 'am force-stop home.ace.blewake' EXIT
    wake
    ./owly send --iface awdl0 --no-ble --mac "$2" --seconds 35 --name "$NAME" -- "$3"
    ;;
  health)
    check_sta && grep -q 'up=1 .*freq=2437 .*rx_flt=1/1(1)' "$P/awdl_status" &&
        [ -d /sys/class/net/awdl0 ] && ours
    ;;
  status) iw dev wlan0 link; cat "$P/awdl_status"; cat peers.txt ;;
  restore) stock_check; restore ;;
  *) fail "start | receive | accept | decline | send <Mac awdl0 MAC> <文件> | status | restore" ;;
esac
