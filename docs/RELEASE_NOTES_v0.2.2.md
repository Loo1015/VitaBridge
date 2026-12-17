# VitaBridge v0.2.2

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Bug-fix & reliability update** (`versionCode: 265`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.1` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release fixes two-way alarm sync on newer Xiaomi bands (plus other watches that report alarms back) and overhauls watch media controls so playback stays responsive without random "play music on your phone first" prompts or brief video clips hijacking your music or audiobook.

## What's Fixed

- **Reliable Two-Way Alarm Sync (Xiaomi & Multi-Brand Wearables, [#5](https://github.com/Loo1015/VitaBridge/issues/5))**:
  - Newer Xiaomi bands (such as Mi Band 8 Pro) now treat the wearable as the source of truth: existing alarms already on the band are imported on connect, alarms added directly on the band appear when you open the **Alarms** screen, empty `06:30` placeholder slots are no longer shown as real alarms, and outdated phone-side lists will no longer overwrite or wipe band alarms.
  - Other wearables that report their alarms back (including Zepp OS / Amazfit, GloryFitPro, and Pixoo) now share the same alarm import behavior instead of silently dropping existing watch alarms.
- **Smoother Watch Media Controls & Smarter Player Selection**:
  - Real-time media session tracking now pushes play, pause, and track changes even when a player updates playback state without re-posting a notification, and media controls work out of the box without adding music or audiobook apps to your notification forwarding whitelist.
  - Background or frozen music players now receive media-button wake events when supported, and track buffering no longer drops the watch into a "no music" state.
  - **Huawei & Honor watches / bands**: Fixed intermittent unresponsive controls and spurious *"Please play music on your phone first"* alerts during track changes, pauses, or phone volume adjustments.
  - **No more accidental hijacking**: Empty-title or uncontrollable background sessions (such as webviews or in-app previews) can no longer hijack an active music or audiobook player. Brief video clips (`< 3s`) remain controllable while playing, then snap straight back to your previous player once paused; closing a longer-watched video app falls back cleanly through your recently active players.
- **Clearer Update Check Copy**:
  - Updated the **Settings → About VitaBridge → Check automatically** subtitle to accurately reflect that daily silent checks run when opening the app.

## Upgrading

- **From `v0.2.0`–`v0.2.1` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About VitaBridge → Check for updates**) — same signing key, so your database, paired devices, imported batches, and cloud session are preserved.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the Debug APK, then install this Release APK.

## Verification

- **APK**: `VitaBridge-v0.2.2-release.apk` (`26,955,743` bytes / `25.71 MiB`)
- **Code Commit**: `83150c0d6a`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.2-release.apk.sha256`):
  `c1f77b7120460ddc4e73e28edb498bf3428e5b2bcadd811f222ac26a25a7edd8`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v022) &nbsp;|&nbsp; **简体中文**

**问题修复与体验加固更新**（`versionCode: 265`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.1` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版修复了小米新协议手环等设备的闹钟双向同步问题，并全面重构了手环媒体控制：切歌/暂停更跟手、不再无故弹出「请先在手机端播放音乐」，听歌或听书途中刷到短视频也不再轻易把控制权抢走。

### 更新内容

- **修复小米及多品牌设备闹钟同步（[#5](https://github.com/Loo1015/VitaBridge/issues/5)）**：
  - 小米新协议手环（如小米手环 8 Pro）改为以手环为准：连接时自动导入手环上原有的闹钟，在手环端新增闹钟后打开 App **「闹钟」** 页会自动拉取同步；不再把空占位槽误显示为多条 `06:30` 闹钟，也避免 App 侧旧列表误删或覆盖手环上的闹钟。
  - Zepp OS / Amazfit、GloryFitPro、Pixoo 等支持回读闹钟的设备同步采用同一套导入逻辑，首次连接或回读时不再丢弃手表已有闹钟。
- **全面优化手环媒体控制与防抢权体验**：
  - 改为实时监听手机媒体会话，即使播放器切歌或暂停时不重新发通知也能及时同步到手表；默认不再要求把音乐/听书 App 加入消息通知白名单，开箱即用。
  - 支持媒体按键唤醒被系统冻结在后台的播放器，缓冲切歌时不再短暂判定为「无播放」。
  - **华为 / 荣耀手表与手环**：修复音乐控制时好时坏、切歌或调节手机音量时反复弹出「请先在手机端播放音乐」的问题。
  - **防空壳与短视频误抢权**：无标题或不可控的后台会话不再挤掉正在听的音乐或听书；听书/听歌途中点开不足 3 秒的短视频，播放当下仍可用手环暂停，一暂停就自动回到原本的播放器；看完长视频划掉后也会按最近播放记录精准回退。
- **细节文案修正**：
  - 将 **「设置 → 关于 VitaBridge → 自动检查更新」** 副标题修正为「每天打开应用时静默检查一次 GitHub Releases」，与实际触发时机一致。

### 升级方式

- **从 `v0.2.0`–`v0.2.1` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于 VitaBridge → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史批次与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。

### 安装包校验

- **文件**：`VitaBridge-v0.2.2-release.apk`（`26,955,743` bytes / `25.71 MiB`）
- **代码提交**：`83150c0d6a`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.2-release.apk.sha256` 校验）：
  `c1f77b7120460ddc4e73e28edb498bf3428e5b2bcadd811f222ac26a25a7edd8`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
