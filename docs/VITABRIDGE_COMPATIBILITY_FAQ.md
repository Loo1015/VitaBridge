# VitaBridge 跨机型 / 跨设备兼容性说明与 FAQ 素材库

> 本文档整理了 VitaBridge 在多品牌手机 ROM、多款穿戴设备与体脂秤、以及不同 Android 版本下的已知差异与最佳实践，可直接作为后续 App 内置 FAQ、GitHub README 和 Release Notes 的素材底稿。

## 1. 数据导出与云盘同步

### Q1：为什么 JSONL 自动导出不再推荐直接选择 Google 云盘目录？

* **原因**：Android 的存储访问框架（SAF）在写入 Google 云盘时，必须依赖 Google 云盘 App 的后台 `DocumentsProvider` 进程处于活跃状态。在锁屏、省电模式或国产 ROM 后台冻结策略下，系统会拒绝后台拉起云盘服务，导致写入报 `No content provider` 或目录不可写。原生 Gadgetbridge 的自动导出（GPX/FIT/DB）同样存在这一限制。

* **建议方案**：

  * **本地落盘（最稳）**：直接选择手机本机内部存储目录（如 `内部存储/VitaBridge`），每天自动生成一份 `YYYY-MM-DD.jsonl`，不依赖任何第三方云盘后台进程。

  * **自动上云**：如需同步到云盘，推荐用专业后台同步工具（如 FolderSync、DriveSync/Autosync、Syncthing）监听本机导出目录；或直接使用 VitaBridge 内置的 **HTTPS Webhook** 实时推送到个人服务端 / 自动化工作流。

### Q2：为什么开源版暂不内置 Google Drive REST API 直连？

* Google Drive REST API 的 Android OAuth Client ID 强绑定 APK 签名证书的 SHA-1，开源项目由不同开发者 fork 自行编译时无法复用同一套 OAuth 凭证；且生产环境发布需要长期维护独立隐私政策站点与 OAuth 同意屏幕。现阶段优先保证**本机导出 + Webhook** 两条零依赖主链路。

* **无服务器轻量替代思路**：如需不自备 VPS 而将数据落盘到个人 Google Drive，也可在自己的 Google 账号部署一个 Google Apps Script（GAS）Web App 作为 Webhook 接收端（VitaBridge 自定义 Webhook 默认跟随 302 跳转，并可在 **「高级设置 → 推送内容模式」** 选择轻量的 **「每日摘要快照」**，或在原始增量模式下排除高频切片）。注意：GAS 无法读取自定义 HTTP Header（需用 URL 参数鉴权并保管好完整 URL），且业务出错时若返回 HTTP 200 需返回 `{"ok": false, "error": "..."}` 以便客户端识别失败、不误推进游标。

## 2. 体脂秤隔夜免开 App 自动读数

### Q3：体脂秤隔夜后，早上不打开 App 直接上秤能自动连上吗？

* **工作原理**：VitaBridge 在 Android 8.0 及以上设备启用了**硬件过滤 BLE 扫描（`PendingIntent` + 蓝牙芯片白名单过滤）**，配合**亮屏/解锁静默自检（`ACTION_USER_PRESENT`）**。在「全天上秤自动唤醒」模式下，即使手机夜间进入深度休眠（Doze），早上上秤时体脂秤发出的蓝牙广播仍可由蓝牙芯片硬件唤醒 VitaBridge 建连读数。

* **使用注意事项**：

  1. **站稳时长**：由于系统对后台硬件过滤扫描采用低功耗间隔（约 2–5 秒一次窗口），上秤后请保持站稳约 5–10 秒直至称重/体脂测量完成。

  2. **Android 8–10 系统**：系统要求**定位开关保持开启**，否则后台 BLE 扫描不会返回结果。

  3. **Android 12+ 系统**：请确保已授予「附近设备（蓝牙扫描与连接）」权限，并在电池设置中设为「无限制」。

### Q4：不同品牌体脂秤的省电策略支持有差异吗？

* **小米体脂秤（Mi Smart Scale / Mi Body Composition Scale）、轻牛（QN Scale）、1byone**：完整支持「全天上秤自动唤醒」「按时段监听」「仅手动唤醒」以及「称重后 N 秒自动休眠」。

* **通用蓝牙标准秤（Generic GATT 0x181D）**：支持全天监听与手动唤醒读数；“称重后自动休眠”钩子暂未单独接入，由体脂秤自身关机自然断开。

## 3. 手环 / 手表常驻连接与消息通知

### Q5：为什么划掉 VitaBridge 后，手环有时会收不到消息通知？为什么官方 App 划掉还能收？

* **系统差异**：荣耀运动健康、小米运动健康等厂商官方 App 在本品牌手机上位于**系统级白名单**，多任务上划清理仅关闭界面，不会强杀其后台服务。而第三方 App（包括 VitaBridge）在多数国产 ROM 上划卡片时会被系统强杀并解绑常驻服务。

* **VitaBridge 已做的代码保障**：

  * 核心通信服务 `DeviceCommunicationService` 与扫描服务已声明 `stopWithTask="false"`。

  * VitaBridge 模式下默认开启服务重启后自动重连（`AUTO_CONNECT_BLUETOOTH`），且 `NotificationListener` 重连时会自动拉起已配对的手环。

* **用户端必做配合（国产 ROM）**：

  1. 在「设置 → 权限与后台保活体检」中开启全部 5 项基础权限（蓝牙、通知使用权、常驻保活通知、忽略电池优化、Health Connect 后台读取）。

  2. 在同页「防杀后台进阶建议」中点击「系统伴侣设备关联」，向系统注册 `CompanionDeviceManager` 以抬高后台进程优先级。

  3. 在手机多任务（最近任务）界面下拉 VitaBridge 卡片（或点右上角菜单）点击「锁定 / 加锁」，并在系统应用详情的「应用启动管理」中设为允许自启动与后台运行。

## 4. 跨手机系统与无谷歌框架（No-GMS）兼容性

### Q6：没有安装 Google Play / Health Connect 的手机（如纯国内无 GMS 机型、部分 HarmonyOS、GrapheneOS）能用吗？

* **可用功能**：手环/手表/体脂秤蓝牙连接、消息通知推送、今日页小组件、本地历史图表（步数/睡眠/心率/体重等）、本地运动记录与详情均可正常使用，不会因缺少 Health Connect 而闪退。

* **受限功能**：

  * 无法与第三方 App 通过 Health Connect 双向互通；

  * 当前 Webhook 推送与按天 JSONL 导出是从 Health Connect 读取增量数据，因此在不支持 Health Connect 的设备上无法触发自动出口同步（页面会明确提示“当前设备暂不支持 Health Connect”）。

### Q7：不同 Android 版本的主要差异

| Android 版本 | 关键权限与行为差异 | 
| ----- | ----- | 
| Android 7.0 – 7.1（API 24–25） | 最低支持版本；不支持 Android 8+ 硬件过滤 `PendingIntent` 扫描与 `CompanionDeviceManager`，体脂秤依赖常规前台重连。 | 
| Android 8.0 – 11（API 26–30） | 支持硬件过滤 BLE 扫描与伴侣设备关联；BLE 后台扫描需保持系统定位开关开启。 | 
| Android 12（API 31–32） | 引入独立「附近设备（`BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT`）」权限；后台拉起前台服务受限，需开启忽略电池优化或伴侣设备关联。 | 
| Android 13（API 33） | 引入独立通知权限（`POST_NOTIFICATIONS`）与侧载「受限设置」限制，开启通知使用权前需先在应用详情右上角允许受限设置。 | 
| Android 14 – 15（API 34–35） | Health Connect 正式内置进系统设置；动态系统广播强制要求 `RECEIVER_EXPORTED` 声明（VitaBridge 已适配 `targetSdk = 35`）。 | 

## 5. 其他品牌穿戴设备与多语言现状

### Q8：除了荣耀/华为手环和小米/轻牛体脂秤，其他品牌设备能用吗？

* VitaBridge 完整保留了上游 Gadgetbridge 的全部设备驱动与协议支持（Garmin、Amazfit/华米、小米手环、Samsung、Withings、Pebble、Bangle.js 等），配对、数据同步、通知与首页小组件均可正常使用。

* 少数品牌特有的冷门配置子页（未在 VitaBridge 专属覆写清单内的界面）会自动回退为标准 Material 卡片样式，不影响功能完整性。

### Q9：多语言支持现状

* 当前版本以**简体中文**为定版基准语言；VitaBridge 核心 UI 页面的静态文案已逐步抽离至 `res/values/vitabridge_strings.xml` 与 `res/values-zh-rCN/vitabridge_strings.xml`，待中文版正式定版后即可集中补充英文及其他语言翻译。