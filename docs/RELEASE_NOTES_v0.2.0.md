# VitaBridge v0.2.0

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**First non-beta release** (`versionCode: 263`, package `nodomain.freeyourgadget.vitabridge` — upgrades in place over `v0.1.0-beta.1`–`beta.4` and installs alongside upstream Gadgetbridge).

> This release removes the biggest friction points of switching from vendor apps: import years of history from official export ZIPs, fetch Xiaomi / Zepp Bluetooth pairing keys right inside the app, yield Bluetooth temporarily when you need NFC card top-ups or firmware updates, and stay silent through scheduled overnight Do Not Disturb.

## What's New

- **One-Tap Official Export History Migration**:
  - Open **Settings → Backup & migration → Import Official Export Package** to import historical weight, steps, sleep, heart rate, SpO2, and stress from official **Zepp Life**, **Mi Fitness (Xiaomi)**, and **Huawei / Honor Health** ZIP exports — including password-protected archives (passwords stay in memory only and are cleared immediately after extraction).
  - Imported history merges straight into Today, Calendar, Metric Details, Weight History, optional cloud history backfill, and full ZIP backups. Local hardware data always takes priority, and any import batch can be undone cleanly at any time.
- **Built-In Official Account Login for Pairing Keys**:
  - Encrypted **Xiaomi / Redmi** and **Amazfit / Zepp** wearables no longer require a desktop script to grab a pairing key: tap **Fetch from Official Account** on the pairing key screen to sign in (supports Xiaomi QR login, official CAPTCHA, and 2-step verification) and fill the 32-character AuthKey automatically.
  - Login goes directly to official Xiaomi or Zepp HTTPS servers with zero VitaBridge relay, and temporary sessions and cookies are wiped on exit.
- **Temporary Bluetooth Yield Mode & NFC Coexistence**:
  - Keep your vendor app installed without Bluetooth fights. Open **Devices**, tap a wearable, and choose **Temporarily yield Bluetooth to vendor app** (`30 min`, `2 hours`, or `Until resumed manually`).
  - VitaBridge disconnects cleanly and pauses auto-reconnect without losing pairing keys or data — handle NFC transit card top-ups, access cards, or firmware updates in the vendor app, then tap **Resume VitaBridge control** (in the app or persistent notification) when done.
  - Existing hardware NFC transit and access cards keep working offline as long as you never unbind or factory-reset the device in the vendor app. Updated the in-app pairing guide and FAQ with clear coexistence steps.
- **Phone Do Not Disturb & Overnight Quiet-Hours Recovery**:
  - Fixed notifications leaking to wearables during manual or scheduled phone Do Not Disturb (such as overnight 23:00–07:00 schedules) across Android versions and OEMs, with permission-safe call and SMS handling.
  - Hardened morning reconnection after overnight quiet hours and stalled BLE GATT links so wearables recover automatically without manual toggles.
- **Live Heart Rate, 60s HRV Quick Test, & Detail UI Polish**:
  - Tightened live heart rate capability checks across all brands so only devices that actually stream live heart rate show **Measure HR** / **Live heart rate** controls (hiding dead buttons on historical-HR-only devices, as well as Honor Band 10 whose firmware `19.0.0.96` does not emit live HR/RRI packets).
  - Moved the compact **Live heart rate** card below the daily preview card on Heart Rate Detail, added a **60s HRV Quick Test** (RMSSD / SDNN / pNN50 saved to HRV history with daytime spot-reading display) for devices that stream beat-to-beat RRI, and added Huawei/Honor `Service 0x19` live HR/RRI transport for compatible models.
  - Fixed card shadow and border clipping across Metric Detail, Weight Detail, Energy Detail, and Data Outlets screens, and clarified the continuous vs smart heart rate setting label.
- **Diagnostics & Foreground Auto-Update Fixes**:
  - Refactored **Report device issue** 2-minute recording into a persistent state machine with a native status-bar countdown notification, a live status strip in **Devices**, and a clear diagnostic summary.
  - Fixed foreground auto-update checks failing to re-run in kept-alive processes and added clock-rollback safety when transitioning from beta builds to `v0.2.0`.

## Upgrading

- **From `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About VitaBridge → Check for updates**) — same signing key, so your database, paired devices, and cloud session are preserved.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the Debug APK, then install this Release APK.

## Verification

- **APK**: `VitaBridge-v0.2.0-release.apk` (`26,919,307` bytes / `25.67 MiB`)
- **Code Commit**: `366206c189`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.0-release.apk.sha256`):
  `81884d9bf10c511c153334992117031c80006a961847e0286e5f711fb0f8463e`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v020) &nbsp;|&nbsp; **简体中文**

**首个正式版（去 `-beta` 后缀）**（`versionCode: 263`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版重点打通从厂商 App 迁到 VitaBridge 的几道门槛：官方导出包一键导入多年历史数据、App 内直接登小米 / Zepp 账号拉配对密钥、给 NFC 充值或升固件时一键临时让出蓝牙、以及彻底修好手机手动与定时勿扰漏推送和隔夜断连恢复。

### 更新亮点

- **官方导出包一键迁移历史数据**：
  - 在 **「设置 → 备份与迁移 → 官方导出包一键迁移」** 中可直接导入 **Zepp Life**、**小米运动健康**、**华为 / 荣耀运动健康** 官方导出的 ZIP 数据包（支持加密压缩包，解压密码仅在内存中短暂使用、用毕立即清零，不落盘也不进日志）。
  - 支持导入历史体重、步数、睡眠、心率、血氧与压力记录，自动融入今日页、日历、指标详情、体重趋势、云端历史补推与整库 ZIP 备份；本机硬件数据始终优先，且随时可按批次完整撤销。
- **App 内直接登官方账号拉取配对密钥（Auth Key）**：
  - 小米 / Redmi 与华米 / Zepp 加密穿戴设备不再需要电脑跑脚本：在配对密钥页点 **「从官方账号一键获取配对密钥」**，登录官方账号（支持小米扫码、图形验证码与二次安全验证）即可自动填入 32 位蓝牙密钥。
  - 请求直连小米 / Zepp 官方 HTTPS 服务器、不经 VitaBridge 中转，完成后立即清零临时会话与 Cookie。
- **「临时让出蓝牙给官方 App」共存模式 & NFC 保卡指引**：
  - 无需卸载官方 App：在 **「设备」** 页点击穿戴设备，选择 **「临时让出蓝牙给官方 App」**（可选 30 分钟、2 小时或手动恢复），VitaBridge 会立即断开并暂停自动回连，保留密钥与数据不丢失。
  - 办完 NFC 公交卡充值、门禁卡模拟或固件升级后，强停官方 App 并在 VitaBridge 或常驻通知栏点 **「恢复 VitaBridge 接管」** 即可切回。
  - 同步补充了应用内配对卡片与 FAQ 说明：只要不在官方 App 解绑或恢复出厂设置，手环/手表芯片里的 NFC 交通卡和门禁卡换用 VitaBridge 后可继续离线照常刷卡。
- **手机手动 / 定时勿扰修复与过夜静默恢复**：
  - 修复手机开启手动勿扰或定时勿扰（例如 23:00–07:00 夜间静音时段）时通知依然推到手环的问题，并加固无通话/短信权限时的防崩保护。
  - 强化过夜静默时段结束与半死蓝牙连接状态下的自动重连恢复，减少早晨起床后手环失联。
- **实时心率、60 秒 HRV 快测与详情页视觉修复**：
  - 收紧全品牌实时心率能力判定：只有真正支持实时心率流的设备才会露出 **「测心率 / 实时心率」** 入口（不再给仅支持历史心率的设备展示必然超时的无效按钮；同时根据真机实测排除了不推送 `0x19` 实时帧的荣耀手环 10）。
  - 保持 **当日预览卡置顶**，将紧凑版实时心率条带移至心率详情当日卡片下方；为支持实时 RRI 流的设备新增 **「60 秒 HRV 快测」**（计算 RMSSD / SDNN / pNN50 并写入 HRV 历史，支持白天快测展示），并为兼容的华为 / 荣耀机型补齐 `Service 0x19` 实时心率与 RRI 链路。
  - 彻底修复指标详情、体重详情、热量详情与数据出口页中卡片四边阴影/描边被中间容器裁切的问题，并优化了「连续心率模式（实时监测）」的设置文案。
- **两分钟问题录制体验重构 & 保活自动查更新修复**：
  - 重构 **「报告设备问题」** 两分钟记录窗口：状态栏原生倒计时通知、设备页顶部实时状态条、进程重启不丢进度的持久化状态机与清晰诊断摘要。
  - 修复保活常驻进程中前台自动检查更新不触发及系统时钟回拨问题，顺滑承接从 Beta 通道升级到正式版 `v0.2.0`。

### 升级方式

- **从 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于 VitaBridge → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。

### 安装包校验

- **文件**：`VitaBridge-v0.2.0-release.apk`（`26,919,307` bytes / `25.67 MiB`）
- **代码提交**：`366206c189`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.0-release.apk.sha256` 校验）：
  `81884d9bf10c511c153334992117031c80006a961847e0286e5f711fb0f8463e`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
