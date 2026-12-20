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
    # KernelSU starts this script with standalone BusyBox ash.
    # Keep its svc/rmmod applets out of Android radio operations.
    export PATH=/system/bin:/system/xbin:/vendor/bin
    unset ASH_STANDALONE
    script=/data/adb/service.d/95-acedrop.sh
    version=$(stat -c %i "$script")
    until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
    for n in $(seq 1 16); do flock -n 0 && break; sleep 1; done
    flock -n 0 || exit 0
    if [ "${1:-}" != install ] && trusted; then
        # Allow Android to create wlan0 after boot without enabling Wi-Fi ourselves.
        if [ -f /data/adb/acedrop.enabled ]; then
            for n in $(seq 1 20); do
                [ -e /sys/class/net/wlan0 ] && break
                [ "$(settings get global wifi_on)" != 1 ] && break
                sleep 1
            done
        fi
        /system/bin/sh "$D/radio.sh" boot </dev/null >"$D/boot.log" 2>&1
    fi
    # ColorOS can defer BOOT_COMPLETED for sideloaded apps. Respect
    # opt-in, first unlock, and force-stop. The service checks again.
    resume_pending=3
    while [ "$(stat -c %i "$script")" = "$version" ]; do
        if [ "$resume_pending" -gt 0 ] && [ "$(getprop sys.user.0.ce_available)" = true ]; then
            resume_pending=$((resume_pending-1))
            prefs=/data/user/0/home.ace.drop/shared_prefs/nearby.xml
            if trusted && [ -f "$prefs" ] && grep -q 'name="home"' "$prefs" &&
               dumpsys package home.ace.drop </dev/null | grep -q 'User 0: .*stopped=false' &&
               ! dumpsys activity services home.ace.drop/.Standby </dev/null | grep -q 'isForeground=true'; then
                /system/bin/am start-foreground-service --user 0 -n home.ace.drop/.Standby -a resume </dev/null >"$D/standby.log" 2>&1
            else
                resume_pending=0
            fi
        fi
        if [ -f "$D/mobile.owner" ]; then sleep 3; else sleep 12; fi
        [ "$(stat -c %i "$script")" = "$version" ] || exit 0
        [ -f "$D/mobile.owner" ] || [ -f "$D/fast.swap" ] || continue
        trusted || continue
        /system/bin/sh "$D/radio.sh" watch </dev/null
    done
) </data/adb/acedrop.lock >/dev/null 2>&1 &
