# VitaBridge v0.2.9

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Call alerts & quick SMS replies, cleaner notifications, reliable Bluetooth reconnects, preserved wearable settings & soundcore case battery fix** (`versionCode: 272`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.8` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release fixes incoming call alerts, adds quick SMS replies and an opt-in phone-silencing option for cellular call mute, filters noisy background and silent update alerts (such as low-battery warnings repeating every 1%), stabilizes Bluetooth reconnects, stops Huawei/Honor wearables from resetting on-device switches on connect, and fixes **soundcore Liberty 4 NC** charging case battery readings alongside watchface, chart, and UI fixes.

## What's New & Fixed

- **Calls & Notification Filtering**:
  - **Huawei/Honor incoming call alerts & quick SMS replies**: Fixed rejected incoming call alerts and missing call permission prompts. Added swipe-up quick SMS replies with an SMS permission check, fixed tapping Mute accidentally answering cellular calls, and added an opt-in **Settings → Notification forwarding → Silence phone on call mute** switch (off by default, cellular calls only).
  - **Messaging app voice & video calls**: Preserved caller names on wearables, kept hang-up controls for apps that support standard call actions, and routed non-controllable calls (such as WeChat calls on Honor wearables) to clean native alerts without non-working hang-up or SMS buttons.
  - **Cleaner notifications (#22, #23)**: Filtered blank notifications, empty group summaries, ongoing/background noise, and repeated alerts from silent in-place updates (such as system battery warnings firing every 1%) while keeping normal push notifications on domestic Android ROMs intact.
- **Bluetooth Reliability & Wearable Settings**:
  - **Stuck reconnect recovery**: Fixed Bluetooth reconnects getting stuck on "Connecting" after unexpected disconnects or stale sessions.
  - **Preserved Huawei/Honor device settings**: Connecting no longer resets on-device switches (raise-to-wake, heart rate, SpO₂, sleep, and stress monitoring); VitaBridge now reads back your current switch states from the wearable.
  - **Huawei/Honor watchface switching (#21)**: Fixed watchface list parsing crashes and watchface ID corruption when viewing or switching installed watchfaces.
- **Device Compatibility & Calendar**:
  - **soundcore Liberty 4 NC case battery (#16)**: Fixed the charging case battery showing blank or incorrect values.
  - **Calendar event cap hint & emoji toggle (#12)**: Added device event-limit hints in calendar sync settings where applicable, plus an opt-in **Remove emojis from calendar events** toggle for bands that display emojis as blank boxes.
- **Charts, Routes & Interface Fixes**:
  - **Route maps & charts (#20)**: Fixed workout route basemap crashes, chart scrub/scroll gesture conflicts, and detail-page display bugs.
  - **Back gesture & pairing button styling (#8)**: Pressing Back while editing device tiles now exits edit mode instead of closing the app. Fixed Material buttons occasionally falling back to bright magenta during pairing and setup.

## Upgrading

- **From `v0.2.0`–`v0.2.8` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About & help → Check for updates**) — same signing key, so your database, paired devices, imported history, and cloud sign-in stay intact.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the old Debug APK, then install this Release APK. Local `vitabridgeDebug` builds use a separate `.debug` package name and can run alongside the release app.

## Verification

- **APK**: `VitaBridge-v0.2.9-release.apk` (`27355989` bytes / `26.09` MiB)
- **Code Commit**: `cc3e61c7e0`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.9-release.apk.sha256`):
  `51c74c3b98db5878762229e853b108592d308610564b09da8234355277301414`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v029) &nbsp;|&nbsp; **简体中文**

**来电提醒与快捷短信回复、通知降噪、蓝牙重连防卡死、保留手环原设置与 soundcore 充电盒电量修复**（`versionCode: 272`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.8` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版修好了来电提醒与静音误接听，补上了快捷短信回复和可选的手机同步静音开关，过滤掉空白及静默原地更新的重复提醒（如系统电量每掉 1% 弹一次），加固了蓝牙自动重连，避免华为 / 荣耀穿戴连接时重置设备自带开关，同时修复了 **soundcore Liberty 4 NC** 充电盒电量、表盘列表与运动图表等问题。

### 更新内容

- **来电体验与通知过滤**：
  - **华为 / 荣耀来电提醒与快捷短信回复**：修复来电提醒被拒收与缺少权限提示的问题；新增上滑快捷短信回复及短信权限检查；修复在设备上点静音误把运营商来电接起的问题，并新增默认关闭的 **「设置 → 通知转发 → 来电静音时同步静音手机」** 开关（仅限运营商来电）。
  - **应用语音与视频通话**：在穿戴设备上正确保留来电者姓名；支持标准通话操作的应用继续提供挂断入口，不支持控制挂断的通话（如荣耀穿戴上的微信通话）改为清爽的原生提醒，不再显示无效的挂断或短信按钮。
  - **通知降噪过滤（#22、#23）**：过滤空白通知、空群组摘要、常驻与后台噪音，以及静默原地更新导致的重复推送（例如系统低电量提示每掉 1% 震动一次），同时保留国内系统常见的正常推送通知。
- **蓝牙重连与穿戴设置同步**：
  - **蓝牙重连防卡死**：修复异常断连或旧会话残留后，界面长时间卡在「连接中」无法恢复的问题。
  - **保留华为 / 荣耀设备设置**：连接时不再重置抬腕亮屏、连续心率、血氧、睡眠与压力等设备端开关，改为自动回读手环/手表当前的开关状态。
  - **华为 / 荣耀表盘切换（#21）**：修复查看或切换已安装表盘时的列表解析崩溃与表盘 ID 异常问题。
- **设备兼容与日历同步**：
  - **soundcore Liberty 4 NC 充电盒电量（#16）**：修复充电盒电量显示空白或数值异常的问题。
  - **日历条数上限提示与移除 Emoji（#12）**：在相关设备的日历同步设置中显示未来日程上限提示，并新增默认关闭的 **「同步日程时移除 Emoji」** 开关，避免不支持 Emoji 的手环显示成空白方框。
- **图表、轨迹与界面修复**：
  - **运动轨迹与图表（#20）**：修复运动轨迹底图崩溃、图表滑动与手势冲突及详情页显示异常。
  - **返回键与配对按钮样式（#8）**：设备页磁贴编辑态按系统返回键时改为退出编辑，不再直接关闭 App；修复配对与引导流程中按钮偶发变成亮玫红色的问题。

### 升级方式

- **从 `v0.2.0`–`v0.2.8` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于与帮助 → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。`vitabridgeDebug` 开发包使用 `.debug` 独立包名，可与正式包共存安装。

### 安装包校验

- **文件**：`VitaBridge-v0.2.9-release.apk`（`27355989` bytes / `26.09` MiB）
- **代码提交**：`cc3e61c7e0`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.9-release.apk.sha256` 校验）：
  `51c74c3b98db5878762229e853b108592d308610564b09da8234355277301414`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
