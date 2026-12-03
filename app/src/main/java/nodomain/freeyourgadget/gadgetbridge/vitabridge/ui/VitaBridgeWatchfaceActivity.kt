package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.install.FwAppInstallerActivity
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiFwHelper
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiWatchfaceManager
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfacePreviewResolver
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfaces as Faces
import java.io.File
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date

class VitaBridgeWatchfaceActivity : AppCompatActivity() {
    private enum class FormatFilter(val ext: String?, val label: String) {
        ALL(null, "全部"),
        HONOR("hnt", "荣耀 .hnt"),
        HUAWEI("hwt", "华为 .hwt"),
    }

    private val address get() = intent.getStringExtra("address")
    private val isLibrary get() = intent.getBooleanExtra("library", true)
    private val devices get() = GBApplication.app().deviceManager.devices.filter(Faces::supports)
    private val target get() = devices.firstOrNull { it.address == address }
    private lateinit var page: VitaBridgeSettingsPage
    private var coverId: String? = null
    private var formatFilter: FormatFilter = FormatFilter.ALL
    private data class Change(val id: String, val remove: Boolean, val removeAfterSwitch: String? = null)
    private var pendingChange: Change? = null
    private val loadingPreviews = mutableSetOf<File>()
    private val previews = mutableMapOf<File, VitaBridgeWatchfacePreviewResolver.PreviewResult>()

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFile(uri)
    }
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = coverId
        val deviceAddress = address
        if (uri != null && id != null && deviceAddress != null) saveCover(uri, deviceAddress, id)
        coverId = null
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Faces.ACTION_UPDATED) {
                val device = target
                val pending = pendingChange
                if (device != null && pending != null && intent.getStringExtra("address") == device.address) {
                    val faces = Faces.snapshot(context, device.address)?.faces.orEmpty()
                    val confirmed = if (pending.remove) faces.none { it.id == pending.id }
                    else faces.any { it.id == pending.id && it.current }
                    if (confirmed) {
                        pendingChange = null
                        pending.removeAfterSwitch?.let { delete(device, it) }
                    }
                }
            }
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)
        coverId = savedInstanceState?.getString("cover")
        formatFilter = savedInstanceState?.getString("formatFilter")
            ?.let { name -> FormatFilter.entries.firstOrNull { it.name == name } }
            ?: FormatFilter.ALL
        page = VitaBridgeSettingsPage(this, if (isLibrary) "表盘中心" else "表盘管理")
        LocalBroadcastManager.getInstance(this).registerReceiver(receiver, IntentFilter().apply {
            addAction(Faces.ACTION_UPDATED)
            addAction(GBDevice.ACTION_DEVICE_CHANGED)
            addAction(DeviceManager.ACTION_DEVICES_CHANGED)
        })
        if (savedInstanceState == null) intent.data?.let(::importFile)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("cover", coverId)
        outState.putString("formatFilter", formatFilter.name)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        render()
        if (!isLibrary) refresh()
    }

    override fun onDestroy() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(receiver)
        super.onDestroy()
    }

    private fun refresh() {
        target?.takeIf { it.isConnected && !it.isBusy }?.let { GBApplication.deviceService(it).onAppInfoReq() }
    }

    private fun render() {
        page.content.removeAllViews()
        if (isLibrary) renderLibrary() else renderDevice()
    }

    private fun renderLibrary() {
        val actions = page.section(target?.aliasOrName ?: "手机表盘库")
        page.actionRow(actions, "导入表盘", "导入", subtitle = "支持 .hnt（荣耀）与 .hwt（华为）表盘文件", primary = true) {
            picker.launch(arrayOf("*/*"))
        }
        target?.let { device ->
            page.divider(actions)
            val decision = deviceLampDecision(device)
            val snapCount = Faces.snapshot(this, device.address)?.faces?.size
            val sub = when {
                snapCount != null -> "已缓存 $snapCount 个表盘 · 切换、备注或删除"
                decision.state == LampState.OK -> "查看并管理设备已安装表盘"
                else -> "连接设备后可同步最新表盘列表"
            }
            val lamp = VitaBridgeStatusLampView(this).apply { bind(decision) }
            page.row(actions, "管理设备表盘", sub, trailing = lamp) {
                startActivity(intent(this, device.address, false))
            }
        }

        // When entered from Settings (no target device bound), list all watchface-capable paired devices
        // so the user can view and manage device watchfaces directly from Watchface Center.
        if (target == null) {
            val deviceSection = page.section("设备表盘")
            val paired = devices
            if (paired.isEmpty()) {
                page.row(deviceSection, "暂无支持表盘管理的设备", "配对荣耀或华为穿戴设备后可在此管理", enabled = false)
            } else {
                paired.forEachIndexed { idx, device ->
                    if (idx > 0) page.divider(deviceSection)
                    val snapCount = Faces.snapshot(this, device.address)?.faces?.size
                    val brandHint = if (device.type.name.startsWith("HONOR")) "荣耀 · .hnt" else "华为 · .hwt"
                    val sub = listOfNotNull(
                        brandHint,
                        snapCount?.let { "$it 个已同步表盘" } ?: "点击查看与管理"
                    ).joinToString(" · ")
                    val lamp = VitaBridgeStatusLampView(this).apply { bind(deviceLampDecision(device)) }
                    page.row(deviceSection, device.aliasOrName, sub, trailing = lamp) {
                        startActivity(intent(this, device.address, false))
                    }
                }
            }
        }

        val list = page.section("已保存的表盘")
        val allFiles = Faces.directory(this).listFiles().orEmpty().filter { Faces.extension(it.name) != null }
            .sortedByDescending { it.lastModified() }

        if (target == null) {
            val hntCount = allFiles.count { Faces.extension(it.name) == "hnt" }
            val hwtCount = allFiles.count { Faces.extension(it.name) == "hwt" }
            val filterOptions = listOf(
                if (allFiles.isNotEmpty()) "全部 (${allFiles.size})" else "全部",
                if (hntCount > 0) "荣耀 .hnt ($hntCount)" else "荣耀 .hnt",
                if (hwtCount > 0) "华为 .hwt ($hwtCount)" else "华为 .hwt",
            )
            page.segmentedRow(
                list,
                "按品牌与格式筛选",
                filterOptions,
                selectedIndex = FormatFilter.entries.indexOf(formatFilter).coerceAtLeast(0),
                stacked = true,
            ) { idx ->
                val chosen = FormatFilter.entries[idx]
                if (chosen != formatFilter) {
                    formatFilter = chosen
                    render()
                }
            }
            page.divider(list)
        }

        val filteredFiles = if (target != null || formatFilter.ext == null) {
            allFiles
        } else {
            allFiles.filter { Faces.extension(it.name) == formatFilter.ext }
        }

        var shown = 0
        for (file in filteredFiles) {
            val preview = previews[file] ?: VitaBridgeWatchfacePreviewResolver.getCached(file)?.also { previews[file] = it }
            val device = target
            if (preview == null) {
                if (loadingPreviews.add(file)) VitaBridgeWatchfacePreviewResolver.loadAsync(this, file) {
                    loadingPreviews.remove(file)
                    if (file.isFile) previews[file] = it
                    if (!isDestroyed) render()
                }
                continue
            }
            if (device != null && Faces.compatibility(device, file.extension, preview.screenSpec.orEmpty()) != null) continue
            if (shown++ > 0) page.divider(list)
            val installedOn = installedDevices(file)
            val extLower = Faces.extension(file.name)
            val brandFormat = when (extLower) {
                "hnt" -> "荣耀 · .hnt"
                "hwt" -> "华为 · .hwt"
                else -> ".${file.extension}"
            }
            val details = listOfNotNull(brandFormat, preview.screenSpec, preview.version,
                installedOn.takeIf { it.isNotEmpty() }?.joinToString("、") {
                    if (it.isConnected) it.aliasOrName else "${it.aliasOrName}（上次同步）"
                }).joinToString(" · ")
            page.row(list, preview.title ?: file.name, details,
                preview.bitmap?.let { bitmap -> ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(page.dp(42), page.dp(54))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageBitmap(bitmap)
                } }) { libraryDetails(file, preview.title ?: file.name, preview.screenSpec.orEmpty(), installedOn) }
        }
        if (shown == 0) {
            val emptyLabel = when {
                loadingPreviews.isNotEmpty() -> "正在读取表盘…"
                formatFilter != FormatFilter.ALL && allFiles.isNotEmpty() -> "暂无 ${formatFilter.label} 表盘"
                else -> "暂无可用表盘"
            }
            page.row(list, emptyLabel, enabled = false)
        }
    }

    private fun installedDevices(file: File) = devices.filter { device ->
        Faces.snapshot(this, device.address)?.faces.orEmpty().any {
            Faces.packageName(this, device.address, it.id) == file.name
        }
    }

    private fun libraryDetails(file: File, title: String, screen: String, installedOn: List<GBDevice>) {
        val actions = listOf("安装到设备", "从表盘库删除") + installedOn.map { "管理 ${it.aliasOrName}" }
        VitaBridgeDialogs.showActionList(this, title, actions.map { VitaBridgeDialogs.ChoiceItem(it) }) { index ->
            when (index) {
                0 -> chooseDevice(file, screen, title)
                1 -> VitaBridgeDialogs.showConfirm(
                    this, "从表盘库删除",
                    "将移除手机上的原始安装包。" +
                        installedOn.joinToString("、", prefix = if (installedOn.isEmpty()) "" else "以下设备仍可继续使用：") { it.aliasOrName },
                    "删除原包", destructive = true,
                ) {
                    if (file.delete()) previews.remove(file) else message("删除原包失败")
                    render()
                }
                else -> startActivity(intent(this, installedOn[index - 2].address, false))
            }
        }
    }

    private fun importFile(uri: Uri) {
        val filename = Faces.fileName(this, uri)
        val extension = Faces.extension(filename) ?: return message("请选择 .hnt 或 .hwt 表盘")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val directory = Faces.directory(this@VitaBridgeWatchfaceActivity)
                    val temporary = File.createTempFile("import-", ".part", directory)
                    try {
                        val digest = MessageDigest.getInstance("SHA-256")
                        requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                            temporary.outputStream().use { output ->
                                val buffer = ByteArray(8192)
                                var size = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    size += count
                                    require(size <= 64L * 1024 * 1024) { "表盘文件超过 64 MB" }
                                    digest.update(buffer, 0, count)
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        val hash = digest.digest().joinToString("") { "%02x".format(it) }
                        val candidate = File(directory, "$hash.$extension")
                        // 现有表盘解析器会把 ZIP 资源读入内存，导入前限制解压大小。
                        java.util.zip.ZipFile(temporary).use { zip ->
                            var uncompressed = 0L
                            zip.entries().asSequence().forEach { entry ->
                                require(entry.size in 0..(64L * 1024 * 1024)) { "表盘解压大小超过 64 MB" }
                                uncompressed += entry.size
                                require(uncompressed <= 64L * 1024 * 1024) { "表盘解压大小超过 64 MB" }
                            }
                        }
                        val helper = HuaweiFwHelper(Uri.fromFile(temporary), this@VitaBridgeWatchfaceActivity)
                        require(helper.isWatchface) { "文件损坏或表盘格式无法识别" }
                        val description = helper.watchfaceDescription
                        require(description.isHonor == (extension == "hnt")) { "文件内容与 .$extension 后缀不符" }
                        require(!description.title.isNullOrBlank() && !description.screen.isNullOrBlank()) { "表盘缺少名称或屏幕规格" }
                        target?.let { device ->
                            require(Faces.compatibility(device, extension, description.screen) == null) {
                                Faces.compatibility(device, extension, description.screen).orEmpty()
                            }
                        }
                        if (!candidate.exists()) check(temporary.renameTo(candidate)) { "无法保存表盘原包" }
                        Triple(candidate, description.title, description.screen)
                    } finally {
                        temporary.delete()
                    }
                }
            }
            result.onSuccess { (file, title, screen) ->
                render()
                VitaBridgeDialogs.showConfirm(
                    this@VitaBridgeWatchfaceActivity, title, "已保存到表盘库", "安装到设备", negativeLabel = "完成",
                ) { chooseDevice(file, screen, title) }
            }.onFailure { message(it.message ?: "无法读取表盘") }
        }
    }

    private fun chooseDevice(file: File, screen: String, title: String) {
        val selected = target
        if (selected != null) return install(file, screen, title, selected)
        val candidates = devices
        if (candidates.isEmpty()) return message("请先配对支持表盘安装的设备")
        val items = candidates.map { device ->
            val status = Faces.compatibility(device, file.extension, screen) ?: if (!device.isConnected) "未连接" else "可以安装"
            VitaBridgeDialogs.ChoiceItem(device.aliasOrName, status)
        }
        VitaBridgeDialogs.showSingleChoice(this, "选择安装设备", items) { index ->
            install(file, screen, title, candidates[index])
        }
    }

    private fun install(file: File, screen: String, title: String, device: GBDevice) {
        Faces.compatibility(device, file.extension, screen)?.let { return message(it) }
        if (!device.isConnected) return message("连接 ${device.aliasOrName} 后再安装")
        if (device in installedDevices(file)) return message("该设备已安装这个版本")
        val hasSameTitle = Faces.snapshot(this, device.address)?.faces.orEmpty().any {
            deviceTitle(device, it) == title
        }
        if (hasSameTitle) {
            VitaBridgeDialogs.showConfirm(
                this, "设备已有同名表盘",
                "继续安装会保留设备上的原表盘。安装后可以在设备表盘页核对并删除旧版。",
                "继续安装",
            ) { openInstaller(file, device) }
        } else {
            openInstaller(file, device)
        }
    }

    private fun openInstaller(file: File, device: GBDevice) {
        startActivity(Intent(this, FwAppInstallerActivity::class.java).apply {
            data = Faces.libraryUri(this@VitaBridgeWatchfaceActivity, file)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(GBDevice.EXTRA_DEVICE, device)
        })
    }

    private fun renderDevice() {
        val device = target
        if (device == null) {
            val section = page.section(getString(R.string.vb_devices_installed_watchfaces))
            page.actionRow(
                section,
                getString(R.string.vb_device_missing),
                getString(R.string.vb_devices_watchface_center),
                primary = true,
            ) {
                startActivity(intent(this))
                finish()
            }
            return
        }
        val actions = page.section(device.aliasOrName)
        page.row(actions, "从表盘库安装") { startActivity(intent(this, device.address, true)) }
        page.divider(actions)
        page.row(actions, "导入文件") { picker.launch(arrayOf("*/*")) }
        page.divider(actions)
        val snapshot = Faces.snapshot(this, device.address)
        val time = snapshot?.let { DateFormat.getDateTimeInstance().format(Date(it.timestamp)) }
        page.row(actions, "刷新设备表盘", listOfNotNull(
            if (device.isConnected) "已连接" else "未连接", time?.let { "上次同步 $it" }
        ).joinToString(" · ")) { if (device.isConnected) refresh() else message("请先连接设备") }
        val all = snapshot?.faces.orEmpty()
        val (current, other) = all.partition { it.current }
        val (known, unknown) = other.partition { !it.factory && deviceTitle(device, it).isNotBlank() }
        for ((label, rows) in listOf("当前使用" to current, "已识别" to known, "未知表盘" to unknown)) {
            val section = page.section(label)
            if (rows.isEmpty()) page.row(section, if (snapshot == null) "等待设备同步" else "暂无表盘")
            rows.forEachIndexed { index, face ->
                if (index > 0) page.divider(section)
                renderFace(section, device, face, all)
            }
        }
    }

    private fun deviceTitle(device: GBDevice, face: Faces.Face) =
        Faces.importedTitle(this, device.address, face.id) ?: face.name

    private fun renderFace(section: LinearLayout, device: GBDevice, face: Faces.Face, all: List<Faces.Face>) {
        val note = Faces.note(this, device.address, face.id)
        val title = note.name.ifBlank { deviceTitle(device, face).ifBlank { "未知表盘 ${face.id}" } }
        val cover = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(page.dp(52), page.dp(56))
            scaleType = ImageView.ScaleType.FIT_CENTER
            val file = Faces.cover(context, device.address, face.id)
            val bitmap = if (file.isFile) BitmapFactory.decodeFile(file.absolutePath) else
                VitaBridgeWatchfacePreviewResolver.lookupInstalledThumb(context, Faces.defaultCoverKey(device.address, face.id))?.bitmap
            if (bitmap != null) setImageBitmap(bitmap) else setImageResource(R.drawable.ic_watchface)
            contentDescription = "更换 $title 的封面"
            setOnClickListener { selectCover(face.id) }
        }
        val tools = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(VitaBridgeButtons.rowCapsule(
                this@VitaBridgeWatchfaceActivity, "编辑", tone = VitaBridgeButtons.Tone.TONAL,
                onClick = { edit(device, face, note) },
            ))
            addView(cover)
        }
        page.row(section, title, listOf(face.version, note.text, if (face.factory) "设备预装" else "")
            .filter { it.isNotBlank() }.joinToString(" · "), tools)
        val controls = LinearLayout(this).apply { setPadding(page.dp(12), 0, page.dp(12), page.dp(8)) }
        if (!face.current) controls.addView(
            VitaBridgeButtons.rowCapsule(
                this@VitaBridgeWatchfaceActivity, "设为当前", tone = VitaBridgeButtons.Tone.TONAL,
                onClick = { activate(device, face.id) },
            )
        )
        val more = VitaBridgeButtons.rowCapsule(
            this@VitaBridgeWatchfaceActivity, "更多", tone = VitaBridgeButtons.Tone.SECONDARY,
        )
        more.setOnClickListener {
            PopupMenu(this, more).apply {
                menu.add("从设备删除").setOnMenuItemClickListener {
                    confirmDelete(device, face, title, all)
                    true
                }
                show()
            }
        }
        controls.addView(more)
        section.addView(controls)
    }

    private fun selectCover(id: String) {
        coverId = id
        imagePicker.launch("image/*")
    }

    private fun saveCover(uri: Uri, address: String, id: String) {
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    require(bounds.outWidth > 0 && bounds.outHeight > 0)
                    val options = BitmapFactory.Options().apply {
                        while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize.coerceAtLeast(1) > 720) {
                            inSampleSize = inSampleSize.coerceAtLeast(1) * 2
                        }
                    }
                    val bitmap = requireNotNull(contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
                    val file = Faces.cover(this@VitaBridgeWatchfaceActivity, address, id)
                    val atomic = android.util.AtomicFile(file)
                    val output = atomic.startWrite()
                    try {
                        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, output))
                        atomic.finishWrite(output)
                    } catch (error: Exception) {
                        atomic.failWrite(output)
                        throw error
                    } finally {
                        bitmap.recycle()
                    }
                }.isSuccess
            }
            if (saved) render() else message("无法保存封面，请换一张图片")
        }
    }

    private fun edit(device: GBDevice, face: Faces.Face, note: Faces.Note) {
        fun save(values: List<String>) {
            val (name, text) = values
            Faces.saveNote(this, device.address, face.id, Faces.Note(name.trim(), text.trim()))
            render()
        }
        VitaBridgeDialogs.showMultiTextInput(
            this, "编辑表盘",
            fields = listOf(
                VitaBridgeDialogs.InputFieldSpec(label = "自定义名称", initialText = note.name),
                VitaBridgeDialogs.InputFieldSpec(
                    label = "备注", initialText = note.text,
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                ),
            ),
            positiveLabel = "保存",
            alternateAction = "保存并换封面" to { values ->
                save(values)
                selectCover(face.id)
                true
            },
        ) { values ->
            save(values)
            true
        }
    }

    private fun activate(device: GBDevice, id: String, removeAfterSwitch: String? = null) {
        requestChange(device, Change(id, false, removeAfterSwitch))
    }

    private fun delete(device: GBDevice, id: String) {
        requestChange(device, Change(id, true))
    }

    private fun requestChange(device: GBDevice, change: Change) {
        if (!device.isConnected || device.isBusy) return message("请先连接设备并等待当前任务结束")
        if (pendingChange != null) return message("正在等待设备确认上一次操作")
        pendingChange = change
        val service = GBApplication.deviceService(device)
        val uuid = HuaweiWatchfaceManager.toWatchfaceUUID(change.id)
        if (change.remove) service.onAppDelete(uuid) else service.onAppStart(uuid, true)
        page.content.postDelayed({
            if (pendingChange === change && !isDestroyed) {
                pendingChange = null
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    message(if (change.remove) "设备尚未确认删除，请刷新列表查看结果" else "设备尚未确认切换，请刷新列表查看结果")
                }
            }
        }, DEVICE_CONFIRMATION_TIMEOUT_MS)
    }

    private fun confirmDelete(device: GBDevice, face: Faces.Face, title: String, all: List<Faces.Face>) {
        if (!device.isConnected || device.isBusy) return message("请先连接设备并等待当前任务结束")
        val packageName = Faces.packageName(this, device.address, face.id)
        val canReinstall = packageName != null && File(Faces.directory(this), packageName).isFile
        val explanation = "将从 ${device.aliasOrName} 移除「$title」。" +
            (if (canReinstall) "可从表盘库重新安装。" else "") +
            if (face.factory) " 这是设备预装表盘，删除后可能无法单独恢复。" else ""
        VitaBridgeDialogs.showConfirm(
            this, "从设备删除", explanation,
            if (face.current) "选择替换表盘" else "从设备删除", destructive = true,
        ) {
            if (!face.current) {
                delete(device, face.id)
            } else {
                val alternatives = all.filter { it.id != face.id }
                if (alternatives.isEmpty()) return@showConfirm message("请先安装另一个表盘")
                val items = alternatives.map { candidate ->
                    val label = Faces.note(this, device.address, candidate.id).name.ifBlank {
                        deviceTitle(device, candidate).ifBlank { "未知表盘 ${candidate.id}" }
                    }
                    VitaBridgeDialogs.ChoiceItem(label)
                }
                VitaBridgeDialogs.showSingleChoice(this, "切换到", items) { index ->
                    activate(device, alternatives[index].id, face.id)
                }
            }
        }
    }

    private fun message(text: String) {
        VitaBridgeDialogs.showConfirm(this, null, text, getText(android.R.string.ok), negativeLabel = null) {}
    }

    /**
     * Watchface Center shows the exact same lamp the Devices tab does, resolved through the shared
     * rules — no separate `isConnected` shortcut that can disagree with the device list.
     */
    private fun deviceLampDecision(device: GBDevice): LampDecision = VitaBridgeStatusLampRules.resolveWearable(
        isBusy = device.isBusy,
        isInitialized = device.isInitialized,
        isConnecting = device.isConnecting || device.isInitializing ||
            device.state == GBDevice.State.CONNECTED || device.state == GBDevice.State.AUTHENTICATING,
        isWaitingReconnect = device.state == GBDevice.State.WAITING_FOR_RECONNECT ||
            device.state == GBDevice.State.WAITING_FOR_SCAN,
    )

    companion object {
        // 设备操作异步回报，切换确认超时后保留原表盘。
        private const val DEVICE_CONFIRMATION_TIMEOUT_MS = 15_000L

        fun intent(context: Context, address: String? = null, library: Boolean = true) =
            Intent(context, VitaBridgeWatchfaceActivity::class.java).putExtra("address", address).putExtra("library", library)
    }
}
