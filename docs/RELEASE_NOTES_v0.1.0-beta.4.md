# VitaBridge v0.1.0-beta.4

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Fourth public Beta release** (`versionCode: 262`, package `nodomain.freeyourgadget.vitabridge` — upgrades in place over `v0.1.0-beta.1` / `beta.2` / `beta.3` and installs alongside upstream Gadgetbridge).

> This release focuses on real-world Bluetooth reliability, background battery life, and pairing fallbacks: fixing reconnect deadlocks that could leave bands stuck on "Connecting…", stopping dormant BLE scales from waking the phone every 64 seconds, and adding direct manual MAC pairing right on the scan screen.

## What's New

- **Bluetooth Reconnect & Stability Hardening (All BLE/BR Devices + Huawei / Honor)**:
  - **No more endless "Connecting…" after a drop**: Reset per-session Huawei/Honor protocol state (in-flight request handlers, partial packet buffers, timers, and encryption keys) on every disconnect and reconnect so a stale auth handler from an earlier drop can no longer hijack the new session.
  - **Full handshake timeouts & automatic recovery**: Added timeouts, error recovery, and a phased initialization watchdog across the Huawei/Honor auth, capability discovery, and dynamic setup chain — when a handshake stalls or fails on reconnect, VitaBridge now closes the underlying Bluetooth link cleanly before retrying.
  - **Stopped the `0x0F/0x04` weather retry storm**: Blocked unsolicited async packets during authentication and stopped replying to error/status frames (such as `NO_PERMISSION`), preventing runaway CPU usage and log growth if a band sends weather probes before authentication finishes.
  - **Generic BLE queue timeouts**: Added a 35-second ATT action timeout and 30-second service-discovery timeout/error recovery in `BtLEQueue` so dropped Android Bluetooth callbacks recover automatically across all BLE brands instead of wedging the queue.
- **Lower Background Battery Drain for Smart Scales + Faster Wearable Reconnect**:
  - On Android 8+, dormant BLE scales already monitored by the Bluetooth controller's hardware-filtered scan are no longer polled by `AlarmManager` every 64 seconds while sitting idle.
  - Decoupled dormant scales from the shared reconnect backoff timer so having a paired smart scale at home no longer pins your watch or band's first reconnect retry at 64 seconds.
- **Manual MAC Pairing Shortcut & Save-for-Later Key Flow**:
  - Added **Add manually** right on the **Add device** scan screen (and top-right menu) with strict MAC normalization (accepts colons, hyphens, spaces, or bare 12-hex strings), so users who already extracted a MAC address can pair without waiting for a scan result.
  - Added **Save device, enter key later** on the pairing key screen so you can add an encrypted wearable or scale first and fill in the AuthKey / Bindkey afterward.
- **Additional Fixes (Sleep, Media Controls, & Xiaomi)**:
  - Fixed a buffer-underflow crash in Huawei TruSleep dictionary parsing when encountering truncated trailing detail bytes, and aligned `SleepSessionSegmenter` stage boundaries to each sample's start time so first-minute stages and single-minute awake periods are preserved accurately.
  - Backported upstream Gadgetbridge fixes: clearing stale media playback state callbacks when switching/pausing tracks, and skipping all-zero Xiaomi Band 8/9/10/11 daily summaries so empty rows are not saved to the database.
  - Silenced noisy `1970` out-of-bounds log warnings in Huawei weather sync when sunrise/sunset or moonrise/moonset timestamps are unset (`0`).

## Upgrading

- **From `v0.1.0-beta.1` / `beta.2` / `beta.3`**: Install the APK directly over your existing release build (or update in-app via **Settings → About → Check for updates**) — same signing key, so your database, paired devices, and cloud session are preserved.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the Debug APK, then install this Release APK.

## Verification

- **APK**: `VitaBridge-v0.1.0-beta.4-release.apk` (`26,613,667` bytes / `25.38 MiB`)
- **Code Commit**: `4e0e7f47d4`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.1.0-beta.4-release.apk.sha256`):
  `15485706e61fff3b98103a7454228f0f956d5f2817a1c7bc4631af1edc694a99`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v010-beta4) &nbsp;|&nbsp; **简体中文**

**第四个公开 Beta 测试版**（`versionCode: 262`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.1.0-beta.1` / `beta.2` / `beta.3` 升级，并可与原版 Gadgetbridge 共存）。

> 本版聚焦真实日常使用中的蓝牙稳定性、后台省电与配对兜底：彻底修复断连重连后卡死在「连接中…」及异常发包耗电问题，消除休眠体脂秤每 64 秒唤醒手机并拖慢手环重连的隐患，并在扫描页新增一键按 MAC 手动添加设备。

### 更新亮点

- **蓝牙重连自愈与稳定性加固（通用 BLE/BR + 华为 / 荣耀系列）**：
  - **修复断连重连卡死在「连接中…」**：在 BLE/BR 断连与每次重连初始化前统一清理会话残留状态（挂起请求、半包缓存、定时任务与会话密钥），杜绝上一次断连残留的认证请求劫持新重连应答。
  - **补齐认证与初始化全链路超时及自动恢复**：为华为/荣耀认证、服务/命令能力探测与动态初始化链路补齐超时、容错恢复与分阶段总看门狗；重连握手失败或超时时彻底关闭底层蓝牙连接后再重试，不再带着僵死 GATT 原地空等。
  - **切断 `0x0F/0x04` 天气异步包死循环**：认证完成前严格拦截异步消息，且对 `NO_PERMISSION` 等状态/错误码不再回包，彻底避免未认证状态下高频乒乓发包导致的 CPU 飙升与日志暴涨。
  - **通用 BLE 队列防死锁**：在 `BtLEQueue` 中为客户端 ATT 操作增加 35 秒超时、为服务发现补齐失败与 30 秒超时自动断连恢复，所有 BLE 品牌遇到系统丢回调时都能自行恢复。
- **休眠体脂秤显著省电 + 手环断连重连提速**：
  - Android 8+ 已由系统蓝牙芯片硬件过滤扫描托管的休眠体脂秤，不再触发 `AlarmManager` 每 64 秒定时唤醒手机轮询（手动临时唤醒窗与低版本回退路径不受影响）。
  - 将休眠体脂秤与全局重连退避解耦：家里配对了体脂秤，不再把手表/手环断连后的首次自动重连也锁死在 64 秒。
- **扫描页一键按 MAC 手动添加 & 稍后填密钥**：
  - 扫描页空态排查卡与右上角菜单新增 **「已有 MAC？手动添加设备」**，支持自动规范化冒号、连字符、空格或纯 12 位十六进制 MAC 地址，拿到 MAC 无需等待扫描即可直接配对。
  - 配对密钥页新增 **「先保存设备，稍后填密钥」**，方便先添加加密穿戴或体脂秤、再回头补填 AuthKey / Bindkey。
- **其他细节修复（睡眠解析、媒体控制与小米手环）**：
  - 修复华为 TruSleep 字典睡眠解析遇到畸形 4 字节尾段时的缓冲下溢崩溃；修正通用 `SleepSessionSegmenter` 分段边界，准确保留首分钟分期与单分钟清醒。
  - 同步合入上游 Gadgetbridge 两项修复：切歌/停播时清理残留的旧播放状态回调（修复手表媒体控制错乱）；小米手环 8/9/10/11 遇到全 0 空位图日汇总时不再向数据库写入空记录。
  - 清理华为天气推送中未设置日出日落/月出月落（`0`）时每次同步刷出 28 条 `1970` 警告日志的问题。

### 升级方式

- **从 `v0.1.0-beta.1` / `beta.2` / `beta.3` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于 → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。

### 安装包校验

- **文件**：`VitaBridge-v0.1.0-beta.4-release.apk`（`26,613,667` bytes / `25.38 MiB`）
- **代码提交**：`4e0e7f47d4`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.1.0-beta.4-release.apk.sha256` 校验）：
  `15485706e61fff3b98103a7454228f0f956d5f2817a1c7bc4631af1edc694a99`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
