# VitaBridge v0.2.4

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Devices tab redesign, settings search polish & pairing-key reliability update** (`versionCode: 267`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.3` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release redesigns the Devices tab with customizable shortcut tiles, streamlines settings with unified native search and polished bilingual copy, hardens in-app Xiaomi / Zepp pairing-key setup with full-screen Custom Tabs, and fixes calendar clearing, low-battery alert spam, and evening nap day attribution.

## What's New & Fixed

- **Redesigned Devices Tab & Shortcut Tiles**:
  - Device cards now use a stitched micro-seam tile layout with quick toggles and multi-battery status display.
  - Added a **Shortcut tiles** management sheet to pin/unpin frequently used entries on each device card or reset to defaults in one tap.
- **Streamlined Settings, Unified Search & Copy Polish**:
  - Simplified app and device settings hierarchies by folding low-frequency and initial-setup preferences out of the way.
  - Upgraded settings search with recent search history and unified indexing across native preference screens.
  - Polished English and Chinese copy across app settings, device settings, and the Devices tab for consistency.
- **More Reliable In-App Pairing Key Setup (Xiaomi / Mi Home & Amazfit / Zepp)**:
  - Unified official account sign-in entries on full-screen pinned Custom Tabs with anti-risk single-region lookup, improved background polling resilience, and smoother browser return handling.
  - Added a step-by-step guide dialog, manual extraction fallback instructions with automatic paste normalization, and dynamic key entry directly from the device page.
- **Calendar, Battery, Notification & Sleep Fixes**:
  - **Calendar sync ([#9](https://github.com/Loo1015/VitaBridge/issues/9) / PR [#10](https://github.com/Loo1015/VitaBridge/pull/10))**: Unchecking a calendar or disabling sync now immediately resyncs and clears old events from the band, including fixing stale cached calendar events on Huawei/Honor devices.
  - **Low-battery alerts**: Notifications now fire only on initial connect or when battery level crosses from above the threshold to at/below it, instead of repeating on every 1% drop.
  - **Notifications & sleep**: Hidden the duplicate default-action row on the notification forwarding screen, and fixed evening naps being attributed to the next day.
- **In-App Updater**:
  - In-app update APK downloads now route through the official tracked distribution endpoint.

## Upgrading

- **From `v0.2.0`–`v0.2.3` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About & help → Check for updates**) — same signing key, so your database, paired devices, imported batches, and cloud session are preserved.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the old Debug APK, then install this Release APK. Starting with `v0.2.4`, local `vitabridgeDebug` builds use a separate `.debug` package name and can run alongside the release app.

## Verification

- **APK**: `VitaBridge-v0.2.4-release.apk` (`27,160,794` bytes / `25.90` MiB)
- **Code Commit**: `e72b021b56`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.4-release.apk.sha256`):
  `85af2e7ce524ff5339e99ea36bf860a3697a7b3c167e09e4c1da743ce5ae11e4`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v024) &nbsp;|&nbsp; **简体中文**

**设备页磁贴重做、设置统一搜索与取密钥加固更新**（`versionCode: 267`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.3` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版重做了设备页微缝快捷磁贴布局，精简应用与设备设置并上线统一原生设置搜索与双语词条优化，所有官方账号取密钥入口统一改为全屏固定 Custom Tabs 防风控流程，同时修复日历清空、低电量重复提醒与晚间小睡归日问题。

### 更新内容

- **设备页重做与快捷磁贴**：
  - 设备卡片改用微缝拼接快捷磁贴布局，支持高频快捷开关与多电池状态展示。
  - 新增 **「快捷磁贴管理」** 抽屉，可按需增删固定在设备卡上的常用入口，或一键恢复默认。
- **应用与设备设置重构、统一搜索与双语词条优化**：
  - 精简应用设置与设备设置层级，折叠低频与初始配置项，减少日常页面噪音。
  - 升级设置搜索，新增最近搜索记录与原生设置项统一检索。
  - 全面打磨中英文设置与设备页文案，统一术语与表述。
- **小米 / 华米应用内配对密钥获取加固**：
  - 所有官方账号取密钥入口统一改为全屏固定 Custom Tabs 与防风控单区优先查询，改进后台轮询稳定性与浏览器回跳体验。
  - 新增分步引导弹窗、手动提取回退说明（自动规范化粘贴格式）以及设备页动态密钥入口。
- **日历同步、低电量提醒、通知与睡眠修复**：
  - **日历同步（[#9](https://github.com/Loo1015/VitaBridge/issues/9) / PR [#10](https://github.com/Loo1015/VitaBridge/pull/10)）**：取消勾选日历或关闭同步时立即重同步并清除手环上的旧日程，同时修复华为/荣耀缓存日历未清理的问题。
  - **低电量提醒**：仅在首次连接或电量从阈值上方跨到阈值及以下时提醒一次，不再每掉 1% 重复弹窗。
  - **通知与睡眠**：隐藏通知转发页重复的「默认操作」行；修复晚间小睡被错误归入次日的问题。
- **应用内更新通道**：
  - 应用内检查更新的 APK 下载统一走官方分发端点。

### 升级方式

- **从 `v0.2.0`–`v0.2.3` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于与帮助 → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史批次与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。自 `v0.2.4` 起，`vitabridgeDebug` 开发包改用 `.debug` 独立包名，可与正式包共存安装。

### 安装包校验

- **文件**：`VitaBridge-v0.2.4-release.apk`（`27,160,794` bytes / `25.90` MiB）
- **代码提交**：`e72b021b56`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.4-release.apk.sha256` 校验）：
  `85af2e7ce524ff5339e99ea36bf860a3697a7b3c167e09e4c1da743ce5ae11e4`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
