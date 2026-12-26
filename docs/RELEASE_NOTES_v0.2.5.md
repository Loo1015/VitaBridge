# VitaBridge v0.2.5

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Visual polish, unified sub-pages, cleaner device settings & Xiaomi fixes** (`versionCode: 268`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.4` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release sharpens light and dark contrast with deeper borderless device tiles and high-contrast primary buttons, brings the remaining legacy screens and dialogs into VitaBridge's card layout, reorganizes device settings into clearer sections, caches verified update downloads, and fixes the Xiaomi display settings crash and calendar sync issues.

## What's New & Fixed

- **Refined Visuals & Unified Sub-Pages**:
  - Updated the light and dark palette: deeper borderless mineral-teal device tiles stand out clearly from the background, primary buttons use high-contrast neutral fills (graphite black in light mode, soft white in dark mode) with neutral tonal controls, and teal accent pills are reserved for the bottom navigation bar.
  - Updated remaining legacy screens and dialogs to match VitaBridge's card layout, covering battery history charts, heart-rate measurement and zones, find device, route map summaries, device app and firmware installers, the GPX route installer, music and playlist management, watch file and FTP browsers, generic weight scale readings, notification filters and replacements, widget screen editors, and hybrid-watch calibration screens.
- **Cleaner Device Settings & Accurate Shortcut Tiles**:
  - Reorganized device hardware settings into clearer sections and focused sub-pages instead of long flat lists, and hid duplicate or low-use legacy entries.
  - Fixed the **Alarm** shortcut tile to display how many alarms you have configured rather than the device's maximum slot limit.
- **Bug Fixes (Issues #11 & #12 & Battery Alerts)**:
  - **Repeated 1% battery drop alerts**: Fixed low-battery and full-battery alerts firing on every 1% change after reconnects or restarts by persisting a per-device alert latch with hysteresis, correcting notification cleanup logic, removing premature Huawei/Honor level overwrites, and silencing ongoing status notifications.
  - **Xiaomi / Mi Band display settings crash ([#11](https://github.com/Loo1015/VitaBridge/issues/11))**: Fixed a crash when opening display and screen settings caused by reordering items firing premature writes or running after the view detached.
  - **Xiaomi calendar sync ([#12](https://github.com/Loo1015/VitaBridge/issues/12))**: Fixed calendar reads failing on events with empty fields, explicitly enabled calendar sync for Xiaomi devices, triggered calendar updates during manual sync, improved system calendar change detection, and guarded RFC 5545 duration parsing, null extended properties, and per-row reads so one malformed entry cannot truncate the remaining events.
  - **Huawei / Honor sync stalls**: Fixed file download queue deadlocks on error, malformed, or empty GPS responses; added timeouts and error cleanup for file hashes, block transfers, and P2P dictionary sync; fixed activity and workout sync state tracking (including disconnect reset and GPS counter clamping); and released the busy indicator when calendar uploads fail.
- **Reliability, Performance & Experience Polish**:
  - Added Android 14+ foreground service crash guards, serialized cloud token refresh with account-change checks, automatic Health Connect token refresh on permission changes, manifest-registered scale window Doze wakeups, VoIP notification text handling, Zip import temp cleanup, SAF fallback truncation, watchdog clock-rollback guards, and manifest-based Bluetooth Yield expiry reconnection.
  - Unblocked main-thread database locks, cached encrypted preference handles, shared the HTTP connection pool across background clients, added search debouncing and font caching, fixed BLE scan leaks on teardown, and widened idle reconnect backoff (up to 600s) with immediate wake on Bluetooth-on, unlock, or ACL connect.
  - Fixed the cloud status lamp blind spot on **Today**, **Devices**, and **Settings**; kept the 3-stage Data Pipeline card expanded at the top of **Devices** while collapsing developer outlets (`SAF / Webhook`) and eliminating device-list refresh flicker; added pull-to-sync and a 14-day numeric baseline strip to **Today**; and added a capability-driven cloud/membership card on **Settings** (hidden on self-hosted servers).
- **In-App Updater & Version Info**:
  - Verified update APKs are now cached and reused instead of being downloaded again.
  - Fixed the update button becoming unresponsive after leaving and returning to the app during an update.
  - Removed false `-dirty` suffixes from version strings caused by line-ending or file-mode differences.

## Upgrading

- **From `v0.2.0`–`v0.2.4` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About & help → Check for updates**) — same signing key, so your database, paired devices, imported batches, and cloud session are preserved.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the old Debug APK, then install this Release APK. Local `vitabridgeDebug` builds use a separate `.debug` package name and can run alongside the release app.

## Verification

- **APK**: `VitaBridge-v0.2.5-release.apk` (`27330499` bytes / `26.06` MiB)
- **Code Commit**: `77cde5080c`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.5-release.apk.sha256`):
  `24abb3c9f5704fa5535d68afb5ec088debc9b8a8bc3c7a190166645cc66e38b5`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v025) &nbsp;|&nbsp; **简体中文**

**配色细节打磨、遗留页面统一、设备设置整理与小米问题修复**（`versionCode: 268`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.4` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版加深了无描边矿青色设备磁贴在浅色背景下的边界感，主按钮统一改为高对比中性色并收紧青色强调胶囊范围；把剩余的旧版二级页面和弹窗统一为 VitaBridge 卡片样式，整理了设备硬件设置分类，修复了应用内更新安装包复用与按钮卡死，以及小米显示设置崩溃和日历同步问题。

### 更新内容

- **配色细节打磨与遗留页面统一**：
  - 调整深浅色配色：矿青色设备磁贴略微加深、不加描边，在浅色背景下边界更清楚；主操作按钮改用高对比中性色（浅色为石墨黑、深色为柔白）搭配中性次级按钮，青色强调胶囊仅保留在底部导航栏。
  - 将剩余旧版页面与弹窗统一为 VitaBridge 卡片样式，覆盖电池历史曲线、心率测量与区间、查找设备、轨迹地图摘要、应用与固件安装、GPX 路线安装、手表音乐与歌单管理、文件与 FTP 浏览、通用体脂秤读数、通知过滤与替换、小组件屏幕编辑以及指针表校准等页面。
- **设备设置整理与快捷磁贴修正**：
  - 把设备硬件设置按用途重新分组并拆分为更清晰的二级页，折叠或隐藏重复、低频的旧版入口。
  - 修复 **「闹钟」** 快捷磁贴显示设备槽位上限的问题，改为显示当前已配置的闹钟数量。
- **问题修复（Issues #11 / #12 与电量重复提醒）**：
  - **电量每掉 1% 重复提醒**：修复了断连重连、重启或电量波动时低电/满电提醒反复弹出的问题；现已改为按设备持久化锁存并加入回滞复位，修正通知清理条件、移除华为/荣耀提前覆写电量，并将常驻状态通知设为静音。
  - **小米 / 小米手环显示设置崩溃（[#11](https://github.com/Loo1015/VitaBridge/issues/11)）**：修复打开显示与屏幕设置时，因列表项调整顺序提前触发写入或页面销毁后继续更新视图导致的闪退。
  - **小米日历同步（[#12](https://github.com/Loo1015/VitaBridge/issues/12)）**：修复日历事件字段为空时读取失败的问题，显式开启小米设备日历同步并在手动同步时一并触发，改进系统日历变更监听，并加固 RFC 5545 时长解析、空扩展属性防空指针与单行异常隔离，避免单条异常日程阻断后续日程同步。
  - **华为 / 荣耀同步卡死**：修复文件下载队列在异常响应、分片错误或无 GPS 文件时锁死的问题；补齐文件哈希、分片传输和 P2P 字典同步的超时与异常清理；修正活动与运动同步状态机（含断连重置和 GPS 计数下溢保护）；并确保日历上传失败时释放忙碌状态。
- **稳定性、性能与日常体验打磨**：
  - 补齐 Android 14+ 前台服务启动兜底、云端并发刷新加锁与切号校验、Health Connect 权限变更自动刷新增量游标、体脂秤定时窗口 Doze 跨进程唤醒、VoIP 富文本通知兼容、备份导入临时文件清理、SAF 降级写入截断、通知看门狗时钟回拨保护与蓝牙让渡到期冷唤醒重连。
  - 解除主线程数据库写锁阻塞，缓存加密偏好句柄并共享 HTTP 连接池，加入搜索防抖与数字字体缓存，修复 BLE 扫描退出泄漏，并将长时间断连退避上限阶梯放宽至 600 秒（蓝牙开启、解锁或 ACL 连入立即重置重连）。
  - 修复 **今日 / 设备 / 设置** 三端状态灯漏判云同步开启态的问题；**设备**页顶部保持三段数据链路卡展开并折叠开发出口（`SAF / Webhook`），消除列表刷新闪烁；**今日**页新增下拉同步与 14 天纯数字基线偏差条并消除空闲闪烁重建；**设置**页新增按服务端能力显示的云端/会员卡（自托管自动隐藏）。
- **应用内更新与版本号信息**：
  - 已下载并通过校验的更新安装包会本地缓存复用，避免重复下载。
  - 修复更新过程中意外退出再回到 App 后，更新按钮点击失效的问题。
  - 清理版本号中因换行符或文件权限差异误触发的 `-dirty` 标记。

### 升级方式

- **从 `v0.2.0`–`v0.2.4` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于与帮助 → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史批次与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。`vitabridgeDebug` 开发包使用 `.debug` 独立包名，可与正式包共存安装。

### 安装包校验

- **文件**：`VitaBridge-v0.2.5-release.apk`（`27330499` bytes / `26.06` MiB）
- **代码提交**：`77cde5080c`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.5-release.apk.sha256` 校验）：
  `24abb3c9f5704fa5535d68afb5ec088debc9b8a8bc3c7a190166645cc66e38b5`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
