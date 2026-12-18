# VitaBridge v0.2.3

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Alarm editor, sync & notification/calendar reliability update** (`versionCode: 266`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.2` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release ships the redesigned alarm editor with smart-wake slot management and cross-brand alarm refresh, fixes Xiaomi calendar reminder encoding, and tightens default notification and calendar-sync behavior for new installs.

## What's New & Fixed

- **Alarm Sync & Slots ([#5](https://github.com/Loo1015/VitaBridge/issues/5))**:
  - Empty placeholder slots (such as the row of `06:30` entries) are no longer listed as alarms; the alarm screen now shows a used/total capacity bar instead.
  - Creating, editing, or deleting an alarm syncs immediately and refreshes the list. A toolbar refresh action and pull-to-refresh are available across Xiaomi, Zepp OS, GloryFitPro, Pixoo, Huawei/Honor, and other read-back devices, so alarms added on the band appear without reconnecting.
- **Redesigned Alarm Editor**:
  - New bottom-sheet editor with a fixed header/footer and IME-safe scrolling; tap the label row once to edit, the default label clears on first focus, and the time wheel and keyboard input share the same numeric font.
  - Selected states for weekdays and repeat presets use deep teal; repeat presets now use the shared button style and wrap long labels.
  - Smart wake is now an explicit alarm type choice: new alarms prefer a regular slot, existing alarms can switch only while the target slot is free (with a clear message when full), and the smart-wake lead time is presented as **Max advance** presets/custom input with the resulting wake window shown live.
- **Xiaomi Device Calendar Reminders ([#7](https://github.com/Loo1015/VitaBridge/issues/7))**:
  - Events with **no reminder** now omit the optional reminder field instead of sending `0`, while an explicit **at-start** reminder sends `0` and a **1-hour-before** reminder sends `60`.
  - Default reminders (`METHOD_DEFAULT` with an explicit lead time) are now recognized, reminders are calculated with millisecond precision (fixing 60 minutes becoming 59), and multi-reminder events select the next upcoming reminder instead of always taking the first list entry.
  - Calendar resync now compares the serialized schedule payload, so a changed next reminder is sent to the band even when the source event content is unchanged.
- **Calendar Sync Defaults for New Setups**:
  - New calendar sync setups now exclude canceled and declined events by default. Existing users keep their saved preferences.
- **Notification Forwarding Defaults for New Installs**:
  - New installs now follow the phone's Do Not Disturb state by default and use a 5-second minimum notification interval. Existing users keep their previous settings, including old defaults they never changed.
  - The notification-access onboarding guide now offers an optional shortcut to choose which apps are forwarded; the existing allow-all strategy remains the default.
- **UI Polish**:
  - Secondary buttons (workout import/calendar, alarm repeat) share one white surface with elevation shadow; workout filter chips use the same text size.
  - Elevated card shadows are protected from clipping across VitaBridge screens, and narrow weekday labels render correctly on all Chinese locales.

## Upgrading

- **From `v0.2.0`–`v0.2.2` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About VitaBridge → Check for updates**) — same signing key, so your database, paired devices, imported batches, and cloud session are preserved.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the Debug APK, then install this Release APK.

## Verification

- **APK**: `VitaBridge-v0.2.3-release.apk` (`26,999,016` bytes / `25.75 MiB)
- **Code Commit**: `761cd1df4d`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.3-release.apk.sha256`):
  `5376f178457f6fd6175600ec7c10a9316e544ee2261366af00b9e1984e35465d`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v023) &nbsp;|&nbsp; **简体中文**

**闹钟编辑、同步与通知/日历修复更新**（`versionCode: 266`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.2` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版带来全新闹钟编辑抽屉、智能唤醒槽位管理与多品牌闹钟刷新，修复小米设备日历提醒编码，并收紧新安装用户的默认通知与日历同步行为。

### 更新内容

- **闹钟同步与槽位（[#5](https://github.com/Loo1015/VitaBridge/issues/5)）**：
  - 空占位槽位（例如成排的 `06:30` 记录）不再显示为闹钟，闹钟页改为显示已用/总数容量条。
  - 新建、编辑或删除闹钟后立即同步并刷新列表；小米、Zepp OS、GloryFitPro、Pixoo、华为/荣耀等可回读设备都增加了顶部刷新按钮与下拉刷新，手环上新增的闹钟无需重连即可看到。
- **全新闹钟编辑抽屉**：
  - 底部抽屉重做，固定标题/保存栏并适配输入法；标签整行单击即可编辑，首次聚焦自动清空默认文字，时间滚轮与键盘输入共用同一数字字体。
  - 星期与重复预设选中态统一为深青色；重复预设改用共用按钮样式，长文案自动换行。
  - 智能唤醒改为明确的闹钟类型选择：新建优先分配普通槽位，已有闹钟仅在目标类型有空闲槽位时允许切换（无空位会明确提示）；「间隔」改为「最多提前」，提供常用分钟数/自定义并实时显示响铃时间范围。
- **修复小米设备日历提醒（[#7](https://github.com/Loo1015/VitaBridge/issues/7)）**：
  - **未设置提醒**的日程改为省略可选的提醒字段，不再下发 `0`；明确设置**开始时提醒**才下发 `0`，**提前 1 小时**下发 `60`。
  - 识别带明确提前量的默认提醒（`METHOD_DEFAULT`），改用毫秒精度计算提醒时间（修复提前 60 分钟被算成 59 分钟的问题），多个提醒时选择最近一个尚未到点的提醒，而不是固定取列表中第一条。
  - 日历重新同步时改为比较实际序列化后的日程数据，即使源日程内容没变，只要下一条提醒时间变化也会重新下发。
- **新日历同步默认值**：
  - 新设置的日历同步默认排除已取消和已拒绝的日程；老用户保留原有已保存的偏好。
- **新安装通知转发默认值**：
  - 新安装默认跟随手机勿扰状态，并将通知最短间隔设为 5 秒；老用户保留原有设置，包括未手动修改过的旧默认值。
  - 通知授权引导页新增可选的「筛选转发应用」入口；原有默认全部允许的策略不变。
- **界面修复**：
  - 次级按钮（运动页导入/日历、闹钟重复预设）统一为白底带阴影样式；运动页筛选 pill 与导入按钮字号一致。
  - 全应用卡片阴影不再被父容器裁剪，中文环境下的星期窄标签渲染也已修正。

### 升级方式

- **从 `v0.2.0`–`v0.2.2` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于 VitaBridge → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史批次与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。

### 安装包校验

- **文件**：`VitaBridge-v0.2.3-release.apk`（`26,999,016` bytes / `25.75 MiB`）
- **代码提交**：`761cd1df4d`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.3-release.apk.sha256` 校验）：
  `5376f178457f6fd6175600ec7c10a9316e544ee2261366af00b9e1984e35465d`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
