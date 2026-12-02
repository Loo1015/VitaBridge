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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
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
    private val address get() = intent.getStringExtra("address")
    private val isLibrary get() = intent.getBooleanExtra("library", true)
    private val devices get() = GBApplication.app().deviceManager.devices.filter(Faces::supportsAnyWatchface)
    private val target get() = devices.firstOrNull { it.address == address }
    private lateinit var page: VitaBridgeSettingsPage
    private var coverId: String? = null
    private var selectedExtFilter: String? = null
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
            val snapCount = if (targetProfile.mode == Faces.ManagementMode.VITABRIDGE_NATIVE) {
                Faces.snapshot(this, currentTarget.address)?.faces?.size
            } else null
            val sub = when {
                snapCount != null -> "已缓存 $snapCount 个表盘 · 切换、备注或删除"
                targetProfile.mode == Faces.ManagementMode.DESIGNER -> "打开表盘设计器或管理设备表盘"
                currentTarget.isConnected -> "查看并管理设备已安装表盘"
                else -> "连接设备后可同步与管理设备表盘"
            }
            page.row(actions, "管理设备表盘", sub, trailing = connectionLamp(currentTarget)) {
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
                    page.row(deviceSection, device.aliasOrName, sub, trailing = connectionLamp(device)) {
                        startActivity(intent(this, device.address, false))
                    }
                }
            }
        }

        val list = page.section("已保存的表盘")
        val allFiles = Faces.directory(this).listFiles().orEmpty()
            .filter { Faces.extension(it.name) != null }
            .sortedByDescending { it.lastModified() }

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
            val selectedLabel = Faces.WatchfaceFormat.fromExtension(selectedExtFilter)?.chipLabel
            val emptyLabel = when {
                loadingPreviews.isNotEmpty() -> "正在读取表盘…"
                selectedLabel != null && allFiles.isNotEmpty() -> "暂无 $selectedLabel 表盘"
                currentTarget != null && allFiles.isNotEmpty() -> "表盘库中暂无兼容 ${currentTarget.aliasOrName} 的表盘"
                else -> "暂无已保存的表盘"
            }
            page.row(list, emptyLabel, enabled = false)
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

        // 4+ formats: horizontal scrollable pill strip so labels never truncate or wrap.
        val dp = { v: Int -> page.dp(v) }
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        block.addView(page.label("按品牌与格式筛选", 15f, R.color.vb_ink, bold = true))
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        entries.forEachIndexed { idx, (ext, label) ->
            val selected = ext == selectedExtFilter
            val pill = TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                includeFontPadding = false
                maxLines = 1
                gravity = Gravity.CENTER
                setTextColor(page.color(if (selected) R.color.vb_teal_ink else R.color.vb_ink2))
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = GradientDrawable().apply {
                    cornerRadius = dp(99).toFloat()
                    setColor(page.color(if (selected) R.color.vb_teal_tint else R.color.vb_sunk))
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx > 0) marginStart = dp(8)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (ext != selectedExtFilter) {
                        selectedExtFilter = ext
                        render()
                    }
                }
            }
            strip.addView(pill)
        }
        block.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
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

    private fun connectionLamp(device: GBDevice) = VitaBridgeStatusLampView(this).apply {
        setLamp(
            if (device.isConnected) VitaBridgeStatusLampView.Kind.OK else VitaBridgeStatusLampView.Kind.OFF,
            if (device.isConnected) "已连接" else "未连接"
        )
    }

    private fun installedDevices(file: File) = devices.filter { device ->
        Faces.supports(device) && Faces.snapshot(this, device.address)?.faces.orEmpty().any {
            Faces.packageName(this, device.address, it.id) == file.name
        }
    }

    private fun libraryDetails(file: File, title: String, screen: String, installedOn: List<GBDevice>) {
        val actions = listOf("安装到设备", "从表盘库删除") + installedOn.map { "管理 ${it.aliasOrName}" }
        AlertDialog.Builder(this).setTitle(title).setItems(actions.toTypedArray()) { _, index ->
            when (index) {
                0 -> chooseDevice(file, screen, title)
                1 -> AlertDialog.Builder(this).setTitle("从表盘库删除")
                    .setMessage("将移除手机上的原始安装包。" +
                        installedOn.joinToString("、", prefix = if (installedOn.isEmpty()) "" else "以下设备仍可继续使用：") { it.aliasOrName })
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton("删除原包") { _, _ ->
                        if (file.delete()) {
                            previews.remove(file)
                            Faces.removeLibraryMeta(this, file.name)
                        } else {
                            message("删除原包失败")
                        }
                        render()
                    }.show()
                else -> startActivity(intent(this, installedOn[index - 2].address, false))
            }
        }.show()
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
                render()
                AlertDialog.Builder(this@VitaBridgeWatchfaceActivity).setTitle(title).setMessage("已保存到表盘库")
                    .setNegativeButton("完成", null)
                    .setPositiveButton("安装到设备") { _, _ -> chooseDevice(file, screen, title) }
                    .show()
            }.onFailure { message(it.message ?: "无法读取表盘") }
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
        val labels = candidates.map { device ->
            val status = Faces.compatibility(device, file.extension, screen)
                ?: if (!device.isConnected) "未连接" else "可以安装"
            "${device.aliasOrName} · $status"
        }
        AlertDialog.Builder(this).setTitle("选择安装设备").setItems(labels.toTypedArray()) { _, index ->
            install(file, screen, title, candidates[index])
        }.show()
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
                AlertDialog.Builder(this).setTitle("设备已有同名表盘")
                    .setMessage("继续安装会保留设备上的原表盘。安装后可以在设备表盘页核对并删除旧版。")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("继续安装") { _, _ -> openInstaller(file, device) }.show()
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
        val device = target ?: run {
            val sec = page.section("设备表盘")
            page.row(sec, "未找到对应设备", "设备可能已取消配对", enabled = false)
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
            trailing = connectionLamp(device),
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
            if (rows.isEmpty()) page.row(section, if (snapshot == null) "等待设备同步" else "暂无表盘", enabled = false)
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
            addView(page.pill("编辑", false) { edit(device, face, note) })
            addView(cover)
        }
        page.row(section, title, listOf(face.version, note.text, if (face.factory) "设备预装" else "")
            .filter { it.isNotBlank() }.joinToString(" · "), tools)
        val controls = LinearLayout(this).apply { setPadding(page.dp(12), 0, page.dp(12), page.dp(8)) }
        if (!face.current) controls.addView(page.pill("设为当前", false) { activate(device, face.id) })
        val more = page.pill("更多", false) {}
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
        val name = EditText(this).apply { hint = "自定义名称"; setText(note.name); setSingleLine() }
        val text = EditText(this).apply { hint = "备注"; setText(note.text) }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(page.dp(24), 0, page.dp(24), 0)
            addView(name)
            addView(text)
        }
        val dialog = AlertDialog.Builder(this).setTitle("编辑表盘").setView(fields)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton("保存并换封面") { _, _ ->
                Faces.saveNote(this, device.address, face.id, Faces.Note(name.text.toString().trim(), text.text.toString().trim()))
                render()
                selectCover(face.id)
            }
            .setPositiveButton("保存") { _, _ ->
                Faces.saveNote(this, device.address, face.id, Faces.Note(name.text.toString().trim(), text.text.toString().trim()))
                render()
            }.create()
        dialog.show()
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
        AlertDialog.Builder(this).setTitle("从设备删除").setMessage(explanation)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (face.current) "选择替换表盘" else "从设备删除") { _, _ ->
                if (!face.current) {
                    delete(device, face.id)
                } else {
                    val alternatives = all.filter { it.id != face.id }
                    if (alternatives.isEmpty()) return@setPositiveButton message("请先安装另一个表盘")
                    val labels = alternatives.map { candidate ->
                        Faces.note(this, device.address, candidate.id).name.ifBlank {
                            deviceTitle(device, candidate).ifBlank { "未知表盘 ${candidate.id}" }
                        }
                    }
                    AlertDialog.Builder(this).setTitle("切换到").setItems(labels.toTypedArray()) { _, index ->
                        activate(device, alternatives[index].id, face.id)
                    }.show()
                }
            }.show()
    }

    private fun message(text: String) = Unit.also {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }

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
