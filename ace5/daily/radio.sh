#!/system/bin/sh
set -eu
D=/data/local/tmp/awdl
cd "$D"
umask 077
export HOME=$D AWDL_MOBILE=1
export AWDL_NAME="$(cat daily.name)"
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
restore() {
    valid || return 0
    rm -f mobile.ready; echo "$boot $$ $(now)" >mobile.owner
    stop_job
    if [ -e panic.saved ]; then sh ace5.sh restore; fi
    rm -f mobile.owner mobile.ready mobile.idle
}
case "$1" in
  start)
    if valid; then restore; fi
    [ "$(settings get global airplane_mode_on)" = 0 ] || { echo "请关闭飞行模式"; exit 1; }
    [ -d /sys/class/net/wlan0 ] || { echo "请先打开 Wi-Fi"; exit 1; }
    if iw dev | grep -q 'type AP'; then echo "请先关闭热点"; exit 1; fi
    [ ! -f /sys/module/qca_cld3_kiwi_v2/parameters/awdl_status ] || { echo "已有实验驱动，请先恢复"; exit 1; }
    rm -f mobile.ready panic.saved mobile.idle job.pid
    echo "$boot $2 $(now)" > mobile.owner
    if ! sh ace5.sh start; then restore; exit 1; fi
    # 短时间内重开使用同一个随机实例，减少 Finder 的重复条目。
    stamp=$(now)
    if [ ! -s mobile.instance ] || [ "$(cut -d' ' -f1 mobile.instance)" != "$boot" ] ||
       [ $(( stamp - $(cut -d' ' -f2 mobile.instance) )) -ge 600 ]; then
        id=$(od -An -N6 -tx1 /dev/urandom | tr -d ' \n')
        echo "$boot $stamp $id" >mobile.instance
    fi
    touch mobile.ready
    ;;
  stop) restore ;;
  kill) stop_job ;;
  watch)
    valid || exit 0
    read -r _ pid began < mobile.owner
    age=$(( $(now) - began ))
    if [ -e mobile.ready ]; then
        job=$(cat job.pid 2>/dev/null || true)
        if [ -n "$job" ] && [ "$(readlink /proc/$job/exe || true)" = "$D/owly" ]; then
            rm -f mobile.idle
        else
            [ -s mobile.idle ] || now >mobile.idle
            if [ $(( $(now) - $(cat mobile.idle) )) -gt 40 ]; then restore; exit 0; fi
        fi
    fi
    if [ "$age" -gt 7200 ] || { [ "$age" -gt 90 ] && [ ! -e mobile.ready ]; } ||
       { [ -e mobile.ready ] && { [ ! -r /proc/$pid/cmdline ] ||
         ! tr '\000' '\n' </proc/$pid/cmdline | grep -qx home.ace.drop ||
         ! sh ace5.sh health; }; }; then
        restore
    fi
    ;;
  job)
    shift
    valid && [ -e mobile.ready ] || exit 1
    sh ace5.sh health || exit 1
    echo $$ >job.pid
    export OWLY_MOBILE=1 OWLY_INSTANCE="$(cut -d' ' -f3 mobile.instance)"
    exec "$D/owly" "$@"
    ;;
esac
