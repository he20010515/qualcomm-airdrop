#!/system/bin/sh
# KernelSU service.d。只在开机时尝试一次初始化，空闲不操作无线接口。
D=/data/local/tmp/awdl
umask 077
touch /data/adb/acedrop.lock
trusted(){
    [ ! -L "$D" ] && [ "$(stat -c %u:%a "$D")" = 0:700 ] &&
        [ "$(sha256sum "$D/radio.sh" | cut -d' ' -f1)" = '@RADIO_HASH@' ] &&
        [ "$(sha256sum "$D/resident.sh" | cut -d' ' -f1)" = '@RESIDENT_HASH@' ]
}
(
    version=$(stat -c %i "$0")
    until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
    for n in $(seq 1 16); do flock -n 0 && break; sleep 1; done
    flock -n 0 || exit 0
    if [ "${1:-}" != install ] && trusted; then
        sh "$D/radio.sh" boot </dev/null >"$D/boot.log" 2>&1
    fi
    while [ "$(stat -c %i "$0")" = "$version" ]; do
        sleep 12
        [ -f "$D/mobile.owner" ] || [ -f "$D/fast.swap" ] || continue
        trusted || continue
        sh "$D/radio.sh" watch </dev/null
    done
) </data/adb/acedrop.lock >/dev/null 2>&1 &
