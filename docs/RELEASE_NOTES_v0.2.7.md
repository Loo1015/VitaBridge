# VitaBridge v0.2.7

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Dynamic alarm slots, Xiaomi calendar sync fix, Display items repair & clearer checkboxes** (`versionCode: 270`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.6` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release removes the fixed 5-alarm cap on watches with dynamic alarm lists, fixes Xiaomi calendar sync when looking 2 or more days ahead, repairs the **Display items** dialog and blank settings rows, fixes dark-on-dark checkboxes in Light theme, and removes duplicate color blocks from the calendar picker.

## What's New & Fixed

- **Alarms & Calendar Sync**:
  - **Dynamic alarm slots (#14)**: Removed the fixed 5-alarm limit on watches with variable alarm lists (such as Huawei and Honor watches). You can keep adding alarms directly, alarms created on the watch sync back without overwriting existing ones in the app, and if the watch reaches its own capacity, the app notifies you and aligns with the watch's alarm list.
  - **Xiaomi calendar sync (#12)**: Fixed calendar sync dropping upcoming events on Xiaomi wearables when **Number of days ahead** is set to 2 or more days — including events with no reminder set or with longer titles and notes (up to 20 upcoming events). Also added handling for watch-initiated calendar sync requests.
- **Settings, Dialogs & Visual Polish**:
  - **Display items dialog (#11)**: Fixed **Display items** failing to open or crashing when checking, reordering, or saving active items on Xiaomi and Huami bands, and fixed the row vanishing after tapping OK.
  - **Settings rows staying visible (#15)**: Fixed settings rows and buttons turning blank (while remaining clickable) after toggling switches, changing option values, or jumping to a highlighted row from search.
  - **Checkboxes, calendar picker & dividers**: Fixed dark-on-dark checkmarks in Light theme across calendar selection, notification batch selection, vendor import, and installer screens; removed duplicate calendar color blocks from the calendar picker and improved contrast in the event-color filter dialog; synced settings card dividers with expand/collapse animations.

## Upgrading

- **From `v0.2.0`–`v0.2.6` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About & help → Check for updates**) — same signing key, so your database, paired devices, imported history, and cloud sign-in stay intact.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the old Debug APK, then install this Release APK. Local `vitabridgeDebug` builds use a separate `.debug` package name and can run alongside the release app.

## Verification

- **APK**: `VitaBridge-v0.2.7-release.apk` (`27335265` bytes / `26.07` MiB)
- **Code Commit**: `3d401dab7e`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.7-release.apk.sha256`):
  `51ac5cc3d69d17315aee3f6c392249213f98fddffcccf55db55aaf16fcdff1da`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v027) &nbsp;|&nbsp; **简体中文**

**动态闹钟上限、小米日历同步修复、显示内容弹窗与复选框清晰度改进**（`versionCode: 270`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.6` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版去掉了动态闹钟列表手表上的 5 个硬上限，修复了小米设备在「提前天数」设为 2 天及以上时的日历同步丢包问题，修好了「显示内容」排序弹窗和设置行变空白问题，同时解决了浅色模式下复选框发黑、日历重复色块与展开分隔线不同步的显示细节。

### 更新内容

- **闹钟与日历同步**：
  - **动态闹钟槽位（#14）**：去掉了华为、荣耀等动态列表手表上写死的 5 个闹钟上限。现在可以直接继续添加闹钟，手表上新增的闹钟同步回来后也不会再把 App 里已有的闹钟顶掉；如果真的达到手表自身的容量上限，App 会提示你并自动和手表上的闹钟列表对齐。
  - **小米日历同步（#12）**：修复了在小米穿戴设备上将 **「提前天数」** 设为 2 天或以上时，因部分日程未设提醒或标题/备注较长导致整批日程同步失败的问题（最多同步未来 20 条日程），并补上了手表主动发起的日历同步请求响应。
- **设置、弹窗与界面细节**：
  - **「显示内容」弹窗（#11）**：修复了小米/华米手环打开 **「显示内容」** 弹窗闪退、勾选或拖拽排序后保存异常，以及点确定后整行消失的问题。
  - **设置行保持可见（#15）**：修复了在设置页切换开关、修改选项或从搜索结果高亮跳转后，整行文字与按钮变空白但仍可点击的问题。
  - **复选框、日历选择器与分隔线**：修复浅色模式下日历选择、通知批量勾选、导入分类与安装确认页复选框对勾发黑看不清的问题；隐藏日历选择列表里重复无意义的色块，并将活动颜色筛选弹窗改为圆角色块配高对比度勾选标记；让设置卡片分隔线随折叠展开动画同步显示与收起。

### 升级方式

- **从 `v0.2.0`–`v0.2.6` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于与帮助 → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。`vitabridgeDebug` 开发包使用 `.debug` 独立包名，可与正式包共存安装。

### 安装包校验

- **文件**：`VitaBridge-v0.2.7-release.apk`（`27335265` bytes / `26.07` MiB）
- **代码提交**：`3d401dab7e`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.7-release.apk.sha256` 校验）：
  `51ac5cc3d69d17315aee3f6c392249213f98fddffcccf55db55aaf16fcdff1da`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
