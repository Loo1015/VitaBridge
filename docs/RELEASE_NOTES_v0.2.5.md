# VitaBridge v0.2.5

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Visual polish, unified sub-pages, cleaner device settings & major bug fixes** (`versionCode: 268`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.4` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This update cleans up light and dark contrast, brings the remaining legacy screens into VitaBridge's card layout, reorganizes cluttered device settings, and fixes several real-world annoyances: repeated 1% battery alerts, Xiaomi display crashes, Xiaomi calendar sync drops, and Huawei/Honor syncs that never finish.

## What's New & Fixed

- **Visual Polish & Unified Screens**:
  - Sharpened light and dark contrast: slightly deeper borderless teal device tiles stand out cleanly against light backgrounds, primary buttons switch to high-contrast graphite black (light) and soft white (dark) with neutral secondary buttons, and teal highlights stay reserved for the bottom navigation bar.
  - Restyled the remaining legacy screens and dialogs into VitaBridge's card layout — including battery history charts, heart-rate measurement and zones, find device, route maps, app/firmware and GPX route installers, watch music and playlist management, watch file browsers, generic scale readings, notification filters, widget editors, and hybrid-watch calibration.
- **Cleaner Device Settings & Accurate Tiles**:
  - Grouped device hardware settings into clearer sections and focused sub-pages instead of long flat lists, and tucked away duplicate or rarely used legacy entries.
  - Fixed the **Alarm** shortcut tile to show how many alarms you actually set instead of the watch's maximum slot limit.
- **Key Bug Fixes**:
  - **Repeated 1% battery alerts**: Fixed low-battery and full-battery alerts popping up on every 1% drop after reconnecting or restarting. VitaBridge now remembers alerts already shown per device and keeps the ongoing connection status notification silent.
  - **Xiaomi / Mi Band display settings crash ([#11](https://github.com/Loo1015/VitaBridge/issues/11))**: Fixed a crash when opening display and screen settings triggered by reordering items or delayed view updates after leaving the screen.
  - **Xiaomi calendar sync ([#12](https://github.com/Loo1015/VitaBridge/issues/12))**: Enabled calendar sync explicitly for Xiaomi devices, triggered calendar updates on manual sync, improved change detection, and handled empty fields and recurring event durations safely so one unusual event no longer drops the rest of your schedule.
  - **Huawei / Honor sync never finishing**: Fixed sync getting stuck in an endless spinner on Huawei and Honor watches/bands — covering workouts without GPS, unanswered or malformed health transfers, mid-sync reconnects, and failed calendar pushes.
- **Everyday Experience, Stability & Battery**:
  - **Today**: Added pull-to-refresh sync and a 14-day personal baseline strip (showing numeric changes for sleep, resting HR, and HRV), and removed idle refresh flicker.
  - **Devices & Settings**: Kept the top data-sync overview visible on **Devices** while collapsing developer export options, fixed missing cloud status indicators and list flicker, and added a cloud/membership status card on **Settings** (hidden on self-hosted servers).
  - **Stability & battery**: Prevented background service crashes on Android 14+, automatically resumed Health Connect sync after re-granting permissions, improved scheduled scale wakeups and temporary Bluetooth-yield reconnection while the phone sleeps, improved voice-call notification handling and backup import cleanup, reduced UI stutter during database writes and search, and made long disconnects easier on battery while reconnecting right away when Bluetooth turns on, the screen unlocks, or the device comes back in range.
- **In-App Updater & Version Label**:
  - Verified update APKs are now cached locally so you don't have to download the same update twice.
  - Fixed the update button becoming unresponsive if you left and returned to the app mid-update.
  - Removed false `-dirty` tags from version strings.

## Upgrading

- **From `v0.2.0`–`v0.2.4` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About & help → Check for updates**) — same signing key, so your database, paired devices, imported history, and cloud sign-in stay intact.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the old Debug APK, then install this Release APK. Local `vitabridgeDebug` builds use a separate `.debug` package name and can run alongside the release app.

## Verification

- **APK**: `VitaBridge-v0.2.5-release.apk` (`27330479` bytes / `26.06` MiB)
- **Code Commit**: `fd153f06fb`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.5-release.apk.sha256`):
  `4e9f002e47902e974b843cc2c2bd50908b010896a095a2c23a7d54e28ac34b56`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v025) &nbsp;|&nbsp; **简体中文**

**配色打磨、遗留页面统一、设备设置整理与多处重点问题修复**（`versionCode: 268`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.4` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版把浅色与深色下的对比度调得更清楚，把剩下的旧版页面和弹窗全部统一成 VitaBridge 卡片样式，重新梳理了凌乱的设备设置，并重点修掉了电量每掉 1% 反复提醒、小米显示设置闪退、小米日历同步丢日程，以及华为/荣耀同步一直转圈不结束的问题。

### 更新内容

- **配色打磨与遗留页面统一**：
  - 优化深浅色配色：浅色下的矿青色设备磁贴略微加深、不加描边，和背景的边界更清楚；主按钮统一改为高对比石墨黑（浅色）/ 柔白（深色）配中性次级按钮，青色强调只留给底部导航栏。
  - 把剩余旧版页面和弹窗全部换成了 VitaBridge 卡片样式，覆盖电池历史曲线、心率测量与区间、查找设备、轨迹地图、应用/固件与 GPX 路线安装、手表音乐与歌单管理、手表文件浏览、通用体脂秤读数、通知过滤、小组件编辑和指针表校准。
- **设备设置整理与磁贴修正**：
  - 按日常用途重新分组设备硬件设置，拆成清晰的二级页，收起重复、低频的旧版入口。
  - 修复 **「闹钟」** 快捷磁贴显示槽位上限的问题，改为显示你实际设置的闹钟数量。
- **重点问题修复**：
  - **电量每掉 1% 反复提醒**：修复断连重连、重启或电量小幅波动时，低电/满电提醒每掉 1% 就弹一次的问题；现在会按设备记住已提醒状态，常驻连接通知也默认静音。
  - **小米 / 小米手环显示设置闪退（[#11](https://github.com/Loo1015/VitaBridge/issues/11)）**：修复打开显示与屏幕设置时，因拖拽排序提前触发写入或退出页面后继续刷新界面导致的崩溃。
  - **小米日历同步（[#12](https://github.com/Loo1015/VitaBridge/issues/12)）**：显式开启小米设备日历同步并在手动同步时一并更新，改进系统日历变动监听，同时兼容字段不全的日程和重复日程时长，单条异常日程不会再截断后面的日程。
  - **华为 / 荣耀同步一直不结束**：修复同步卡在转圈状态不退出的多处问题，涵盖无 GPS 运动记录、扩展健康数据无响应或回包异常、同步中途断连重连，以及日历推送失败卡住状态等情况。
- **日常体验、稳定性与续航**：
  - **今日**页新增下拉刷新同步，以及近 14 天个人基线对比条（展示睡眠、静息心率和 HRV 的数值变化），消除了空闲刷新闪烁。
  - **设备**页保留顶部数据同步概览，折叠低频的本地导出与 Webhook 开发者选项，修复列表刷新闪烁和云同步状态灯漏显示的问题；**设置**页新增云端与会员状态卡（自托管服务器自动隐藏）。
  - 修复 Android 14+ 后台服务偶发闪退，重新授予 Health Connect 权限后自动恢复同步，提升手机锁屏省电时体脂秤定时接收与「临时让出蓝牙」到期重连的可靠性，优化语音通话通知和备份导入临时文件清理。
  - 优化数据库读写、搜索输入与后台蓝牙扫描，减少页面卡顿；设备长时间离线时自动拉长重连间隔来省电，打开蓝牙、亮屏解锁或设备靠近时会立刻恢复连接。
- **应用内更新与版本号**：
  - 下载并通过校验的安装包会自动本地缓存复用，不用重复下载。
  - 修复更新中途切出 App 再回来后，更新按钮点不动的问题。
  - 去掉版本号里误报的 `-dirty` 标记。

### 升级方式

- **从 `v0.2.0`–`v0.2.4` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于与帮助 → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。`vitabridgeDebug` 开发包使用 `.debug` 独立包名，可与正式包共存安装。

### 安装包校验

- **文件**：`VitaBridge-v0.2.5-release.apk`（`27330479` bytes / `26.06` MiB）
- **代码提交**：`fd153f06fb`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.5-release.apk.sha256` 校验）：
  `4e9f002e47902e974b843cc2c2bd50908b010896a095a2c23a7d54e28ac34b56`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
