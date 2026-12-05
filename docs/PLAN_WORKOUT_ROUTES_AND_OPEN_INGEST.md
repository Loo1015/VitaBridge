# 详细分批开发计划：运动轨迹/分段配速复盘（块 1）+ GPX/FIT 开放收口与目录自动监听（块 2）

> **执行说明**：本计划面向 **Hydrogen High**（或后续开发会话）直接按批落地。所有类路径、上游复用组件与测试守卫均已在 `master`（基线 `9bb4c046a3`）实证核对，严禁重复造轮子，严禁违反 `AGENTS.md` 产品边界与 UI/编译规范。
>
> **产品定位红线**（详见 `AGENTS.md`）：VitaBridge 是**开源硬件伴侣与开放健康数据桥梁**，不做大而全的 Keep 或 OpenGym，不引入第三方商业地图 SDK。块 1 补齐所有来源运动记录的轨迹与配速复盘视图；块 2 打通外部跑步/骑行/散步工具（OpenTracks、FitoTrack、RunnerUp、Keep/悦跑圈导出、Garmin 等）的零手动/一键 `.gpx` & `.fit` 收口并与本地手环心率融合。块 3（开放写入 API）留待本计划验收后再开展。

---

## 0. 全局工程约束与必须复用的现有组件

### 0.1 仓库现有可复用资产（严禁重新造轮子）
| 能力 | 现有类路径 | 用途 |
|---|---|---|
| GPX 解析 | `nodomain.freeyourgadget.gadgetbridge.util.gpx.GpxParser` (`parseGpx(byte[])` / `isGpxFile(byte[])`) | 直接解析 `.gpx` 文件与校验魔数 |
| FIT 解析 | `nodomain.freeyourgadget.gadgetbridge.model.FitActivityTrackProvider` / `FitFile` | 直接解析 `.fit` 文件为 `ActivityTrack` |
| 全品牌手环/手表轨迹读取 | `device.deviceCoordinator.getActivityTrackProvider(device, context)?.getActivityTrack(summary)` | 品牌中立提取本地 `BaseActivitySummary` 的 `ActivityTrack`（经纬度、时间戳、海拔、心率、步频、速度） |
| 离线矢量底图渲染 | `nodomain.freeyourgadget.gadgetbridge.util.maps.MapImageRenderer` & `MapsTrackActivity` | 已内置 `mapsforge 0.30.0`，用户配置离线 `.map` 时可叠加底图；未配置时用纯 Canvas 极简轨迹兜底 |
| 运动跨源融合 & 心率拼接 | `nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler` | 负责本地 DB + Health Connect + 导入记录的时间窗去重与 `hrLinkedByTimeWindow` 手环心率自动拼接 |
| Health Connect 轨迹结构 | `ExerciseSessionRecord.exerciseRouteResult`（参考 `VitaBridgeRecordMapper.kt:376`） | 读取外部 App 写入 HC 的 `ExerciseRoute`（注意优雅处理 `ConsentRequired`） |
| SAF 目录持久化范式 | `VitaBridgeSafExporter.kt` & `VitaBridgeDataOutletsActivity.kt` | 复用 `ACTION_OPEN_DOCUMENT_TREE` + `takePersistableUriPermission` + `DocumentFile` 写法 |
| Direction A UI 底座 | `VitaBridgeSurfaces`、`VitaBridgeButtons`、`VitaBridgePageScaffold`、`VitaBridgeDialogs`、`VitaBridgeRows` | 严禁手写 `MaterialCardView` 或 `AlertDialog.Builder`；严禁对任何滚动容器关闭 `clipChildren` |

### 0.2 强制红线（每批自检）
1. **零上游 Schema 侵入**：禁止修改 GreenDAO 实体表结构；外部导入的 `.gpx`/`.fit` 使用独立轻量私有目录 + JSON 索引（`filesDir/vb_imported_workouts/`），避免 upstream 合并冲突。
2. **Manifest 隔离**：所有 VitaBridge 新增组件必须声明在 `app/src/vitabridge/AndroidManifest.xml`（使用完整类名），禁止写入 `app/src/main/AndroidManifest.xml`。除外部文件分享入口 `VitaBridgeWorkoutImportActivity` 需 `android:exported="true"`（且严格限制 intent-filter 与魔数/大小校验）外，其余一律 `android:exported="false"`。
3. **双语资源与守卫**：新增文案统一放入按功能域命名的新文件：
   - `app/src/main/res/values/vitabridge_strings_workouts.xml`（零 CJK 字符）
   - `app/src/main/res/values-zh-rCN/vitabridge_strings_workouts.xml`（键名与占位符 100% 对齐；含 `%` 的说明长文必须带 `formatted="false"`）
4. **构建与单测铁律**：严禁在 Windows 本机或 `/mnt/d/` 裸跑 Gradle！全部经 WSL 共享排他锁脚本执行：
   - 开发期定向单测：`wsl -d Ubuntu-24.04 -e bash -lc "~/bin/gb-test.sh 'D:\Studio\projects\VitaBridge' :app:testVitabridgeDebugUnitTest --tests '*YourTest*' --offline --console=plain"`
   - 全部批次收尾全量回归：`wsl -d Ubuntu-24.04 -e bash -lc "~/bin/gb-test.sh 'D:\Studio\projects\VitaBridge' :app:testVitabridgeDebugUnitTest :app:assembleVitabridgeDebug --offline --console=plain"`
5. **分支与提交策略**：建议按以下 **5 个独立批次（P1 → P5）** 顺序开发，每批单独跑通定向单测 + 守卫测试并做 1 次清晰 commit，避免超大单次提交。

---

## Batch P1：纯 Kotlin 轨迹与分段配速分析内核（无 Android 依赖）

### 目标
建立品牌中立、来源无关的轨迹数学与统计引擎，统一服务本地手环轨迹、Health Connect `ExerciseRoute` 以及导入的 `.gpx`/`.fit` 文件。

### 新增文件
1. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/workout/track/VitaBridgeTrackAnalytics.kt`
   - 数据模型：
     - `TrackSample(lat: Double, lon: Double, elevationMeters: Double? = null, timestampMs: Long? = null, heartRateBpm: Int? = null, cadenceSpm: Int? = null, speedMps: Float? = null)`
     - `KmSplit(index: Int, distanceMeters: Double, durationSeconds: Int, paceSecPerKm: Int, avgHeartRateBpm: Int?, elevationDeltaMeters: Double?, isPartial: Boolean)`
     - `TrackSummary(rawPointCount: Int, validPoints: List<TrackSample>, simplifiedPoints: List<TrackSample>, totalDistanceMeters: Double, movingDurationSeconds: Int, avgPaceSecPerKm: Int?, bestKmPaceSecPerKm: Int?, elevationGainMeters: Double, elevationLossMeters: Double, avgCadenceSpm: Int?, splits: List<KmSplit>, minLat: Double, maxLat: Double, minLon: Double, maxLon: Double)`
   - 核心算法（纯确定性函数）：
     - `haversineMeters(lat1, lon1, lat2, lon2): Double`
     - **异常跳点过滤**：过滤非法经纬度（`lat !in -90..90 || lon !in -180..180 || (lat == 0.0 && lon == 0.0)`）以及物理不可能瞬移点（如相邻点计算速度 `> 18 m/s` 对步行/跑步或 `> 40 m/s` 对骑行）；
     - **暂停段剔除**：相邻采样间隔 `> 30s` 且位移 `< 15m`（或分段指示暂停）时计入暂停，不拉低分段配速；
     - **爬升/下降死区**：采用 `3.0m` 滞回阈值，抑制 GPS 海拔漂移导致的虚假爬升；
     - **每公里分段配速（Splits）**：按累计距离每 `1000.0m` 切一段（插值精确落点时间戳，最后不足 1km 且 `>= 100m` 标记为 `isPartial = true`），汇总每段配速（秒/公里）、该段平均心率、净爬升；
     - **Douglas-Peucker 路径抽稀**：缩略图绘制点数压缩至 `<= 240` 点，兼顾拐点保真与低端机 60fps 绘制。
     - `formatPace(secPerKm: Int): String`（格式化如 `5'24"`，异常值 `<= 0` 返回 `"--"`）。
2. `app/src/test/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/workout/track/VitaBridgeTrackAnalyticsTest.kt`
   - 覆盖场景：
     - 标准 2.4 km 跑步轨迹（2 个整公里 + 1 个 0.4 km `isPartial` 尾段），校验距离、每公里配速、最佳配速与每段心率；
     - 含单个 GPS 瞬移飞点（瞬移 2km 再跳回），验证被过滤不污染距离与包围盒；
     - 含 2 分钟原地暂停，验证 `movingDurationSeconds` 与分段配速不被拉垮；
     - 含 ±1.5m 小幅海拔抖动 vs +15m 真实爬坡，验证 3m 滞回死区生效；
     - Douglas-Peucker 将 1000 点压缩至 ≤240 点且保留首尾点；
     - 0 点 / 1 点 / 无时间戳轨迹（仅经纬度）优雅降级不抛异常。

### 验收标准
- `VitaBridgeTrackAnalyticsTest` 全绿。
- Commit：`feat(vitabridge): add pure-Kotlin GPS track analytics and per-km splits engine`

---

## Batch P2：多源轨迹统一加载器（手环 GPX/FIT + Health Connect `ExerciseRoute`）

### 目标
让任意一条 `UnifiedWorkout` 都能在后台线程（`Dispatchers.IO`）按来源自动解析出标准 `List<TrackSample>` 并输出 `TrackSummary`，零主线程 I/O。

### 改动与新增文件
1. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/VitaBridgeWorkoutAssembler.kt`
   - 为 `UnifiedWorkout` 补充轻量可选元数据字段（带默认值，保持 `Serializable` 与现有单测 100% 兼容）：
     - `val hcRecordId: String? = null`（用于按需懒加载 Health Connect `ExerciseRoute`，避免列表页一次性把整周所有轨迹点全拉进内存！）
     - `val importedTrackPath: String? = null`（供 Batch P4 导入的 `.gpx`/`.fit` 文件直接定位）
     - `val avgCadenceSpm: Int? = null`（本地 `BaseActivitySummary` JSON 若已有 `averageCadence` / `stepsPerMinute` 直接提取）
   - 在 `mapHcSessions(...)` 中透传 `s.metadata.id` 到 `hcRecordId`。
2. 新增 `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/workout/track/VitaBridgeWorkoutTrackLoader.kt`
   - 统一异步入口：`suspend fun loadTrackSummary(context: Context, workout: UnifiedWorkout): TrackSummary?`（始终切换 `Dispatchers.IO` 执行，外层 `runCatching` 绝不崩溃）。
   - 解析优先级（清晰确定）：
     1. **本地导入轨迹文件**（`workout.importedTrackPath != null`）：按后缀/魔数分派 `GpxParser.parseGpx(...)` 或 `FitActivityTrackProvider` 读取点列（兼容 GPX `<extensions>` 里的 `<gpxtpx:hr>` / `<gpxtpx:cad>` / `<hr>`）；
     2. **本地手环/手表记录**（`workout.isLocalDb && workout.localSummaryId != null`）：查 `BaseActivitySummaryDao.load(localSummaryId)` + 通过 `VitaBridgeWorkoutDeviceResolver` 找到对应 `GBDevice` → 调用 `device.deviceCoordinator.getActivityTrackProvider(device, context)?.getActivityTrack(summary)` 映射 `ActivityTrack.allPoints` 为 `List<TrackSample>`；
     3. **Health Connect 轨迹**（`workout.hcRecordId != null`）：通过 `HealthConnectClientProvider` 读取该条 `ExerciseSessionRecord`，处理 `ExerciseRouteResult.Data` 映射为 `List<TrackSample>`；遇到 `ConsentRequired` 或无定位权限时静默返回 `null`（绝不弹报错崩溃）。
   - 解析得到 `List<TrackSample>` 后，若轨迹点缺少心率但本地数据库在 `startTimeMs..endTimeMs` 存在手环连续心率采样，按最近时间点（±90s 内）轻量关联心率，使每公里分段也能展示真实心率！
3. 新增 `app/src/test/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/workout/track/VitaBridgeWorkoutTrackLoaderTest.kt`
   - 覆盖标准 GPX（含 OpenTracks / Strava 风格 `<trkpt>`、`<ele>`、`<time>`、`<gpxtpx:hr>`、`<gpxtpx:cad>`）解析 → `TrackSummary` 完整链路；
   - 覆盖空/损坏文件优雅返回 `null`。

### 验收标准
- `VitaBridgeWorkoutTrackLoaderTest` 与现有 `VitaBridgeWorkout*Test` 全部通过。
- Commit：`feat(vitabridge): add multi-source workout track loader for local tracks and Health Connect routes`

---

## Batch P3：运动详情页 UI（路线轨迹卡 + 每公里分段配速卡 + 步频展示）

### 目标
在不引入任何外部网络或第三方地图 SDK 的前提下，把跑步/散步/骑行详情页的视觉与信息密度提升到顶级（Direction A，三套主题全适配）。

### 新增与改动文件
1. 新增 `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeRouteCanvasView.kt`
   - 纯本地自定义 View（200dp 高，圆角裁剪内嵌在 Direction A 卡片内）：
     - 自动按经纬度包围盒做等比例墨卡托投影（`cos(midLat)` 修正经度缩放，防止高纬度轨迹被拉扁！），四周留 `18dp` 安全内边距；
     - 无离线底图时绘制极淡的方向网格底纹（`vb_hair` 低透明度）+ 柔光阴影底线 + `3.5dp` 圆帽抗锯齿轨迹主线（`vb_teal`）；
     - 起点圆点（`vb_leaf` + 白/纸面描边）与终点圆点（`vb_coral` + 描边）；
     - 可选支持后台异步调用仓库已有的 `MapImageRenderer`：仅当用户已配置离线 Mapsforge `.map` 文件且覆盖当前区域时，将离线矢量底图绘制在轨迹底层；未配置时零开销直接画纯轨迹；
     - 底部角落叠加极简比例尺或起终点图例胶囊（≥12sp，遵循对比度守卫）。
2. 新增双语资源：
   - `app/src/main/res/values/vitabridge_strings_workouts.xml`
   - `app/src/main/res/values-zh-rCN/vitabridge_strings_workouts.xml`
   - 包含路线轨迹卡标题、查看全屏地图提示、每公里分段配速表头（公里 / 配速 / 心率 / 爬升）、最快分段标签、平均步频、以及 Batch P4/P5 所需收口文案。
3. 修改 `app/src/main/res/layout/activity_vb_workout_detail.xml` 与 `VitaBridgeWorkoutDetailActivity.kt`：
   - 在 Hero 卡片与心率卡片之间，新增两个默认 `visibility="gone"` 的 Direction A 卡片容器（或编程挂载 `VitaBridgeSurfaces.cardContainer`）：
     - **路线轨迹卡 (`vb_detail_route_card`)**：展示 `VitaBridgeRouteCanvasView` + 右上角总爬升/下降摘要；若记录带本地 `BaseActivitySummary` 且有离线地图，点击路线卡可跳转 `MapsTrackActivity` 查看交互地图；
     - **每公里分段配速卡 (`vb_detail_splits_card`)**：每公里一行（序号 + 相对速度比例横向条 + `vb_num` 等宽配速 + 平均心率 + 爬升箭头），最快整公里条高亮 `vb_teal`，其余使用 `vb_teal_tint` / `vb_sky` 语义色，正文字号严格 `≥12sp`；
   - `onCreate` 中 `lifecycleScope.launch` 异步调用 `VitaBridgeWorkoutTrackLoader.loadTrackSummary(this, workout)`：
     - 有有效轨迹（`validPoints.size >= 2`）时显示路线卡，并回填步频/最佳配速到 Hero 补充行；
     - `splits.isNotEmpty()` 且类别为 `RUNNING / WALKING / CYCLING` 时显示分段配速卡；
     - 无轨迹的室内力量训练或纯计步记录保持原样不占任何空间；
   - `applyContrastingSurfaceStrokes()` 同步覆盖新增卡片，确保深色 / AMOLED 模式描边一致。
4. 单测与守卫：
   - 新增 `app/src/test/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeRouteCanvasAndSplitsTest.kt`（Robolectric 验证路线卡绘制不抛异常、分段配速行在中/英文下渲染正确且 ≥12sp、无轨迹时卡片保持 `GONE`）；
   - 跑通 `VitaBridgeDesignSystemGuardTest`、`VitaBridgeLocalizationParityTest`、`VitaBridgeThemeContrastGuardTest`。

### 验收标准
- 全部新增与守卫单测全绿。
- Commit：`feat(vitabridge): render route map card and per-km splits in workout detail`

---

## Batch P4：开放 `.gpx` / `.fit` 收口存储引擎 + 自动拼接手环心率与跨源去重

### 目标
无需修改上游数据库 Schema，让任何外部 `.gpx` / `.fit` 文件都能安全幂等落盘、进入 `VitaBridgeWorkoutAssembler` 统一展示，并自动拼接手环连续心率、可选同步 Health Connect 与各数据出口。

### 新增与改动文件
1. 新增 `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/workout/ingest/VitaBridgeImportedWorkoutStore.kt`
   - 存储结构（App 私有目录 `context.filesDir/vb_imported_workouts/`）：
     - `tracks/<sha256_prefix>.gpx` 或 `.fit`（原始轨迹文件只读归档，单文件大小硬上限 `20 MB`）
     - `index.json`（轻量 JSON 数组，原子写入 `.tmp` → `renameTo`，避免中途断电损坏）
   - 条目模型 `ImportedWorkoutRecord`：
     - `id: String`（`import_<sha256_16>`）、`sha256: String`、`fileName: String`、`format: String` (`"gpx"` / `"fit"`)、`trackFileName: String`
     - `sourceLabel: String`（自动识别来源：从 GPX `<creator>` 或 FIT manufacturer 提取如 `OpenTracks` / `Strava` / `Garmin` / `Keep` / `Joyrun`，兜底 `GPX` / `FIT`）
     - `title: String`、`category: WorkoutCategory`（从 GPX `<type>` / FIT sport 映射，缺失时按平均速度合理推断步行 vs 跑步 vs 骑行）
     - `startTimeMs: Long`、`endTimeMs: Long`、`distanceMeters: Double?`、`avgSpeedMps: Double?`、`elevationGainMeters: Double?`、`avgCadenceSpm: Int?`、`avgHeartRate: Int?`、`maxHeartRate: Int?`、`hrSeries: List<Float>`、`activeCaloriesKcal: Int?`、`importedAtMs: Long`
   - 核心方法：
     - `importBytes(context, bytes, fileName, sourceHint?): ImportResult`（返回 `Imported(record)` / `Duplicate(existing)` / `Invalid(reason)`）：
       - 魔数安全校验：`GpxParser.isGpxFile(bytes)` 或 FIT header bytes 8..11 == `".FIT"`；
       - 计算 SHA-256 幂等去重；
       - 用 `GpxParser` / `FitActivityTrackProvider` 提取点列 + `VitaBridgeTrackAnalytics.analyze(...)` 汇总距离/配速/爬升/步频/心率；
       - 若文件自身缺失消耗热量，调用 `VitaBridgeCalorieEstimator.estimateWorkoutNetKcal(...)` 补算净消耗；
       - 写入归档文件并更新 `index.json`，失效 `VitaBridgeWorkoutCache` / `VitaBridgeTodaySnapshotLoader` 缓存，发送 `VitaBridgeHealthStore.ACTION_HEALTH_UPDATED` 通知首页与运动页刷新。
     - `listInRange(context, fromMs, toMs): List<ImportedWorkoutRecord>`
     - `delete(context, id): Boolean`
2. 修改 `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/VitaBridgeWorkoutAssembler.kt`
   - 在 `loadWeek(...)` / `loadRange(...)` 中并行读取 `VitaBridgeImportedWorkoutStore.listInRange(...)`，转为 `WorkoutRawItem`（`isLocalDb = false` 但带 `importedTrackPath`，区分独立来源标签如 `OpenTracks` / `GPX`）；
   - 复用现有时间窗去重逻辑：若导入的 `.gpx`/`.fit` 与本地手环记录或 Health Connect 记录时间窗高度重叠，优先合并保留更丰富的 GPS 轨迹（`importedTrackPath`）+ 本地手环心率；
   - 若导入的记录本身不含心率（例如纯手机 OpenTracks / Keep 导出），**自动进入现有 `attachBandHeartRate(...)` 流程按时间窗拼接手环全天连续心率曲线**，并点亮「已关联手环心率」来源徽章！
3. 可选 Health Connect 幂等写回（在 `VitaBridgeImportedWorkoutStore` 或独立 `VitaBridgeImportedWorkoutHcBridge.kt` 中异步 best-effort）：
   - 仅当用户已开启 Health Connect 集成并授了 `WRITE_EXERCISE` 权限时，使用确定性 `clientRecordId = "vb_import_${record.sha256.take(16)}"` 写入 `ExerciseSessionRecord`（有 `WRITE_EXERCISE_ROUTE` 时附带 `ExerciseRoute`），失败不影响本地保存。
4. 单测：`app/src/test/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/workout/ingest/VitaBridgeImportedWorkoutStoreTest.kt`
   - 验证 GPX 与 FIT 字节流导入、creator 自动识别（如 `OpenTracks`）、非法文件/超大文件拒绝、SHA-256 幂等防重复导入、删除清理；
   - 验证接入 `VitaBridgeWorkoutAssembler` 后：无心率 GPX 自动按时间窗拼接手环心率，且与同时间段手环记录去重不出现双条。

### 验收标准
- `VitaBridgeImportedWorkoutStoreTest` 与 `VitaBridgeWorkoutAssembler` 相关测试全绿。
- Commit：`feat(vitabridge): add GPX/FIT imported workout store with band HR linking and dedup`

---

## Batch P5：无感自动收口（SAF 目录定时扫描）+ 系统「分享到 VitaBridge」入口

### 目标
让外部跑步/散步工具（尤其是 OpenTracks 等支持自动导出 GPX 到本地目录的开源 App，以及任何支持分享 `.gpx`/`.fit` 的 App）彻底告别每日手工折腾，实现“一次设置、跑完自动入库拼心率”。

### 新增与改动文件
1. **SAF 自动收口文件夹扫描器**：
   - 新增 `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/workout/ingest/VitaBridgeWorkoutInboxScanner.kt`
   - Prefs 字段（复用 `VitaBridgePrefs.kt`）：
     - `workoutInboxTreeUri: String?`（持久化 SAF 目录 URI）
     - `workoutInboxDisplayName: String?`
     - `workoutInboxLastScanMs: Long`
     - `workoutInboxSeenFingerprints: Set<String>`（增量指纹 `name|size|lastModified`，已扫文件 O(1) 跳过，无需重复读内容）
   - `scanNow(context, force = false): ScanSummary(scannedFiles, importedCount, duplicateCount, errorCount)`：
     - 检查 `contentResolver.persistedUriPermissions` 读权限是否仍在（权限被系统回收时返回明确状态供 UI 提示，不崩溃）；
     - 递归深度限 2 层扫描 `.gpx` / `.fit` 文件（单次最多处理 50 个新文件防卡顿，大小 `<= 20 MB`）；
     - 逐个交给 `VitaBridgeImportedWorkoutStore.importBytes(...)`。
   - **自动触发挂载点**：
     - `VitaBridgeSyncWorker.kt`（后台定期同步时顺带执行一次 `scanNow`）；
     - `VitaBridgeWorkoutsFragment.kt` 的 `onResume()`（后台 `Dispatchers.IO` 轻量触发，带 60s 节流，打开运动页即刻出现刚跑完自动导出的记录！）。
2. **Android 系统「分享 / 打开方式」一键导入接收器**：
   - 新增 `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeWorkoutImportActivity.kt`（轻量透明/Direction A 处理页，用 `lifecycleScope` 在 `Dispatchers.IO` 解析 `ACTION_SEND` / `ACTION_SEND_MULTIPLE` / `ACTION_VIEW` 传来的 `content://` URI，调用 `VitaBridgeImportedWorkoutStore.importBytes(...)`，弹中英双语 Toast 汇报导入数量，单条成功时可直接打开 `VitaBridgeWorkoutDetailActivity`）。
   - 在 `app/src/vitabridge/AndroidManifest.xml` 注册 `VitaBridgeWorkoutImportActivity`（`android:exported="true"`，仅声明 `ACTION_SEND` / `ACTION_SEND_MULTIPLE` / `ACTION_VIEW` 对 `application/gpx+xml`、`application/vnd.ant.fit`、`application/octet-stream` 或 `.gpx`/`.fit` 路径匹配，不影响上游 `GpxReceiverActivity`）。
3. **运动页 & 设置页极简入口**：
   - `VitaBridgeWorkoutsFragment.kt`：在顶部工具区提供一个克制的 48dp 图标/轻量入口（`导入` / `Import`），点击弹出 `VitaBridgeDialogs.showActionList`：
     1. `导入 GPX / FIT 文件`（`ACTION_OPEN_DOCUMENT`，支持多选）；
     2. `自动收口文件夹`（已配置时显示目录名 +「立即扫描 / 更换目录 / 停用」，未配置时打开 `ACTION_OPEN_DOCUMENT_TREE` 并简短提示“可指向 OpenTracks 等 App 的自动导出目录”）。
   - `VitaBridgeWorkoutDetailActivity.kt`：对外部导入的记录提供底部「删除记录」危险胶囊（复用 `VitaBridgeDialogs.showConfirm(..., destructive = true)`，仅删除 VitaBridge 导入副本）。
   - `VitaBridgeDataMethodologyActivity.kt` + `vitabridge_strings_methodology.xml`：补充一节说明外部 GPX/FIT 开放收口与自动关联手环心率机制。
4. 单测与全量回归：
   - 新增 `app/src/test/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/workout/ingest/VitaBridgeWorkoutInboxScannerTest.kt`（验证增量指纹跳过、权限失效优雅降级、节流逻辑）；
   - 跑通 `VitaBridgeDesignSystemGuardTest`、`VitaBridgeLocalizationParityTest`、`VitaBridgeThemeContrastGuardTest`；
   - 在 `master` 跑一次**全量回归** `:app:testVitabridgeDebugUnitTest :app:assembleVitabridgeDebug --offline --console=plain`，确认 0 failures、0 errors、0 resource warnings！

### 验收标准
- 全量单测 + Debug APK 编译 `BUILD SUCCESSFUL`。
- Commit：`feat(vitabridge): add SAF workout inbox auto-scanner and system GPX/FIT share import`

---

## 汇总检查表（交付前核对）

| 批次 | 核心产出 | 必跑验证命令（经 WSL `~/bin/gb-test.sh`） |
|---|---|---|
| **P1** | `VitaBridgeTrackAnalytics` + 单测 | `--tests '*VitaBridgeTrackAnalyticsTest*'` |
| **P2** | `VitaBridgeWorkoutTrackLoader` + `UnifiedWorkout` 扩展 | `--tests '*VitaBridgeWorkoutTrackLoaderTest*' --tests '*VitaBridgeWorkout*'` |
| **P3** | `VitaBridgeRouteCanvasView` + 详情页轨迹与分段配速卡 | `--tests '*VitaBridgeRouteCanvasAndSplitsTest*' --tests '*VitaBridgeDesignSystemGuardTest*' --tests '*VitaBridgeLocalizationParityTest*' --tests '*VitaBridgeThemeContrastGuardTest*'` |
| **P4** | `VitaBridgeImportedWorkoutStore` + `Assembler` 融合拼心率 | `--tests '*VitaBridgeImportedWorkoutStoreTest*' --tests '*VitaBridgeWorkout*'` |
| **P5** | `VitaBridgeWorkoutInboxScanner` + `VitaBridgeWorkoutImportActivity` + UI 入口 | 全量 `:app:testVitabridgeDebugUnitTest :app:assembleVitabridgeDebug --offline --console=plain` |
