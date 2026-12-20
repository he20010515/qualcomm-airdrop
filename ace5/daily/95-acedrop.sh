#!/system/bin/sh
# 空闲时仅检查会话标记。开机不换驱动，不启动可见广播。
D=/data/local/tmp/awdl
touch /data/adb/acedrop.lock
(
    until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
    version=$(stat -c %i "$0")
    for n in $(seq 1 16); do flock -n 0 && break; sleep 1; done
    flock -n 0 || exit 0
    while [ "$(stat -c %i "$0")" = "$version" ]; do
        sleep 12
        [ -f "$D/mobile.owner" ] || continue
        [ ! -L "$D" ] && [ "$(stat -c %u:%a "$D")" = 0:700 ] || continue
        [ "$(sha256sum "$D/radio.sh" | cut -d' ' -f1)" = '@RADIO_HASH@' ] || continue
        # Binder 不接受来自 /data/adb 的标准输入文件描述符。
        sh "$D/radio.sh" watch </dev/null
    done
) </data/adb/acedrop.lock >/dev/null 2>&1 &
