#!/system/bin/sh
set -eu
D=/data/local/tmp/awdl
cd "$D"
umask 077
export HOME=$D
# 避免守护、开机任务和前台服务同时操作无线接口。Binder 使用独立的标准输入。
case "$1" in
  start|stop|watch|prepare|stock|boot)
    if [ "${RADIO_LOCKED:-}" != 1 ]; then
        touch .transition
        (
            if [ "$1" != watch ]; then
                for n in $(seq 1 25); do flock -n 0 && break; sleep .1; done
            fi
            flock -n 0 || { echo "无线状态切换中，请稍后重试"; exit 1; }
            RADIO_LOCKED=1 sh radio.sh "$@" </dev/null
        ) <.transition
        exit $?
    fi ;;
esac
boot=$(cat /proc/sys/kernel/random/boot_id)
# 只停止自己启动的 owly，避免 PID 重用。
stop_job() {
    [ -s job.pid ] || return 0
    pid=$(cat job.pid)
    if [ "$(readlink /proc/$pid/exe || true)" = "$D/owly" ]; then
        kill "$pid" 2>/dev/null || true
    fi
    rm -f job.pid
}
now() { cut -d. -f1 /proc/uptime; }
valid() { [ -f mobile.owner ] && [ "$(cut -d' ' -f1 mobile.owner)" = "$boot" ]; }
rate=/sys/module/qca_cld3_kiwi_v2/parameters/awdl_rate_mbps
reset_rate() {
    [ -e mobile.rate ] || return 0
    if [ -f "$rate" ] && [ "$(cat "$rate")" = 24 ]; then
        echo 6 >"$rate" || return 0
    fi
    rm -f mobile.rate
}
restore() {
    valid || return 0
    rm -f mobile.ready; echo "$boot $$ $(now)" >mobile.owner
    stop_job
    reset_rate
    sh resident.sh down
    rm -f mobile.owner mobile.ready mobile.idle mobile.receive
}
case "$1" in
  boot)
    valid && exit 0
    [ -f /data/adb/acedrop.enabled ] || exit 0
    [ ! -f fast.swap ] && [ ! -f fast.net ] || { rm -f /data/adb/acedrop.enabled; exit 1; }
    [ -e /sys/class/net/wlan0 ] || exit 0
    sh resident.sh prepare ;;
  prepare|stock)
    valid && restore
    sh resident.sh recover
    sh resident.sh down
    if [ -s fast.net ] && [ "$(cut -d' ' -f1 fast.net)" != "$boot" ]; then rm -f fast.net; fi
    sh resident.sh "$1" ;;
  start)
    if valid; then restore; fi
    reset_rate
    if [ -s fast.net ]; then sh resident.sh down; fi
    rm -f mobile.ready mobile.idle mobile.receive job.pid
    echo "$boot $2 $(now)" > mobile.owner
    if ! sh resident.sh up "${3:-}"; then restore; exit 1; fi
    # 短时间内重开使用同一个随机实例，减少 Finder 的重复条目。
    stamp=$(now)
    if [ ! -s mobile.instance ] || [ "$(cut -d' ' -f1 mobile.instance)" != "$boot" ] ||
       [ $(( stamp - $(cut -d' ' -f2 mobile.instance) )) -ge 600 ]; then
        id=$(od -An -N6 -tx1 /dev/urandom | tr -d ' \n')
        echo "$boot $stamp $id" >mobile.instance
    fi
    touch mobile.ready
    ;;
  stop) restore; if [ -s fast.net ]; then sh resident.sh down; fi ;;
  kill) stop_job ;;
  watch)
    if [ -f fast.swap ]; then sh resident.sh recover; fi
    if ! valid; then
        sh resident.sh down
        rm -f mobile.owner mobile.ready mobile.idle mobile.receive
        exit 0
    fi
    read -r _ pid began < mobile.owner
    age=$(( $(now) - began ))
    if [ -e mobile.ready ]; then
        job=$(cat job.pid 2>/dev/null || true)
        if [ -n "$job" ] && [ "$(readlink /proc/$job/exe || true)" = "$D/owly" ]; then
            rm -f mobile.idle
        else
            [ -s mobile.idle ] || now >mobile.idle
            # A receiver which exited has no next job. The app can be
            # frozen on ColorOS. Browsing, in contrast, waits for a choice.
            grace=40
            if [ -e mobile.receive ]; then grace=2; fi
            if [ $(( $(now) - $(cat mobile.idle) )) -gt "$grace" ]; then restore; exit 0; fi
        fi
    fi
    if [ "$age" -gt 7200 ] || { [ "$age" -gt 90 ] && [ ! -e mobile.ready ]; } ||
       { [ -e mobile.ready ] && { [ ! -r /proc/$pid/cmdline ] ||
         ! tr '\000' '\n' </proc/$pid/cmdline | grep -qx home.ace.drop ||
         ! sh resident.sh health; }; }; then
        restore
    fi
    ;;
  job)
    shift
    valid && [ -e mobile.ready ] || exit 1
    [ -e /sys/class/net/awdl0 ] || exit 1
    echo $$ >job.pid
    if [ "$1" = receive ]; then touch mobile.receive; fi
    if [ "$1" = send ] && [ -w "$rate" ] && [ "$(cat "$rate")" = 6 ]; then
        touch mobile.rate
        export OWLY_ACE_UPLOAD=1
    fi
    export TMPDIR="$D" OWLY_MOBILE=1 OWLY_INSTANCE="$(cut -d' ' -f3 mobile.instance)"
    exec "$D/owly" "$@"
    ;;
esac
