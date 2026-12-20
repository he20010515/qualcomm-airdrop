#!/bin/bash
# Explicitly opens public reception on the test phone. Run unlocked, on MLO.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ ${1:-} == --receive ]] || { echo '只在测试机空闲时执行 tests/smoke.sh --receive，会短暂开启所有人可见'; exit 2; }
device=(adb -d)
if [[ -n ${ANDROID_SERIAL:-} ]]; then device=(adb -s "$ANDROID_SERIAL"); fi
root(){ "${device[@]}" shell "su -M -c 'cd /data/local/tmp/awdl && $*'"; }
stamp(){ root 'cat /sys/class/net/wlan0/ifindex /sys/class/net/wlan0/carrier_changes'; }
mode(){ root './nlvendor $(cat /sys/class/net/wlan0/ifindex) 227 get' | grep -x "mode=$1"; }
until_true(){
    for i in {1..25}; do
        if root "$1"; then return 0; fi
        sleep .3
    done
    return 1
}
stop(){ root 'am startservice -n home.ace.drop/.Transfer -a cancel'; }
./check.sh
root 'test ! -e mobile.owner && test ! -e fast.net && test ! -e /sys/class/net/awdl0'
mode 0
before=$(stamp)
for run in 1 2 3; do
    echo "第 $run 轮"
    root 'am start-foreground-service -n home.ace.drop/.Transfer -a receive'
    trap stop EXIT
    until_true 'ss -lnt | grep -q :8771'
    root 'sh resident.sh health && grep -q " mlo " fast.net'
    mode 1
    stop
    until_true 'test ! -e mobile.owner && test ! -e fast.net && test ! -e /sys/class/net/awdl0'
    trap - EXIT
    mode 0
    [[ "$(stamp)" == "$before" ]]
    sleep 1
done
./check.sh
