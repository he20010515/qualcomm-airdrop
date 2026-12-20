#!/bin/bash
# Explicit opt-in for the current access point, equivalent to the app's standby dialog.
set -euo pipefail
cd "$(dirname "$0")"
[[ ${1:-} == --current-ap ]] || { echo '请在应用中确认智能待命，或明确指定 --current-ap 绑定当前接入点'; exit 2; }
device=(adb -d)
if [[ -n ${ANDROID_SERIAL:-} ]]; then device=(adb -s "$ANDROID_SERIAL"); fi
root(){ "${device[@]}" shell "su -M -c 'cd /data/local/tmp/awdl && $*'"; }
ap=$(root 'sh resident.sh home')
[[ "$ap" =~ ^[a-f0-9]{64}$ ]]
root 'pm grant home.ace.drop android.permission.BLUETOOTH_SCAN'
root "am start-foreground-service -n home.ace.drop/.Standby -a bind --es ap $ap"
sleep 2
root "grep -q $ap /data/user/0/home.ace.drop/shared_prefs/nearby.xml"
./check.sh
