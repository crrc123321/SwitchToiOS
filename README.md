# SwitchToiOS

[![License: MITNC-1.1](https://img.shields.io/badge/License-MITNC--1.1-red.svg)](LICENSE)

适用于 **小米 11（Xiaomi Mi 11，代号 `venus`）** Android / iOS 双启动环境的轻量级切槽重启工具。

无需依赖电脑或 `fastboot`，在 Android / HyperOS 中点击图标即可通过 Root 权限将 A/B 活动槽位切换至 **B 槽（`slot 1`）** 并立即重启进入 HackiOS UEFI 双启动菜单。

## 工作原理

应用采用极简透明弹窗设计，不驻留后台服务、不申请额外 Android 运行时权限、也不直接读写任何分区镜像，仅顺序执行以下操作：

1. 启动后在后台调用 `su -c id` 检测 Root 权限（兼容 Magisk / KernelSU / APatch）。
2. 若未获授权，提示用户在 Root 管理器中放行后彻底退出进程，避免旧进程缓存未授权状态。
3. 若已获授权，弹出二次确认框；确认后通过 `su` 执行：
   ```sh
   /vendor/bin/bootctl set-active-boot-slot 1   # 找不到时回退至 bootctl
   sync
   svc power reboot || /system/bin/reboot || reboot
   ```

## 适用机型与分区前提

本工具与小米 11 双启动套件配套使用：

- **目标机型**：Xiaomi Mi 11（`venus`，A/B 动态分区）
- **槽位约定**：
  - **Slot A（`slot 0`）**：日常使用的 Android / HyperOS
  - **Slot B（`slot 1`）**：已刷入 HackiOS UEFI 双启动菜单（`boot_b`）
- **配套仓库**：
  - [`HackiOS-UEFI-venus`](https://github.com/crrc123321/HackiOS-UEFI-venus)：小米 11 底层 Mu-Silicium UEFI 补丁与构建仓库
  - [`HackiOS-venus-darwin`](https://github.com/crrc123321/HackiOS-venus-darwin)：小米 11 HackiOS / Darwin 内核、驱动、用户态与图形双启动菜单

## 局限性与注意事项

- **强依赖已刷好的 `boot_b` 双启动镜像**：本应用只执行 `bootctl set-active-boot-slot 1`，不会检查 B 槽是否已刷入可用的 UEFI 镜像。如果 B 槽为空或系统不可引导，重启后会进入 Fastboot（此时可在电脑端执行 `fastboot set_active a && fastboot reboot` 恢复回 Android）。
- **固定切往 B 槽（`slot 1`）**：代码假定 Android 位于 A 槽、UEFI 位于 B 槽；若你的设备当前通过 B 槽启动 Android（例如 OTA 更新后槽位互换），直接点击本应用将只是重启当前槽位，无法切换到另一槽。
- **需要 Root 权限**：必须已安装 Magisk、KernelSU 或 APatch 等 Root 方案，且系统中存在可用的 `bootctl` HAL 工具（小米 11 默认位于 `/vendor/bin/bootctl`）。
- **仅针对小米 11（`venus`）验证**：虽然原理适用于标准 Android A/B 机型，但包名（`com.venus.switchtoios`）、提示文案及测试环境均面向小米 11 + iOS 27 双启动方案；其他机型使用前请自行核对槽位布局与 `bootctl` 兼容性。
- **无反向切回功能**：从 iOS / UEFI 菜单返回 Android 由 UEFI 双启动菜单负责（自动切回 A 槽并重启），本应用仅用于 Android -> 双启动菜单单向触发。

## 自行编译

本项目不依赖 Gradle / Android Studio，使用纯命令行脚本 [`build.sh`](build.sh) 即可完成打包与签名。

### 环境依赖（Debian / Ubuntu 示例）

- JDK 8+（`javac`、`keytool`）
- Android 打包与签名工具：`aapt`、`apksigner`、`zipalign`、`android-sdk-platform-23`（提供 `android.jar`）
- Dex 转换工具（按优先级自动探测其一）：
  1. Android SDK Build-Tools 自带的 `d8`
  2. `dalvik-exchange`
  3. 独立 `dx.jar`（放置于 `tools/dx.jar` 或通过 `DX_JAR=/path/to/dx.jar` 指定）

### 构建命令

```bash
./build.sh
```

构建产物默认输出为当前目录下的 `SwitchToiOS.apk`（首次本地构建会自动生成本地自签名密钥 `switchtoios.jks`，该文件已在 `.gitignore` 中排除）。

可通过环境变量自定义构建参数：

| 变量 | 说明 | 默认值 |
| --- | --- | --- |
| `ANDROID_JAR` | `android.jar` 路径 | 自动探测 `/usr/lib/android-sdk` 或 `$ANDROID_HOME` |
| `DX_JAR` | 回退用 `dx.jar` 路径 | `./tools/dx.jar` |
| `KEYSTORE` | 签名密钥库路径 | `./switchtoios.jks` |
| `KEY_ALIAS` | 签名密钥别名 | `switchtoios` |
| `KEYSTORE_PASS` | 密钥库密码 | `switchtoios` |
| `KEY_PASS` | 私钥密码 | 同 `KEYSTORE_PASS` |
| `OUT_APK` | 输出 APK 路径 | `./SwitchToiOS.apk` |

## 目录结构

```text
SwitchToiOS/
├── AndroidManifest.xml                       # 应用清单（无额外权限、单实例透明 Activity）
├── build.sh                                  # 零 Gradle 命令行构建脚本
├── res/
│   ├── mipmap-*/ic_launcher.png              # 多分辨率应用图标
│   ├── values/styles.xml                     # 浅色透明弹窗主题
│   └── values-night/styles.xml               # 深色透明弹窗主题
└── src/com/venus/switchtoios/
    └── MainActivity.java                     # Root 检测、二次确认与 bootctl 切槽重启逻辑
```

## 许可协议

本项目采用 **[MIT + No Capture License (MITNC-1.1)](LICENSE)**（`SPDX-License-Identifier: LicenseRef-MITNC-1.1`，源码可用协议）：

- 对所有非排除方（个人开发者、研究者及常规商业用途）授予标准 MIT 级别的使用、修改、分发与商用权限；
- 保留针对协议第 2 条所定义排除方（Excluded Party）的全部著作权与文本/数据挖掘（TDM，含 EU 2019/790 Art. 4(3)）权利，详见 [LICENSE](LICENSE) 全文。
