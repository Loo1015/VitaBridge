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
import android.content.res.Configuration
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
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothYieldManager
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.install.FwAppInstallerActivity
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDeviceArchiveManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHuaweiWatchfaceAdapter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfacePreviewResolver
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfaces as Faces
import java.io.File
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class VitaBridgeWatchfaceActivity : AppCompatActivity() {
    private val address get() = intent.getStringExtra("address")
    private val isLibrary get() = intent.getBooleanExtra("library", true)
    private val devices get() = GBApplication.app().deviceManager.devices
        .filterNot { VitaBridgeDeviceArchiveManager.isArchived(this, it.address) }
        .filter(Faces::supportsAnyWatchface)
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
            } else if (intent.action == GBDevice.ACTION_DEVICE_CHANGED) {
                if (pendingChange != null && target?.isInitialized != true) {
                    pendingChange = null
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
        page = VitaBridgeSettingsPage(
            this,
            if (isLibrary) getString(R.string.vb_devices_watchface_center) else getString(R.string.vb_r2_dev_wf_manage_title),
        )
        LocalBroadcastManager.getInstance(this).registerReceiver(receiver, IntentFilter().apply {
            addAction(Faces.ACTION_UPDATED)
            addAction(GBDevice.ACTION_DEVICE_CHANGED)
            addAction(DeviceManager.ACTION_DEVICES_CHANGED)
            addAction(VitaBridgeBluetoothYieldManager.ACTION_YIELD_STATE_CHANGED)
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
        pendingChange = null
        LocalBroadcastManager.getInstance(this).unregisterReceiver(receiver)
        super.onDestroy()
    }

    private fun refresh() {
        target?.takeIf { it.isInitialized && !it.isBusy }?.let { GBApplication.deviceService(it).onAppInfoReq() }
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
                state.statusValue(this@VitaBridgeWatchfaceActivity),
                bold = true,
            )
            setPadding(0, dp(6), 0, 0)
        }
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(18))
            addView(badge)
            addView(status)
            addView(page.label(state.subtitle(this@VitaBridgeWatchfaceActivity), 13f, R.color.vb_ink2).apply {
                setPadding(0, dp(8), 0, dp(16))
            })
            addView(VitaBridgeButtons.full(
                this@VitaBridgeWatchfaceActivity,
                state.actionLabel(this@VitaBridgeWatchfaceActivity),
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
        val targetProfile = currentTarget?.let { Faces.deviceProfile(it, this) }
        val actions = page.section(currentTarget?.aliasOrName ?: getString(R.string.vb_r2_dev_wf_phone_library))
        val importHint = targetProfile?.let { getString(R.string.vb_r2_dev_wf_supported_format, it.formatHint) }
            ?: getString(R.string.vb_r2_dev_wf_supported_formats_all)
        page.actionRow(
            actions,
            getString(R.string.vb_r2_dev_wf_import_title),
            getString(R.string.vb_r2_dev_wf_import_action),
            subtitle = importHint,
            primary = true,
        ) {
            picker.launch(arrayOf("*/*"))
        }
        if (currentTarget != null && targetProfile != null) {
            page.divider(actions)
            val decision = deviceLampDecision(currentTarget)
            val snapCount = if (targetProfile.mode == Faces.ManagementMode.VITABRIDGE_NATIVE) {
                Faces.snapshot(this, currentTarget.address)?.faces?.size
            } else null
            val sub = when {
                snapCount != null ->
                    resources.getQuantityString(R.plurals.vb_r2_dev_wf_cached_count, snapCount, snapCount)
                targetProfile.mode == Faces.ManagementMode.DESIGNER ->
                    getString(R.string.vb_r2_dev_wf_sub_designer)
                decision.state == LampState.OK ->
                    getString(R.string.vb_r2_dev_wf_sub_ok)
                else ->
                    getString(R.string.vb_r2_dev_wf_sub_connect)
            }
            val lamp = VitaBridgeStatusLampView(this).apply { bind(decision) }
            page.row(actions, getString(R.string.vb_r2_dev_wf_manage_device), sub, trailing = lamp) {
                startActivity(intent(this, currentTarget.address, false))
            }
        }

        // Brand-neutral device list when entered from Settings -> Watchface Center.
        if (currentTarget == null) {
            val deviceSection = page.section(getString(R.string.vb_r2_dev_wf_device_section))
            val paired = devices
            if (paired.isEmpty()) {
                page.row(
                    deviceSection,
                    getString(R.string.vb_r2_dev_wf_no_devices_title),
                    getString(R.string.vb_r2_dev_wf_no_devices_subtitle),
                    enabled = false,
                )
            } else {
                paired.forEachIndexed { idx, device ->
                    if (idx > 0) page.divider(deviceSection)
                    val profile = Faces.deviceProfile(device, this)
                    val snapCount = if (profile?.mode == Faces.ManagementMode.VITABRIDGE_NATIVE) {
                        Faces.snapshot(this, device.address)?.faces?.size
                    } else null
                    val sub = listOfNotNull(
                        profile?.formatHint,
                        when {
                            snapCount != null ->
                                resources.getQuantityString(R.plurals.vb_r2_dev_wf_synced_count, snapCount, snapCount)
                            profile?.mode == Faces.ManagementMode.DESIGNER ->
                                getString(R.string.vb_r2_dev_wf_supports_designer)
                            profile?.mode == Faces.ManagementMode.UPSTREAM_APP_MANAGER ->
                                getString(R.string.vb_r2_dev_wf_supports_app_manager)
                            else ->
                                getString(R.string.vb_r2_dev_wf_supports_push)
                        }
                    ).joinToString(" · ")
                    val lamp = VitaBridgeStatusLampView(this).apply { bind(deviceLampDecision(device)) }
                    page.row(deviceSection, device.aliasOrName, sub, trailing = lamp) {
                        startActivity(intent(this, device.address, false))
                    }
                }
            }
        }

        val list = page.section(getString(R.string.vb_r2_dev_wf_saved_section))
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
            renderStateCard(
                state,
                ::openDeviceConnection,
                parent = list,
            )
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
            if (currentTarget != null && Faces.compatibility(currentTarget, file.extension, preview.screenSpec.orEmpty(), this) != null) {
                continue
            }
            if (shown++ > 0) page.divider(list)
            renderLibraryItem(list, file, preview)
        }
        if (shown == 0) {
            if (loadingPreviews.isNotEmpty()) {
                page.row(list, getString(R.string.vb_r2_dev_wf_loading), enabled = false)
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
        val entries: List<Pair<String?, String>> =
            listOf(null to getString(R.string.vb_r2_dev_wf_filter_all, allFiles.size)) +
                presentFormats.map { fmt -> fmt.ext to "${fmt.chipLabel(this)} (${counts[fmt] ?: 0})" }

        if (entries.size <= 3) {
            val selectedIdx = entries.indexOfFirst { it.first == selectedExtFilter }.coerceAtLeast(0)
            page.segmentedRow(
                card,
                getString(R.string.vb_r2_dev_wf_filter_title),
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
        block.addView(page.label(getString(R.string.vb_r2_dev_wf_filter_title), 15f, R.color.vb_ink, bold = true))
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
        val brandFormat = format?.brandAndExt(this) ?: ".${file.extension}"
        val displayTitle = preview.title?.takeIf { it.isNotBlank() }
            ?: Faces.libraryTitle(this, file.name)
            ?: file.name
        val extraHint = preview.subtitle?.takeIf {
            it.isNotBlank() &&
                it != VitaBridgeWatchfacePreviewResolver.UNSUPPORTED_PREVIEW_LABEL &&
                it != getString(R.string.vb_r2_dev_wf_preview_unsupported) &&
                preview.screenSpec == null && preview.version == null
        }
        val sep = getString(R.string.vb_r2_dev_list_separator)
        val details = listOfNotNull(
            brandFormat,
            preview.screenSpec,
            preview.version,
            extraHint,
            installedOn.takeIf { it.isNotEmpty() }?.joinToString(sep) {
                if (it.isConnected) it.aliasOrName else getString(R.string.vb_r2_dev_wf_device_last_sync, it.aliasOrName)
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
        val actions = listOf(
            getString(R.string.vb_r2_dev_wf_install_to_device),
            getString(R.string.vb_r2_dev_wf_delete_from_library),
        ) + installedOn.map { getString(R.string.vb_r2_dev_wf_manage_named_device, it.aliasOrName) }
        VitaBridgeDialogs.showActionList(this, title, actions.map { VitaBridgeDialogs.ChoiceItem(it) }) { index ->
            when (index) {
                0 -> chooseDevice(file, screen, title)
                1 -> {
                    val installedNote = if (installedOn.isEmpty()) {
                        ""
                    } else {
                        getString(
                            R.string.vb_r2_dev_wf_delete_library_installed_note,
                            installedOn.joinToString(getString(R.string.vb_r2_dev_list_separator)) { it.aliasOrName },
                        )
                    }
                    VitaBridgeDialogs.showConfirm(
                        this,
                        getString(R.string.vb_r2_dev_wf_delete_from_library),
                        getString(R.string.vb_r2_dev_wf_delete_library_message, installedNote),
                        getString(R.string.vb_r2_dev_wf_delete_package_action),
                        destructive = true,
                    ) {
                        if (file.delete()) {
                            previews.remove(file)
                            Faces.removeLibraryMeta(this, file.name)
                        } else {
                            message(getString(R.string.vb_r2_dev_wf_delete_package_failed))
                        }
                        render()
                    }
                }
                else -> startActivity(intent(this, installedOn[index - 2].address, false))
            }
        }
    }

    private fun importFile(uri: Uri) {
        val filename = Faces.fileName(this, uri)
        val format = Faces.formatOf(filename) ?: return message(
            getString(R.string.vb_r2_dev_wf_unsupported_format)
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
                                    require(size <= MAX_WATCHFACE_BYTES) {
                                        getString(R.string.vb_r2_dev_wf_file_too_large)
                                    }
                                    digest.update(buffer, 0, count)
                                    output.write(buffer, 0, count)
                                }
                                require(size > 0L) {
                                    getString(R.string.vb_r2_dev_wf_file_empty)
                                }
                            }
                        }
                        val hash = digest.digest().joinToString("") { "%02x".format(it) }
                        val candidate = File(directory, "$hash.$extension")

                        if (format.isZipContainer) {
                            validateZipContainer(temporary)
                        }

                        val (resolvedTitle, resolvedScreen) = if (extension == "hnt" || extension == "hwt") {
                            val metadata = VitaBridgeHuaweiWatchfaceAdapter.parseWatchfaceMetadata(
                                this@VitaBridgeWatchfaceActivity,
                                temporary,
                                extension,
                            )
                            metadata.title to metadata.screen
                        } else {
                            val resolved = VitaBridgeWatchfacePreviewResolver.resolveBlocking(
                                this@VitaBridgeWatchfaceActivity,
                                temporary
                            )
                            val title = resolved.title?.takeIf { it.isNotBlank() } ?: stemTitle
                            title to resolved.screenSpec.orEmpty()
                        }

                        target?.let { device ->
                            Faces.compatibility(device, extension, resolvedScreen, this@VitaBridgeWatchfaceActivity)?.let { reason ->
                                throw IllegalArgumentException(reason)
                            }
                        }

                        if (!candidate.exists()) {
                            check(temporary.renameTo(candidate)) {
                                getString(R.string.vb_r2_dev_wf_save_package_failed)
                            }
                        }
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
                    this@VitaBridgeWatchfaceActivity,
                    title,
                    getString(R.string.vb_r2_dev_wf_saved_to_library),
                    getString(R.string.vb_r2_dev_wf_install_to_device),
                    negativeLabel = getString(R.string.vb_r2_dev_wf_saved_done),
                ) { chooseDevice(file, screen, title) }
            }.onFailure {
                lastError = it.message ?: getString(R.string.vb_r2_dev_wf_read_failed)
                lastRetry = { picker.launch(arrayOf("*/*")) }
                render()
            }
        }
    }

    private fun validateZipContainer(file: File) {
        java.util.zip.ZipFile(file).use { zip ->
            var uncompressed = 0L
            zip.entries().asSequence().forEach { entry ->
                require(entry.size in 0..MAX_WATCHFACE_BYTES) {
                    getString(R.string.vb_r2_dev_wf_unzip_too_large)
                }
                uncompressed += entry.size
                require(uncompressed <= MAX_WATCHFACE_BYTES) {
                    getString(R.string.vb_r2_dev_wf_unzip_too_large)
                }
            }
        }
    }

    private fun chooseDevice(file: File, screen: String, title: String) {
        val selected = target
        if (selected != null) return install(file, screen, title, selected)
        val candidates = devices
        if (candidates.isEmpty()) return message(getString(R.string.vb_r2_dev_wf_pair_device_first))
        val items = candidates.map { device ->
            val status = Faces.compatibility(device, file.extension, screen, this)
                ?: if (!device.isConnected) getString(R.string.vb_devices_disconnected) else getString(R.string.vb_r2_dev_wf_ready_to_install)
            VitaBridgeDialogs.ChoiceItem(device.aliasOrName, status)
        }
        VitaBridgeDialogs.showSingleChoice(this, getString(R.string.vb_r2_dev_wf_choose_install_device), items) { index ->
            install(file, screen, title, candidates[index])
        }
    }

    private fun install(file: File, screen: String, title: String, device: GBDevice) {
        Faces.compatibility(device, file.extension, screen, this)?.let { return message(it) }
        if (!device.isConnected) return message(getString(R.string.vb_r2_dev_wf_connect_before_install, device.aliasOrName))
        if (Faces.supports(device)) {
            if (device in installedDevices(file)) return message(getString(R.string.vb_r2_dev_wf_already_installed))
            val hasSameTitle = Faces.snapshot(this, device.address)?.faces.orEmpty().any {
                deviceTitle(device, it) == title
            }
            if (hasSameTitle) {
                VitaBridgeDialogs.showConfirm(
                    this,
                    getString(R.string.vb_r2_dev_wf_duplicate_title),
                    getString(R.string.vb_r2_dev_wf_duplicate_message),
                    getString(R.string.vb_r2_dev_wf_continue_install),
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
        val profile = Faces.deviceProfile(device, this) ?: return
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
        page.row(
            actions,
            getString(R.string.vb_r2_dev_wf_install_from_phone_library),
            getString(R.string.vb_r2_dev_wf_install_from_phone_library_sub),
        ) {
            startActivity(intent(this, device.address, true))
        }
        page.divider(actions)
        page.actionRow(
            actions,
            getString(R.string.vb_r2_dev_wf_import_local_install),
            getString(R.string.vb_r2_dev_wf_choose_file),
            subtitle = getString(R.string.vb_r2_dev_wf_supported_format, profile.formatHint),
            primary = true,
        ) {
            picker.launch(arrayOf("*/*"))
        }
        val mgmtActivity = profile.managementActivity
        if (mgmtActivity != null) {
            page.divider(actions)
            val isDesigner = profile.mode == Faces.ManagementMode.DESIGNER
            page.row(
                actions,
                getString(if (isDesigner) R.string.vb_r2_dev_wf_open_designer else R.string.vb_r2_dev_wf_manage_installed),
                getString(if (isDesigner) R.string.vb_r2_dev_wf_open_designer_sub else R.string.vb_r2_dev_wf_manage_installed_sub),
            ) {
                startActivity(Intent(this, mgmtActivity).putExtra(GBDevice.EXTRA_DEVICE, device))
            }
        }

        // Quick-install compatible files already present in the shared library
        val compatible = Faces.directory(this).listFiles().orEmpty()
            .filter { Faces.extension(it.name) != null }
            .filter { Faces.compatibility(device, it.extension, "", this) == null }
            .sortedByDescending { it.lastModified() }
        if (compatible.isNotEmpty()) {
            val section = page.section(getString(R.string.vb_r2_dev_wf_local_ready_section))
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
                val sub = Faces.formatOf(file.name)?.brandAndExt(this) ?: ".${file.extension}"
                page.actionRow(section, title, getString(R.string.vb_r2_dev_wf_install_action), subtitle = sub) {
                    install(file, preview?.screenSpec.orEmpty(), title, device)
                }
            }
        }
    }

    private fun renderHuaweiDevice(device: GBDevice) {
        val actions = page.section(device.aliasOrName)
        page.row(
            actions,
            getString(R.string.vb_r2_dev_wf_install_from_library),
            getString(R.string.vb_r2_dev_wf_install_from_library_sub),
        ) {
            startActivity(intent(this, device.address, true))
        }
        page.divider(actions)
        page.actionRow(
            actions,
            getString(R.string.vb_r2_dev_wf_import_file),
            getString(R.string.vb_r2_dev_wf_import_action),
            subtitle = Faces.deviceProfile(device, this)?.formatHint,
        ) {
            picker.launch(arrayOf("*/*"))
        }
        page.divider(actions)
        val snapshot = Faces.snapshot(this, device.address)
        val time = snapshot?.let { DateFormat.getDateTimeInstance().format(Date(it.timestamp)) }
        page.actionRow(
            actions,
            getString(R.string.vb_r2_dev_wf_refresh_title),
            getString(R.string.vb_r2_dev_wf_refresh_action),
            subtitle = listOfNotNull(
                getString(if (device.isConnected) R.string.vb_devices_connected else R.string.vb_devices_disconnected),
                time?.let { getString(R.string.vb_r2_dev_wf_last_sync_time, it) }
            ).joinToString(" · ")
        ) {
            if (device.isConnected) refresh() else message(getString(R.string.vb_r2_dev_wf_connect_first))
        }
        val all = snapshot?.faces.orEmpty()
        val (current, other) = all.partition { it.current }
        val (known, unknown) = other.partition { !it.factory && deviceTitle(device, it).isNotBlank() }
        val sections = listOf(
            getString(R.string.vb_r2_dev_wf_section_current) to current,
            getString(R.string.vb_r2_dev_wf_section_known) to known,
            getString(R.string.vb_r2_dev_wf_section_unknown) to unknown,
        )
        for ((label, rows) in sections) {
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
        val title = note.name.ifBlank {
            deviceTitle(device, face).ifBlank { getString(R.string.vb_r2_dev_wf_unknown_face, face.id) }
        }
        val cover = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(page.dp(52), page.dp(56))
            scaleType = ImageView.ScaleType.FIT_CENTER
            val file = Faces.cover(context, device.address, face.id)
            val bitmap = if (file.isFile) BitmapFactory.decodeFile(file.absolutePath) else
                VitaBridgeWatchfacePreviewResolver.lookupInstalledThumb(context, Faces.defaultCoverKey(device.address, face.id))?.bitmap
            if (bitmap != null) setImageBitmap(bitmap) else setImageResource(R.drawable.ic_watchface)
            contentDescription = getString(R.string.vb_r2_dev_wf_change_cover_cd, title)
            setOnClickListener { selectCover(face.id) }
        }
        val tools = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(VitaBridgeButtons.rowCapsule(
                this@VitaBridgeWatchfaceActivity,
                getString(R.string.vb_r2_dev_wf_edit_action),
                tone = VitaBridgeButtons.Tone.TONAL,
                onClick = { edit(device, face, note) },
            ))
            addView(cover)
        }
        page.row(
            section,
            title,
            listOf(
                face.version,
                note.text,
                if (face.factory) getString(R.string.vb_r2_dev_wf_preinstalled) else "",
            ).filter { it.isNotBlank() }.joinToString(" · "),
            tools,
        )
        val controls = LinearLayout(this).apply { setPadding(page.dp(12), 0, page.dp(12), page.dp(8)) }
        if (!face.current) controls.addView(
            VitaBridgeButtons.rowCapsule(
                this@VitaBridgeWatchfaceActivity,
                getString(R.string.vb_r2_dev_wf_set_current),
                tone = VitaBridgeButtons.Tone.TONAL,
                onClick = { activate(device, face.id) },
            )
        )
        val more = VitaBridgeButtons.rowCapsule(
            this@VitaBridgeWatchfaceActivity,
            getString(R.string.vb_r2_dev_wf_more_action),
            tone = VitaBridgeButtons.Tone.SECONDARY,
        )
        more.setOnClickListener {
            PopupMenu(this, more).apply {
                menu.add(getString(R.string.vb_r2_dev_wf_delete_from_device)).setOnMenuItemClickListener {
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
            if (saved) render() else message(getString(R.string.vb_r2_dev_wf_save_cover_failed))
        }
    }

    private fun edit(device: GBDevice, face: Faces.Face, note: Faces.Note) {
        fun save(values: List<String>) {
            val (name, text) = values
            Faces.saveNote(this, device.address, face.id, Faces.Note(name.trim(), text.trim()))
            render()
        }
        VitaBridgeDialogs.showMultiTextInput(
            this,
            getString(R.string.vb_r2_dev_wf_edit_dialog_title),
            fields = listOf(
                VitaBridgeDialogs.InputFieldSpec(
                    label = getString(R.string.vb_r2_dev_wf_custom_name_label),
                    initialText = note.name,
                ),
                VitaBridgeDialogs.InputFieldSpec(
                    label = getString(R.string.vb_r2_dev_wf_note_label),
                    initialText = note.text,
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                ),
            ),
            positiveLabel = getString(R.string.vb_r2_dev_wf_save),
            alternateAction = getString(R.string.vb_r2_dev_wf_save_and_cover) to { values ->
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
        if (!device.isInitialized || device.isBusy) return message(getString(R.string.vb_r2_dev_wf_wait_connected_idle))
        if (pendingChange != null) return message(getString(R.string.vb_r2_dev_wf_pending_op))
        pendingChange = change
        val service = GBApplication.deviceService(device)
        val uuid = VitaBridgeHuaweiWatchfaceAdapter.toWatchfaceUuid(change.id)
        if (change.remove) service.onAppDelete(uuid) else service.onAppStart(uuid, true)
        page.content.postDelayed({
            if (pendingChange === change && !isDestroyed) {
                pendingChange = null
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    message(
                        getString(
                            if (change.remove) R.string.vb_r2_dev_wf_delete_unconfirmed
                            else R.string.vb_r2_dev_wf_switch_unconfirmed
                        )
                    )
                }
            }
        }, DEVICE_CONFIRMATION_TIMEOUT_MS)
    }

    private fun confirmDelete(device: GBDevice, face: Faces.Face, title: String, all: List<Faces.Face>) {
        if (!device.isInitialized || device.isBusy) return message(getString(R.string.vb_r2_dev_wf_wait_connected_idle))
        val packageName = Faces.packageName(this, device.address, face.id)
        val canReinstall = packageName != null && File(Faces.directory(this), packageName).isFile
        val reinstallPart = if (canReinstall) getString(R.string.vb_r2_dev_wf_delete_device_reinstall) else ""
        val factoryPart = if (face.factory) getString(R.string.vb_r2_dev_wf_delete_device_factory) else ""
        val explanation = getString(
            R.string.vb_r2_dev_wf_delete_device_message,
            device.aliasOrName,
            title,
            reinstallPart,
            factoryPart,
        )
        VitaBridgeDialogs.showConfirm(
            this,
            getString(R.string.vb_r2_dev_wf_delete_from_device),
            explanation,
            getString(if (face.current) R.string.vb_r2_dev_wf_choose_replacement else R.string.vb_r2_dev_wf_delete_from_device),
            destructive = true,
        ) {
            if (!face.current) {
                delete(device, face.id)
            } else {
                val alternatives = all.filter { it.id != face.id }
                if (alternatives.isEmpty()) return@showConfirm message(getString(R.string.vb_r2_dev_wf_install_another_first))
                val items = alternatives.map { candidate ->
                    val label = Faces.note(this, device.address, candidate.id).name.ifBlank {
                        deviceTitle(device, candidate).ifBlank {
                            getString(R.string.vb_r2_dev_wf_unknown_face, candidate.id)
                        }
                    }
                    VitaBridgeDialogs.ChoiceItem(label)
                }
                VitaBridgeDialogs.showSingleChoice(this, getString(R.string.vb_r2_dev_wf_switch_to), items) { index ->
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
        isYielded = VitaBridgeBluetoothYieldManager.isYielded(this, device.address),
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
    abstract val iconRes: Int

    abstract fun statusValue(context: Context): String
    abstract fun subtitle(context: Context): String
    abstract fun actionLabel(context: Context): String

    val statusValue: String get() = statusValue(fallbackZhContext())
    val subtitle: String get() = subtitle(fallbackZhContext())
    val actionLabel: String get() = actionLabel(fallbackZhContext())

    /** Fully usable screen: at least one compatible watch face is available. */
    class Ready(val faceCount: Int) : WatchfaceCenterState() {
        override val iconRes get() = R.drawable.ic_vb_watchface
        override fun statusValue(context: Context) = "$faceCount"
        override fun subtitle(context: Context): String =
            context.resources.getQuantityString(R.plurals.vb_r2_dev_wf_state_ready_subtitle, faceCount)
        override fun actionLabel(context: Context): String =
            context.getString(R.string.vb_r2_dev_wf_state_ready_action)
    }

    /** Connected, but no watch face matches this device yet. */
    data object Empty : WatchfaceCenterState() {
        override val iconRes get() = R.drawable.ic_vb_watchface
        override fun statusValue(context: Context) = "0"
        override fun subtitle(context: Context): String =
            context.getString(R.string.vb_r2_dev_wf_state_empty_subtitle)
        override fun actionLabel(context: Context): String =
            context.getString(R.string.vb_r2_dev_wf_state_empty_action)
    }

    /** The last operation failed; the cause is shown verbatim and a retry is offered. */
    data class Error(val cause: String) : WatchfaceCenterState() {
        override val iconRes get() = R.drawable.ic_vb_watchface
        override fun statusValue(context: Context): String =
            cause.ifBlank { context.getString(R.string.vb_r2_dev_wf_state_error_default) }
        override fun subtitle(context: Context): String =
            context.getString(R.string.vb_r2_dev_wf_state_error_subtitle)
        override fun actionLabel(context: Context): String =
            context.getString(R.string.vb_r2_dev_wf_state_error_action)
    }

    /** No connected device that can manage watch faces. */
    data object Disconnected : WatchfaceCenterState() {
        override val iconRes get() = R.drawable.ic_vb_watchface
        override fun statusValue(context: Context) = "0"
        override fun subtitle(context: Context): String =
            context.getString(R.string.vb_r2_dev_wf_state_disconnected_subtitle)
        override fun actionLabel(context: Context): String =
            context.getString(R.string.vb_r2_dev_wf_state_disconnected_action)
    }

    companion object {
        private fun fallbackZhContext(): Context {
            val base = GBApplication.getContext()
            val config = Configuration(base.resources.configuration).apply {
                setLocale(Locale.SIMPLIFIED_CHINESE)
            }
            return base.createConfigurationContext(config)
        }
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
