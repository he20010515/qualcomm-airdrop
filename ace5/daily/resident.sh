#!/system/bin/sh
# PKG110 快速模式。prepare / stock 才更换模块。up / down 保留 wlan0。
set -eu
cd /data/local/tmp/awdl
umask 077
export HOME="$PWD"
M=qca_cld3_kiwi_v2
P=/sys/module/$M/parameters
HOOK=/odm/bin/wlan_ko_insmod.sh
PANIC=/proc/sys/kernel/panic_on_oops
read -r boot </proc/sys/kernel/random/boot_id
fail(){ echo "$*" >&2; exit 1; }
[ "$(id -u)" = 0 ] && [ "$(getprop ro.product.model)" = PKG110 ] &&
    [ "$(uname -r)" = 6.1.75-android14-OP-WILD ] || fail "手机或内核版本不匹配"
index(){ read -r idx </sys/class/net/wlan0/ifindex && echo "$idx"; }
stamp(){
    read -r idx </sys/class/net/wlan0/ifindex && read -r changes </sys/class/net/wlan0/carrier_changes &&
        echo "$idx.$changes."
}
mlo(){ timeout 3 ./nlvendor "$(index)" 227 "$@"; }
has(){ for v in $state; do [ "$v" != "$1" ] || return 0; done; return 1; }
link_id(){
    echo "$wifi" | grep -oE "MloLink\{$1, [^}]*" | sed -n 's/.* id: \([0-9][0-9]*\),.*/\1/p' | sort -u
}
pair(){
    count=0
    for v in $state; do case "$v" in active=*|inactive=*) count=$((count+1));; esac; done
    [ "$count" = 2 ]
}
active5(){
    state=$(mlo get) || return 1
    has mode=1 && has "active=$1" && has "inactive=$2" &&
        [ "$#" = 2 ] && pair
}
# Detect a BSSID or channel change even when wlan0 keeps its carrier.
association(){
    echo "$link" | sed -n -e 's/^Connected to \([^ ]*\).*/\1/p' -e 's/.*freq: \([0-9]*\).*/\1/p' | tr '\n' ','
}
fingerprint(){
    echo "$link" | sed -n 's/^Connected to \([0-9a-f:]*\) .*/\1/p' | sort -u | sha256sum | cut -d' ' -f1
}
home(){
    ready
    [ -e "$P/awdl_enable" ] && [ -e /data/adb/acedrop.enabled ] || fail "请先准备快速模式"
    link=$(iw dev wlan0 link) || fail "无法确认接入点"
    echo "$link" | grep -q '^Connected to ' && echo "$link" | grep -q 'freq: 5[0-9][0-9][0-9]' ||
        fail "请连接有 5 GHz 链路的家庭 Wi-Fi"
    fingerprint
}
check_net(){
    [ "$(stamp)" = "$network" ] || return 1
    link=$(iw dev wlan0 link) || return 1
    [ "$(association)" = "$ap" ] || return 1
    case "$kind" in
        offline) echo "$link" | grep -q 'Not connected' ;;
        wifi5) echo "$link" | grep -q 'freq: 5[0-9][0-9][0-9]' &&
                ! echo "$link" | grep -q 'freq: 2' ;;
        mlo) echo "$link" | grep -q 'freq: 5[0-9][0-9][0-9]' && active5 "$high" "$low" ;;
        *) return 1 ;;
    esac
}
ready(){
    [ -d /sys/class/net/wlan0 ] && [ "$(settings get global airplane_mode_on)" = 0 ] ||
        fail "请打开 Wi-Fi 并关闭飞行模式"
    if iw dev | grep -qE 'type (AP|P2P-GO|P2P-client)$'; then fail "请先停用热点或 Wi-Fi 直连"; fi
}
policy(){
    network=$(stamp)
    high=-; low=-; gw=-
    link=$(iw dev wlan0 link) || fail "无法识别无线连接"
    if echo "$link" | grep -q 'Not connected'; then kind=offline
    elif ! echo "$link" | grep -q 'freq: 5[0-9][0-9][0-9]'; then
        fail "当前网络没有可用的 5 GHz 链路，已保留原连接"
    elif ! echo "$link" | grep -q 'freq: 2'; then kind=wifi5
    else
        kind=mlo
        wifi=$(cmd wifi status)
        high=$(link_id '5GHz'); low=$(link_id '2[.]4GHz')
        for id in "$high" "$low"; do case "$id" in [0-9]|1[0-5]) ;; *) fail "无法确认多链路编号";; esac; done
        [ "$high" != "$low" ] || fail "链路编号冲突"
        state=$(mlo get) || fail "无法查询多链路状态"
        has mode=0 && pair || fail "多链路正由其他服务控制"
        for id in "$high" "$low"; do has "active=$id" || has "inactive=$id" || fail "链路状态已变化"; done
    fi
    [ "$(stamp)" = "$network" ] || fail "网络已变化，请重试"
    if [ "$kind" != offline ]; then
        addr=$(ip -4 route show table all dev wlan0 | sed -n 's/^default via \([0-9.]*\) .*/\1/p' | head -1)
        if [ -n "$addr" ] && ping -I wlan0 -c 1 -W 1 "$addr" >/dev/null 2>&1; then gw=$addr; fi
    fi
    if [ -n "$expected" ]; then
        [ "$kind" != offline ] && [ "$(fingerprint)" = "$expected" ] || fail "接入点已变化"
    fi
    ap=$(association)
    echo "$boot $kind $network $high $low $gw $ap" >fast.net.tmp
    mv fast.net.tmp fast.net
    if [ "$kind" = mlo ]; then
        mlo pin "$high" "$low" || fail "系统不允许在线调度链路"
        for n in 1 2 3 4 5 6; do active5 "$high" "$low" && return 0; sleep .12; done
    fi
    check_net || fail "未能让出 2.4 GHz，保留原连接"
}
read_net(){
    [ -s fast.net ] && read -r saved kind network high low gw ap <fast.net && [ "$saved" = "$boot" ]
}
release_net(){
    if [ "$kind" = mlo ] && [ -d /sys/class/net/wlan0 ] &&
        [ "${network%%.*}" = "$(index)" ]; then
        for n in 1 2 3; do
            state=$(mlo get 2>/dev/null || true)
            has mode=0 && return 0
            if ! has mode=1 && ! iw dev wlan0 link | grep -q 'freq: 2'; then return 0; fi
            mlo auto || true
            sleep .1
        done
        state=$(mlo get) && has mode=0 || fail "请检查 Wi-Fi 多链路恢复状态"
    fi
}
down(){
    read_net || return 0
    if [ -s sta.pid ]; then
        pid=$(cat sta.pid)
        if [ "$(readlink /proc/$pid/exe || true)" = "$PWD/owly" ]; then
            kill "$pid" 2>/dev/null || true
            for n in $(seq 1 24); do [ ! -d /sys/class/net/awdl0 ] && break; sleep .05; done
        fi
        rm -f sta.pid
    fi
    rc=0
    if [ -e "$P/awdl_enable" ] && [ "$(cat "$P/awdl_enable")" = 1 ]; then
        echo 0 >"$P/awdl_enable" || rc=1
    fi
    release_net
    [ "$rc" = 0 ] && [ ! -e /sys/class/net/awdlmon0 ] && [ ! -e /sys/class/net/awdl0 ] ||
        fail "无线接口未退出，请回退原厂驱动"
    rm -f fast.net peers.txt peers.tmp
}
up(){
    ready
    [ -f "$P/awdl_enable" ] || fail "请在应用的「快速模式设置」中点「准备快速模式」"
    [ "$(cat "$P/awdl_enable")" = 0 ] && [ ! -d /sys/class/net/awdl0 ] || fail "已有投送会话"
    if ip -6 rule | grep -qE "^(100|101):" || ip -6 route show table 250 2>/dev/null | grep -q .; then
        fail "IPv6 策略表已占用"
    fi
    trap 'trap - EXIT; down; exit 1' EXIT
    policy
    echo 2437 >"$P/awdl_freq"
    echo 02:17:f2:60:00:03 >"$P/awdl_mac"
    echo 1 >"$P/awdl_enable" || fail "驱动未能启用投送接口"
    ip link set awdlmon0 mtu 8192 up
    [ "$network" = "$(stamp)" ] || fail "网络状态已变化"
    nohup setsid "$PWD/owly" standalone --presence fixed --monitor awdlmon0 --tap awdl0 \
        --channel 2437 --mac 02:17:f2:60:00:03 --name "$(cat daily.name)" </dev/null >/dev/null 2>&1 &
    echo $! >sta.pid
    for n in $(seq 1 30); do
        if [ -e /sys/class/net/awdl0 ] && ip -6 rule |grep -q '^101:.*awdl0'; then break; fi
        sleep .05
    done
    health || fail "投送链路未就绪"
    trap - EXIT
}
health(){
    read_net && check_net &&
        [ -s sta.pid ] && [ "$(readlink /proc/$(cat sta.pid)/exe)" = "$PWD/owly" ] &&
        grep -q 'up=1 .*freq=2437 .*rx_flt=1/1(1)' "$P/awdl_status" &&
        ip -6 addr show awdl0 | grep 'fe80::17:f2ff:fe60:3/' | grep -qv tentative &&
        ip -6 rule | grep -q '^100:.*awdl0' || return 1
    # 只检查会话开始前已确认可达的无线网关，避免误把禁 ping 当作掉线。
    case "$gw" in
        ""|-) return 0 ;;
        *) ping -I wlan0 -c 1 -W 1 "$gw" >/dev/null 2>&1 ||
           ping -I wlan0 -c 2 -i .25 -W 1 "$gw" >/dev/null 2>&1 ;;
    esac
}
# 仅在开机或用户主动切换驱动时执行。若上次初始化未完成，保留原厂。
armed=/data/adb/acedrop.enabled
hooked(){ grep -q " /local/tmp/awdl/noop_reload.sh $HOOK " /proc/1/mountinfo; }
unhook(){
    if hooked; then umount "$HOOK" || return 1; fi
    ! hooked
}
stock="$PWD/$M-stock.ko"
custom="$PWD/$M-awdl.ko"
clean_swap(){
    if [ -f fast.swap ]; then
        read -r last value <fast.swap
        if [ "$last" = "$boot" ]; then
            unhook || return 1
            case "$value" in 0|1) echo "$value" >"$PANIC" || return 1;; *) return 1;; esac
        fi
        rm -f fast.swap
    fi
}
rollback(){
    trap - EXIT
    set +e
    rm -f "$armed"
    if [ -e "$P/awdl_enable" ]; then
        /system/bin/svc wifi disable; sleep 2
        rmmod "$M"
    fi
    [ -d /sys/module/$M ] || insmod "$stock"
    clean_swap
    /system/bin/svc wifi enable
    echo "初始化失败，已尝试恢复原厂。网络异常请重启" >&2
    exit 1
}
swap(){
    if [ "$1" = stock ]; then rm -f "$armed"; fi
    if [ "$1" = prepare ] && [ -e "$P/awdl_enable" ]; then
        [ "$(cat "$P/awdl_enable")" = 0 ] || fail "请先结束投送"
        touch "$armed"; return 0
    fi
    if [ "$1" = stock ] && [ ! -e "$P/awdl_enable" ]; then return 0; fi
    ready
    [ ! -d /sys/class/net/awdl0 ] && ! grep -q " $HOOK " /proc/1/mountinfo || fail "无线服务正在运行"
    [ "$(sha256sum "$stock" | cut -d' ' -f1)" = 028d3a3c0063ba9239942573f384385da15a219ed97a886e6a821aec2b41f571 ] &&
        cmp -s "$stock" "/vendor/lib/modules/$M.ko" || fail "原厂驱动不匹配"
    target=$stock
    if [ "$1" = prepare ]; then
        [ "$(sha256sum "$custom" | cut -d' ' -f1)" = 92f33574f1ccd063de65d908fe48e31bb8b9d705e8e7741b42d0a80e7924ec65 ] || fail "定制驱动不匹配"
        target=$custom
    fi
    connected=0
    if ip -4 addr show wlan0 | grep -q 'inet '; then connected=1; fi
    rm -f "$armed"
    previous=$(cat "$PANIC")
    case "$previous" in 0|1) ;; *) fail "无法保存内核设置";; esac
    echo "$boot $previous" >fast.swap
    printf '#!/system/bin/sh\nexit 0\n' >noop_reload.sh
    chmod 755 noop_reload.sh
    mount --bind "$PWD/noop_reload.sh" "$HOOK" || { rm -f fast.swap; fail "无法准备临时驱动切换"; }
    trap rollback EXIT
    hooked
    echo 0 >"$PANIC"
    /system/bin/svc wifi disable
    sleep 2
    rmmod "$M"
    insmod "$target"
    /system/bin/svc wifi enable
    # The PKG110 recovery service schedules a delayed reload ~20 s
    # after the initial WLAN restart. Keep the temporary guard through
    # that one transition, then verify the actual link before arming.
    echo "$previous" >"$PANIC"
    if [ "$1" = prepare ]; then sleep 28; fi
    for n in $(seq 1 24); do
        sleep 1
        [ -e /sys/class/net/wlan0 ] || continue
        if [ "$connected" = 0 ] || ip -4 addr show wlan0 | grep -q 'inet '; then break; fi
    done
    [ -e /sys/class/net/wlan0 ]
    if [ "$connected" = 1 ]; then ip -4 addr show wlan0 | grep -q 'inet '; fi
    if [ "$1" = prepare ]; then [ "$(cat "$P/awdl_enable")" = 0 ]; else [ ! -e "$P/awdl_enable" ]; fi
    clean_swap
    trap - EXIT
    if [ "$1" = prepare ]; then touch "$armed"; fi
}
case "$1" in
    prepare|stock) swap "$1" ;;
    recover) clean_swap ;;
    home) home ;;
    up) expected=${2:-}; up ;;
    down) down ;;
    health) health ;;
    *) exit 2 ;;
esac
