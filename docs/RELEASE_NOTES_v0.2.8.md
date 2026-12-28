# VitaBridge v0.2.8

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Alarm sync hotfix, Xiaomi Display items saving, bottom-row clipping fix & keyboard-friendly problem reporting** (`versionCode: 271`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.7` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release fixes the Huawei/Honor alarm sync error introduced in `v0.2.7`, ensures **Display items** changes actually save to Xiaomi wearables, stops sticky bottom buttons and system navigation bars from covering the last row on long pages, and makes the **Report a device problem** form easier to fill out and submit with the keyboard open.

## What's New & Fixed

- **Alarms & Band Display Sync**:
  - **Huawei/Honor alarm sync hotfix**: Fixed the recurring error message shown when syncing alarms on watches whose existing alarm list shrinks after deleting or updating entries (a regression introduced in `v0.2.7`). Also replaced the raw English failure popup with a clear, localized message prompting you to pull down in Alarms to retry.
  - **Xiaomi Display items saving (#11)**: Fixed checking, unchecking, and reordering **Display items** failing to stick on the band. Only supported bands include the "More" section, permanent built-in items stay visible as required, and unsupported extra entries are no longer sent during sync.
- **Layout & Problem Reporting**:
  - **Bottom-row visibility (#18)**: Fixed the last row on settings, diagnostics, and other scrolling pages getting clipped behind sticky bottom buttons or system gesture/navigation bars.
  - **Report a device problem form**: Docked **Preview report** above the keyboard so you can submit without dismissing input first, and replaced the hidden tooltip error with a clear inline message that scrolls the missing or invalid field into view and clears as soon as you type.

## Upgrading

- **From `v0.2.0`–`v0.2.7` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About & help → Check for updates**) — same signing key, so your database, paired devices, imported history, and cloud sign-in stay intact.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the old Debug APK, then install this Release APK. Local `vitabridgeDebug` builds use a separate `.debug` package name and can run alongside the release app.

## Verification

- **APK**: `VitaBridge-v0.2.8-release.apk` (`27336505` bytes / `26.07` MiB)
- **Code Commit**: `55b334cbaa`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.8-release.apk.sha256`):
  `d554308ea977000e247f60ac628e0fcb8d1e6f08884bff9a55eaf3ad14ef4c8d`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v028) &nbsp;|&nbsp; **简体中文**

**闹钟同步报错热修、小米「显示内容」保存修复、底部遮挡修复与问题反馈表单优化**（`versionCode: 271`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.7` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版紧急修复了 `v0.2.7` 在华为 / 荣耀手表上引发的闹钟同步报错，修好小米穿戴 **「显示内容」** 勾选与排序无法真正保存到手环的问题，解决了长页面底部最后一行被操作栏或系统导航栏遮挡的问题，并让 **「报告设备问题」** 表单在键盘弹出时更容易填写与提交。

### 更新内容

- **闹钟与手环显示同步**：
  - **华为 / 荣耀闹钟同步热修**：修复了 `v0.2.7` 在手表删除或更新闹钟、列表变短后触发的反复同步报错弹窗；同时将原本的英文报错改为清晰的中文提示，方便在闹钟页下拉重试。
  - **小米「显示内容」保存修复（#11）**：修复了在小米穿戴设备上勾选、取消勾选或调整 **「显示内容」** 顺序后无法真正同步到手环的问题。现在仅在手环支持时保留「更多」分组，必留的内置项目不会被误删，也不再向手环发送无效条目。
- **页面布局与问题反馈**：
  - **底部最后一行可见（#18）**：修复了设置页、诊断页等带底部固定按钮或系统导航栏的滚动页面中，最后一行内容被遮挡的问题。
  - **「报告设备问题」表单优化**：将 **「预览报告」** 按钮固定在键盘上方，无需收起键盘即可直接提交；并将容易被忽略的输入框气泡报错改为醒目的行内红字提示，自动聚焦并滚到对应字段，输入后立即清除。

### 升级方式

- **从 `v0.2.0`–`v0.2.7` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于与帮助 → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。`vitabridgeDebug` 开发包使用 `.debug` 独立包名，可与正式包共存安装。

### 安装包校验

- **文件**：`VitaBridge-v0.2.8-release.apk`（`27336505` bytes / `26.07` MiB）
- **代码提交**：`55b334cbaa`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.8-release.apk.sha256` 校验）：
  `d554308ea977000e247f60ac628e0fcb8d1e6f08884bff9a55eaf3ad14ef4c8d`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
