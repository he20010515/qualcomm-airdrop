#!/bin/bash
# 在一次性容器里测试真实 owly，速率参数只写 tmpfs。无需手机。
set -euo pipefail
cd "$(dirname "$0")/../.."
image=${1:?请指定带 iproute2、支持运行 ARM64 owly 的本地 Linux 镜像}
test -x dist/owly
docker run --rm -i --network none --cap-add NET_ADMIN \
    --sysctl net.ipv6.conf.default.accept_dad=0 --tmpfs /sys/module \
    -v "$PWD/dist/owly:/owly:ro" "$image" timeout 45 sh -eu <<'CHECK'
mkdir /tmp/inbox /tmp/outgoing
cd /tmp/outgoing
ip link set lo up
ip link add owa type veth peer name owb
ip link set owa address 02:00:00:00:00:0a
ip link set owb address 02:00:00:00:00:0b
ip link set owa up
ip link set owb up
p=/sys/module/qca_cld3_kiwi_v2/parameters/awdl_rate_mbps
mkdir -p "$(dirname "$p")"
echo 6 >"$p"
# 收件端只能看到容器内部的虚拟网卡。
/owly receive -i owb --name SelfTest --port 8770 --no-mdns --accept --dir /tmp/inbox >/tmp/rlog 2>&1 &
receiver=$!
head -c 33554432 /dev/urandom >payload.bin
sleep .5
OWLY_MOBILE=1 OWLY_PEER=SelfTest OWLY_ACE_UPLOAD=1 /owly send -i owa --name TestSender \
    --no-ble --mac 02:00:00:00:00:0b --seconds 6 -- payload.bin >/tmp/slog 2>&1 &
sender=$!
trap 'tail -6 /tmp/rlog; tail -6 /tmp/slog' EXIT
while kill -0 "$sender" 2>/dev/null; do
    if read -r rate <"$p" && [ "$rate" = 24 ]; then
        kill -STOP "$receiver"
        sleep 7
        test "$(cat "$p")" = 6
        kill -CONT "$receiver"
        break
    fi
done
test "$rate" = 24
wait "$sender"
grep -q '^delivered$' /tmp/slog
cmp payload.bin /tmp/inbox/payload.bin
echo "已确认 6 → 24 → 6，32 MiB 随机文件一致"
CHECK
