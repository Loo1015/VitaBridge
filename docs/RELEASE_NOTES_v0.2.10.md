# VitaBridge v0.2.10

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Keep history when unpairing, recover data from Health Connect & lighter Webhook modes** (`versionCode: 273`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0`–`v0.2.9` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> Unpairing a device no longer wipes your local health history. This release also adds Health Connect history recovery and lighter Webhook options for serverless receivers (#24).

## What's New & Fixed

- **Keep local history when unpairing**:
  - Removing a paired wearable or smart scale now moves it under **Unpaired · History kept** instead of deleting its records. Your steps, heart rate, sleep, SpO₂, stress, and workouts stay intact, and you can tap **Re-pair** anytime. Only tapping **Delete** and confirming will erase the device and its local data.
  - Added clearer warnings before permanently deleting archived history or wiping the local database.
- **Recover history from Health Connect**:
  - Added **Settings → Backup & migration → Recover from Health Connect** to bring back steps, heart rate, sleep stages, SpO₂, weight/body data, and workouts if local data was lost after re-pairing or switching builds.
  - Defaults to **VitaBridge records only** (no 30-day cap on Android 14+ for records written by VitaBridge), with an option to include other apps. Local hardware data always takes priority to avoid double counting, and any recovered batch can be undone. Health Connect does not store stress data, so stress curves can't be recovered this way.
- **Webhook options for custom & serverless endpoints (#24)**:
  - Moved the Webhook toggle and endpoint URL to the top of **Settings → Export & push → Webhook push**, with the optional self-hosted deployment prompt folded below.
  - Added **Payload format** under **Advanced settings**: switch to **Daily summary snapshot (lightweight)** (~10–20 KB per push, `kind="summary"`, works without Health Connect), or stay on **Raw incremental records (default)** and use **Exclude high-frequency types** to skip noisy streams like active calories or steps.
  - Receivers that return HTTP `2xx` with `{"ok": false}` (common on Google Apps Script) are now treated as failed deliveries, so VitaBridge keeps the sync cursor and retries later instead of skipping data.
- **UI cleanup**:
  - Removed leftover legacy Gadgetbridge fallback paths so dialogs and settings screens render with one consistent style.

## Upgrading

- **From `v0.2.0`–`v0.2.9` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About & help → Check for updates**) — same signing key, so your database, paired devices, imported history, and cloud sign-in stay intact.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the Debug APK, then install this Release APK. Debug builds use `nodomain.freeyourgadget.vitabridge.debug` and can run alongside the release app.

## Verification

- **APK**: `VitaBridge-v0.2.10-release.apk` (`27428045` bytes / `26.16` MiB)
- **Code Commit**: `c5341b01a8`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.10-release.apk.sha256`):
  `c0c68d7db8f7b23ba102eede818d77be7ad4691ae3a84e5fea80ff6298990329`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v0210) &nbsp;|&nbsp; **简体中文**

**解绑保留本地历史、从 Health Connect 恢复数据与轻量 Webhook 选项**（`versionCode: 273`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0`–`v0.2.9` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 移除设备配对现在不会再把本地历史一起清掉；这一版还补上了从 Health Connect 恢复历史记录，以及适合无服务器接收端的轻量 Webhook 选项（#24）。

### 更新内容

- **移除配对默认保留历史**：
  - 移除手环、手表或体脂秤配对后，设备会移到 **「已移除配对 · 保留历史」**，之前的步数、心率、睡眠、血氧、压力和运动记录都会留着，之后点 **「重新配对」** 就能接着用；只有点 **「彻底删除」** 并确认后才会清掉本地记录。
  - 彻底删除设备历史或清空本地数据库前，补上了更明确的二次确认提示。
- **从 Health Connect 恢复历史**：
  - 新增 **「设置 → 备份与迁移 → 从 Health Connect 恢复历史」**，如果之前重配设备或换装包丢了本地数据，可以直接把 Health Connect 里存的步数、心率、睡眠分期、血氧、体重体脂和运动记录找回来。
  - 默认 **「仅恢复 VitaBridge 写入的记录」**（Android 14+ 读自己写入的记录没有 30 天限制），也可以勾选包含其他 App 的数据。恢复的数据和手环本地数据重叠时以手环为准，不会重复计数，每一批都支持撤销。Health Connect 本身没有压力记录，压力曲线无法从这里恢复。
- **自定义 Webhook 选项调整（#24）**：
  - **「设置 → 导出与推送 → Webhook 推送」** 把开关和接收地址放到最上面，可选的自托管部署提示词默认折叠在下面。
  - **「高级设置」** 里新增 **「推送内容模式」**：可以切到 **「每日摘要快照（轻量）」**（每次约 10–20 KB，`kind="summary"`，不依赖 Health Connect，适合 GAS、Cloudflare Workers 或在线表格）；用默认的 **「原始增量记录」** 时，也可以在 **「排除高频记录类型」** 里按需去掉活动热量、步数、心率这类高频数据。
  - 接收端返回 HTTP `2xx` 但 JSON 里带 `{"ok": false}` 时（比如 Google Apps Script 出错），现在会当成投递失败处理，保留游标等下次重试，不会漏掉这批数据。
- **界面清理**：
  - 删掉了残留的旧版 Gadgetbridge 界面回退代码，应用内弹窗和设置页样式保持一致。

### 升级方式

- **从 `v0.2.0`–`v0.2.9` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于与帮助 → 检查更新」**），签名一致，本地数据库、已配对设备、已导入历史和云端登录态都会保留。
- **从本机 Debug 包切换**：先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包再装正式包。Debug 包名是 `nodomain.freeyourgadget.vitabridge.debug`，可以和正式包共存。

### 安装包校验

- **文件**：`VitaBridge-v0.2.10-release.apk`（`27428045` bytes / `26.16` MiB）
- **代码提交**：`c5341b01a8`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.10-release.apk.sha256` 校验）：
  `c0c68d7db8f7b23ba102eede818d77be7ad4691ae3a84e5fea80ff6298990329`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
