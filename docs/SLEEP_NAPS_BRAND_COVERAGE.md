# 睡眠详情与零星小睡协议覆盖

本文按 VitaBridge 源码中的睡眠会话接口和同步路径审计。表中「可展示」表示现有路径能消费已经同步的记录。具体型号及固件是否上报对应记录需用真机验证。

## 详情页口径

- 本地设备按睡眠会话的结束时间归入用户设置的睡眠统计窗口。每台设备在窗口内以实际睡眠时长最长的普通会话为主睡眠。剩余会话和带明确小睡标记的会话进入「零星小睡」。会话没有明确标记时，额外的夜间睡段也会显示在该列表。仅有一条无标记会话时，仍按主睡眠处理。
- 列表显示起止时间、分钟数和可用的来源。不同日的时间附带日期。本地使用实际睡着的分钟数，Health Connect 使用会话起止跨度。分钟数向下取整，不足一分钟显示「< 1 分钟」。当窗口内没有可归入小睡的会话时隐藏整张卡。
- Health Connect 已获睡眠读取权限时，详情分页读取选中窗口内结束的 `SleepSessionRecord`。记录只有会话时间与可选分期、标题、备注等字段，应用不根据标题猜测小睡类型。本地主睡眠和 HC 会话中时间跨度最长者用于排除 HC 主睡眠。HC 记录与已知会话交集超过较短会话跨度一半时，优先保留本地记录或更长的 HC 记录。这个阈值是详情页去重规则，用于吸收不同来源的轻微端点差异。HC 来源优先显示设备型号，缺失时显示来源应用包名。HC 数据只补充小睡列表。

## 专用会话提供器

目录均以 [devices](../app/src/main/java/nodomain/freeyourgadget/gadgetbridge/devices/) 为基准，审计覆盖该目录中所有 `getSleepSessionProvider` 覆盖实现。

| 品牌或协议 | 会话入口 | 小睡覆盖及边界 |
| --- | --- | --- |
| Huawei / Honor | `HuaweiCoordinator` → `HuaweiSleepSessionProvider` + 通用样本回退 | 独立睡眠统计记录可展示。第三方算法帧将小睡映射为阶段 5，专用提供器在已知睡着阶段均为 5 时保留会话小睡标记。嵌套在完整记录里的统计记录按现有规则去重。旧 TruSleep 的 `TRUSLEEP_NAP` 在分钟样本归一化时映射为浅睡，回退路径按普通会话识别。具体可用路径取决于设备同步能力。 |
| Huami / Amazfit / Zepp OS 及使用 Huami 协议的小米手环 | `HuamiCoordinator` → `HuamiSleepSessionProvider` + 通用样本回退，`ZeppOsCoordinator` 继承此入口 | 原生睡眠记录无固定的最短会话时长过滤。互不重叠的原生记录及回退会话可展示。重叠报告按修订处理，回退样本也会排除与原生会话重叠的推导会话。没有独立上报的睡眠片段只能保留在其所属会话中。 |
| 旧款 Amazfit Bip | `AmazfitBipCoordinator` → Huami 路径，启用实验估算时切到 `HuamiEstimatedSleepSessionProvider` | 实验估算使用 `SleepStageEstimator` 的默认最短窗口 180 分钟、最少睡眠 150 分钟。这是现有估算器的判据，普通短午睡会被排除。缺少该模式下短会话判据的验证样本，保持估算阈值。 |
| Xiaomi / Redmi 专用协议 | `XiaomiCoordinator` → `XiaomiSleepSessionProvider` | 各 `XiaomiSleepTimeSample` 的起止时间配对应分期，独立记录可展示。提供器没有小睡分类或最短会话过滤。取决于设备是否在可解析的睡眠历史中上报独立记录。 |
| Garmin | `GarminCoordinator` → `GarminSleepSessionProvider` | `FitImporter` 持久化独立的 `GarminNapSample`。提供器把它映射为浅睡会话并标记为小睡，窗口内只有小睡也可展示。普通睡眠历史及 RAW sleep 估算走各自入口，小睡仍依赖固件传入的 FIT 数据。 |
| CMF by Nothing | `CmfWatchProCoordinator` → `CmfSleepSessionProvider` | 根据会话边界与分期资料构建会话，缺结束时间的记录会跳过。完整短会话可展示，现有类型字段只有睡眠分期。使用其他协议的 Nothing 设备需按对应协调器判断。 |
| GloryFit | `GloryFitCoordinator` → `GloryFitSleepSessionProvider` | 将已知分期按时间断点分组，没有独立的小睡类型或最低时长。连续分期归入同一会话，未知分期跳过。 |
| Withings Steel HR / ScanWatch | `WithingsSteelHRDeviceCoordinator`、`WithingsScanwatchDeviceCoordinator` → `WithingsSleepSessionProvider` | 从原始活动样本重建睡眠分期。保留跨度严格大于 5 分钟的会话，已有步数中断及缺失结束点保护，独立短会话超过既有门槛时可展示。5 分钟门槛来自通用分段器常量，继续用于过滤样本噪声。 |
| Yawell / COLMI Ring | `AbstractYawellRingCoordinator` → `ColmiSleepSessionProvider` | 有结束时间的独立会话可展示，无最短时长过滤。状态常量区分浅睡、深睡、REM 和清醒，未建模独立小睡类型。 |

## 继承通用会话入口的协议

| 品牌或协议 | 会话入口与小睡覆盖 |
| --- | --- |
| Pebble | `PebbleCoordinator` 继承 `DefaultSleepSessionProvider`，样本源随设备设置选择 Health、Misfit 或 Morpheuz。Pebble Health 的 `DatalogSessionHealthSleep` 将睡眠记录转为活动覆盖，记录类型固定为睡眠。能否显示取决于选中的样本源是否提供可独立分段的睡眠。 |
| Fossil Hybrid / Hybrid HR（QHybrid） | `QHybridCoordinator` 继承通用入口并使用 `HybridHRActivitySampleProvider`。没有专用小睡会话入口。只有固件、同步和样本归一化链路提供独立睡眠段时可展示。 |
| 其余协调器 | `AbstractDeviceCoordinator` 默认返回 `DefaultSleepSessionProvider`，睡眠能力默认继承活动跟踪能力。FitPro、HPlus、KeepHealth、Lefun、Lenovo、旧版 Mi Band、Moyoung、Sony、Sony SWR12、Zeblaze 等目录存在睡眠分类映射。能力开关开启且实际样本含可分段睡眠时可展示。没有睡眠样本的设备会返回空列表。 |

`SleepSessionSegmenter` 的默认规则丢弃跨度不超过 5 分钟的推导会话，超过 60 分钟的非睡眠样本段才会关闭当前会话，其他结束条件见源码。这里的数值是项目现有样本分段参数。缩短门槛会影响所有通用调用方，并可能把稀疏或误判样本展示为小睡。本次保留该分段规则，在详情消费已由提供器确认的短会话，无新增时长门槛。

复查入口运行 `git grep -n 'getSleepSessionProvider' -- app/src/main/java/nodomain/freeyourgadget/gadgetbridge/devices`。实机验证时对照设备记录、同步后的会话起止与来源，再核对睡眠统计窗口边界。
