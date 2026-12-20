#!/bin/bash
# 在已有匹配 ABI 的 Linux 构建环境中执行。源码目录为一次性副本。
set -euo pipefail
cd "$(dirname "$0")"
here=$PWD
mkdir -p dist
W=/work/wlan
Q=$W/qcacld-3.0
T=/work/omdrop-owl
export PATH=/toolchain/clang-r487747c/bin:$PATH
test "$(cat /work/kout/include/config/kernel.release)" = 6.1.75-android14-OP-WILD
test "$(git -C "$T" rev-parse HEAD)" = 5dc74d091be051188cca311830ab760388118698
apply_once() {
    if (cd "$1" && git apply --reverse --check "$here/$2.patch" 2>/dev/null); then return 0; fi
    (cd "$1" && git apply --check "$here/$2.patch" && git apply "$here/$2.patch")
}
apply_once "$Q" qcacld-3.0
apply_once "$W/qca-wifi-host-cmn" qca-wifi-host-cmn
apply_once "$T" omdrop-owl
cp ddk/Kbuild "$Q/Kbuild"
cp ddk/ddk_*.h "$Q/configs/"
make -C /work/kout M="$Q" ARCH=arm64 LLVM=1 -j8 modules
llvm-strip --strip-debug -o dist/qca_cld3_kiwi_v2-awdl.ko "$Q/qca_cld3_kiwi_v2.ko"
clang --target=aarch64-linux-android33 -fuse-ld=lld -static -nostdlib -Os \
    -fno-stack-protector -ffreestanding nlvendor.c -o dist/nlvendor
export CC_aarch64_unknown_linux_musl=clang AR_aarch64_unknown_linux_musl=llvm-ar
export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_MUSL_LINKER=rust-lld
export CARGO_TARGET_DIR=/work/owl-target-linux
(cd "$T" && cargo build --locked --release --target aarch64-unknown-linux-musl -p owly-cli)
cp "$CARGO_TARGET_DIR/aarch64-unknown-linux-musl/release/owly" dist/owly
