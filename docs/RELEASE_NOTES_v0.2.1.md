# VitaBridge v0.2.1

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Maintenance & migration update** (`versionCode: 264`, package `nodomain.freeyourgadget.vitabridge` — installs directly over `v0.2.0` and `v0.1.0-beta.1`–`beta.4`, and runs alongside upstream Gadgetbridge).

> This release completes Official Export History Migration by adding workout import for Mi Fitness, Zepp Life, and Huawei / Honor Health archives — including one-tap updates for packages you already imported in `v0.2.0`.

## What's New

- **Historical Workout Import for Official Vendor Exports**:
  - Open **Settings → Backup & migration → Import Official Export Package** to import past workouts from **Mi Fitness (Xiaomi)**, **Zepp Life**, and **Huawei / Honor Health** official export ZIPs alongside weight, steps, sleep, heart rate, SpO2, and stress.
  - Parses sport type, start and end time, duration, distance, active calories, average and max heart rate, pace/speed, elevation gain, and cadence when present in the archive, and merges them into **Workouts**, **Today**, **Calendar**, **Workout Detail**, optional cloud backfill, and full ZIP backups.
  - Local wearable workouts, imported GPX/FIT files, and Health Connect sessions always take priority when sessions overlap, and any import batch can still be undone cleanly at any time.
  - *Note on GPS routes*: Official Mi Fitness and Zepp Life ZIP exports do not contain standalone GPX track files, and large raw Huawei track blobs are skipped so imports stay fast on-device. Imported workouts focus on summary stats rather than route maps.
- **One-Tap Batch Update for Existing `v0.2.0` Imports**:
  - Already imported your export ZIP in `v0.2.0`? Open **Settings → Backup & migration → Import Official Export Package**, select the same ZIP again, and tap **Update Import** — no need to undo manually first. The existing batch refreshes in place without affecting local hardware data.
- **Workouts Tab Navigation & Card Polish**:
  - Added a **Jump to latest (`YYYY-MM-DD`)** button on the empty **Workouts** state when your imported workout history is older than the default recent window, so older records are one tap away.
  - Shortened imported source labels on workout cards (`Mi Fitness` / `Zepp Life` / `Huawei Health`) with single-line truncation so workout titles stay readable on narrow screens.

## Upgrading

- **From `v0.2.0` or `v0.1.0-beta.1`–`beta.4`**: Install the APK directly over your existing release build (or update in-app via **Settings → About VitaBridge → Check for updates**) — same signing key, so your database, paired devices, imported batches, and cloud session are preserved.
- **From a local Debug build**: Back up your data under **Settings → Backup & migration**, uninstall the Debug APK, then install this Release APK.

## Verification

- **APK**: `VitaBridge-v0.2.1-release.apk` (`26,939,403` bytes / `25.69 MiB`)
- **Code Commit**: `7b79f761a9`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.2.1-release.apk.sha256`):
  `fa7e83ebdc482b87797a874842912e48d2f2b16c64daccac23a4932150943b7f`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v021) &nbsp;|&nbsp; **简体中文**

**功能补齐与体验优化更新**（`versionCode: 264`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.2.0` 及 `v0.1.0-beta.1`–`beta.4` 升级，并可与原版 Gadgetbridge 共存）。

> 这一版为官方导出包一键迁移补齐了历史锻炼记录支持：可直接导入小米运动健康、Zepp Life 与华为 / 荣耀运动健康的历史锻炼；在 `v0.2.0` 里已经导过包的用户，重新选回原压缩包即可一键「更新导入」。

### 更新亮点

- **官方导出包新增历史锻炼记录导入**：
  - 在 **「设置 → 备份与迁移 → 官方导出包一键迁移」** 中，除原有的体重、步数、睡眠、心率、血氧与压力外，现已支持导入 **小米运动健康（Mi Fitness）**、**Zepp Life**、**华为 / 荣耀运动健康** 官方 ZIP 中的历史锻炼记录。
  - 按导出包实际字段解析运动类型、起止时间、时长、距离、活动消耗热量、平均/最大心率、配速/速度、爬升与步频，自动融入 **运动页**、**今日页**、**日历月视图**、**运动详情**、云端按需历史回填及整库 ZIP 备份。
  - 当时间段重叠时，本地手环同步记录、GPX/FIT 轨迹与 Health Connect 记录始终优先，不产生重复卡片；所有导入批次依然随时支持整批撤销。
  - *关于轨迹地图*：小米运动健康与 Zepp Life 的官方 ZIP 导出包不包含离线 GPX 轨迹文件，华为导出包中的超大原始定位串也会跳过以保证手机本地解析流畅，因此迁移的锻炼记录以汇总指标为主、不含路线图。
- **`v0.2.0` 已导入批次支持一键「更新导入」**：
  - 如果你之前在 `v0.2.0` 已经导过一次官方 ZIP，升级后直接再选一次同一个 ZIP，预览页会自动识别可补充的新数据并给出 **「更新导入」** 按钮——不用手动先撤销，直接刷新原批次即可补全历史锻炼记录，且不影响本地硬件数据。
- **运动页历史跳转与窄屏卡片优化**：
  - 当迁移进来的历史锻炼早于默认近 45 天视图、当前窗口为空时，运动页空状态会直接提供 **「跳转到最近记录（YYYY-MM-DD）」** 按钮，一点直达最近一次历史锻炼所在日期。
  - 运动卡片来源徽章改为紧凑品牌短名（`小米运动健康` / `Zepp Life` / `华为运动健康`）并限制单行省略，窄屏下不再挤压运动标题。

### 升级方式

- **从 `v0.2.0` 或 `v0.1.0-beta.1`–`beta.4` 升级**：直接下载覆盖安装（或点 App 内 **「设置 → 关于 VitaBridge → 检查更新」** 自动升级），签名一致，本地数据库、已配对设备、已导入历史批次与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 备份与迁移」** 导出备份，卸载旧 Debug 包后再安装此正式包。

### 安装包校验

- **文件**：`VitaBridge-v0.2.1-release.apk`（`26,939,403` bytes / `25.69 MiB`）
- **代码提交**：`7b79f761a9`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.2.1-release.apk.sha256` 校验）：
  `fa7e83ebdc482b87797a874842912e48d2f2b16c64daccac23a4932150943b7f`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
