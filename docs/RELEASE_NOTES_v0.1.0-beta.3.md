# VitaBridge v0.1.0-beta.3

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Third public Beta release** (`versionCode: 261`, package `nodomain.freeyourgadget.vitabridge` — upgrades in place over `v0.1.0-beta.1` / `v0.1.0-beta.2` and installs alongside upstream Gadgetbridge).

> This release focuses on getting new users paired in under a minute (location-free Bluetooth scanning on Android 12+, built-in offline pairing key guides, and Android 13+ sideload recovery), plus causal time-series circumference calibration so newer tape measurements never distort older body-fat history.

## What's New

- **Simpler First-Time Setup (60-Second Pairing Flow)**:
  - **No Location permission or GPS required on Android 12–16**: Declared `neverForLocation` on Bluetooth scanning, removing the Location permission wall and GPS toggle prompt on Android 12+ while keeping legacy Location checks on Android 7–11.
  - **Built-in offline Pairing Key / Bindkey guide**: Redesigned the AuthKey screen for encrypted wearables (Xiaomi / Redmi / Amazfit / ZeppOS) and smart scales (Xiaomi S400 / S800) with a 3-step summary, a clear "do not unpair in the vendor app" warning, an in-app dismissible step-by-step guide card (with an online link fallback), and automatic cleanup for missing `0x` prefixes, uppercase `0X`, spaces, or colons.
  - **Clearer Welcome permissions & Android 13–16 Restricted Settings recovery**: Keeps one-tap native system popups (Bluetooth, notifications, battery optimization) in Welcome while moving sideload-restricted **Notification Access** to optional; when enabled later on Android 13+, the dialog explains how to unlock "Allow restricted settings" and includes a direct **Open App Info** button.
  - **Less first-run noise**: Stopped auto-launching the 10-item system permissions list immediately after pairing; replaced it with a lightweight, dismissible keep-alive tip on the **Devices** tab pointing to **Settings → Background operation check**. Empty **Today** no longer shows an `0/3` progress bar before any device is paired, empty scans now show practical troubleshooting tips, and remaining upstream `Gadgetbridge` strings in onboarding/Health Connect were cleaned up.
- **Segmented Time-Series Body-Fat Circumference Calibration**:
  - Replaced single-snapshot waist/neck calibration with chronological circumference logs so each measurement only calibrates weigh-ins recorded **on or after its date** (until the next entry) — logging a leaner waist today no longer pulls months of historical body-fat readings downward.
  - Readings before your first circumference log remain uncalibrated and continue through the 14-day outlier stabilizer; legacy `beta.2` snapshots migrate cleanly once without drifting dates.
  - Added a dedicated circumference history screen with DatePicker-based add/edit/delete management, Navy waist/neck range validation, and accurate cloud `calibration_waist_cm` attribution (only attached to calibrated impedance scale records).
- **Bug Fixes & Privacy Updates**:
  - Fixed Android 7–11 (`API < 31`) BLE scan permission checks on **Xiaomi Scale S800**, **OKOK**, and **PICOOC** passive broadcast scale drivers.
  - Improved Chinese device sorting and search in the in-app **Supported devices** directory.
  - Updated the in-app privacy policy to list all six optional network features accurately (including server-side encryption at rest for optional cloud sync and confirming Bluetooth MAC addresses are never uploaded) with a clickable **Full policy online** button to [`vitabridge.org/en/legal/privacy/`](https://vitabridge.org/en/legal/privacy/).
- **Ecosystem Updates Live Alongside `beta.3`**:
  - **Public Read-Only MCP Demo Key**: Try all 9 MCP tools and read-only REST endpoints in Claude, Cursor, OpenClaw, or Hermes before installing the app — copy the live key and client JSON from [`api.vitabridge.org/v1/health/guide`](https://api.vitabridge.org/v1/health/guide) (isolated daily-refreshed synthetic dataset, strictly read-only, rate-limited).
  - **5-Minute Docker Self-Hosting & Web Dashboard**: Prebuilt `amd64`/`arm64` GHCR images (`ghcr.io/loo1015/vitabridge-server:latest`) with interactive setup for Cloudflare Tunnel, Caddy, Tailscale, and Nginx, plus the live Web Dashboard & Supported Devices directory on [`vitabridge.org`](https://vitabridge.org/en/).

## Upgrading

- **From `v0.1.0-beta.1` or `v0.1.0-beta.2`**: Install the APK directly over your existing release build (or update in-app via **Settings → About → Check for updates**) — same signing key, so your database, paired devices, and cloud session are preserved.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the Debug APK, then install this Release APK.

## Verification

- **APK**: `VitaBridge-v0.1.0-beta.3-release.apk` (`26,608,015` bytes / `25.38 MiB`)
- **Code Commit**: `3028b08521`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.1.0-beta.3-release.apk.sha256`):
  `dff4a5f9df7f70b79692ddabad5eab66a12ad33c90a4e4f1e7b2e09d4a8fa38b`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v010-beta3) &nbsp;|&nbsp; **简体中文**

**第三个公开 Beta 测试版**（`versionCode: 261`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.1.0-beta.1` / `v0.1.0-beta.2` 升级，并可与原版 Gadgetbridge 共存）。

> 本版重点大幅降低首次上手门槛（Android 12+ 蓝牙扫描彻底免定位、内置离线配对密钥指南卡片、Android 13+ 侧载受限设置一键急救），并重构体脂围度校准为因果分段时序策略，避免新记的腰围把历史体脂错误拉低。

### 更新亮点

- **60 秒极简上手与配对指引重构**：
  - **Android 12–16 扫描彻底免定位权限与 GPS 开关**：为蓝牙扫描补齐 `neverForLocation` 声明，Android 12 及以上不再弹窗索要位置权限或强迫开启系统定位（Android 7–11 仍按系统要求检查）。
  - **配对密钥（AuthKey / Bindkey）页重绘 + 站内离线指南卡**：为小米/Redmi/华米穿戴与小米 S400/S800 等加密体脂秤增加 3 步摘要、醒目的「千万不要在官方 App 解绑」提醒、App 内随时可关的完整离线图文步骤卡片（同时保留浏览器查看兜底），以及漏填 `0x`、大写 `0X`、空格或冒号粘贴的自动容错规范化。
  - **欢迎页权限分层 + Android 13–16 侧载受限设置急救**：欢迎页一键授权仅保留 3 项原生弹窗权限（蓝牙、通知、忽略电池优化），将侧载容易变灰的「通知使用权」移出首次必选流程；后续在 Android 13+ 开启时，弹窗直接给出「允许受限设置」解锁步骤并提供 **「打开应用信息」** 直达按钮。
  - **去掉首启干扰与残留文案**：配对成功后不再强弹 10+ 项系统权限长表，改为在 **「设备」** 页展示一条可关闭的轻量提示引导至 **「设置 → 后台运行检查」**；未配对设备时 **「今日」** 页隐藏压迫性的 `0/3` 进度卡；空扫描超时新增非阻塞排查卡（强停官方 App 勿解绑、部分国产系统可临时开定位重试），并清理首启与 Health Connect 链路中的原版 `Gadgetbridge` 文案残留。
- **体脂围度「因果分段时序」校准重构**：
  - 从单次围度快照升级为按时间记录的围度历史：每条围度记录仅作用于该日期起至下一条记录之前的称重数据，今天腰围变细**绝不会反推拉低**几个月的历史体脂曲线。
  - 早于首条围度记录的历史称重保持未校准并继续走 14 天离群稳定器；从 `beta.2` 升级的旧围度快照一次性稳定迁移，不会跨天漂移日期。
  - 新增围度历史管理页，支持按日期添加、修改与删除记录，内置海军公式腰颈围差值校验，且云端 `calibration_waist_cm` 仅标记实际参与校准的阻抗秤记录。
- **问题修复与隐私政策同步**：
  - 修复 **小米体脂秤 S800**、**OKOK**、**有品 PICOOC** 三款被动广播体脂秤在 Android 7–11（API < 31）下漏检定位权限的问题。
  - 优化应用内 **「支持设备」** 目录的中文排序与关键词搜索体验。
  - 同步更新应用内隐私政策，如实列出全部 6 项可选联网功能（明确云同步为服务端静态加密存储、绝不上传设备蓝牙 MAC 地址），并新增可点击的 **「打开官网完整政策」** 按钮直达 [`vitabridge.org/legal/privacy/`](https://vitabridge.org/legal/privacy/)。
- **配套生态同步上线**：
  - **MCP Server 公开只读 Demo Key**：还没装 App 也能先在 Claude、Cursor、OpenClaw 或 Hermes 里实测 9 个健康工具——前往 [`api.vitabridge.org/v1/health/guide`](https://api.vitabridge.org/v1/health/guide) 复制公开体验密钥与配置片段即可（每日按 UTC 刷新的独立只读合成样本，严格限流、与真实用户库零接触）。
  - **Docker 5 分钟自托管 & 官网看板**：`vitabridge-server` 已上线 `amd64`/`arm64` 公开镜像（`ghcr.io/loo1015/vitabridge-server:latest`）及 Cloudflare Tunnel / Caddy / Tailscale 一键引导脚本；官网 [`vitabridge.org`](https://vitabridge.org/) 已同步开放网页看板、站内设备目录与定稿版法律政策页。

### 升级方式

- **从 `v0.1.0-beta.1` / `v0.1.0-beta.2` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于 → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。

### 安装包校验

- **文件**：`VitaBridge-v0.1.0-beta.3-release.apk`（`26,608,015` bytes / `25.38 MiB`）
- **代码提交**：`3028b08521`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.1.0-beta.3-release.apk.sha256` 校验）：
  `dff4a5f9df7f70b79692ddabad5eab66a12ad33c90a4e4f1e7b2e09d4a8fa38b`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
