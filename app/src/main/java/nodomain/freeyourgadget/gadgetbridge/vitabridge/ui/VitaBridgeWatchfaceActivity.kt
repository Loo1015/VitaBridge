/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiWatchfaceManager
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfacePreviewResolver
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfaces as Faces
import java.io.File
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date

class VitaBridgeWatchfaceActivity : AppCompatActivity() {
    private val address get() = intent.getStringExtra("address")
    private val isLibrary get() = intent.getBooleanExtra("library", true)
    private val devices get() = GBApplication.app().deviceManager.devices.filter(Faces::supportsAnyWatchface)
    private val target get() = devices.firstOrNull { it.address == address }
    private lateinit var page: VitaBridgeSettingsPage
    private var coverId: String? = null
    private var selectedExtFilter: String? = null
    // Last failed operation, surfaced in a retryable error card; cleared on the next successful action.
    private var lastError: String? = null
    private var lastRetry: (() -> Unit)? = null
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
        selectedExtFilter = savedInstanceState?.getString("selectedExtFilter")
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
        outState.putString("selectedExtFilter", selectedExtFilter)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        render()
        if (!isLibrary && target?.let(Faces::supports) == true) refresh()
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

    /**
     * Direction A empty/error surface: 20dp vb_sheet card, teal-tinted 44dp icon badge, concrete
     * status lamp (a number/value, never 良好/正常), a short brand-neutral subtitle and one
     * verb capsule. Used wherever the screen would otherwise show a bare disabled text row.
     */
    private fun renderStateCard(
        state: WatchfaceCenterState,
        action: () -> Unit,
        sectionTitle: String? = null,
        parent: LinearLayout? = null,
    ) {
        // A caller-supplied parent (an already-labelled card) is used directly; otherwise a fresh
        // 20dp vb_sheet card with an optional section label is created.
        val section = parent ?: page.section(sectionTitle)
        val dp = { value: Int -> page.dp(value) }
        val badge = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(ContextCompat.getColor(this@VitaBridgeWatchfaceActivity, R.color.vb_teal_tint))
            }
            setImageResource(state.iconRes)
            setColorFilter(ContextCompat.getColor(this@VitaBridgeWatchfaceActivity, R.color.vb_teal_ink))
            setPadding(dp(11), dp(11), dp(11), dp(11))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val status = VitaBridgeStatusLampView(this).apply {
            bindState(
                when (state) {
                    is WatchfaceCenterState.Error -> LampState.WARN
                    is WatchfaceCenterState.Disconnected -> LampState.OFF
                    else -> LampState.ACTIVE
                },
                state.statusValue,
                bold = true,
            )
            setPadding(0, dp(6), 0, 0)
        }
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(18))
            addView(badge)
            addView(status)
            addView(page.label(state.subtitle, 13f, R.color.vb_ink2).apply {
                setPadding(0, dp(8), 0, dp(16))
            })
            addView(VitaBridgeButtons.full(
                this@VitaBridgeWatchfaceActivity,
                state.actionLabel,
                onClick = { action() },
            ))
        }
        section.addView(block)
    }

    /** Opens the generic device settings / connection screen for any paired device, never a single brand. */
    private fun openDeviceConnection() {
        val device = target ?: devices.firstOrNull()
        if (device != null) {
            DeviceSettingsActivity.start(this, device)
        } else {
            // No paired devices at all: the generic discovery flow is brand-neutral.
            startActivity(Intent(this, nodomain.freeyourgadget.gadgetbridge.activities.discovery.DeviceTypePickerActivity::class.java))
        }
    }

    private fun retryLastAction() {
        lastError = null
        val retry = lastRetry
        lastRetry = null
        retry?.invoke() ?: refresh()
        render()
    }

    private fun renderLibrary() {
        val currentTarget = target
        val targetProfile = currentTarget?.let(Faces::deviceProfile)
        val actions = page.section(currentTarget?.aliasOrName ?: "手机表盘库")
        val importHint = targetProfile?.let { "支持 ${it.formatHint}" }
            ?: "支持荣耀 .hnt、华为 .hwt、小米/华米 .bin/.zpk/.wfz、Pebble .pbw、Fossil .wfb 等"
        page.actionRow(actions, "导入表盘", "导入", subtitle = importHint, primary = true) {
            picker.launch(arrayOf("*/*"))
        }
        if (currentTarget != null && targetProfile != null) {
            page.divider(actions)
            val decision = deviceLampDecision(currentTarget)
            val snapCount = if (targetProfile.mode == Faces.ManagementMode.VITABRIDGE_NATIVE) {
                Faces.snapshot(this, currentTarget.address)?.faces?.size
            } else null
            val sub = when {
                snapCount != null -> "已缓存 $snapCount 个表盘 · 切换、备注或删除"
                targetProfile.mode == Faces.ManagementMode.DESIGNER -> "打开表盘设计器或管理设备表盘"
                decision.state == LampState.OK -> "查看并管理设备已安装表盘"
                else -> "连接设备后可同步与管理设备表盘"
            }
            val lamp = VitaBridgeStatusLampView(this).apply { bind(decision) }
            page.row(actions, "管理设备表盘", sub, trailing = lamp) {
                startActivity(intent(this, currentTarget.address, false))
            }
        }

        // Brand-neutral device list when entered from Settings -> Watchface Center.
        if (currentTarget == null) {
            val deviceSection = page.section("设备表盘")
            val paired = devices
            if (paired.isEmpty()) {
                page.row(deviceSection, "暂无支持表盘管理的设备", "配对支持表盘的手表或手环后可在此管理", enabled = false)
            } else {
                paired.forEachIndexed { idx, device ->
                    if (idx > 0) page.divider(deviceSection)
                    val profile = Faces.deviceProfile(device)
                    val snapCount = if (profile?.mode == Faces.ManagementMode.VITABRIDGE_NATIVE) {
                        Faces.snapshot(this, device.address)?.faces?.size
                    } else null
                    val sub = listOfNotNull(
                        profile?.formatHint,
                        when {
                            snapCount != null -> "$snapCount 个已同步表盘"
                            profile?.mode == Faces.ManagementMode.DESIGNER -> "支持表盘设计器"
                            profile?.mode == Faces.ManagementMode.UPSTREAM_APP_MANAGER -> "支持表盘管理与推送"
                            else -> "支持表盘推送安装"
                        }
                    ).joinToString(" · ")
                    val lamp = VitaBridgeStatusLampView(this).apply { bind(deviceLampDecision(device)) }
                    page.row(deviceSection, device.aliasOrName, sub, trailing = lamp) {
                        startActivity(intent(this, device.address, false))
                    }
                }
            }
        }

        val list = page.section("已保存的表盘")
        val allFiles = Faces.directory(this).listFiles().orEmpty()
            .filter { Faces.extension(it.name) != null }
            .sortedByDescending { it.lastModified() }

        // A genuinely empty library gets an actionable Direction A card, not a bare disabled text row.
        if (allFiles.isEmpty() && lastError == null && loadingPreviews.isEmpty()) {
            val state = WatchfaceCenterState.resolve(
                isConnected = currentTarget?.isConnected == true || devices.any { it.isConnected },
                hasWatchfaces = false,
                errorMessage = null,
            )
            renderStateCard(state, ::openDeviceConnection, sectionTitle = "表盘库")
            return
        }

        // Dynamic brand + extension filter built from files actually stored in the library.
        val presentFormats = allFiles.mapNotNull { Faces.formatOf(it.name) }
            .distinct()
            .sortedBy { it.ordinal }
        if (selectedExtFilter != null && presentFormats.none { it.ext == selectedExtFilter }) {
            selectedExtFilter = null
        }

        if (currentTarget == null && presentFormats.isNotEmpty()) {
            renderFormatFilter(list, allFiles, presentFormats)
            page.divider(list)
        }

        val filteredFiles = if (currentTarget != null || selectedExtFilter == null) {
            allFiles
        } else {
            allFiles.filter { Faces.extension(it.name) == selectedExtFilter }
        }

        var shown = 0
        for (file in filteredFiles) {
            val preview = previews[file] ?: VitaBridgeWatchfacePreviewResolver.getCached(file)?.also { previews[file] = it }
            if (preview == null) {
                if (loadingPreviews.add(file)) VitaBridgeWatchfacePreviewResolver.loadAsync(this, file) {
                    loadingPreviews.remove(file)
                    if (file.isFile) previews[file] = it
                    if (!isDestroyed) render()
                }
                continue
            }
            if (currentTarget != null && Faces.compatibility(currentTarget, file.extension, preview.screenSpec.orEmpty()) != null) {
                continue
            }
            if (shown++ > 0) page.divider(list)
            renderLibraryItem(list, file, preview)
        }
        if (shown == 0) {
            if (loadingPreviews.isNotEmpty()) {
                page.row(list, "正在读取表盘…", enabled = false)
            } else {
                val state = WatchfaceCenterState.resolve(
                    isConnected = currentTarget?.isConnected == true || devices.any { it.isConnected },
                    hasWatchfaces = false,
                    errorMessage = lastError,
                )
                renderStateCard(
                    state,
                    if (state is WatchfaceCenterState.Error) ::retryLastAction else ::openDeviceConnection,
                    parent = list,
                )
            }
        }
    }

    private fun renderFormatFilter(
        card: LinearLayout,
        allFiles: List<File>,
        presentFormats: List<Faces.WatchfaceFormat>,
    ) {
        val counts = presentFormats.associateWith { fmt ->
            allFiles.count { Faces.extension(it.name) == fmt.ext }
        }
        val entries: List<Pair<String?, String>> = listOf(null to "全部 (${allFiles.size})") +
            presentFormats.map { fmt -> fmt.ext to "${fmt.chipLabel} (${counts[fmt] ?: 0})" }

        if (entries.size <= 3) {
            val selectedIdx = entries.indexOfFirst { it.first == selectedExtFilter }.coerceAtLeast(0)
            page.segmentedRow(
                card,
                "按品牌与格式筛选",
                entries.map { it.second },
                selectedIndex = selectedIdx,
                stacked = true,
            ) { idx ->
                val chosen = entries[idx].first
                if (chosen != selectedExtFilter) {
                    selectedExtFilter = chosen
                    render()
                }
            }
            return
        }

        // 4+ formats: horizontal scrollable pill strip using the unified Direction A filter chips.
        val dp = { v: Int -> page.dp(v) }
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        block.addView(page.label("按品牌与格式筛选", 15f, R.color.vb_ink, bold = true))
        val selectedIdx = entries.indexOfFirst { it.first == selectedExtFilter }.coerceAtLeast(0)
        val strip = VitaBridgeFilterChips.build(
            context = this,
            labels = entries.map { it.second },
            selectedIndex = selectedIdx,
        ) { idx ->
            val chosen = entries[idx].first
            if (chosen != selectedExtFilter) {
                selectedExtFilter = chosen
                render()
            }
        }.root
        block.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
            addView(strip)
        })
        card.addView(block)
    }

    private fun renderLibraryItem(
        list: LinearLayout,
        file: File,
        preview: VitaBridgeWatchfacePreviewResolver.PreviewResult,
    ) {
        val installedOn = installedDevices(file)
        val format = Faces.formatOf(file.name)
        val brandFormat = format?.brandAndExt ?: ".${file.extension}"
        val displayTitle = preview.title?.takeIf { it.isNotBlank() }
            ?: Faces.libraryTitle(this, file.name)
            ?: file.name
        val extraHint = preview.subtitle?.takeIf {
            it.isNotBlank() && it != VitaBridgeWatchfacePreviewResolver.UNSUPPORTED_PREVIEW_LABEL &&
                preview.screenSpec == null && preview.version == null
        }
        val details = listOfNotNull(
            brandFormat,
            preview.screenSpec,
            preview.version,
            extraHint,
            installedOn.takeIf { it.isNotEmpty() }?.joinToString("、") {
                if (it.isConnected) it.aliasOrName else "${it.aliasOrName}（上次同步）"
            }
        ).joinToString(" · ")
        val thumb = preview.bitmap?.let { bitmap ->
            ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(page.dp(42), page.dp(54))
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(bitmap)
            }
        }
        page.row(list, displayTitle, details, trailing = thumb) {
            libraryDetails(file, displayTitle, preview.screenSpec.orEmpty(), installedOn)
        }
    }

    private fun installedDevices(file: File) = devices.filter { device ->
        Faces.supports(device) && Faces.snapshot(this, device.address)?.faces.orEmpty().any {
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
                    if (file.delete()) {
                        previews.remove(file)
                        Faces.removeLibraryMeta(this, file.name)
                    } else {
                        message("删除原包失败")
                    }
                    render()
                }
                else -> startActivity(intent(this, installedOn[index - 2].address, false))
            }
        }
    }

    private fun importFile(uri: Uri) {
        val filename = Faces.fileName(this, uri)
        val format = Faces.formatOf(filename) ?: return message(
            "暂不支持该文件格式，请选择 .hnt / .hwt / .bin / .zpk / .wfz / .zip / .wfb / .pbw / .prg 表盘文件"
        )
        val extension = format.ext
        val stemTitle = filename.substringAfterLast('/').substringBeforeLast('.').ifBlank { filename }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val directory = Faces.directory(this@VitaBridgeWatchfaceActivity)
                    val temporary = File.createTempFile("import-", ".$extension", directory)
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
                                    require(size <= MAX_WATCHFACE_BYTES) { "表盘文件超过 64 MB" }
                                    digest.update(buffer, 0, count)
                                    output.write(buffer, 0, count)
                                }
                                require(size > 0L) { "表盘文件为空" }
                            }
                        }
                        val hash = digest.digest().joinToString("") { "%02x".format(it) }
                        val candidate = File(directory, "$hash.$extension")

                        if (format.isZipContainer) {
                            validateZipContainer(temporary)
                        }

                        val (resolvedTitle, resolvedScreen) = if (extension == "hnt" || extension == "hwt") {
                            val helper = HuaweiFwHelper(Uri.fromFile(temporary), this@VitaBridgeWatchfaceActivity)
                            require(helper.isWatchface) { "文件损坏或表盘格式无法识别" }
                            val description = helper.watchfaceDescription
                            require(description.isHonor == (extension == "hnt")) { "文件内容与 .$extension 后缀不符" }
                            require(!description.title.isNullOrBlank() && !description.screen.isNullOrBlank()) {
                                "表盘缺少名称或屏幕规格"
                            }
                            description.title to description.screen
                        } else {
                            val resolved = VitaBridgeWatchfacePreviewResolver.resolveBlocking(
                                this@VitaBridgeWatchfaceActivity,
                                temporary
                            )
                            val title = resolved.title?.takeIf { it.isNotBlank() } ?: stemTitle
                            title to resolved.screenSpec.orEmpty()
                        }

                        target?.let { device ->
                            Faces.compatibility(device, extension, resolvedScreen)?.let { reason ->
                                throw IllegalArgumentException(reason)
                            }
                        }

                        if (!candidate.exists()) check(temporary.renameTo(candidate)) { "无法保存表盘原包" }
                        Faces.saveLibraryTitle(this@VitaBridgeWatchfaceActivity, candidate.name, resolvedTitle)
                        Triple(candidate, resolvedTitle, resolvedScreen)
                    } finally {
                        temporary.delete()
                    }
                }
            }
            result.onSuccess { (file, title, screen) ->
                lastError = null
                lastRetry = null
                render()
                VitaBridgeDialogs.showConfirm(
                    this@VitaBridgeWatchfaceActivity, title, "已保存到表盘库", "安装到设备", negativeLabel = "完成",
                ) { chooseDevice(file, screen, title) }
            }.onFailure {
                lastError = it.message ?: "无法读取表盘"
                lastRetry = { picker.launch(arrayOf("*/*")) }
                render()
            }
        }
    }

    private fun validateZipContainer(file: File) {
        java.util.zip.ZipFile(file).use { zip ->
            var uncompressed = 0L
            zip.entries().asSequence().forEach { entry ->
                require(entry.size in 0..MAX_WATCHFACE_BYTES) { "表盘解压大小超过 64 MB" }
                uncompressed += entry.size
                require(uncompressed <= MAX_WATCHFACE_BYTES) { "表盘解压大小超过 64 MB" }
            }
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
        if (Faces.supports(device)) {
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
                return
            }
        }
        openInstaller(file, device)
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
            val state = lastError?.let { WatchfaceCenterState.Error(it) }
                ?: WatchfaceCenterState.Disconnected
            renderStateCard(
                state,
                if (state is WatchfaceCenterState.Error) ::retryLastAction else ::openDeviceConnection,
                sectionTitle = getString(R.string.vb_devices_installed_watchfaces),
            )
            return
        }
        val profile = Faces.deviceProfile(device) ?: return
        if (profile.mode == Faces.ManagementMode.VITABRIDGE_NATIVE) {
            renderHuaweiDevice(device)
        } else {
            renderUniversalDevice(device, profile)
        }
    }

    private fun renderUniversalDevice(device: GBDevice, profile: Faces.DeviceWatchfaceProfile) {
        val actions = page.section(device.aliasOrName)
        page.row(
            actions,
            profile.brandLabel,
            profile.formatHint,
            trailing = VitaBridgeStatusLampView(this).apply { bind(deviceLampDecision(device)) },
        )
        page.divider(actions)
        page.row(actions, "从手机表盘库安装", "筛选兼容的表盘包并推送到设备") {
            startActivity(intent(this, device.address, true))
        }
        page.divider(actions)
        page.actionRow(actions, "导入本地表盘安装", "选择文件", subtitle = "支持 ${profile.formatHint}", primary = true) {
            picker.launch(arrayOf("*/*"))
        }
        val mgmtActivity = profile.managementActivity
        if (mgmtActivity != null) {
            page.divider(actions)
            val isDesigner = profile.mode == Faces.ManagementMode.DESIGNER
            page.row(
                actions,
                if (isDesigner) "打开表盘设计器" else "管理设备已安装表盘",
                if (isDesigner) "自定义表盘背景与组件布局" else "查看、排序或删除设备上的表盘与应用",
            ) {
                startActivity(Intent(this, mgmtActivity).putExtra(GBDevice.EXTRA_DEVICE, device))
            }
        }

        // Quick-install compatible files already present in the shared library
        val compatible = Faces.directory(this).listFiles().orEmpty()
            .filter { Faces.extension(it.name) != null }
            .filter { Faces.compatibility(device, it.extension, "") == null }
            .sortedByDescending { it.lastModified() }
        if (compatible.isNotEmpty()) {
            val section = page.section("可直接安装的本地表盘")
            compatible.forEachIndexed { idx, file ->
                if (idx > 0) page.divider(section)
                val preview = previews[file] ?: VitaBridgeWatchfacePreviewResolver.getCached(file)?.also { previews[file] = it }
                if (preview == null && loadingPreviews.add(file)) {
                    VitaBridgeWatchfacePreviewResolver.loadAsync(this, file) {
                        loadingPreviews.remove(file)
                        if (file.isFile) previews[file] = it
                        if (!isDestroyed) render()
                    }
                }
                val title = preview?.title?.takeIf { it.isNotBlank() }
                    ?: Faces.libraryTitle(this, file.name)
                    ?: file.name
                val sub = Faces.formatOf(file.name)?.brandAndExt ?: ".${file.extension}"
                page.actionRow(section, title, "安装", subtitle = sub) {
                    install(file, preview?.screenSpec.orEmpty(), title, device)
                }
            }
        }
    }

    private fun renderHuaweiDevice(device: GBDevice) {
        val actions = page.section(device.aliasOrName)
        page.row(actions, "从表盘库安装", "筛选兼容本设备的表盘包") {
            startActivity(intent(this, device.address, true))
        }
        page.divider(actions)
        page.actionRow(actions, "导入文件", "导入", subtitle = Faces.deviceProfile(device)?.formatHint) {
            picker.launch(arrayOf("*/*"))
        }
        page.divider(actions)
        val snapshot = Faces.snapshot(this, device.address)
        val time = snapshot?.let { DateFormat.getDateTimeInstance().format(Date(it.timestamp)) }
        page.actionRow(
            actions,
            "刷新设备表盘",
            "刷新",
            subtitle = listOfNotNull(
                if (device.isConnected) "已连接" else "未连接",
                time?.let { "上次同步 $it" }
            ).joinToString(" · ")
        ) {
            if (device.isConnected) refresh() else message("请先连接设备")
        }
        val all = snapshot?.faces.orEmpty()
        val (current, other) = all.partition { it.current }
        val (known, unknown) = other.partition { !it.factory && deviceTitle(device, it).isNotBlank() }
        for ((label, rows) in listOf("当前使用" to current, "已识别" to known, "未知表盘" to unknown)) {
            val section = page.section(label)
            if (rows.isEmpty()) {
                val state = WatchfaceCenterState.resolve(device.isConnected, false, lastError)
                renderStateCard(
                    state,
                    if (state is WatchfaceCenterState.Error) ::retryLastAction else ::refresh,
                    parent = section,
                )
            }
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
            gravity = Gravity.CENTER_VERTICAL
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
        // Surface failures as a retryable state card on the next render instead of a swipe-away dialog.
        lastError = text
        lastRetry = { refresh() }
        render()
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
        private const val MAX_WATCHFACE_BYTES = 64L * 1024 * 1024

        fun intent(context: Context, address: String? = null, library: Boolean = true) =
            Intent(context, VitaBridgeWatchfaceActivity::class.java)
                .putExtra("address", address)
                .putExtra("library", library)
    }
}

/**
 * Pure state model for the Watchface Center empty/error surfaces.
 *
 * Maps three inputs into four mutually exclusive states. Keeping this Android-free lets plain JVM
 * tests verify that every state carries a concrete (non-subjective) status value and a brand-neutral
 * copy/action pair; the Activity only translates the result onto Direction A views.
 */
internal sealed class WatchfaceCenterState {
    abstract val statusValue: String
    abstract val subtitle: String
    abstract val actionLabel: String
    abstract val iconRes: Int

    /** Fully usable screen: at least one compatible watch face is available. */
    class Ready(val faceCount: Int) : WatchfaceCenterState() {
        override val statusValue get() = "$faceCount"
        override val subtitle get() = "个可用表盘 · 可安装或切换"
        override val actionLabel get() = "管理表盘"
        // Uses an existing generic vector; no new drawable resource is introduced.
        override val iconRes get() = R.drawable.ic_watchface
    }

    /** Connected, but no watch face matches this device yet. */
    data object Empty : WatchfaceCenterState() {
        override val statusValue get() = "0"
        override val subtitle get() = "尚无兼容表盘，可从手机表盘库导入或安装"
        override val actionLabel get() = "去连接设备"
        override val iconRes get() = R.drawable.ic_watchface
    }

    /** The last operation failed; the cause is shown verbatim and a retry is offered. */
    data class Error(val cause: String) : WatchfaceCenterState() {
        override val statusValue get() = cause.ifBlank { "同步失败" }
        override val subtitle get() = "请检查连接与权限，然后重试刚才的操作"
        override val actionLabel get() = "重试"
        override val iconRes get() = R.drawable.ic_watchface
    }

    /** No connected device that can manage watch faces. */
    data object Disconnected : WatchfaceCenterState() {
        override val statusValue get() = "0"
        override val subtitle get() = "配对并连接设备后即可同步与管理表盘"
        override val actionLabel get() = "去连接设备"
        override val iconRes get() = R.drawable.ic_watchface
    }

    companion object {
        /**
         * Priority: error > disconnected > empty > ready. A failed action is never masked by a
         * previously cached face count or by a stale "connected" flag.
         */
        fun resolve(
            isConnected: Boolean,
            hasWatchfaces: Boolean,
            errorMessage: String?,
            faceCount: Int = 0,
        ): WatchfaceCenterState = when {
            !errorMessage.isNullOrBlank() -> Error(errorMessage)
            !isConnected -> Disconnected
            hasWatchfaces -> Ready(faceCount.coerceAtLeast(0))
            else -> Empty
        }
    }
}
