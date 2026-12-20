# 一加 Ace 5 原生隔空投送

**[日用版 v3.1.0](daily/README.md) 支持发送提速与停滞回退、系统分享直达设备选择、快速开关、MLO 在线切换与可选的家庭 Wi-Fi 智能待命**　v3.0.1 已实测锁屏自动出现后从 iPhone 收照片，v1.1 已实测 iPhone 双向收发。使用下文命令行版前，请在应用中恢复原厂并关闭快速模式。以下为命令行验证和构建记录。

2026-12-20 实测。手机是 PKG110、Android 15、SM8650、PCI `17cb:1107`（实读 `HW:KIWI_V2`）、qcacld 5.2.1.92C、`6.1.75-android14-OP-WILD`，KernelSU-Next 33497，SELinux Enforcing。Mac 为 macOS 27.2.1。Finder 在「其他设备」显示 **OnePlus Ace 5**。Mac 端使用系统隔空投送，手机端用 `owly` 命令行。

| 方向 | 第一轮 | 整理版复测 | 整理版两端一致的 SHA-256 |
|---|---|---|---|
| Mac → 手机 | 43 B 文本 | 65,536 B 随机文件 | `5490bd58a693e4244a74a7991e2f0801ad46eecd1d535137b17efbe01267d888` |
| 手机 → Mac | 20 B 文本 | 65,536 B 随机文件 | `cbec3761e6e5f85fc5f91c9befde3bf67e935b6c27bbd1251a17363566a81bcc` |

两轮传输期间从手机绑定 `wlan0` 向局域网 Mac 发起 35 + 15 次 30 MiB HTTP 下载，全部返回 200 且字节数完整，约 16.2–34.0 MB/s。网关 ping 共 150/150。这个速度只衡量普通 Wi-Fi，AirDrop 只测到单文件 64 KiB。切换驱动和选频时会断网重连，传输中保持联网。尚未验证漫游、大文件、其他内核或其他 Apple 机型。

## 用法

只在匹配上述内核和原厂模块的设备上使用。先通过 USB 连接，准备好已授权的 `adb`、`su`、开启蓝牙、能正常接入的 5 GHz Wi-Fi 和可见性设为「所有人」的 Mac 隔空投送窗口。多设备时先设 `ANDROID_SERIAL` 为 USB 序列号。下面从本目录运行，需先准备 `dist/`（见后文）。不要使用上层仓库的 Peach 二进制。

```bash
./mac.sh install  # 核对本地散列，复制到 /data/local/tmp/awdl，安装 BLE Wake
./mac.sh start    # 临时换驱动并选频，等待约半分钟
./mac.sh status   # 检查 wlan0 的频率、AWDL 状态和 peers
./mac.sh receive  # 启动接收，Finder 里选择 OnePlus Ace 5
./mac.sh log      # 确认发送人、文件名、字节数
./mac.sh accept   # 拒绝用 ./mac.sh decline
./mac.sh log      # 确认 recv/ 下的实际文件名
```

手机接收目录是 `/data/local/tmp/awdl/recv/`。接收走 Everyone 模式，脚本不自动同意陌生请求。手机发给当前 Mac 时执行以下命令，把参数换成手机上已有的普通文件。Mac 上点「接受」。

```bash
./mac.sh send /sdcard/Download/test.bin
# 例如核对手机接收的文件
adb -d shell "su -c 'sha256sum /data/local/tmp/awdl/recv/test.bin'"
shasum -a 256 ~/Downloads/test.bin
```

`send` 会重启一次 BLE Wake 广播，读取当前 Mac 的 `awdl0` 地址并定向发送，结束后停止广播。手机应解锁并允许附近设备权限。如果出现 Connection refused，可查 `lsof -nP -iTCP:8770 -sTCP:LISTEN`。这次持续广播很久后 Mac 已不监听，重新发起广播后 `sharingd` 恢复监听。等待超时前不要重复提交，避免 Mac 出现两份请求。

### 结束和故障恢复

```bash
./mac.sh restore
./mac.sh uninstall-ble
```

`restore` 停止本次进程，卸载 RAM 模块，加载预先逐字节核对过的原厂副本，撤销对 `/odm/bin/wlan_ko_insmod.sh` 的临时 bind mount，恢复原来的 `panic_on_oops` 和 Wi-Fi。挂载用于阻止 ColorOS 在测试期间自动换回原厂驱动。原厂分区、内核和开机启动项均无写入。恢复后确认 `awdl0`、`awdlmon0`、临时挂载和模块的 `awdl_status` 都消失，并检查实际联网。若设备失去响应或卸载失败，重启手机即可回到原厂驱动，必要时手动打开 Wi-Fi。重启不会删除 APK、临时目录或已接收的文件。

## 哪个组合有效

- 实测手机 STA 单链路 5745 MHz（ch149），AWDL 2437 MHz（ch6），Mac 接入 ch149。手机通过 QCA vendor 74 设 `89:1 88:1`，105 设 `43:1:4`，重连后用当前 ifindex 设 `43:0:4` 恢复自动选频。启动前后都查实际链路，2.4 GHz 正在使用时退出。不要在传输中切 AP。脚本不改路由器。
- 在 92C 的 `NO_RX_PKT_HDR_TLV` 下，KIWI 原 monitor TLV 为 400 B，普通包为 272 B。共用 RXDMA_BUF 时按 272 B 对齐并保留长度一致性检查。KIWI 按 2G → MAC0、5/6G → MAC1 映射，按 monitor vdev 选 LMAC。保留上游 Action + QoS Data 过滤，Data 使用 NDI 默认信道。命令行保留默认 `share`，日用版从 1.1 起使用 `fixed`，两者都使用周期 mDNS 公告。
- 反向配频（STA 2.4 GHz，AWDL 5745）即使 FP/MO 全开也未稳定完成发现。手机的本地发送副本不能证明 Mac 收到帧。ch6 这轮同时观测到 Mac 的 AWDL 主机路由、发往手机的单播 QoS Data、手机的 `seen by` 和 Finder 结果。未单独证明 5 GHz 失败的固件原因。
- 设备使用固定实验 MAC，同一环境多台设备同时运行会冲突。独立模式沿用上游 IPv6 策略表 250 和优先级 100/101，若已被其他用途占用请勿运行。

## 构建

本目录的三个补丁均从原始基线生成，已验证可重新应用。它们已包含本机用到的上游改动，勿再叠加根目录的 0001–0006。仓库不发布原厂驱动、测试 APK 签名密钥或预编译内核模块。

| 目录 | 基线 |
|---|---|
| `/top/kernel_platform/common` | [OnePlusOSS common，8c797fd3](https://github.com/OnePlusOSS/android_kernel_common_oneplus_sm8650/tree/8c797fd3ff3f76248b44a619410ace1277692907) |
| `/top/vendor` | [OnePlusOSS modules，e07a3d54](https://github.com/OnePlusOSS/android_kernel_modules_and_devicetree_oneplus_sm8650/tree/e07a3d54cd0a8496fbf2143e3ef0a5f83899a2e3) 下的 vendor |
| `/work/wlan` | 从上述 `vendor/qcom/opensource/wlan` 复制，保留 api、cmn 符号链接 |
| `/work/omdrop-owl` | [t4t5/omdrop-owl，5dc74d09](https://github.com/t4t5/omdrop-owl/tree/5dc74d091be051188cca311830ab760388118698) |

`build.sh` 是增量构建入口，要求已准备好匹配的 `/work/kout`（含 generated headers、模块构建工具、匹配运行内核的 Module.symvers）、Clang r487747c 和带 aarch64-unknown-linux-musl 目标的 Rust。另需 common 下的 `include/linux/qcom-iommu-util.h`、`include/soc/qcom/secure_buffer.h`、`include/soc/oplus/system/oplus_project.h`。本机使用 Linux x86_64 容器、Rust 1.100.1。脚本会覆盖工作副本中的 Kbuild，使用 `ddk/` 的构建配置快照。仅下载两个 OnePlus 源码树不足以重建这套第三方内核的 ABI。

```bash
# Linux 构建环境中
bash build.sh
# Mac 上用 Android 35 的 android.jar、aapt2、zipalign、apksigner、JDK 和 R8
# 目录布局和 ACE_SDK / R8_JAR 变量见 blewake/build.sh
bash blewake/build.sh
cp blewake/build/BleWake.apk dist/
(cd dist && shasum -a 256 owly nlvendor qca_cld3_kiwi_v2-awdl.ko BleWake.apk > SHA256SUMS)
```

本次整理版模块 SHA-256 为 `92f33574f1ccd063de65d908fe48e31bb8b9d705e8e7741b42d0a80e7924ec65`。实测模块的 551 个版本化导入与所用 Module.symvers 无 CRC 差异，`this_module` 1088 B、名称偏移 24，cfg80211_ops 1008 B、wlan_drv_ops 144/672 B、pld_pcie_ops 168 B。原厂模块 vermagic 为 6.1.68，重编模块匹配正在运行的 6.1.75。上层仓库校验脚本的 Peach 常量不适用于此机。加载成功后仍需验证真实传输和普通联网。
