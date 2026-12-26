# VitaBridge v0.2.6

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Slimmer charts, unified date switching, cleaner surfaces & guided problem reporting** (`versionCode: 269`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.5` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release trims oversized charts across battery, metrics, and weight, brings consistent date switching to Energy and every metric detail screen, cleans up visual clutter on Today, Devices, Workouts, and device settings, and adds a guided 2-minute reproduction flow for device problem reports.

## What's New & Fixed

- **Slimmer Charts & Unified Date Switching**:
  - Brought the same date-switching model to **Energy** and every health metric detail screen (heart rate, sleep, HRV, steps, walking distance, stress, SpO₂, skin temperature, PAI): an inline previous/next day stepper, left/right swipe, and a top-bar calendar picker.
  - Reduced vertical chart heights on **Battery history**, metric details, and the dual-axis **Weight & body fat** trend chart so key numbers and records stay visible without extra scrolling.
- **Cleaner Today, Devices & Workouts**:
  - **Today**: Removed the 14-day sleep baseline strip to keep the top of Today focused, and tightened the calendar sheet to fit 4–6 weeks dynamically with compact rows and a centered legend.
  - **Devices**: Matched the battery readout to the card background while keeping the whole area tappable to open **Battery history**; unified the Battery screen's device icon with the device card icon; switched disconnected **Connect** (and Bluetooth-yield **Resume**) buttons to high-contrast graphite ink; restored all 4 data-outlet rows flat on the card without a collapse dropdown.
  - **Workouts**: Removed grey source pills (such as external app badges) from workout list cards and detail headers, displaying external source attribution as clean muted subtitle text instead.
- **Cleaner Device Settings & Guided Problem Reporting**:
  - **Device settings**: Removed the redundant per-device Permissions entry (permission hints now open **Settings → Background operation check** directly), and hid empty category headers in developer settings (for example, unrelated driver, automation, and GATT headings on smart scales).
  - **Report a device problem**: Added a 3-step reproduction guide, a target picker (paired device or discovery & pairing), and a prompt when the 2-minute recording timer finishes so you can go straight to reviewing and sending the report — or choose **Continue without recording** for issues that take longer than 2 minutes to reproduce.

## Upgrading

- **From `v0.2.0`–`v0.2.5` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About & help → Check for updates**) — same signing key, so your database, paired devices, imported history, and cloud sign-in stay intact.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the old Debug APK, then install this Release APK. Local `vitabridgeDebug` builds use a separate `.debug` package name and can run alongside the release app.

## Verification

- **APK**: `VitaBridge-v0.2.6-release.apk` (`27330415` bytes / `26.06` MiB)
- **Code Commit**: `93bdae940d`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.6-release.apk.sha256`):
  `34f3e725db71a8471678ab44200bd49043b7d2e1dfd6bdfbf62d5d2c1e85e288`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v026) &nbsp;|&nbsp; **简体中文**

**图表瘦身、统一日期切换、界面去杂与引导式问题报告**（`versionCode: 269`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.5` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版收窄了电量、健康指标和体重页面里过高的图表，让热量与各指标详情页统一使用同一套日期切换方式，清理了今日、设备、运动和设备设置中的多余元素，并为「报告设备问题」补上了带步骤引导的两分钟复现录制流程。

### 更新内容

- **图表瘦身与统一日期切换**：
  - **热量**与全部健康指标详情页（心率、睡眠、HRV、步数、步行距离、压力、血氧、皮肤温度、PAI）统一采用行内上一天/下一天切换、左右滑动与顶栏日历弹窗。
  - 收紧**电量历史**、各指标详情和双轴**体重与体成分**趋势图的纵向高度，不用反复下滑就能看到关键数字和明细记录。
- **今日、设备与运动页更清爽**：
  - **今日**：撤掉顶部 14 日睡眠基线对比条；收紧日历弹窗，按当月实际周数动态显示 4–6 行并居中图例。
  - **设备**：电量数值区与卡片背景融为一体，点击整块区域即可进入电量历史；电量详情页的设备图标与设备卡片保持一致；未连接态的**「连接」**（以及临时让出蓝牙后的**「恢复连接」**）按钮改为高对比石墨黑；底部 4 行数据出口恢复直铺，不再折叠收纳。
  - **运动**：去掉运动列表和详情页里「来自 ××」的灰色胶囊按钮，改用更轻的副标题文字标注外部来源。
- **设备设置清理与引导式问题报告**：
  - **设备设置**：移除冗余的独立设备权限页（缺权限提示直接跳转 **「设置 → 后台运行检查」**）；隐藏开发者设置里的空分类标题（例如体脂秤上不相关的驱动、自动化与 GATT 标题）。
  - **报告设备问题**：新增 3 步复现说明和记录目标选择（已配对设备或扫描配对）；2 分钟录制结束后会自动弹窗提示前往预览并发送报告。超过 2 分钟才能复现的问题，可直接点击 **「直接描述问题」** 提交。

### 升级方式

- **从 `v0.2.0`–`v0.2.5` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于与帮助 → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。`vitabridgeDebug` 开发包使用 `.debug` 独立包名，可与正式包共存安装。

### 安装包校验

- **文件**：`VitaBridge-v0.2.6-release.apk`（`27330415` bytes / `26.06` MiB）
- **代码提交**：`93bdae940d`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.6-release.apk.sha256` 校验）：
  `34f3e725db71a8471678ab44200bd49043b7d2e1dfd6bdfbf62d5d2c1e85e288`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
