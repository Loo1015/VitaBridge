# VitaBridge v0.2.3

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Notification & calendar reliability update** (`versionCode: 266`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.2` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release tightens default notification and calendar-sync behavior for new installs, and fixes Xiaomi device calendar reminder encoding so “no reminder”, “at start”, and “1 hour before” are sent as distinct values.

## What's Fixed

- **Xiaomi Device Calendar Reminders ([#7](https://github.com/Loo1015/VitaBridge/issues/7))**:
  - Events with **no reminder** now omit the optional reminder field instead of sending `0`, while an explicit **at-start** reminder sends `0` and a **1-hour-before** reminder sends `60`.
  - Default reminders (`METHOD_DEFAULT` with an explicit lead time) are now recognized, reminders are calculated with millisecond precision (fixing 60 minutes becoming 59), and multi-reminder events select the next upcoming reminder instead of always taking the first list entry.
  - Calendar resync now compares the serialized schedule payload, so a changed next reminder is sent to the band even when the source event content is unchanged.
- **Calendar Sync Defaults for New Setups**:
  - New calendar sync setups now exclude canceled and declined events by default. Existing users keep their saved preferences.
- **Notification Forwarding Defaults for New Installs**:
  - New installs now follow the phone's Do Not Disturb state by default and use a 5-second minimum notification interval. Existing users keep their previous settings, including old defaults they never changed.
  - The notification-access onboarding guide now offers an optional shortcut to choose which apps are forwarded; the existing allow-all strategy remains the default.

## Upgrading

- **From `v0.2.0`–`v0.2.2` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About VitaBridge → Check for updates**) — same signing key, so your database, paired devices, imported batches, and cloud session are preserved.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the Debug APK, then install this Release APK.

## Verification

- **APK**: `VitaBridge-v0.2.3-release.apk` (`26,956,259` bytes / `25.71 MiB`)
- **Code Commit**: `2718377817`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.3-release.apk.sha256`):
  `3da9b6089f32ebb56feb5b62ca9347da71245741bda3a4bbac87e628e9fdabdd`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v023) &nbsp;|&nbsp; **简体中文**

**通知与日历同步修复更新**（`versionCode: 266`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.2` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版收紧了新安装用户的默认通知与日历同步行为，并修复了小米设备日历提醒编码，让「不提醒」「开始时提醒」「提前 1 小时」按不同值下发。

### 更新内容

- **修复小米设备日历提醒（[#7](https://github.com/Loo1015/VitaBridge/issues/7)）**：
  - **未设置提醒**的日程改为省略可选的提醒字段，不再下发 `0`；明确设置**开始时提醒**才下发 `0`，**提前 1 小时**下发 `60`。
  - 识别带明确提前量的默认提醒（`METHOD_DEFAULT`），改用毫秒精度计算提醒时间（修复提前 60 分钟被算成 59 分钟的问题），多个提醒时选择最近一个尚未到点的提醒，而不是固定取列表中第一条。
  - 日历重新同步时改为比较实际序列化后的日程数据，即使源日程内容没变，只要下一条提醒时间变化也会重新下发。
- **新日历同步默认值**：
  - 新设置的日历同步默认排除已取消和已拒绝的日程；老用户保留原有已保存的偏好。
- **新安装通知转发默认值**：
  - 新安装默认跟随手机勿扰状态，并将通知最短间隔设为 5 秒；老用户保留原有设置，包括未手动修改过的旧默认值。
  - 通知授权引导页新增可选的「筛选转发应用」入口；原有默认全部允许的策略不变。

### 升级方式

- **从 `v0.2.0`–`v0.2.2` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于 VitaBridge → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史批次与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。

### 安装包校验

- **文件**：`VitaBridge-v0.2.3-release.apk`（`26,956,259` bytes / `25.71 MiB`）
- **代码提交**：`2718377817`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.3-release.apk.sha256` 校验）：
  `3da9b6089f32ebb56feb5b62ca9347da71245741bda3a4bbac87e628e9fdabdd`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
