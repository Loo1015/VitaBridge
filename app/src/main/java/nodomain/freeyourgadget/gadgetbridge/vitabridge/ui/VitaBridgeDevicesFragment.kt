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

import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnostics
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnosticsActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.BatterySegmentUiModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceSurfaceCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceTileAvailability
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceTileDynamicData
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceTileId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceTileSnapshot
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceTileStatus
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.HeaderRightAccessory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.StitchedHeaderUiModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.StitchedMultiBatteryUiModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.StitchedTileGridCallbacks
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceBatteryMapper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceQuickControlMapper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceSurfaceTheme
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTileCatalog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTileEditBar
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTileEditState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTilePickerSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTileStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeStitchedGeometry
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeStitchedModuleViews
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.hasDeviceSpecificSettings
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryInfoActivity

import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.os.ConfigurationCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AuthKeyActivity
import nodomain.freeyourgadget.gadgetbridge.activities.ConfigureAlarms
import nodomain.freeyourgadget.gadgetbridge.activities.DeviceDeleteActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbDevicesBinding
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudV1Session
import nodomain.freeyourgadget.gadgetbridge.vitabridge.SinkErrorKind
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ScalePowerMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ScalePowerPolicy
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothYieldManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDeviceArchiveManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthReader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSafExporter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleBindkeyStatus
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleBindkeyState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.AuthKeyProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchActivity
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class DeviceDetailItem(val label: String, val value: String)

internal fun buildDeviceDetailItems(
    name: String?,
    address: String?,
    firmware: String?,
    model: String?,
    battery: Int,
    label: (Int) -> String,
): List<DeviceDetailItem> = buildList {
    fun item(labelRes: Int, value: String?) {
        add(DeviceDetailItem(label(labelRes), value?.takeUnless { it.isBlank() } ?: label(R.string.unknown)))
    }
    item(R.string.vb_devices_detail_name, name)
    item(R.string.vb_devices_detail_address, address)
    item(R.string.vb_devices_detail_firmware, firmware)
    item(R.string.vb_devices_detail_hardware, model)
    if (battery in 0..100) item(R.string.vb_devices_detail_battery, "$battery%")
}

internal fun List<DeviceDetailItem>.deviceDetailsClipboardText(formatLine: (String, String) -> String): String =
    joinToString("\n") { formatLine(it.label, it.value) }

internal fun countConfiguredAlarms(alarms: List<Alarm>): Pair<Int, Int> {
    val configured = alarms.filterNot { it.unused }
    return configured.size to configured.count { it.enabled }
}

internal class DevicesRenderCoalescer(
    private val delayMs: Long = DEFAULT_DEBOUNCE_MS,
    private val schedule: (Long, Runnable) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val onRender: () -> Unit,
) {
    private var pending: Runnable? = null

    fun requestRender() {
        pending?.let(cancel)
        val task = Runnable {
            pending = null
            onRender()
        }
        pending = task
        schedule(delayMs, task)
    }

    fun flushNow() {
        val task = pending ?: return
        pending = null
        cancel(task)
        onRender()
    }

    fun clear() {
        pending?.let(cancel)
        pending = null
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 150L
    }
}

class VitaBridgeDevicesFragment : Fragment(), VitaBridgeScrollableTab {
    private var _binding: FragmentVbDevicesBinding? = null
    private val binding get() = _binding!!

    private var receiverRegistered = false
    private var grantedHcTypes: Int = -1
    private var hcPermissionLoaded = false
    private var hiddenSectionExpanded = false
    private var archivedSectionExpanded = false
    private var cachedSecretStore: VitaBridgeSecretStore? = null
    private val renderHandler = Handler(Looper.getMainLooper())
    private val renderCoalescer = DevicesRenderCoalescer(
        delayMs = DevicesRenderCoalescer.DEFAULT_DEBOUNCE_MS,
        schedule = { delayMs, task -> renderHandler.postDelayed(task, delayMs) },
        cancel = { task -> renderHandler.removeCallbacks(task) },
        onRender = { renderAll() },
    )
    private var activeDeviceSheet: BottomSheetDialog? = null
    private var refreshDeviceSheet: (() -> Unit)? = null
    private val experimentalTipShownAddresses = LinkedHashSet<String>()
    private var deviceTimeRefresh: Job? = null
    private var diagnosticsCountdownJob: Job? = null
    /** Per-address countdown jobs for scale temporary-wake pills; cancelled on destroy. */
    private val wakeCountdownJobs = mutableMapOf<String, Job>()
    /** Per-address countdown jobs for timed Bluetooth yield lamps; cancelled on rebuild/destroy. */
    private val yieldCountdownJobs = mutableMapOf<String, Job>()
    private var pendingBindkeyDeviceAddress: String? = null

    private val bindkeyFetchLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val address = pendingBindkeyDeviceAddress
        pendingBindkeyDeviceAddress = null
        if (result.resultCode != android.app.Activity.RESULT_OK || address.isNullOrBlank()) return@registerForActivityResult
        val key = result.data
            ?.getStringExtra(VitaBridgeVendorAuthKeyFetchActivity.EXTRA_FETCHED_AUTH_KEY)
            ?.trim()
            .orEmpty()
        val device = GBApplication.app().deviceManager.getDeviceByAddress(address) ?: return@registerForActivityResult
        val normalized = VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(key) { candidate ->
            device.deviceCoordinator.validateAuthKey(candidate)
        }
        if (normalized.isEmpty() || !device.deviceCoordinator.validateAuthKey(normalized)) {
            Toast.makeText(requireContext(), R.string.invalid_auth_key_message, Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        GBApplication.getDeviceSpecificSharedPrefs(address)
            .edit()
            .putString(DeviceSettingsPreferenceConst.PREF_AUTH_KEY, normalized)
            .apply()
        if (isMiHomeBindkeyScale(device)) {
            VitaBridgeScaleBindkeyState.markKeyChanged(requireContext(), address)
            Toast.makeText(requireContext(), R.string.vb_ak_fetch_saved_toast, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(requireContext(), R.string.vb_devices_authkey_saved_toast, Toast.LENGTH_SHORT).show()
        }
        renderAll()
        refreshDeviceSheet?.invoke()
    }
    /** Per-address alarm stats (total, enabled) loaded asynchronously off the main thread. */
    private var alarmStatsByAddress: Map<String, Pair<Int, Int>> = emptyMap()
    private var dynamicMetadataJob: Job? = null
    /** Per-address tile editor drafts; survive unrelated broadcasts until Done/discard. */
    private val tileStore = VitaBridgeDeviceTileStore()
    private val tileEditState = VitaBridgeDeviceTileEditState(tileStore)
    private var editingTileAddress: String? = null
    private var tileEditBackCallback: OnBackPressedCallback? = null
    private var tileEditBar: VitaBridgeDeviceTileEditBar.Handle? = null
    private var tilePickerDialog: BottomSheetDialog? = null
    private var tileDraggingAddress: String? = null
    private var pendingMyDevicesRefresh = false
    private var baseContentBottomPadding: Int? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == DeviceService.ACTION_SAVE_ALARMS ||
                intent.action == DeviceManager.ACTION_DEVICES_CHANGED
            ) {
                loadDeviceDynamicMetadata()
            }
            if (intent.action == GBDevice.ACTION_DEVICE_CHANGED ||
                intent.action == DeviceManager.ACTION_DEVICES_CHANGED
            ) {
                renderCoalescer.requestRender()
            } else {
                renderAll()
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val binding = FragmentVbDevicesBinding.inflate(inflater, container, false)
        _binding = binding
        restoreTileEditState(savedInstanceState)

        // Main shell (main_content) draws the full-bleed paper/glow canvas from y=0 behind the status bar.
        binding.vbDevicesScroll.background = null
        VitaBridgeUiMode.applySystemTopPadding(binding.vbDevicesContent, extraTopDp = 8)
        VitaBridgeUiMode.applyRippleForeground(binding.vbDevicesBtnAdd)
        val touchTargetPx = VitaBridgeUiMode.dp(requireContext(), 48)
        binding.vbDevicesBtnSupported.minimumWidth = touchTargetPx
        binding.vbDevicesBtnSupported.minimumHeight = touchTargetPx
        binding.vbDevicesBtnAdd.minimumWidth = touchTargetPx
        binding.vbDevicesBtnAdd.minimumHeight = touchTargetPx

        binding.vbDevicesBtnAdd.setOnClickListener {
            startActivity(Intent(requireContext(), DiscoveryActivityV2::class.java))
        }
        if (BuildConfig.DEBUG && VitaBridgeUiMode.isEnabled()) {
            invokeDebugSandboxHook("attachHeaderButton", View::class.java, binding.vbDevicesBtnAdd)
        }
        binding.vbDevicesBtnSupported.setOnClickListener {
            startActivity(Intent(requireContext(), VitaBridgeSupportedDevicesActivity::class.java))
        }
        binding.vbStageHc.setOnClickListener {
            startActivity(Intent(requireContext(), VitaBridgeHealthConnectActivity::class.java))
        }
        binding.vbStageSource.setOnClickListener {
            scrollToSectionAndPulse(binding.vbMyDevicesHeader, binding.vbDevicesCard)
        }
        binding.vbStageOutlet.setOnClickListener {
            scrollToSectionAndPulse(binding.vbOutletsHeader, binding.vbOutletsCard)
        }
        binding.vbDevicesConfigureLink.setOnClickListener {
            startActivity(Intent(requireContext(), VitaBridgeDataOutletsActivity::class.java))
        }
        binding.vbOutletCloudSection.setOnClickListener {
            startActivity(VitaBridgeDataOutletsActivity.createIntent(requireContext()))
        }
        binding.vbOutletHcSection.setOnClickListener {
            startActivity(Intent(requireContext(), VitaBridgeHealthConnectActivity::class.java))
        }
        binding.vbOutletWebhookSection.setOnClickListener {
            openDataOutlet(VitaBridgeDataOutletsActivity.SECTION_WEBHOOK)
        }
        binding.vbOutletJsonlSection.setOnClickListener {
            openDataOutlet(VitaBridgeDataOutletsActivity.SECTION_FILE)
        }

        val filter = IntentFilter().apply {
            addAction(DeviceManager.ACTION_DEVICES_CHANGED)
            addAction(GBDevice.ACTION_DEVICE_CHANGED)
            addAction(DeviceService.ACTION_SAVE_ALARMS)
            addAction(GBApplication.ACTION_NEW_DATA)
            addAction(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED)
            addAction(VitaBridgeBluetoothYieldManager.ACTION_YIELD_STATE_CHANGED)
            addAction(VitaBridgeDiagnostics.ACTION_STATE_CHANGED)
        }
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(receiver, filter)
        receiverRegistered = true

        applyContrastingCardStrokes(binding.root)
        val rootContainer = FrameLayout(requireContext()).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(
                binding.root,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        val editBar = VitaBridgeDeviceTileEditBar.create(
            requireContext(),
            onReset = { resetTileEditing() },
            onDone = { finishTileEditing() },
        )
        tileEditBar = editBar
        rootContainer.addView(
            editBar.root,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ).apply {
                marginStart = VitaBridgeUiMode.dp(requireContext(), 16)
                marginEnd = VitaBridgeUiMode.dp(requireContext(), 16)
                bottomMargin = VitaBridgeUiMode.dp(requireContext(), 14)
            },
        )
        renderAll()
        loadHcPermissionsCount()
        loadDeviceDynamicMetadata()
        return rootContainer
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val backCallback = object : OnBackPressedCallback(isResumed && editingTileAddress != null) {
            override fun handleOnBackPressed() {
                finishTileEditing()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
        tileEditBackCallback = backCallback
        applyContrastingCardStrokes(view)
        renderOutletsCard()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        editingTileAddress?.let { outState.putString(KEY_EDITING_TILE_ADDRESS, it) }
        val drafts = tileEditState.allDrafts()
        if (drafts.isNotEmpty()) {
            outState.putStringArrayList(KEY_DRAFT_ADDRESSES, ArrayList(drafts.map { it.address }))
            for (draft in drafts) {
                outState.putStringArrayList(
                    KEY_DRAFT_IDS_PREFIX + draft.address,
                    ArrayList(draft.ids.map { it.key }),
                )
                outState.putBoolean(KEY_DRAFT_USES_DEFAULTS_PREFIX + draft.address, draft.usesDefaults)
                outState.putBoolean(KEY_DRAFT_DIRTY_PREFIX + draft.address, draft.dirty)
            }
        }
    }

    private fun restoreTileEditState(state: Bundle?) {
        if (state == null) return
        val addresses = state.getStringArrayList(KEY_DRAFT_ADDRESSES).orEmpty()
        if (addresses.isNotEmpty()) {
            val drafts = addresses.filter { it.isNotBlank() }.map { address ->
                val ids = state.getStringArrayList(KEY_DRAFT_IDS_PREFIX + address).orEmpty()
                    .mapNotNull { DeviceTileId.fromKey(it) }
                VitaBridgeDeviceTileEditState.Draft(
                    address = address,
                    ids = ids,
                    usesDefaults = state.getBoolean(KEY_DRAFT_USES_DEFAULTS_PREFIX + address, false),
                    dirty = state.getBoolean(KEY_DRAFT_DIRTY_PREFIX + address, false),
                )
            }
            tileEditState.restoreDrafts(drafts)
        }
        val restoredEditing = state.getString(KEY_EDITING_TILE_ADDRESS)
        if (!restoredEditing.isNullOrBlank() && tileEditState.isEditing(restoredEditing)) {
            editingTileAddress = restoredEditing
        }
    }

    override fun onResume() {
        super.onResume()
        context?.let { VitaBridgeBluetoothYieldManager.processExpiredYields(it) }
        _binding?.root?.let(::applyContrastingCardStrokes)
        renderAll()
        loadHcPermissionsCount()
        loadDeviceDynamicMetadata()
        deviceTimeRefresh = viewLifecycleOwner.lifecycleScope.launch {
            while (true) {
                delay(60_000L - System.currentTimeMillis() % 60_000L)
                renderMyDevicesCard()
                refreshDeviceSheet?.invoke()
            }
        }
    }

    override fun onPause() {
        tileEditBackCallback?.isEnabled = false
        renderCoalescer.clear()
        deviceTimeRefresh?.cancel()
        diagnosticsCountdownJob?.cancel()
        diagnosticsCountdownJob = null
        super.onPause()
    }

    override fun onDestroyView() {
        renderCoalescer.clear()
        activeDeviceSheet?.dismiss()
        dismissTilePicker()
        refreshDeviceSheet = null
        diagnosticsCountdownJob?.cancel()
        diagnosticsCountdownJob = null
        dynamicMetadataJob?.cancel()
        dynamicMetadataJob = null
        cancelWakeCountdowns()
        cancelYieldCountdowns()
        tileDraggingAddress = null
        pendingMyDevicesRefresh = false
        tileEditBackCallback?.isEnabled = false
        tileEditBackCallback = null
        tileEditBar = null
        baseContentBottomPadding = null
        if (receiverRegistered) {
            LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
            receiverRegistered = false
        }
        _binding = null
        super.onDestroyView()
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbDevicesScroll?.smoothScrollTo(0, 0)
    }

    private fun loadHcPermissionsCount() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                try {
                    val client = HealthConnectClientProvider.healthConnectInit(ctx) ?: return@withContext -1
                    val granted = client.permissionController.getGrantedPermissions()
                    VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.count { type ->
                        androidx.health.connect.client.permission.HealthPermission.getReadPermission(type) in granted
                    }
                } catch (_: Exception) {
                    -1
                }
            }
            grantedHcTypes = count
            hcPermissionLoaded = true
            renderPipelineCard()
            renderOutletsCard()
        }
    }

    private fun loadDeviceDynamicMetadata() {
        if (_binding == null || context == null) return
        val devices = GBApplication.app().deviceManager.devices.toList()
        dynamicMetadataJob?.cancel()
        dynamicMetadataJob = viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                buildMap {
                    for (dev in devices) {
                        val addr = dev.address ?: continue
                        val hasAlarms = runCatching { dev.deviceCoordinator.getAlarmSlotCount(dev) > 0 }.getOrDefault(false)
                        if (!hasAlarms) continue
                        val alarms = runCatching { DBHelper.getAlarms(dev) }.getOrNull() ?: continue
                        put(addr, countConfiguredAlarms(alarms))
                    }
                }
            }
            if (loaded != alarmStatsByAddress) {
                alarmStatsByAddress = loaded
                if (_binding != null && isAdded) renderMyDevicesCard()
            }
        }
    }

    private fun renderAll() {
        renderCoalescer.clear()
        if (_binding == null || context == null) return
        syncTileEditingState()
        renderDiagnosticsBanner()
        renderPipelineCard()
        renderKeepAliveOptInBanner()
        renderMyDevicesCard()
        renderOutletsCard()
        updateTileEditBar()
        refreshDeviceSheet?.invoke()
        (activity as? VitaBridgeTabHost)?.refreshVitaBridgeBadge()
    }

    private fun syncTileEditingState() {
        val address = editingTileAddress ?: return
        val ctx = context ?: return
        val device = GBApplication.app().deviceManager.getDeviceByAddress(address)
        if (device == null || VitaBridgePrefs(ctx).isDeviceHidden(address)) {
            dismissTilePicker()
            tileEditState.discard(address)
            editingTileAddress = null
        }
    }

    private fun dismissTilePicker() {
        tilePickerDialog?.dismiss()
        tilePickerDialog = null
    }

    private fun syncTileEditBackCallback() {
        tileEditBackCallback?.isEnabled = isResumed && editingTileAddress != null
    }

    private fun updateTileEditBar() {
        val handle = tileEditBar ?: return
        val binding = _binding
        val address = editingTileAddress
        if (address == null) {
            syncTileEditBackCallback()
            VitaBridgeDeviceTileEditBar.update(handle, visible = false)
            restoreContentBottomPadding()
            return
        }
        val device = runCatching { GBApplication.app().deviceManager.getDeviceByAddress(address) }.getOrNull()
        if (device == null) {
            dismissTilePicker()
            tileEditState.discard(address)
            editingTileAddress = null
            syncTileEditBackCallback()
            VitaBridgeDeviceTileEditBar.update(handle, visible = false)
            restoreContentBottomPadding()
            return
        }
        syncTileEditBackCallback()
        VitaBridgeDeviceTileEditBar.update(handle, visible = true, deviceName = device.aliasOrName)
        if (binding != null) {
            if (baseContentBottomPadding == null) {
                baseContentBottomPadding = binding.vbDevicesContent.paddingBottom
            }
            handle.root.post {
                val activeBinding = _binding ?: return@post
                val base = baseContentBottomPadding ?: return@post
                if (tileEditBar !== handle || editingTileAddress == null) return@post
                val extra = handle.root.height + VitaBridgeUiMode.dp(requireContext(), 16)
                if (activeBinding.vbDevicesContent.paddingBottom != base + extra) {
                    activeBinding.vbDevicesContent.setPadding(
                        activeBinding.vbDevicesContent.paddingLeft,
                        activeBinding.vbDevicesContent.paddingTop,
                        activeBinding.vbDevicesContent.paddingRight,
                        base + extra,
                    )
                }
                scrollEditingGridIntoView(address)
            }
        }
    }

    private fun restoreContentBottomPadding() {
        val binding = _binding ?: return
        val base = baseContentBottomPadding ?: return
        if (binding.vbDevicesContent.paddingBottom != base) {
            binding.vbDevicesContent.setPadding(
                binding.vbDevicesContent.paddingLeft,
                binding.vbDevicesContent.paddingTop,
                binding.vbDevicesContent.paddingRight,
                base,
            )
        }
    }

    private fun scrollEditingGridIntoView(address: String) {
        val container = _binding?.vbDevicesCardContainer ?: return
        val target = container.findViewWithTag<View>(TILE_GRID_TAG_PREFIX + address) ?: return
        if (target.width == 0 || target.height == 0) {
            target.post { scrollEditingGridIntoView(address) }
            return
        }
        target.post {
            target.requestRectangleOnScreen(android.graphics.Rect(0, 0, target.width, target.height), true)
        }
    }

    private fun renderDiagnosticsBanner() {
        diagnosticsCountdownJob?.cancel()
        diagnosticsCountdownJob = null
        val binding = _binding ?: return
        val ctx = context ?: return
        val banner = binding.vbDiagnosticsBanner
        val snap = VitaBridgeDiagnostics.snapshot(ctx)
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val openActive: (View) -> Unit = { VitaBridgeDiagnosticsActivity.openActive(ctx) }

        when (snap.phase) {
            VitaBridgeDiagnostics.Phase.IDLE -> {
                banner.isVisible = false
            }
            VitaBridgeDiagnostics.Phase.RECORDING -> {
                banner.isVisible = true
                banner.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_amber_wash))
                banner.cardElevation = 0f
                banner.strokeWidth = dp(1)
                banner.strokeColor = ContextCompat.getColor(ctx, R.color.vb_amber_border)
                binding.vbDiagnosticsBannerDot.background?.mutate()?.setTint(
                    ContextCompat.getColor(ctx, R.color.vb_amber),
                )
                binding.vbDiagnosticsBannerTitle.setText(R.string.vb_diagnostics_banner_recording_title)
                binding.vbDiagnosticsBannerSubtitle.text = getString(
                    R.string.vb_diagnostics_banner_recording_sub,
                    VitaBridgeDiagnostics.formatCountdown(snap.remainingMs()),
                    resources.getQuantityString(R.plurals.vb_diagnostics_event_count, snap.eventCount, snap.eventCount),
                )
                binding.vbDiagnosticsBannerAction.setText(R.string.vb_diagnostics_banner_recording_action)
                binding.vbDiagnosticsBannerAction.setBackgroundResource(R.drawable.vb_bg_pill_amber_tint)
                binding.vbDiagnosticsBannerAction.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
                banner.setOnClickListener(openActive)
                binding.vbDiagnosticsBannerAction.setOnClickListener(openActive)

                if (viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    diagnosticsCountdownJob = viewLifecycleOwner.lifecycleScope.launch {
                        while (true) {
                            delay(1_000L)
                            val activeBinding = _binding ?: return@launch
                            val activeCtx = context ?: return@launch
                            val current = VitaBridgeDiagnostics.snapshot(activeCtx)
                            if (current.phase != VitaBridgeDiagnostics.Phase.RECORDING || current.remainingMs() <= 0L) {
                                renderDiagnosticsBanner()
                                return@launch
                            }
                            activeBinding.vbDiagnosticsBannerSubtitle.text = getString(
                                R.string.vb_diagnostics_banner_recording_sub,
                                VitaBridgeDiagnostics.formatCountdown(current.remainingMs()),
                                resources.getQuantityString(
                                    R.plurals.vb_diagnostics_event_count,
                                    current.eventCount,
                                    current.eventCount,
                                ),
                            )
                        }
                    }
                }
            }
            VitaBridgeDiagnostics.Phase.READY -> {
                banner.isVisible = true
                banner.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
                banner.cardElevation = dp(2).toFloat()
                val contrasting = VitaBridgeUiMode.isContrastingSurfaces(ctx)
                banner.strokeWidth = if (contrasting) dp(1) else 0
                banner.strokeColor = ContextCompat.getColor(ctx, R.color.vb_hair)
                binding.vbDiagnosticsBannerDot.background?.mutate()?.setTint(
                    ContextCompat.getColor(ctx, R.color.vb_teal),
                )
                binding.vbDiagnosticsBannerTitle.setText(R.string.vb_diagnostics_banner_ready_title)
                binding.vbDiagnosticsBannerSubtitle.text = getString(
                    R.string.vb_diagnostics_banner_ready_sub,
                    resources.getQuantityString(R.plurals.vb_diagnostics_event_count, snap.eventCount, snap.eventCount),
                )
                binding.vbDiagnosticsBannerAction.setText(R.string.vb_diagnostics_banner_ready_action)
                binding.vbDiagnosticsBannerAction.setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                binding.vbDiagnosticsBannerAction.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                banner.setOnClickListener(openActive)
                binding.vbDiagnosticsBannerAction.setOnClickListener(openActive)
            }
        }
    }

    private fun renderKeepAliveOptInBanner() {
        val binding = _binding ?: return
        val ctx = context ?: return
        val slot = binding.vbDevicesSetupBannerSlot
        slot.removeAllViews()

        val devices = GBApplication.app().deviceManager.devices
        val prefs = VitaBridgePrefs(ctx)
        if (devices.isEmpty() || prefs.devicesKeepAliveBannerDismissed) {
            slot.isVisible = false
            return
        }

        val status = VitaBridgeKeepAliveHelper.evaluateSyncPart(ctx)
        val needsSetup = !status.notificationListenerOk ||
            !status.postNotificationsOk ||
            !status.batteryOptimizationIgnored
        if (!needsSetup) {
            slot.isVisible = false
            return
        }

        slot.isVisible = true
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val (card, rows) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.SURFACE)
        rows.clipChildren = false
        rows.clipToPadding = false
        rows.setPadding(dp(16), dp(14), dp(16), dp(12))

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            VitaBridgeRows.iconTile(
                ctx,
                VitaBridgeRows.IconBadge(
                    iconRes = R.drawable.ic_vb_bell,
                    iconColorRes = R.color.vb_teal_ink,
                    bgColorRes = R.color.vb_teal_tint,
                ),
            ),
        )
        header.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(ctx).apply {
                    text = getString(R.string.vb_devices_keepalive_banner_title)
                    textSize = 14.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                })
                addView(TextView(ctx).apply {
                    text = getString(R.string.vb_devices_keepalive_banner_body)
                    textSize = 12.5f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                    setPadding(0, dp(2), 0, 0)
                })
            },
        )
        rows.addView(header)

        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(6)
            }
        }
        actions.addView(
            VitaBridgeButtons.rowCapsule(
                ctx,
                getString(R.string.vb_devices_keepalive_banner_dismiss),
                tone = VitaBridgeButtons.Tone.SECONDARY,
                onClick = {
                    prefs.devicesKeepAliveBannerDismissed = true
                    renderKeepAliveOptInBanner()
                },
            ),
        )
        actions.addView(
            VitaBridgeButtons.rowCapsule(
                ctx,
                getString(R.string.vb_devices_keepalive_banner_action),
                tone = VitaBridgeButtons.Tone.TONAL,
                onClick = {
                    startActivity(Intent(ctx, VitaBridgeKeepAliveActivity::class.java))
                },
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = dp(8)
                }
            },
        )
        rows.addView(actions)
        slot.addView(card)
    }

    private fun readCloudSession(ctx: Context): CloudV1Session? = runCatching {
        val store = cachedSecretStore ?: VitaBridgeSecretStore(ctx.applicationContext).also {
            cachedSecretStore = it
        }
        store.cloudV1Session()
    }.getOrNull()

    private fun renderPipelineCard() {
        val binding = _binding ?: return
        val ctx = context ?: return
        val devices = GBApplication.app().deviceManager.devices
            .filterNot { VitaBridgeDeviceArchiveManager.isArchived(ctx, it.address) }
        val prefs = VitaBridgePrefs(ctx)
        val store = VitaBridgeHealthStore(ctx)
        val cloudSession = readCloudSession(ctx)

        val cloudActive = prefs.cloudEnabled && cloudSession != null
        val whActive = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()
        val safActive = prefs.safEnabled && prefs.safTreeUri.isNotBlank()
        val outletCount = (if (cloudActive) 1 else 0) + (if (whActive) 1 else 0) + (if (safActive) 1 else 0)
        val warnCount = store.countActionNeededSinks(prefs)
        val hasUnconfigured = (prefs.cloudEnabled && cloudSession == null) ||
            (prefs.webhookEnabled && prefs.webhookUrl.isBlank()) ||
            (prefs.safEnabled && prefs.safTreeUri.isBlank())
        val onlineCount = devices.count { it.isInitialized }
        val hcTotal = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size

        binding.vbDevicesSubtitle.text = getString(
            R.string.vb_devices_subtitle, devices.size, onlineCount,
        )

        binding.vbStageSourceSub.text = getString(R.string.vb_devices_online_count, devices.size)
        binding.vbStageHcSub.text = if (grantedHcTypes > 0) {
            getString(R.string.vb_devices_hc_granted, grantedHcTypes)
        } else {
            getString(R.string.vb_devices_hc_ungranted)
        }

        val hasWarning = warnCount > 0 || hasUnconfigured
        binding.vbPipelineTrack.setState(hasWarning = hasWarning, hasActiveOutlets = outletCount > 0)
        binding.vbStageOutletDot.isVisible = hasWarning
        if (hasWarning) {
            binding.vbStageOutletDot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_amber))
            binding.vbStageOutletCircle.setBackgroundResource(R.drawable.vb_bg_pill_amber_tint)
            binding.vbStageOutletIcon.setColorFilter(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
            binding.vbStageOutletSub.text = if (warnCount > 0) {
                getString(R.string.vb_devices_outlet_warn, warnCount)
            } else {
                getString(R.string.vb_lamp_unconfigured)
            }
            binding.vbStageOutletSub.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
        } else {
            binding.vbStageOutletCircle.setBackgroundResource(R.drawable.vb_bg_pill_cloud_tint)
            binding.vbStageOutletIcon.setColorFilter(ContextCompat.getColor(ctx, R.color.vb_cloud))
            binding.vbStageOutletSub.text = if (outletCount > 0) {
                getString(R.string.vb_devices_outlet_ok)
            } else {
                getString(R.string.vb_devices_outlet_none)
            }
            binding.vbStageOutletSub.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
        }
    }

    private fun openDataOutlet(section: String) {
        startActivity(VitaBridgeDataOutletsActivity.createIntent(requireContext(), section))
    }

    private fun triggerSyncNow(ctx: Context) {
        VitaBridgeScheduler.triggerOneTimeSync(ctx, delaySeconds = 0)
        GB.toast(ctx, getString(R.string.vb_outlet_sync_requested), Toast.LENGTH_SHORT, GB.INFO)
    }

    private fun renderOutletsCard() {
        val binding = _binding ?: return
        val ctx = context ?: return
        val prefs = VitaBridgePrefs(ctx)
        val store = VitaBridgeHealthStore(ctx)
        val cloudSession = readCloudSession(ctx)
        val cloudHealth = store.getSinkHealth(VitaBridgePrefs.SINK_CLOUD)
        val cloudLamp = VitaBridgeStatusLampRules.resolveSingleOutlet(
            enabled = prefs.cloudEnabled,
            targetConfigured = cloudSession != null,
            needsAttention = cloudHealth.needsAttention,
        )
        val cloudWarn = cloudLamp.state == LampState.WARN
        binding.vbOutletCloudLamp.bind(cloudLamp)
        binding.vbOutletCloudStatus.text = when {
            cloudSession == null -> getString(R.string.vb_outlet_cloud_card_sub_off)
            prefs.cloudEnabled -> getString(R.string.vb_outlet_cloud_card_sub_ready, cloudSession.displayLabel)
            else -> getString(R.string.vb_outlet_cloud_card_sub_paused, cloudSession.displayLabel)
        }
        val hcTotal = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size
        if (!hcPermissionLoaded) {
            binding.vbOutletHcLamp.bindChecking()
            binding.vbOutletHcStatus.text = getString(R.string.vb_ux_outlet_hc_sub_checking)
        } else {
            val hcLamp = VitaBridgeStatusLampRules.resolveHealthConnect(grantedHcTypes, hcTotal)
            binding.vbOutletHcLamp.bind(hcLamp)
            binding.vbOutletHcStatus.text = when {
                grantedHcTypes < 0 -> getString(R.string.vb_ux_outlet_hc_sub_unavailable)
                grantedHcTypes > 0 -> getString(R.string.vb_ux_outlet_hc_sub_granted, grantedHcTypes, hcTotal)
                else -> getString(R.string.vb_ux_outlet_hc_sub_ungranted)
            }
        }
        val wh = store.getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK)
        val saf = store.getSinkHealth(VitaBridgePrefs.SINK_SAF)

        val whActive = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()
        val whLamp = VitaBridgeStatusLampRules.resolveSingleOutlet(
            enabled = prefs.webhookEnabled,
            targetConfigured = prefs.webhookUrl.isNotBlank(),
            needsAttention = wh.needsAttention,
        )
        val whWarn = whLamp.state == LampState.WARN
        val whUnconfigured = whLamp.label == LampLabel.UNCONFIGURED

        val safActive = prefs.safEnabled && prefs.safTreeUri.isNotBlank()
        val safLamp = VitaBridgeStatusLampRules.resolveSingleOutlet(
            enabled = prefs.safEnabled,
            targetConfigured = prefs.safTreeUri.isNotBlank(),
            needsAttention = saf.needsAttention,
        )
        val safWarn = safLamp.state == LampState.WARN

        // Card amber border when any outlet needs attention; warm bottom wash when Webhook warns
        if (cloudWarn || whWarn || safWarn) {
            binding.vbOutletsCard.strokeWidth = VitaBridgeUiMode.dp(ctx, 1)
            binding.vbOutletsCard.strokeColor = ContextCompat.getColor(ctx, R.color.vb_amber_border)
        } else {
            val contrasting = VitaBridgeUiMode.isContrastingSurfaces(ctx)
            binding.vbOutletsCard.strokeWidth = if (contrasting) VitaBridgeUiMode.dp(ctx, 1) else 0
            binding.vbOutletsCard.strokeColor =
                if (contrasting) ContextCompat.getColor(ctx, R.color.vb_hair) else Color.TRANSPARENT
        }
        if (whWarn) {
            binding.vbOutletWebhookSection.setBackgroundResource(R.drawable.vb_bg_amber_bottom_wash)
            binding.vbOutletDivider.setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_amber_hair))
        } else {
            binding.vbOutletWebhookSection.background = null
            binding.vbOutletDivider.setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
        }

        // Webhook status + fix actions. The unified lamp carries state colour; in the
        // warning state "立即重试" is the single primary emphasis and the deeper fixes
        // (更新配置 / 查看日志) demote to outlined / text buttons.
        when {
            !whActive -> {
                binding.vbOutletWebhookLamp.bind(whLamp)
                // Enabled but the target is missing: surface the fix instead of going silent.
                binding.vbOutletWebhookStatus.isVisible = whUnconfigured
                binding.vbOutletWebhookStatus.text = getString(R.string.vb_lamp_unconfigured)
                binding.vbOutletWebhookStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
                binding.vbOutletWebhookMeta.isVisible = false
                binding.vbOutletWebhookPrimaryBtn.isVisible = false
                binding.vbOutletWebhookRetryBtn.isVisible = whUnconfigured
                (binding.vbOutletWebhookRetryBtn.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                    lp.marginStart = 0
                    binding.vbOutletWebhookRetryBtn.layoutParams = lp
                }
                binding.vbOutletWebhookRetryBtn.setText(R.string.vb_outlet_update_config)
                binding.vbOutletWebhookRetryBtn.setOnClickListener {
                    openDataOutlet(VitaBridgeDataOutletsActivity.SECTION_WEBHOOK)
                }
            }
            whWarn -> {
                binding.vbOutletWebhookLamp.bind(whLamp)
                val errPrefix = wh.httpCode?.let { "HTTP $it · " }.orEmpty()
                val errHint = when (wh.errorKind) {
                    SinkErrorKind.AUTH -> getString(R.string.vb_outlet_warn_auth)
                    SinkErrorKind.HC_PERMISSION -> getString(R.string.vb_outlet_warn_hc)
                    SinkErrorKind.NETWORK -> getString(R.string.vb_outlet_warn_network)
                    SinkErrorKind.SERVER -> getString(R.string.vb_outlet_warn_server)
                    else -> wh.lastMessage.ifBlank { getString(R.string.vb_outlet_warn_generic) }
                }
                binding.vbOutletWebhookStatus.isVisible = true
                binding.vbOutletWebhookStatus.text = "$errPrefix$errHint"
                binding.vbOutletWebhookStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))

                val lastOk = if (wh.lastSuccessMs > 0L) {
                    TIME_FMT.format(Instant.ofEpochMilli(wh.lastSuccessMs).atZone(ZoneId.systemDefault()))
                } else {
                    "--"
                }
                binding.vbOutletWebhookMeta.isVisible = true
                binding.vbOutletWebhookMeta.text = getString(R.string.vb_outlet_webhook_meta, lastOk, wh.pendingCount, wh.consecutiveFailures)

                // Primary: one-tap retry, the single emphasised pill.
                binding.vbOutletWebhookPrimaryBtn.isVisible = true
                binding.vbOutletWebhookPrimaryIcon.setImageResource(R.drawable.ic_vb_sync)
                binding.vbOutletWebhookPrimaryText.setText(R.string.vb_outlet_retry_now)
                binding.vbOutletWebhookPrimaryBtn.setOnClickListener { triggerSyncNow(ctx) }

                // Secondary: the deeper fix (token / HC permission), outlined and quiet.
                binding.vbOutletWebhookRetryBtn.isVisible = true
                (binding.vbOutletWebhookRetryBtn.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                    lp.marginStart = VitaBridgeUiMode.dp(ctx, 8)
                    binding.vbOutletWebhookRetryBtn.layoutParams = lp
                }
                val repairLabel = when (wh.errorKind) {
                    SinkErrorKind.HC_PERMISSION -> R.string.vb_outlet_reauth_hc
                    SinkErrorKind.AUTH, SinkErrorKind.CONFIG -> R.string.vb_outlet_update_token
                    else -> R.string.vb_outlet_update_config
                }
                binding.vbOutletWebhookRetryBtn.setText(repairLabel)
                binding.vbOutletWebhookRetryBtn.setOnClickListener {
                    if (wh.errorKind == SinkErrorKind.HC_PERMISSION) {
                        startActivity(Intent(ctx, VitaBridgeHealthConnectActivity::class.java))
                    } else {
                        openDataOutlet(VitaBridgeDataOutletsActivity.SECTION_WEBHOOK)
                    }
                }
            }
            else -> {
                binding.vbOutletWebhookLamp.bind(whLamp)
                val okText = if (wh.lastSuccessMs > 0L) {
                    val t = TIME_FMT.format(Instant.ofEpochMilli(wh.lastSuccessMs).atZone(ZoneId.systemDefault()))
                    getString(R.string.vb_outlet_webhook_sent, t, wh.lastRecordCount)
                } else {
                    val interval = getString(R.string.vb_outlet_every_minutes, prefs.webhookIntervalMinutes)
                    getString(R.string.vb_outlet_webhook_ready, interval)
                }
                binding.vbOutletWebhookStatus.isVisible = true
                binding.vbOutletWebhookStatus.text = okText
                binding.vbOutletWebhookStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                binding.vbOutletWebhookMeta.isVisible = false
                binding.vbOutletWebhookPrimaryBtn.isVisible = false
                binding.vbOutletWebhookRetryBtn.isVisible = true
                (binding.vbOutletWebhookRetryBtn.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                    lp.marginStart = 0
                    binding.vbOutletWebhookRetryBtn.layoutParams = lp
                }
                binding.vbOutletWebhookRetryBtn.text = getString(R.string.vb_outlet_push_now)
                binding.vbOutletWebhookRetryBtn.setOnClickListener { triggerSyncNow(ctx) }
            }
        }
        binding.vbOutletWebhookActions.isVisible =
            binding.vbOutletWebhookPrimaryBtn.isVisible || binding.vbOutletWebhookRetryBtn.isVisible

        // JSONL row
        binding.vbOutletJsonlLamp.bind(safLamp)
        binding.vbOutletJsonlDetails.isVisible = safLamp.label != LampLabel.OFF
        val targetLabel = VitaBridgeSafExporter.formatShortTarget(ctx, prefs.safTreeUri)

        when {
            !safActive -> {
                if (safLamp.label == LampLabel.UNCONFIGURED) {
                    binding.vbOutletJsonlStatus.text = getString(R.string.vb_lamp_unconfigured)
                    binding.vbOutletJsonlStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
                    binding.vbOutletJsonlNext.text = getString(R.string.vb_outlet_pick_file)
                    binding.vbOutletJsonlNext.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                }
            }
            safWarn -> {
                binding.vbOutletJsonlStatus.text = saf.lastMessage.ifBlank { getString(R.string.vb_outlet_warn_file) }
                binding.vbOutletJsonlStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
                binding.vbOutletJsonlNext.text = getString(R.string.vb_outlet_pick_file)
                binding.vbOutletJsonlNext.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            }
            else -> {
                binding.vbOutletJsonlStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                binding.vbOutletJsonlNext.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                val isTreeTarget = android.provider.DocumentsContract.isTreeUri(Uri.parse(prefs.safTreeUri))
                val retentionLabel = getString(
                    if (isTreeTarget) R.string.vb_outlet_daily_files else R.string.vb_outlet_single_file,
                )
                if (saf.lastSuccessMs > 0L) {
                    val t = TIME_FMT.format(Instant.ofEpochMilli(saf.lastSuccessMs).atZone(ZoneId.systemDefault()))
                    binding.vbOutletJsonlStatus.text = getString(R.string.vb_outlet_jsonl_saved, t, saf.lastRecordCount, targetLabel, retentionLabel)
                    val nextMs = saf.lastSuccessMs + prefs.safIntervalMinutes * 60_000L
                    val nextStr = TIME_FMT.format(Instant.ofEpochMilli(nextMs).atZone(ZoneId.systemDefault()))
                    binding.vbOutletJsonlNext.text = getString(R.string.vb_outlet_next_run, nextStr)
                } else {
                    binding.vbOutletJsonlStatus.text = getString(R.string.vb_outlet_jsonl_target, targetLabel, retentionLabel)
                    binding.vbOutletJsonlNext.text = getString(R.string.vb_outlet_every_minutes, prefs.safIntervalMinutes)
                }
            }
        }
    }

    /**
     * Drives the in-place "监听中 mm:ss" countdown for a temporarily-awake scale. Ticks every
     * second, restoring the idle pill once the real power-manager deadline passes.
     */
    private fun startWakeCountdown(address: String, lamp: VitaBridgeStatusLampView) {
        if (address.isBlank()) return
        wakeCountdownJobs[address]?.cancel()
        wakeCountdownJobs[address] = launchWakeCountdown(address, onTick = {
            lamp.setLamp(VitaBridgeStatusLampView.Kind.ACTIVE, it, bold = true)
        }) {
            wakeCountdownJobs.remove(address)
            renderMyDevicesCard()
            refreshDeviceSheet?.invoke()
        }
    }

    private fun launchWakeCountdown(address: String, onTick: (String) -> Unit, onEnd: () -> Unit): Job =
        viewLifecycleOwner.lifecycleScope.launch {
            while (true) {
                delay(1000L)
                val remaining = VitaBridgeScalePowerManager.temporaryWakeRemainingMs(address)
                if (remaining <= 0L) {
                    onEnd()
                    break
                }
                onTick(formatWakeCountdown(remaining))
            }
        }

    private fun formatWakeCountdown(remainingMs: Long): String {
        val seconds = (remainingMs + 999L) / 1000L
        val clock = String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
        return getString(R.string.vb_scale_listening_count, clock)
    }

    private fun cancelWakeCountdowns() {
        wakeCountdownJobs.values.forEach { it.cancel() }
        wakeCountdownJobs.clear()
    }

    private fun startYieldCountdown(ctx: Context, address: String, lamp: VitaBridgeStatusLampView) {
        if (address.isBlank()) return
        yieldCountdownJobs[address]?.cancel()
        yieldCountdownJobs[address] = launchYieldCountdown(
            ctx = ctx,
            address = address,
            onTick = { remainingMs ->
                val clock = VitaBridgeBluetoothYieldManager.formatCountdown(remainingMs)
                lamp.setLamp(
                    VitaBridgeStatusLampView.Kind.WARN,
                    ctx.getString(R.string.vb_devices_yielded_countdown, clock),
                )
            },
            onEnd = {
                yieldCountdownJobs.remove(address)
                renderMyDevicesCard()
                refreshDeviceSheet?.invoke()
            },
        )
    }

    private fun launchYieldCountdown(
        ctx: Context,
        address: String,
        onTick: (Long) -> Unit,
        onEnd: () -> Unit,
    ): Job = viewLifecycleOwner.lifecycleScope.launch {
        val appCtx = ctx.applicationContext ?: ctx
        while (true) {
            delay(1000L)
            val remaining = VitaBridgeBluetoothYieldManager.remainingMs(appCtx, address)
            if (remaining <= 0L) {
                VitaBridgeBluetoothYieldManager.processExpiredYields(appCtx)
                onEnd()
                break
            }
            if (remaining == Long.MAX_VALUE) break
            onTick(remaining)
        }
    }

    private fun formatYieldLampText(
        ctx: Context,
        state: VitaBridgeBluetoothYieldManager.YieldState?,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        if (state == null || state.isIndefinite) {
            return ctx.getString(R.string.vb_devices_yielded_short)
        }
        val rem = VitaBridgeBluetoothYieldManager.remainingMsForState(state, nowMs)
        return ctx.getString(
            R.string.vb_devices_yielded_countdown,
            VitaBridgeBluetoothYieldManager.formatCountdown(rem),
        )
    }

    private fun cancelYieldCountdowns() {
        yieldCountdownJobs.values.forEach { it.cancel() }
        yieldCountdownJobs.clear()
    }

    private fun renderMyDevicesCard() {
        if (tileDraggingAddress != null) {
            pendingMyDevicesRefresh = true
            return
        }
        val binding = _binding ?: return
        val ctx = context ?: return
        val container = binding.vbDevicesCardContainer
        container.removeAllViews()
        // Any wake/yield pill from the previous render is detached; stop its ticker before rebuilding.
        cancelWakeCountdowns()
        cancelYieldCountdowns()

        val prefs = VitaBridgePrefs(ctx)
        val devices = GBApplication.app().deviceManager.devices
        val (archivedDevices, activeDevices) = devices.partition {
            VitaBridgeDeviceArchiveManager.isArchived(ctx, it.address)
        }
        val (dormantScales, alwaysOn) = activeDevices.partition(VitaBridgeScalePowerManager::isScaleDevice)

        val orderedAll = alwaysOn + dormantScales
        val visibleDevices = orderedAll.filterNot { prefs.isDeviceHidden(it.address) }
        val hiddenDevices = orderedAll.filter { prefs.isDeviceHidden(it.address) }

        val mixSummary = when {
            alwaysOn.isNotEmpty() && dormantScales.isNotEmpty() -> getString(
                R.string.vb_r2_dev_devices_mix_both,
                resources.getQuantityString(R.plurals.vb_r2_dev_wearable_count, alwaysOn.size, alwaysOn.size),
                resources.getQuantityString(R.plurals.vb_r2_dev_scale_count, dormantScales.size, dormantScales.size),
            )
            alwaysOn.isNotEmpty() ->
                resources.getQuantityString(R.plurals.vb_r2_dev_wearable_count, alwaysOn.size, alwaysOn.size)
            dormantScales.isNotEmpty() ->
                resources.getQuantityString(R.plurals.vb_r2_dev_scale_count, dormantScales.size, dormantScales.size)
            else -> ""
        }
        val summaryText = when {
            orderedAll.isEmpty() -> ""
            visibleDevices.isEmpty() -> requireContext().getString(R.string.vb_ui_s_9350212a)
            hiddenDevices.isEmpty() -> mixSummary
            else -> getString(R.string.vb_r2_dev_devices_summary_with_hidden, mixSummary, hiddenDevices.size)
        }
        binding.vbDevicesSectionSummary.text = summaryText

        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }

        if (orderedAll.isEmpty()) {
            val (emptyCard, emptyBody) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.SURFACE)
            emptyCard.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
            }
            emptyBody.addView(buildEmptyState(ctx))
            container.addView(emptyCard)
            if (BuildConfig.DEBUG && VitaBridgeUiMode.isEnabled()) {
                (invokeDebugSandboxHook("buildEmptyStateCard", Context::class.java, ctx) as? View)
                    ?.let(container::addView)
            }
            if (archivedDevices.isNotEmpty()) {
                container.addView(buildArchivedDevicesCard(ctx, archivedDevices, topMarginDp = 16))
            }
            return
        }

        val store = VitaBridgeHealthStore(ctx)
        visibleDevices.forEachIndexed { idx, dev ->
            val isScale = dev in dormantScales
            val topMarginDp = if (idx == 0) 0 else 20
            container.addView(buildDeviceStitchedModule(ctx, dev, isScale, store, prefs, topMarginDp))
        }

        if (hiddenDevices.isNotEmpty()) {
            val (hiddenCard, hiddenRows) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.SURFACE)
            hiddenCard.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                topMargin = dp(if (visibleDevices.isEmpty()) 0 else 16)
            }

            // Collapsible hidden-devices footer row
            val footer = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                minimumHeight = dp(48)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                VitaBridgeUiMode.applyRippleForeground(this)
                setOnClickListener {
                    hiddenSectionExpanded = !hiddenSectionExpanded
                    renderMyDevicesCard()
                }
            }
            footer.addView(
                TextView(ctx).apply {
                    text = resources.getQuantityString(
                        R.plurals.vb_r2_dev_hidden_devices_count,
                        hiddenDevices.size,
                        hiddenDevices.size,
                    )
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            footer.addView(
                TextView(ctx).apply {
                    text = if (hiddenSectionExpanded) requireContext().getString(R.string.vb_ui_s_5d581564) else requireContext().getString(R.string.vb_ui_s_b0e24833)
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                }
            )
            hiddenRows.addView(footer)

            if (hiddenSectionExpanded) {
                hiddenDevices.forEach { dev ->
                    hiddenRows.addView(buildHiddenDeviceRow(ctx, dev, prefs))
                }
            }
            container.addView(hiddenCard)
        }

        if (archivedDevices.isNotEmpty()) {
            val topMargin = if (visibleDevices.isEmpty() && hiddenDevices.isEmpty()) 0 else 16
            container.addView(buildArchivedDevicesCard(ctx, archivedDevices, topMarginDp = topMargin))
        }
    }

    private fun buildArchivedDevicesCard(
        ctx: Context,
        archivedDevices: List<GBDevice>,
        topMarginDp: Int,
    ): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val (card, rows) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.SURFACE)
        card.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
            topMargin = dp(topMarginDp)
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = dp(48)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            VitaBridgeUiMode.applyRippleForeground(this)
            setOnClickListener {
                archivedSectionExpanded = !archivedSectionExpanded
                renderMyDevicesCard()
            }
        }
        header.addView(
            TextView(ctx).apply {
                text = getString(R.string.vb_devices_archived_header, archivedDevices.size)
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        header.addView(
            TextView(ctx).apply {
                text = if (archivedSectionExpanded) getString(R.string.vb_ui_s_5d581564) else getString(R.string.vb_ui_s_b0e24833)
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            }
        )
        rows.addView(header)

        if (archivedSectionExpanded) {
            archivedDevices.forEach { dev ->
                rows.addView(buildArchivedDeviceRow(ctx, dev))
            }
        }
        return card
    }

    private fun buildArchivedDeviceRow(ctx: Context, dev: GBDevice): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }
        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(
            TextView(ctx).apply {
                text = dev.aliasOrName
                textSize = 13.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        textCol.addView(
            TextView(ctx).apply {
                text = getString(R.string.vb_devices_archived_row_subtitle)
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
            }
        )
        row.addView(textCol)
        row.addView(
            VitaBridgeButtons.rowCapsule(
                ctx,
                getString(R.string.vb_devices_archived_repair_action),
                tone = VitaBridgeButtons.Tone.TONAL,
                onClick = { startActivity(Intent(ctx, DiscoveryActivityV2::class.java)) },
            ).apply {
                (layoutParams as? LinearLayout.LayoutParams)?.marginStart = dp(8)
            }
        )
        row.addView(
            VitaBridgeButtons.rowCapsule(
                ctx,
                getString(R.string.vb_devices_archived_delete_action),
                tone = VitaBridgeButtons.Tone.DANGER_TONAL,
                onClick = { confirmPermanentDeleteDevice(ctx, dev) },
            ).apply {
                (layoutParams as? LinearLayout.LayoutParams)?.marginStart = dp(6)
            }
        )
        return row
    }

    private fun buildDeviceStitchedModule(
        ctx: Context,
        device: GBDevice,
        isScale: Boolean,
        store: VitaBridgeHealthStore,
        prefs: VitaBridgePrefs,
        topMarginDp: Int,
    ): View {
        val address = device.address.orEmpty()
        val kind = runCatching { device.deviceCoordinator.getDeviceKind(device) }.getOrNull()
        val category = VitaBridgeDeviceSurfaceTheme.categoryFor(kind, isScale)
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(ctx, category)
        val module = VitaBridgeStitchedModuleViews.buildModuleContainer(ctx, topMarginDp)

        val batterySummary = VitaBridgeDeviceBatteryMapper.summarize(device)
        val quickControls = if (!isScale) {
            VitaBridgeDeviceQuickControlMapper.map(ctx, device) {
                renderMyDevicesCard()
                refreshDeviceSheet?.invoke()
            }
        } else {
            emptyList()
        }
        val showMultiBattery = batterySummary.isMultiBattery
        val hasInlineSections = quickControls.isNotEmpty() || showMultiBattery

        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(device)
        val savedKeys = tileStore.loadSelection(address)
        val resolvedIds = snapshot.resolveSelection(savedKeys, category, hasInlineSections).map { it.definition.id }
        val displayedIds = if (address.isNotBlank() && !prefs.isDeviceHidden(address)) {
            tileEditState.displayIds(address, resolvedIds)
        } else {
            emptyList()
        }
        val editing = editingTileAddress == address
        val hasTiles = editing || displayedIds.isNotEmpty()
        val hasContentBelowHeader = hasInlineSections || hasTiles

        val headerModel = if (isScale) {
            buildScaleHeaderModel(ctx, device, store)
        } else {
            buildAlwaysOnHeaderModel(ctx, device, kind, batterySummary)
        }
        module.addView(
            VitaBridgeStitchedModuleViews.buildStitchedHeader(
                context = ctx,
                model = headerModel,
                colors = colors,
                corners = VitaBridgeStitchedGeometry.headerCorners(hasContentBelowHeader),
            ),
        )

        quickControls.forEachIndexed { idx, qc ->
            val isLast = !showMultiBattery && !hasTiles && idx == quickControls.lastIndex
            module.addView(
                VitaBridgeStitchedModuleViews.buildStitchedQuickControl(
                    context = ctx,
                    model = qc,
                    colors = colors,
                    corners = VitaBridgeStitchedGeometry.fullWidthBlockCorners(isLast),
                ),
            )
        }

        if (showMultiBattery) {
            val isLast = !hasTiles
            val segments = batterySummary.segments.map { seg ->
                BatterySegmentUiModel(
                    label = VitaBridgeDeviceBatteryMapper.shortSegmentLabel(ctx, seg.labelRes),
                    percent = seg.percent,
                )
            }
            module.addView(
                VitaBridgeStitchedModuleViews.buildStitchedMultiBattery(
                    context = ctx,
                    model = StitchedMultiBatteryUiModel(
                        title = getString(R.string.vb_devices_battery_multi_title),
                        segments = segments,
                        onClick = {
                            startActivity(
                                Intent(ctx, BatteryInfoActivity::class.java)
                                    .putExtra(GBDevice.EXTRA_DEVICE, device)
                                    .putExtra(GBDevice.BATTERY_INDEX, batterySummary.segments.first().index),
                            )
                        },
                    ),
                    colors = colors,
                    corners = VitaBridgeStitchedGeometry.fullWidthBlockCorners(isLast),
                ),
            )
        }

        if (hasTiles) {
            val alarmStats = alarmStatsByAddress[address]
            val dynamicData = DeviceTileDynamicData(
                totalAlarms = alarmStats?.first,
                enabledAlarms = alarmStats?.second,
                batterySummary = batterySummary,
            )
            val uiTiles = displayedIds.mapNotNull { id ->
                snapshot.status(id)?.let { status ->
                    VitaBridgeDeviceTileCatalog.toUiModel(ctx, device, status, dynamicData)
                }
            }
            val grid = VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
                context = ctx,
                tiles = uiTiles,
                editing = editing,
                maxSlots = VitaBridgeDeviceTileCatalog.MAX_TILES,
                isLastSection = true,
                colors = colors,
                callbacks = StitchedTileGridCallbacks(
                    onClick = { key -> VitaBridgeDeviceTileCatalog.execute(ctx, address, key) },
                    onRemove = { key ->
                        val id = DeviceTileId.fromKey(key) ?: return@StitchedTileGridCallbacks
                        if (editingTileAddress == address && tileEditState.remove(address, id)) {
                            val label = snapshot.status(id)?.definition?.titleRes?.let { ctx.getString(it) } ?: key
                            GB.toast(ctx, ctx.getString(R.string.vb_devices_tiles_removed, label), Toast.LENGTH_SHORT, GB.INFO)
                            renderMyDevicesCard()
                            updateTileEditBar()
                            refreshDeviceSheet?.invoke()
                        }
                    },
                    onAdd = {
                        if (editingTileAddress == address) {
                            openTilePicker(ctx, device, snapshot)
                        }
                    },
                    onMove = { from, to ->
                        editingTileAddress == address && tileEditState.move(address, from, to)
                    },
                    onLongPressEdit = {
                        startTileEditing(address, snapshot, category, hasInlineSections)
                    },
                    onDragStateChanged = { dragging ->
                        if (dragging) {
                            if (editingTileAddress == address) tileDraggingAddress = address
                        } else if (tileDraggingAddress == address) {
                            tileDraggingAddress = null
                            if (pendingMyDevicesRefresh) {
                                pendingMyDevicesRefresh = false
                                _binding?.vbDevicesScroll?.post {
                                    if (_binding != null) renderMyDevicesCard()
                                }
                            }
                        }
                    },
                ),
            )
            if (grid != null) {
                grid.tag = TILE_GRID_TAG_PREFIX + address
                module.addView(grid)
            }
        }
        return module
    }

    private fun buildAlwaysOnHeaderModel(
        ctx: Context,
        device: GBDevice,
        kind: DeviceCoordinator.DeviceKind?,
        batterySummary: nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceBatterySummary,
    ): StitchedHeaderUiModel {
        val address = device.address.orEmpty()
        val yieldState = VitaBridgeBluetoothYieldManager.getActiveState(ctx, address)
        val isYielded = yieldState != null
        val authKeyState = wearableAuthKeyState(ctx, device)
        val (lampKind, status) = wearableStatus(device, ctx)
        val lampText = when {
            isYielded -> formatYieldLampText(ctx, yieldState)
            authKeyState == WearableAuthKeyState.NEEDS_KEY -> getString(R.string.vb_devices_authkey_missing_lamp)
            else -> status
        }
        val effectiveLampKind = if (!isYielded && authKeyState == WearableAuthKeyState.NEEDS_KEY) {
            VitaBridgeStatusLampView.Kind.WARN
        } else {
            lampKind
        }
        val iconRes = VitaBridgeDeviceSurfaceTheme.iconResFor(kind, isScale = false)

        val lastSync = VitaBridgePrefs(ctx).lastDeviceSyncMs(address)
        val caption = if (lastSync > 0L) {
            val now = Instant.now()
            val sync = Instant.ofEpochMilli(lastSync)
            val zone = ZoneId.systemDefault()
            when {
                lastSync <= now.toEpochMilli() && now.toEpochMilli() - lastSync < 60_000L ->
                    getString(R.string.vb_devices_synced_now)
                sync.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate() ->
                    getString(R.string.vb_devices_synced_today, TIME_FMT.format(sync.atZone(zone)))
                else -> getString(R.string.vb_devices_synced_date, formatDeviceTimestamp(ctx, lastSync))
            }
        } else {
            null
        }

        val primaryPct = batterySummary.primaryPercent
        val rightAccessory = when {
            isYielded -> HeaderRightAccessory.ActionPill(
                label = getString(R.string.vb_devices_yield_resume_short),
                iconRes = R.drawable.ic_vb_link,
                tone = VitaBridgeButtons.Tone.PRIMARY,
                onClick = { resumeYieldedDevice(ctx, device) },
            )
            authKeyState == WearableAuthKeyState.NEEDS_KEY -> HeaderRightAccessory.ActionPill(
                label = getString(R.string.vb_devices_scale_bindkey_action),
                iconRes = R.drawable.ic_vpn_key,
                tone = VitaBridgeButtons.Tone.DANGER_TONAL,
                onClick = { openDeviceAuthKeySetup(device) },
            )
            device.isInitialized && primaryPct != null -> HeaderRightAccessory.BatteryIndicator(
                percent = primaryPct,
                onClick = {
                    startActivity(
                        Intent(ctx, BatteryInfoActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, device)
                            .putExtra(GBDevice.BATTERY_INDEX, 0),
                    )
                },
            )
            device.isInitialized -> HeaderRightAccessory.ChevronOnly
            else -> HeaderRightAccessory.ActionPill(
                label = getString(if (isConnecting(device)) R.string.vb_devices_connecting else R.string.vb_devices_action_connect),
                iconRes = R.drawable.ic_vb_link,
                tone = if (isConnecting(device)) VitaBridgeButtons.Tone.TONAL else VitaBridgeButtons.Tone.PRIMARY,
                enabled = !isConnecting(device),
                onClick = {
                    val current = GBApplication.app().deviceManager.getDeviceByAddress(address) ?: return@ActionPill
                    if (debugActionHandler?.invoke(ctx, current, "connect") == true) {
                        renderAll()
                        return@ActionPill
                    }
                    if (!isConnecting(current)) {
                        VitaBridgeBluetoothYieldManager.clearYield(ctx, current.address)
                        maybeShowExperimentalConnectTip(ctx, current)
                        GBApplication.deviceService(current).connect()
                    }
                },
            )
        }

        return StitchedHeaderUiModel(
            title = device.aliasOrName,
            iconRes = iconRes,
            showSpinner = !isYielded && (device.isBusy || isConnecting(device)),
            lampKind = effectiveLampKind,
            lampText = lampText,
            caption = caption,
            rightAccessory = rightAccessory,
            onClick = { showDeviceControlSheet(device) },
            onBindLamp = if (isYielded && !yieldState.isIndefinite) {
                { lamp -> startYieldCountdown(ctx, address, lamp) }
            } else {
                null
            },
        )
    }

    private fun buildScaleHeaderModel(
        ctx: Context,
        device: GBDevice,
        store: VitaBridgeHealthStore,
    ): StitchedHeaderUiModel {
        val address = device.address.orEmpty()
        val policy = VitaBridgeScalePowerManager.loadPolicy(ctx, address)
        val now = System.currentTimeMillis()
        val yieldState = VitaBridgeBluetoothYieldManager.getActiveState(ctx, address, now)
        val isYielded = yieldState != null
        val remaining = VitaBridgeScalePowerManager.temporaryWakeRemainingMs(address, now)
        val needsWake = VitaBridgeScalePowerManager.needsManualWakeAction(
            policy, now, LocalTime.now(), now + remaining,
        )
        val (lampKind, status) = scaleStatus(device, needsWake, remaining > 0L, ctx)
        val bindkeyStatus = if (isMiHomeBindkeyScale(device)) {
            VitaBridgeScaleBindkeyState.current(ctx, address)
        } else {
            null
        }
        val lampText = when {
            isYielded -> formatYieldLampText(ctx, yieldState, now)
            bindkeyStatus == VitaBridgeScaleBindkeyStatus.MISSING -> getString(R.string.vb_devices_scale_bindkey_missing)
            bindkeyStatus == VitaBridgeScaleBindkeyStatus.INVALID -> getString(R.string.vb_devices_scale_bindkey_invalid)
            bindkeyStatus == VitaBridgeScaleBindkeyStatus.UNVERIFIED -> getString(R.string.vb_devices_scale_bindkey_unverified)
            else -> status
        }
        val effectiveLampKind = when {
            !isYielded && (bindkeyStatus == VitaBridgeScaleBindkeyStatus.MISSING ||
                bindkeyStatus == VitaBridgeScaleBindkeyStatus.INVALID) -> VitaBridgeStatusLampView.Kind.WARN
            else -> lampKind
        }
        val needsBindkeyOnCard = bindkeyStatus != null && bindkeyStatus != VitaBridgeScaleBindkeyStatus.VALID

        val caption = store.getScaleWeighIn(address)?.let { last ->
            if (last.timestampMs > 0L) {
                val time = formatDeviceTimestamp(ctx, last.timestampMs)
                if (last.weightKg > 0f) {
                    "${String.format(Locale.getDefault(), "%.1f kg", last.weightKg)} · $time"
                } else {
                    time
                }
            } else {
                null
            }
        }

        val rightAccessory = when {
            needsBindkeyOnCard -> HeaderRightAccessory.ActionPill(
                label = getString(R.string.vb_devices_scale_bindkey_action),
                iconRes = R.drawable.ic_vpn_key,
                tone = if (bindkeyStatus == VitaBridgeScaleBindkeyStatus.UNVERIFIED) {
                    VitaBridgeButtons.Tone.SECONDARY
                } else {
                    VitaBridgeButtons.Tone.DANGER_TONAL
                },
                onClick = { openAuthKeyFetch(device) },
            )
            isYielded -> HeaderRightAccessory.ActionPill(
                label = getString(R.string.vb_devices_yield_resume_short),
                iconRes = R.drawable.ic_vb_link,
                tone = VitaBridgeButtons.Tone.PRIMARY,
                onClick = { resumeYieldedDevice(ctx, device) },
            )
            needsWake && remaining > 0L -> HeaderRightAccessory.CountdownPill(
                initialText = formatWakeCountdown(remaining),
                onClick = { wakeScale(ctx, address) },
                onBindLamp = { countdown -> startWakeCountdown(address, countdown) },
            )
            needsWake -> HeaderRightAccessory.ActionPill(
                label = getString(R.string.vb_devices_wake_weigh),
                iconRes = R.drawable.ic_vb_bolt,
                tone = VitaBridgeButtons.Tone.TONAL,
                onClick = { wakeScale(ctx, address) },
            )
            else -> HeaderRightAccessory.ChevronOnly
        }

        return StitchedHeaderUiModel(
            title = device.aliasOrName,
            iconRes = VitaBridgeDeviceSurfaceTheme.iconResFor(null, isScale = true),
            showSpinner = !isYielded && isConnecting(device),
            lampKind = effectiveLampKind,
            lampText = lampText,
            caption = caption,
            rightAccessory = rightAccessory,
            onClick = { showDeviceControlSheet(device) },
            onBindLamp = if (isYielded && !yieldState.isIndefinite) {
                { lamp -> startYieldCountdown(ctx, address, lamp) }
            } else {
                null
            },
        )
    }

    private fun openTilePicker(ctx: Context, device: GBDevice, snapshot: DeviceTileSnapshot) {
        val address = device.address.orEmpty()
        val currentIds = tileEditState.draft(address)?.ids.orEmpty()
        if (currentIds.size >= VitaBridgeDeviceTileCatalog.MAX_TILES) {
            GB.toast(
                ctx,
                ctx.getString(R.string.vb_devices_tiles_max_reached, VitaBridgeDeviceTileCatalog.MAX_TILES),
                Toast.LENGTH_SHORT,
                GB.INFO,
            )
            return
        }
        dismissTilePicker()
        val dialog = VitaBridgeDeviceTilePickerSheet.show(ctx, snapshot, currentIds) { id ->
            val liveAddress = editingTileAddress
            val liveDevice = liveAddress?.takeIf { it == address }?.let {
                runCatching { GBApplication.app().deviceManager.getDeviceByAddress(it) }.getOrNull()
            }
            val liveStatus = liveDevice?.let { VitaBridgeDeviceTileCatalog.snapshot(it).status(id) }
            if (liveAddress == address &&
                tileEditState.draft(address) != null &&
                liveStatus != null &&
                liveStatus.availability == DeviceTileAvailability.AVAILABLE
            ) {
                if (tileEditState.add(address, id)) {
                    val title = ctx.getString(liveStatus.definition.titleRes)
                    GB.toast(ctx, ctx.getString(R.string.vb_devices_tiles_added, title), Toast.LENGTH_SHORT, GB.INFO)
                    renderMyDevicesCard()
                    updateTileEditBar()
                    refreshDeviceSheet?.invoke()
                }
            } else {
                GB.toast(ctx, ctx.getString(R.string.vb_device_tile_unavailable), Toast.LENGTH_SHORT, GB.INFO)
            }
        }
        tilePickerDialog = dialog
        dialog.setOnDismissListener {
            if (tilePickerDialog === dialog) tilePickerDialog = null
        }
    }

    private fun startTileEditing(
        address: String,
        snapshot: DeviceTileSnapshot,
        category: DeviceSurfaceCategory,
        hasInlineSections: Boolean,
    ) {
        if (address.isBlank()) return
        val previous = editingTileAddress
        if (previous != null && previous != address) {
            if (tileEditState.draft(previous)?.dirty == true) {
                val ctx = context ?: return
                val previousName = runCatching {
                    GBApplication.app().deviceManager.getDeviceByAddress(previous)?.aliasOrName
                }.getOrNull() ?: previous
                VitaBridgeDialogs.showConfirm(
                    context = ctx,
                    title = ctx.getString(R.string.vb_devices_tiles_discard_title),
                    message = ctx.getString(R.string.vb_devices_tiles_discard_message, previousName),
                    positiveLabel = ctx.getString(R.string.vb_devices_tiles_discard_positive),
                    destructive = true,
                ) {
                    tileEditState.discard(previous)
                    editingTileAddress = null
                    beginTileEditing(address, snapshot, category, hasInlineSections)
                }
                return
            }
            tileEditState.discard(previous)
        }
        beginTileEditing(address, snapshot, category, hasInlineSections)
    }

    private fun beginTileEditing(
        address: String,
        snapshot: DeviceTileSnapshot,
        category: DeviceSurfaceCategory,
        hasInlineSections: Boolean,
    ) {
        dismissTilePicker()
        val currentIds = snapshot
            .resolveSelection(tileStore.loadSelection(address), category, hasInlineSections)
            .map { it.definition.id }
        tileEditState.start(address, currentIds)
        editingTileAddress = address
        updateTileEditBar()
        renderMyDevicesCard()
        updateTileEditBar()
    }

    private fun resetTileEditing() {
        val address = editingTileAddress ?: return
        val ctx = context ?: return
        val device = GBApplication.app().deviceManager.getDeviceByAddress(address) ?: return
        val isScale = VitaBridgeScalePowerManager.isScaleDevice(device)
        val kind = runCatching { device.deviceCoordinator.getDeviceKind(device) }.getOrNull()
        val category = VitaBridgeDeviceSurfaceTheme.categoryFor(kind, isScale)
        val hasInlineSections = !isScale && (
            VitaBridgeDeviceBatteryMapper.summarize(device).isMultiBattery ||
                runCatching { device.isInitialized && device.deviceCoordinator.getQuickControls(device).isNotEmpty() }.getOrDefault(false)
            )
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(device)
        tileEditState.reset(address, snapshot.defaultSelection(category, hasInlineSections))
        GB.toast(ctx, ctx.getString(R.string.vb_devices_tiles_reset_done), Toast.LENGTH_SHORT, GB.INFO)
        renderMyDevicesCard()
        updateTileEditBar()
        refreshDeviceSheet?.invoke()
    }

    private fun finishTileEditing() {
        val address = editingTileAddress ?: return
        val ctx = context ?: return
        dismissTilePicker()
        tileEditState.finish(address)
        editingTileAddress = null
        updateTileEditBar()
        GB.toast(ctx, ctx.getString(R.string.vb_devices_tiles_saved), Toast.LENGTH_SHORT, GB.INFO)
        renderMyDevicesCard()
        refreshDeviceSheet?.invoke()
    }

    private fun buildEmptyState(ctx: Context): View = VitaBridgeDevicesEmptyState.build(
        ctx = ctx,
        onAddDevice = { startActivity(Intent(ctx, DiscoveryActivityV2::class.java)) },
        onSupportedDevices = { startActivity(Intent(ctx, VitaBridgeSupportedDevicesActivity::class.java)) },
    )

    private fun buildHiddenDeviceRow(ctx: Context, dev: GBDevice, prefs: VitaBridgePrefs): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            alpha = 0.72f
            minimumHeight = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            isFocusable = true
            setOnClickListener { showDeviceControlSheet(dev) }
            VitaBridgeUiMode.applyRippleForeground(this)
        }
        row.addView(
            TextView(ctx).apply {
                text = dev.aliasOrName
                textSize = 13.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        row.addView(
            TextView(ctx).apply {
                text = wearableStatus(dev, ctx).second
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                setPadding(0, 0, dp(10), 0)
            }
        )
        row.addView(
            VitaBridgeButtons.rowCapsule(
                ctx,
                getString(R.string.vb_devices_show_device),
                tone = VitaBridgeButtons.Tone.TONAL,
                onClick = {
                    prefs.unhideDevice(dev.address)
                    GB.toast(
                        ctx,
                        getString(R.string.vb_r2_dev_device_shown_toast, dev.aliasOrName),
                        Toast.LENGTH_SHORT,
                        GB.INFO,
                    )
                    renderAll()
                },
            ).apply {
                (layoutParams as? LinearLayout.LayoutParams)?.marginStart = dp(8)
            }
        )
        return row
    }

    private enum class WearableAuthKeyState {
        NOT_REQUIRED,
        NEEDS_KEY,
        KEY_UNVERIFIED,
        RUNNING_OK,
    }

    private fun wearableAuthKeyState(ctx: Context, device: GBDevice): WearableAuthKeyState {
        val coordinator = runCatching { device.deviceCoordinator }.getOrNull() ?: return WearableAuthKeyState.NOT_REQUIRED
        if (!coordinator.requiresAuthKey()) return WearableAuthKeyState.NOT_REQUIRED
        val address = device.address.orEmpty()
        if (address.isBlank()) return WearableAuthKeyState.NEEDS_KEY
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(address)
        val storedKey = prefs.getString(DeviceSettingsPreferenceConst.PREF_AUTH_KEY, "").orEmpty().trim()
        val secondaryPref = coordinator.secondaryAuthKeyPref
        val secondaryOk = secondaryPref == null ||
            prefs.getString(secondaryPref, "").orEmpty().trim().isNotEmpty()
        val hasValidKey = storedKey.isNotEmpty() && coordinator.validateAuthKey(storedKey) && secondaryOk
        if (!hasValidKey) return WearableAuthKeyState.NEEDS_KEY
        val hasRunNormally = device.isInitialized || VitaBridgePrefs(ctx).lastDeviceSyncMs(address) > 0L
        return if (hasRunNormally) WearableAuthKeyState.RUNNING_OK else WearableAuthKeyState.KEY_UNVERIFIED
    }

    private fun openDeviceAuthKeySetup(device: GBDevice) {
        if (supportsCloudAuthKeyFetch(device)) {
            openAuthKeyFetch(device)
            return
        }
        val ctx = context ?: return
        val candidate = runCatching {
            val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
                ?: error("Bluetooth adapter unavailable")
            val btDevice = adapter.getRemoteDevice(device.address)
            GBDeviceCandidate(btDevice, (-55).toShort(), null, null).apply {
                setFallbackName(device.aliasOrName)
            }
        }.getOrNull()
        if (candidate != null) {
            startActivity(AuthKeyActivity.newIntent(ctx, candidate, device.type))
        } else {
            DeviceSettingsActivity.start(ctx, device)
        }
    }

    private fun buildAlwaysOnRow(ctx: Context, device: GBDevice): View {
        val yieldState = VitaBridgeBluetoothYieldManager.getActiveState(ctx, device.address)
        val isYielded = yieldState != null
        val authKeyState = wearableAuthKeyState(ctx, device)
        val (kind, status) = wearableStatus(device, ctx)
        val battery = device.getBatteryLevel(0)
        val statusText = when {
            isYielded -> formatYieldLampText(ctx, yieldState)
            authKeyState == WearableAuthKeyState.NEEDS_KEY -> getString(R.string.vb_devices_authkey_missing_lamp)
            battery in 0..100 -> "$status · $battery%"
            else -> status
        }
        val lampKind = when {
            !isYielded && authKeyState == WearableAuthKeyState.NEEDS_KEY -> VitaBridgeStatusLampView.Kind.WARN
            else -> kind
        }
        val (row, info) = deviceListRow(
            ctx,
            device,
            R.drawable.ic_vb_tab_devices,
            !isYielded && (device.isBusy || isConnecting(device)),
        )
        val lamp = deviceStatusLamp(ctx, lampKind, statusText)
        info.addView(lamp)
        if (isYielded && !yieldState.isIndefinite) {
            startYieldCountdown(ctx, device.address.orEmpty(), lamp)
        }

        val lastSync = VitaBridgePrefs(ctx).lastDeviceSyncMs(device.address)
        if (lastSync > 0L) {
            val now = Instant.now()
            val sync = Instant.ofEpochMilli(lastSync)
            val zone = ZoneId.systemDefault()
            val syncText = when {
                lastSync <= now.toEpochMilli() && now.toEpochMilli() - lastSync < 60_000L ->
                    getString(R.string.vb_devices_synced_now)
                sync.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate() ->
                    getString(R.string.vb_devices_synced_today, TIME_FMT.format(sync.atZone(zone)))
                else -> getString(R.string.vb_devices_synced_date, formatDeviceTimestamp(ctx, lastSync))
            }
            info.addView(deviceCaption(ctx, syncText))
        }

        if (isYielded) {
            row.addView(VitaBridgeButtons.rowCapsule(
                ctx,
                getString(R.string.vb_devices_yield_resume_short),
                tone = VitaBridgeButtons.Tone.TONAL,
                onClick = { resumeYieldedDevice(ctx, device) },
                leadingIconRes = R.drawable.ic_vb_link,
            ))
            return row
        }

        if (authKeyState == WearableAuthKeyState.NEEDS_KEY) {
            row.addView(VitaBridgeButtons.rowCapsule(
                ctx,
                getString(R.string.vb_devices_scale_bindkey_action),
                tone = VitaBridgeButtons.Tone.DANGER_TONAL,
                onClick = { openDeviceAuthKeySetup(device) },
                leadingIconRes = R.drawable.ic_vpn_key,
            ))
            return row
        }

        val syncAction = device.isBusy || device.isInitialized
        val label = when {
            device.isBusy -> R.string.vb_devices_syncing_now
            device.isInitialized -> R.string.vb_devices_action_sync
            isConnecting(device) -> R.string.vb_devices_connecting
            else -> R.string.vb_devices_action_connect
        }
        row.addView(VitaBridgeButtons.rowCapsule(
            ctx,
            getString(label),
            tone = if (!syncAction && !isConnecting(device)) {
                VitaBridgeButtons.Tone.PRIMARY
            } else {
                VitaBridgeButtons.Tone.TONAL
            },
            onClick = {
                val current = GBApplication.app().deviceManager.getDeviceByAddress(device.address)
                    ?: return@rowCapsule
                if (current.isBusy) return@rowCapsule
                val action = if (current.isInitialized) "sync" else "connect"
                if (debugActionHandler?.invoke(ctx, current, action) == true) {
                    renderAll()
                    return@rowCapsule
                }
                val service = GBApplication.deviceService(current)
                if (current.isInitialized) {
                    service.onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
                } else if (!isConnecting(current)) {
                    VitaBridgeBluetoothYieldManager.clearYield(ctx, current.address)
                    maybeShowExperimentalConnectTip(ctx, current)
                    service.connect()
                }
            },
            leadingIconRes = if (syncAction) R.drawable.ic_vb_sync else R.drawable.ic_vb_link,
        ).apply {
            val enabled = !device.isBusy && (!isConnecting(device) || device.isInitialized)
            isEnabled = enabled
            alpha = if (enabled) 1f else VitaBridgeButtons.DISABLED_ALPHA
            isFocusable = enabled
        })
        return row
    }

    private fun buildScaleRow(ctx: Context, device: GBDevice, store: VitaBridgeHealthStore): View {
        val address = device.address.orEmpty()
        val policy = VitaBridgeScalePowerManager.loadPolicy(ctx, address)
        val now = System.currentTimeMillis()
        val yieldState = VitaBridgeBluetoothYieldManager.getActiveState(ctx, address, now)
        val isYielded = yieldState != null
        val remaining = VitaBridgeScalePowerManager.temporaryWakeRemainingMs(address, now)
        val needsWake = VitaBridgeScalePowerManager.needsManualWakeAction(
            policy, now, LocalTime.now(), now + remaining,
        )
        val (kind, status) = scaleStatus(device, needsWake, remaining > 0L, ctx)
        val bindkeyStatus = if (isMiHomeBindkeyScale(device)) {
            VitaBridgeScaleBindkeyState.current(ctx, address)
        } else {
            null
        }
        val (row, info) = deviceListRow(ctx, device, R.drawable.ic_vb_scale, !isYielded && isConnecting(device))
        val lampText = when {
            isYielded -> formatYieldLampText(ctx, yieldState, now)
            bindkeyStatus == VitaBridgeScaleBindkeyStatus.MISSING -> getString(R.string.vb_devices_scale_bindkey_missing)
            bindkeyStatus == VitaBridgeScaleBindkeyStatus.INVALID -> getString(R.string.vb_devices_scale_bindkey_invalid)
            bindkeyStatus == VitaBridgeScaleBindkeyStatus.UNVERIFIED -> getString(R.string.vb_devices_scale_bindkey_unverified)
            else -> status
        }
        val lampKind = when (bindkeyStatus) {
            VitaBridgeScaleBindkeyStatus.MISSING, VitaBridgeScaleBindkeyStatus.INVALID -> VitaBridgeStatusLampView.Kind.WARN
            else -> kind
        }
        val lamp = deviceStatusLamp(ctx, lampKind, lampText)
        info.addView(lamp)
        if (isYielded && !yieldState.isIndefinite) {
            startYieldCountdown(ctx, address, lamp)
        }
        store.getScaleWeighIn(address)?.let { last ->
            if (last.timestampMs > 0L) {
                val time = formatDeviceTimestamp(ctx, last.timestampMs)
                val details = if (last.weightKg > 0f) {
                    "${String.format(Locale.getDefault(), "%.1f kg", last.weightKg)} · $time"
                } else {
                    time
                }
                info.addView(deviceCaption(ctx, getString(R.string.vb_devices_last_weigh, details)))
            }
        }
        val needsBindkeyOnCard = bindkeyStatus != null && bindkeyStatus != VitaBridgeScaleBindkeyStatus.VALID
        if (needsBindkeyOnCard) {
            row.addView(VitaBridgeButtons.rowCapsule(
                ctx,
                getString(R.string.vb_devices_scale_bindkey_action),
                tone = if (bindkeyStatus == VitaBridgeScaleBindkeyStatus.UNVERIFIED) {
                    VitaBridgeButtons.Tone.SECONDARY
                } else {
                    VitaBridgeButtons.Tone.DANGER_TONAL
                },
                onClick = { openAuthKeyFetch(device) },
                leadingIconRes = R.drawable.ic_vpn_key,
            ))
        } else if (isYielded) {
            row.addView(VitaBridgeButtons.rowCapsule(
                ctx,
                getString(R.string.vb_devices_yield_resume_short),
                tone = VitaBridgeButtons.Tone.PRIMARY,
                onClick = { resumeYieldedDevice(ctx, device) },
                leadingIconRes = R.drawable.ic_vb_link,
            ))
        } else if (needsWake) {
            if (remaining > 0L) {
                val countdown = VitaBridgeStatusLampView(ctx).apply {
                    setLamp(VitaBridgeStatusLampView.Kind.ACTIVE, formatWakeCountdown(remaining), bold = true)
                    background = ContextCompat.getDrawable(ctx, R.drawable.vb_bg_pill_teal_tint)
                    minimumHeight = VitaBridgeUiMode.dp(ctx, 32)
                    setPadding(VitaBridgeUiMode.dp(ctx, 8), 0, VitaBridgeUiMode.dp(ctx, 10), 0)
                }
                row.addView(FrameLayout(ctx).apply {
                    minimumHeight = VitaBridgeUiMode.dp(ctx, 48)
                    isFocusable = true
                    setOnClickListener { wakeScale(ctx, address) }
                    VitaBridgeUiMode.applyRippleForeground(this, cornerRadiusDp = 24)
                    addView(countdown, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
                    ))
                })
                startWakeCountdown(address, countdown)
            } else {
                row.addView(VitaBridgeButtons.rowCapsule(
                    ctx,
                    getString(R.string.vb_devices_wake_weigh),
                    tone = VitaBridgeButtons.Tone.TONAL,
                    onClick = { wakeScale(ctx, address) },
                    leadingIconRes = R.drawable.ic_vb_bolt,
                ))
            }
        }
        return row
    }

    private fun isMiHomeBindkeyScale(device: GBDevice): Boolean =
        device.type == DeviceType.XIAOMI_SCALE_S400 || device.type == DeviceType.XIAOMI_SCALE_S800

    private fun wakeScale(ctx: Context, address: String) {
        val device = GBApplication.app().deviceManager.getDeviceByAddress(address) ?: return
        if (debugActionHandler?.invoke(ctx, device, "wake") == true) {
            renderAll()
            return
        }
        maybeShowExperimentalConnectTip(ctx, device)
        VitaBridgeScalePowerManager.triggerTemporaryWake(ctx, device)
        renderMyDevicesCard()
        refreshDeviceSheet?.invoke()
    }

    private fun isExperimentalDevice(device: GBDevice): Boolean =
        runCatching { device.deviceCoordinator.isExperimental }.getOrDefault(false)

    private fun maybeShowExperimentalConnectTip(ctx: Context, device: GBDevice) {
        if (!isExperimentalDevice(device)) return
        val addr = device.address.orEmpty()
        if (addr.isNotEmpty() && !experimentalTipShownAddresses.add(addr)) return
        Toast.makeText(ctx, R.string.vb_devices_experimental_connect_tip, Toast.LENGTH_LONG).show()
    }

    private fun deviceListRow(
        ctx: Context,
        device: GBDevice,
        icon: Int,
        showSpinner: Boolean,
    ): Pair<LinearLayout, LinearLayout> {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val row = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isFocusable = true
            VitaBridgeUiMode.applyRippleForeground(this)
            setOnClickListener { showDeviceControlSheet(device) }
            addView(buildDeviceIconTile(ctx, icon, R.color.vb_ink2, showSpinner))
        }
        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(8)
            }
            addView(TextView(ctx).apply {
                text = device.aliasOrName
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        row.addView(info)
        return row to info
    }

    private fun deviceStatusLamp(ctx: Context, kind: VitaBridgeStatusLampView.Kind, text: String) =
        VitaBridgeStatusLampView(ctx).apply {
            setLamp(kind, text)
            setPadding(0, VitaBridgeUiMode.dp(ctx, 4), 0, 0)
        }

    private fun deviceCaption(ctx: Context, label: String) = TextView(ctx).apply {
        text = label
        textSize = 12f
        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
        setPadding(0, VitaBridgeUiMode.dp(ctx, 3), 0, 0)
    }

    private fun isConnecting(device: GBDevice): Boolean =
        device.isConnecting || device.isInitializing ||
            device.state == GBDevice.State.CONNECTED || device.state == GBDevice.State.AUTHENTICATING

    private fun wearableStatus(device: GBDevice, ctx: Context = requireContext()): Pair<VitaBridgeStatusLampView.Kind, String> {
        val decision = VitaBridgeStatusLampRules.resolveWearable(
            isBusy = device.isBusy,
            isInitialized = device.isInitialized,
            isConnecting = isConnecting(device),
            isWaitingReconnect = device.state == GBDevice.State.WAITING_FOR_RECONNECT ||
                device.state == GBDevice.State.WAITING_FOR_SCAN,
            isYielded = VitaBridgeBluetoothYieldManager.isYielded(ctx, device.address),
        )
        return decision.state.toViewKind() to decision.text(ctx).toString()
    }

    private fun scaleStatus(
        device: GBDevice,
        needsWake: Boolean,
        temporarilyAwake: Boolean,
        ctx: Context = requireContext(),
    ): Pair<VitaBridgeStatusLampView.Kind, String> {
        val decision = VitaBridgeStatusLampRules.resolveScale(
            isBusy = device.isBusy,
            isConnecting = isConnecting(device),
            isInitialized = device.isInitialized,
            temporarilyAwake = temporarilyAwake,
            needsWake = needsWake,
            isYielded = VitaBridgeBluetoothYieldManager.isYielded(ctx, device.address),
        )
        return decision.state.toViewKind() to decision.text(ctx).toString()
    }

    private fun formatDeviceTimestamp(ctx: Context, timestamp: Long): String {
        val zone = ZoneId.systemDefault()
        val date = Instant.ofEpochMilli(timestamp).atZone(zone)
        if (date.toLocalDate() == LocalDate.now(zone)) return TIME_FMT.format(date)
        val locale = ConfigurationCompat.getLocales(ctx.resources.configuration)[0] ?: Locale.getDefault()
        return DateTimeFormatter.ofPattern(if (locale.language == "zh") "M月d日" else "MMM d", locale).format(date)
    }

    /**
     * 44dp squircle device icon tile; when [showSpinner] an indeterminate ring (44dp,
     * teal) wraps the outer perimeter while the 20dp icon stays centered.
     */
    private fun buildDeviceIconTile(
        ctx: Context,
        iconRes: Int,
        iconTintRes: Int,
        showSpinner: Boolean
    ): FrameLayout {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val tile = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setBackgroundResource(R.drawable.vb_bg_tile_15)
        }
        tile.addView(
            ImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
                setImageResource(iconRes)
                setColorFilter(ContextCompat.getColor(ctx, iconTintRes))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        )
        if (showSpinner) {
            tile.addView(
                android.widget.ProgressBar(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(44), dp(44))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    indeterminateTintList =
                        android.content.res.ColorStateList.valueOf(
                            ContextCompat.getColor(ctx, R.color.vb_teal)
                        )
                    isIndeterminate = true
                }
            )
        }
        return tile
    }

    private fun showDeviceControlSheet(device: GBDevice) {
        val ctx = requireContext()
        val address = device.address
        // Scrollable shared shell: fixed drag handle + clipped scroll body. The device header is
        // rendered by refresh() inside the body, so the shell carries no title of its own.
        val sheet = VitaBridgeBottomSheet.create(ctx, scrollable = true)
        val dialog = sheet.dialog
        val root = sheet.body
        val scroller = requireNotNull(sheet.scroller)
        var countdown: Job? = null
        var yieldCountdown: Job? = null
        var maintenanceExpanded = false
        var previousState: List<Any?>? = null
        fun refresh() {
            val current = GBApplication.app().deviceManager.getDeviceByAddress(address)
            if (current == null) {
                dismissTilePicker()
                tileEditState.discard(address)
                if (editingTileAddress == address) {
                    editingTileAddress = null
                    updateTileEditBar()
                }
                dialog.dismiss()
                return
            }
            val policy = if (VitaBridgeScalePowerManager.isScaleDevice(current)) {
                VitaBridgeScalePowerManager.loadPolicy(ctx, address)
            } else {
                null
            }
            val now = System.currentTimeMillis()
            val yieldState = VitaBridgeBluetoothYieldManager.getActiveState(ctx, address, now)
            val remaining = VitaBridgeScalePowerManager.temporaryWakeRemainingMs(address, now)
            val needsWake = policy?.let {
                VitaBridgeScalePowerManager.needsManualWakeAction(it, now, LocalTime.now(), now + remaining)
            } == true
            val canPair = policy == null && !VitaBridgeBluetoothBondHelper.isSystemBonded(ctx, address)
            val scaleBindkeyStatus = if (policy != null && isMiHomeBindkeyScale(current)) {
                VitaBridgeScaleBindkeyState.current(ctx, address)
            } else {
                null
            }
            val wearableKeyState = if (policy == null) {
                wearableAuthKeyState(ctx, current)
            } else {
                WearableAuthKeyState.NOT_REQUIRED
            }
            val isScale = policy != null
            val kind = runCatching { current.deviceCoordinator.getDeviceKind(current) }.getOrNull()
            val category = VitaBridgeDeviceSurfaceTheme.categoryFor(kind, isScale)
            val hasInlineSections = !isScale && (
                VitaBridgeDeviceBatteryMapper.summarize(current).isMultiBattery ||
                    runCatching { current.isInitialized && current.deviceCoordinator.getQuickControls(current).isNotEmpty() }.getOrDefault(false)
                )
            val tileSnapshot = VitaBridgeDeviceTileCatalog.snapshot(current)
            val savedTileKeys = tileStore.loadSelection(address)
            val resolvedTiles = tileSnapshot.resolveSelection(savedTileKeys, category, hasInlineSections)
            val diagnosticsPhase = VitaBridgeDiagnostics.snapshot(ctx).phase
            val state = listOf(
                current.aliasOrName, current.state, current.isBusy, current.getBatteryLevel(0),
                current.firmwareVersion, policy, remaining > 0L, needsWake, canPair, yieldState,
                scaleBindkeyStatus, wearableKeyState, diagnosticsPhase, savedTileKeys,
                resolvedTiles.map { it.definition.id to it.availability },
                tileEditState.draft(address),
                maintenanceExpanded,
            )
            if (state == previousState) return
            previousState = state

            val scrollY = scroller.scrollY
            root.removeAllViews()
            // The drag handle belongs to the shared sheet shell and is not rebuilt on refresh.
            val (headerView, headerLamp) = deviceSheetHeader(ctx, current, policy, needsWake, remaining > 0L, yieldState, now) {
                dialog.dismiss()
                showDeviceRenameDialog(ctx, current)
            }
            root.addView(headerView)
            countdown?.cancel()
            yieldCountdown?.cancel()
            val yieldBannerBody = if (yieldState != null) {
                addBluetoothYieldBanner(root, yieldState, now)
            } else {
                null
            }
            val wakeButton = addDevicePrimaryAction(root, current, policy != null, needsWake, remaining, yieldState)
            countdown = if (yieldState == null && wakeButton != null && remaining > 0L) {
                launchWakeCountdown(address, onTick = { wakeButton.text = it }, onEnd = ::refresh)
            } else {
                null
            }
            yieldCountdown = if (yieldState != null && !yieldState.isIndefinite) {
                launchYieldCountdown(
                    ctx = ctx,
                    address = address,
                    onTick = { rem ->
                        val clock = VitaBridgeBluetoothYieldManager.formatCountdown(rem)
                        headerLamp.setLamp(
                            VitaBridgeStatusLampView.Kind.WARN,
                            ctx.getString(R.string.vb_devices_yielded_countdown, clock),
                        )
                        yieldBannerBody?.text = ctx.getString(R.string.vb_devices_yield_banner_body_timed, clock)
                    },
                    onEnd = ::refresh,
                )
            } else {
                null
            }
            val pinnedIds = tileEditState.displayIds(
                address,
                resolvedTiles.map { it.definition.id },
            ).toSet()
            val hidden = VitaBridgePrefs(ctx).isDeviceHidden(address)
            if (policy == null) {
                addWearableToolsCard(
                    root = root,
                    dialog = dialog,
                    device = current,
                    isYielded = yieldState != null,
                    authKeyState = wearableKeyState,
                    tileSnapshot = tileSnapshot,
                    pinnedIds = pinnedIds,
                    category = category,
                    hasInlineSections = hasInlineSections,
                    hidden = hidden,
                )
            } else {
                val rows = addSheetCard(root, R.string.vb_devices_drawer_other_tools)
                if (scaleBindkeyStatus != null && scaleBindkeyStatus != VitaBridgeScaleBindkeyStatus.VALID) {
                    addSheetRow(
                        rows,
                        getString(R.string.vb_devices_scale_bindkey_sheet_row),
                        getString(R.string.vb_devices_scale_bindkey_sheet_hint),
                        chevron = true,
                    ) {
                        dialog.dismiss()
                        openAuthKeyFetch(current)
                    }
                }
                addSheetRow(
                    rows,
                    getString(R.string.vb_devices_scale_mode),
                    value = getString(wakeModeLabel(policy.mode)),
                    chevron = true,
                ) {
                    dialog.dismiss()
                    startActivity(
                        VitaBridgeSettingsGroupActivity.createIntent(
                            ctx,
                            VitaBridgeSettingsGroupActivity.MODE_SCALE_POWER,
                            current.address,
                        ),
                    )
                }
                val unpinned = VitaBridgeDeviceTileCatalog.unpinnedDrawerTiles(tileSnapshot, pinnedIds, isScale = true)
                unpinned.forEach { status ->
                    val def = status.definition
                    addSheetRow(
                        rows,
                        getString(def.titleRes),
                        getString(def.defaultSubtitleRes),
                        chevron = true,
                    ) {
                        dialog.dismiss()
                        VitaBridgeDeviceTileCatalog.execute(ctx, address, def.id)
                    }
                }
                addCustomizeTilesRow(rows, dialog, current, tileSnapshot, pinnedIds.size, category, hasInlineSections, hidden)
                if (yieldState == null && isDeviceConnectable(current)) {
                    addBluetoothYieldRow(rows, dialog, current)
                }
            }
            addCollapsibleMaintenanceCard(
                root = root,
                dialog = dialog,
                device = current,
                canPair = canPair,
                diagnosticsPhase = diagnosticsPhase,
                hidden = hidden,
                expanded = maintenanceExpanded,
                onToggleExpanded = {
                    maintenanceExpanded = !maintenanceExpanded
                    refresh()
                },
            )
            if (isExperimentalDevice(current)) {
                addExperimentalSupportBanner(root, dialog, current)
            }
            addDeviceRemoveAction(root, dialog, current)
            if (scrollY > 0) scroller.post { scroller.scrollTo(0, scrollY) }
        }
        refresh()
        if (previousState == null) return
        activeDeviceSheet?.dismiss()
        activeDeviceSheet = dialog
        refreshDeviceSheet = ::refresh
        dialog.setOnDismissListener {
            countdown?.cancel()
            yieldCountdown?.cancel()
            if (activeDeviceSheet === dialog) {
                activeDeviceSheet = null
                refreshDeviceSheet = null
            }
        }
        // The shared shell already applied applyVitaBridgeBottomSheet to the sheet root.
        sheet.show()
    }

    private fun deviceSheetHeader(
        ctx: Context,
        device: GBDevice,
        scalePolicy: ScalePowerPolicy?,
        needsWake: Boolean,
        temporarilyAwake: Boolean,
        yieldState: VitaBridgeBluetoothYieldManager.YieldState?,
        nowMs: Long,
        onEdit: () -> Unit,
    ): Pair<View, VitaBridgeStatusLampView> {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val (kind, status) = if (scalePolicy == null) wearableStatus(device, ctx)
        else scaleStatus(device, needsWake, temporarilyAwake, ctx)
        val lampText = if (yieldState != null) formatYieldLampText(ctx, yieldState, nowMs) else status
        val lampView = deviceStatusLamp(ctx, kind, lampText)
        val header = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
            addView(buildDeviceIconTile(
                ctx,
                if (scalePolicy == null) R.drawable.ic_vb_tab_devices else R.drawable.ic_vb_scale,
                R.color.vb_ink2,
                showSpinner = false,
            ))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                }
                addView(TextView(ctx).apply {
                    text = device.aliasOrName
                    textSize = 18f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                })
                addView(lampView)
                val details = if (scalePolicy == null) {
                    listOfNotNull(
                        device.getBatteryLevel(0).takeIf { yieldState == null && it in 0..100 }?.let {
                            getString(R.string.vb_devices_battery, it)
                        },
                        device.firmwareVersion?.takeIf { it.isNotBlank() }?.let { "v$it" },
                    ).joinToString(" · ")
                } else {
                    getString(wakeModeLabel(scalePolicy.mode))
                }
                if (details.isNotBlank()) addView(deviceCaption(ctx, details))
            })
            addView(ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setImageResource(R.drawable.ic_vb_edit)
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink3))
                contentDescription = getString(R.string.vb_devices_rename)
                isFocusable = true
                setOnClickListener { onEdit() }
                VitaBridgeUiMode.applyRippleForeground(this, cornerRadiusDp = 20)
            })
        }
        return header to lampView
    }

    private fun addBluetoothYieldBanner(
        root: LinearLayout,
        yieldState: VitaBridgeBluetoothYieldManager.YieldState,
        nowMs: Long,
    ): TextView {
        val ctx = root.context
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val bodyText = if (yieldState.isIndefinite) {
            getString(R.string.vb_devices_yield_banner_body_indefinite)
        } else {
            val rem = VitaBridgeBluetoothYieldManager.remainingMsForState(yieldState, nowMs)
            getString(
                R.string.vb_devices_yield_banner_body_timed,
                VitaBridgeBluetoothYieldManager.formatCountdown(rem),
            )
        }
        val bodyView = TextView(ctx).apply {
            text = bodyText
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
            setPadding(0, dp(4), 0, 0)
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.vb_bg_box_amber_tint_r12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
            addView(TextView(ctx).apply {
                text = getString(R.string.vb_devices_yield_banner_title)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
            })
            addView(bodyView)
        }
        root.addView(box)
        return bodyView
    }

    private fun addDevicePrimaryAction(
        root: LinearLayout,
        device: GBDevice,
        isScale: Boolean,
        needsWake: Boolean,
        remaining: Long,
        yieldState: VitaBridgeBluetoothYieldManager.YieldState?,
    ): android.widget.Button? {
        val ctx = root.context
        val button = if (yieldState != null) {
            VitaBridgeButtons.full(
                ctx,
                getString(R.string.vb_devices_yield_resume_full),
                tone = VitaBridgeButtons.Tone.PRIMARY,
            ) { resumeYieldedDevice(ctx, device) }
        } else if (!isScale) {
            val disconnect = device.isConnected || isConnecting(device)
            VitaBridgeButtons.full(
                ctx,
                getString(if (disconnect) R.string.vb_devices_disconnect else R.string.vb_devices_connect_now),
                tone = if (disconnect) VitaBridgeButtons.Tone.SECONDARY else VitaBridgeButtons.Tone.PRIMARY,
            ) {
                val action = if (disconnect) "disconnect" else "connect"
                if (debugActionHandler?.invoke(ctx, device, action) == true) {
                    renderAll()
                    return@full
                }
                val service = GBApplication.deviceService(device)
                if (disconnect) {
                    val prefs = GBApplication.getPrefs()
                    val stored = prefs.getStringSet(GBPrefs.LAST_DEVICE_ADDRESSES, emptySet())
                    if (stored != null && stored.contains(device.address)) {
                        val updated = HashSet(stored)
                        updated.remove(device.address)
                        prefs.preferences?.edit()?.putStringSet(GBPrefs.LAST_DEVICE_ADDRESSES, updated)?.apply()
                    }
                    service.disconnect()
                } else {
                    VitaBridgeBluetoothYieldManager.clearYield(ctx, device.address)
                    maybeShowExperimentalConnectTip(ctx, device)
                    service.connect()
                }
            }
        } else if (needsWake) {
            VitaBridgeButtons.full(
                ctx,
                if (remaining > 0L) formatWakeCountdown(remaining) else getString(R.string.vb_devices_wake_weigh),
                tone = VitaBridgeButtons.Tone.TONAL,
            ) { wakeScale(ctx, device.address) }
        } else {
            return null
        }
        button.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = VitaBridgeUiMode.dp(ctx, 10) }
        root.addView(button)
        return button.takeIf { yieldState == null && isScale }
    }

    private fun addExperimentalSupportBanner(
        root: LinearLayout,
        dialog: BottomSheetDialog,
        device: GBDevice,
    ) {
        val ctx = root.context
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.vb_bg_box_amber_tint_r12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
            addView(TextView(ctx).apply {
                text = getString(R.string.vb_devices_experimental_banner_title)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber))
            })
            addView(TextView(ctx).apply {
                text = getString(R.string.vb_devices_experimental_banner_body)
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                setPadding(0, dp(4), 0, dp(8))
            })
            addView(VitaBridgeButtons.full(
                ctx,
                getString(R.string.vb_devices_experimental_report_btn),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ) {
                dialog.dismiss()
                VitaBridgeDiagnosticsActivity.open(
                    ctx,
                    false,
                    device.address,
                    device.model ?: ctx.getString(device.deviceCoordinator.deviceNameResource),
                    device.firmwareVersion,
                )
            })
        }
        root.addView(box)
    }

    private fun addDeviceRemoveAction(
        root: LinearLayout,
        dialog: BottomSheetDialog,
        device: GBDevice,
    ) {
        val ctx = root.context
        val removeButton = VitaBridgeButtons.full(
            ctx,
            getString(R.string.vb_devices_remove_pairing),
            tone = VitaBridgeButtons.Tone.DANGER_TONAL,
        ) {
            dialog.dismiss()
            confirmRemoveDevice(ctx, device)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = VitaBridgeUiMode.dp(ctx, 14) }
        }
        root.addView(removeButton)
    }

    private fun addWearableToolsCard(
        root: LinearLayout,
        dialog: BottomSheetDialog,
        device: GBDevice,
        isYielded: Boolean,
        authKeyState: WearableAuthKeyState,
        tileSnapshot: DeviceTileSnapshot,
        pinnedIds: Set<DeviceTileId>,
        category: DeviceSurfaceCategory,
        hasInlineSections: Boolean,
        hidden: Boolean,
    ) {
        val ctx = root.context
        val address = device.address.orEmpty()
        val showAuthKeyRow = authKeyState == WearableAuthKeyState.NEEDS_KEY ||
            authKeyState == WearableAuthKeyState.KEY_UNVERIFIED
        val canYield = !isYielded && isDeviceConnectable(device)
        val unpinned = VitaBridgeDeviceTileCatalog.unpinnedDrawerTiles(tileSnapshot, pinnedIds, isScale = false)
        val rows = addSheetCard(root, R.string.vb_devices_drawer_other_tools)
        if (showAuthKeyRow) {
            addSheetRow(
                rows,
                getString(R.string.vb_devices_authkey_fetch_row),
                getString(R.string.vb_devices_authkey_fetch_hint),
                chevron = true,
            ) {
                dialog.dismiss()
                openDeviceAuthKeySetup(device)
            }
        }
        if (unpinned.isEmpty() && !showAuthKeyRow) {
            addSheetRow(
                rows,
                getString(R.string.vb_devices_drawer_other_tools_all_pinned),
                chevron = false,
                enabled = false,
            )
        } else {
            unpinned.forEach { status ->
                val def = status.definition
                val title = runCatching { def.titleProvider(ctx, device) }.getOrElse { getString(def.titleRes) }
                addSheetRow(
                    rows,
                    title,
                    getString(def.defaultSubtitleRes),
                    chevron = true,
                ) {
                    dialog.dismiss()
                    VitaBridgeDeviceTileCatalog.execute(ctx, address, def.id)
                }
            }
        }
        addCustomizeTilesRow(rows, dialog, device, tileSnapshot, pinnedIds.size, category, hasInlineSections, hidden)
        if (canYield) {
            addBluetoothYieldRow(rows, dialog, device)
        }
    }

    private fun addCustomizeTilesRow(
        rows: LinearLayout,
        dialog: BottomSheetDialog,
        device: GBDevice,
        tileSnapshot: DeviceTileSnapshot,
        displayedCount: Int,
        category: DeviceSurfaceCategory,
        hasInlineSections: Boolean,
        hidden: Boolean,
    ) {
        val ctx = rows.context
        addSheetRow(
            rows,
            getString(R.string.vb_devices_tiles_customise),
            getString(
                R.string.vb_devices_tiles_customise_sub,
                displayedCount,
                VitaBridgeDeviceTileCatalog.MAX_TILES,
            ),
            value = "$displayedCount/${VitaBridgeDeviceTileCatalog.MAX_TILES}",
            chevron = true,
        ) {
            if (hidden) {
                GB.toast(ctx, getString(R.string.vb_devices_tiles_hidden_prompt), Toast.LENGTH_SHORT, GB.INFO)
                return@addSheetRow
            }
            dialog.dismiss()
            startTileEditing(device.address.orEmpty(), tileSnapshot, category, hasInlineSections)
        }
    }

    private fun isDeviceConnectable(device: GBDevice): Boolean =
        runCatching { device.deviceCoordinator.isConnectable }.getOrDefault(false)

    private fun addBluetoothYieldRow(rows: LinearLayout, dialog: BottomSheetDialog, device: GBDevice) {
        addSheetRow(
            rows,
            getString(R.string.vb_devices_yield_row_title),
            getString(R.string.vb_devices_yield_row_subtitle),
            chevron = true,
        ) {
            showBluetoothYieldDialog(dialog.context, device)
        }
    }

    private fun showBluetoothYieldDialog(dialogContext: Context, device: GBDevice) {
        val durations = listOf(
            VitaBridgeBluetoothYieldManager.YieldDuration.MINUTES_30,
            VitaBridgeBluetoothYieldManager.YieldDuration.HOURS_2,
            VitaBridgeBluetoothYieldManager.YieldDuration.INDEFINITE,
        )
        val items = listOf(
            VitaBridgeDialogs.ChoiceItem(
                getText(R.string.vb_devices_yield_opt_30m_title),
                getText(R.string.vb_devices_yield_opt_30m_sub),
            ),
            VitaBridgeDialogs.ChoiceItem(
                getText(R.string.vb_devices_yield_opt_2h_title),
                getText(R.string.vb_devices_yield_opt_2h_sub),
            ),
            VitaBridgeDialogs.ChoiceItem(
                getText(R.string.vb_devices_yield_opt_indefinite_title),
                getText(R.string.vb_devices_yield_opt_indefinite_sub),
            ),
        )
        VitaBridgeDialogs.showSingleChoice(
            context = dialogContext,
            title = getText(R.string.vb_devices_yield_dialog_title),
            items = items,
            selectedIndex = 0,
            subtitle = getString(R.string.vb_devices_yield_dialog_subtitle, device.aliasOrName),
        ) { index ->
            val duration = durations[index]
            val ctx = context ?: dialogContext
            VitaBridgeBluetoothYieldManager.yieldDevice(ctx, device, duration)
            val toastMsg = when (duration) {
                VitaBridgeBluetoothYieldManager.YieldDuration.MINUTES_30 ->
                    getString(
                        R.string.vb_devices_yield_started_timed_toast,
                        device.aliasOrName,
                        getString(R.string.vb_devices_yield_duration_30m),
                    )
                VitaBridgeBluetoothYieldManager.YieldDuration.HOURS_2 ->
                    getString(
                        R.string.vb_devices_yield_started_timed_toast,
                        device.aliasOrName,
                        getString(R.string.vb_devices_yield_duration_2h),
                    )
                VitaBridgeBluetoothYieldManager.YieldDuration.INDEFINITE ->
                    getString(R.string.vb_devices_yield_started_indefinite_toast, device.aliasOrName)
            }
            GB.toast(ctx, toastMsg, Toast.LENGTH_LONG, GB.INFO)
            renderAll()
        }
    }

    private fun resumeYieldedDevice(ctx: Context, device: GBDevice) {
        val current = GBApplication.app().deviceManager.getDeviceByAddress(device.address) ?: device
        VitaBridgeBluetoothYieldManager.resumeDevice(ctx, current)
        GB.toast(ctx, getString(R.string.vb_devices_yield_resumed_toast, current.aliasOrName), Toast.LENGTH_SHORT, GB.INFO)
        renderAll()
    }

    private fun addHardwareSettings(rows: LinearLayout, dialog: BottomSheetDialog, device: GBDevice) {
        if (!nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.hasDeviceSpecificSettings(device)) return
        val subtitle = if (VitaBridgeScalePowerManager.isScaleDevice(device)) {
            R.string.vb_devices_scale_hardware_hint
        } else {
            R.string.vb_devices_hardware_hint
        }
        addSheetRow(rows, getString(R.string.vb_devices_hardware_settings), getString(subtitle), chevron = true) {
            dialog.dismiss()
            DeviceSettingsActivity.start(rows.context, device)
        }
    }

    private fun supportsCloudAuthKeyFetch(device: GBDevice): Boolean {
        if (!BuildConfig.INTERNET_ACCESS) return false
        val ctx = context ?: return false
        val coordinator = runCatching { device.deviceCoordinator }.getOrNull() ?: return false
        if (!coordinator.requiresAuthKey() || coordinator.secondaryAuthKeyPref != null) return false
        val accepts32 = coordinator.validateAuthKey("0123456789abcdef0123456789abcdef") ||
            coordinator.validateAuthKey("0x0123456789abcdef0123456789abcdef")
        if (!accepts32) return false
        val deviceKind = runCatching { coordinator.getDeviceKind(device) }
            .getOrDefault(DeviceCoordinator.DeviceKind.UNKNOWN)
        val guidance = VitaBridgeAuthKeyGuideHelper.resolveGuidance(
            authHelpUrl = coordinator.authHelp,
            deviceKind = deviceKind,
            isChinese = VitaBridgeAuthKeyGuideHelper.isChineseLanguage(ctx),
            validator = { candidate -> coordinator.validateAuthKey(candidate) },
        )
        return guidance.formatKind in setOf(
            VitaBridgeAuthKeyGuideHelper.KeyFormatKind.HEX_32_WEARABLE,
            VitaBridgeAuthKeyGuideHelper.KeyFormatKind.HEX_32_SCALE,
        )
    }

    private fun openAuthKeyFetch(device: GBDevice) {
        val isScale = VitaBridgeScalePowerManager.isScaleDevice(device)
        val defaultProvider = AuthKeyProvider.defaultForDevice(
            isScale = isScale,
            manufacturer = device.deviceCoordinator.manufacturer,
        )
        pendingBindkeyDeviceAddress = device.address
        bindkeyFetchLauncher.launch(
            VitaBridgeVendorAuthKeyFetchActivity.newIntent(
                requireContext(),
                device.address,
                device.aliasOrName,
                defaultProvider,
            ),
        )
    }

    private fun addScalePolicy(
        rows: LinearLayout,
        dialogContext: Context,
        policy: ScalePowerPolicy,
        onChange: (ScalePowerPolicy) -> Unit,
    ) {
        val modes = listOf(ScalePowerMode.ALWAYS_LISTEN, ScalePowerMode.SCHEDULED_WINDOWS, ScalePowerMode.MANUAL_WAKE)
        addSheetRow(
            rows, getString(R.string.vb_devices_scale_mode),
            value = getString(wakeModeLabel(policy.mode)), chevron = true,
        ) {
            VitaBridgeDialogs.showSingleChoice(
                dialogContext, getText(R.string.vb_devices_scale_mode),
                modes.map { VitaBridgeDialogs.ChoiceItem(getText(wakeModeLabel(it))) },
                modes.indexOf(policy.mode),
            ) { index -> onChange(policy.copy(mode = modes[index])) }
        }
        if (policy.mode == ScalePowerMode.SCHEDULED_WINDOWS) {
            addSheetRow(rows, getString(R.string.vb_devices_scale_windows))
            addScaleWindow(
                rows, dialogContext, getString(R.string.vb_devices_scale_morning),
                policy.morningEnabled, policy.morningStartMinute, policy.morningEndMinute,
                { onChange(policy.copy(morningEnabled = it)) },
                { onChange(policy.copy(morningStartMinute = it)) },
                { onChange(policy.copy(morningEndMinute = it)) },
            )
            addScaleWindow(
                rows, dialogContext, getString(R.string.vb_devices_scale_evening),
                policy.eveningEnabled, policy.eveningStartMinute, policy.eveningEndMinute,
                { onChange(policy.copy(eveningEnabled = it)) },
                { onChange(policy.copy(eveningStartMinute = it)) },
                { onChange(policy.copy(eveningEndMinute = it)) },
            )
        }
        if (policy.mode != ScalePowerMode.ALWAYS_LISTEN) {
            addSheetToggle(rows, getString(R.string.vb_devices_scale_sleep), policy.sleepAfterWeigh) {
                onChange(policy.copy(sleepAfterWeigh = it))
            }
            if (policy.sleepAfterWeigh) {
                addSleepDelay(rows, policy.sleepDelaySeconds) { onChange(policy.copy(sleepDelaySeconds = it)) }
            }
        }
    }

    private fun addScaleWindow(
        rows: LinearLayout,
        ctx: Context,
        title: String,
        enabled: Boolean,
        startMinute: Int,
        endMinute: Int,
        onToggle: (Boolean) -> Unit,
        onStart: (Int) -> Unit,
        onEnd: (Int) -> Unit,
    ) {
        addSheetToggle(rows, title, enabled, onToggle)
        val times = listOf(
            Triple(getString(R.string.vb_devices_scale_start, title), startMinute, onStart),
            Triple(getString(R.string.vb_devices_scale_end, title), endMinute, onEnd),
        )
        for ((label, minute, onPicked) in times) {
            addSheetRow(
                rows, label, value = VitaBridgeScalePowerManager.formatMinute(minute),
                chevron = true, enabled = enabled,
            ) {
                VitaBridgeDialogs.showTimePicker(ctx, label, minute / 60, minute % 60) { hour, pickedMinute ->
                    onPicked(hour * 60 + pickedMinute)
                }
            }
        }
    }

    private fun addSheetToggle(rows: LinearLayout, title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        addSheetItem(rows, VitaBridgeRows.switchRow(rows.context, title, checked, onChanged = onChange).root)
    }

    private fun addSleepDelay(rows: LinearLayout, selectedSeconds: Int, onSelect: (Int) -> Unit) {
        val ctx = rows.context
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val field = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(12))
            addView(TextView(ctx).apply {
                text = getString(R.string.vb_devices_scale_delay)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
            })
        }
        val options = listOf(10, 15, 30, 60)
        val track = VitaBridgeSegmentedControl.build(
            ctx,
            options.map { getString(R.string.vb_devices_scale_delay_seconds, it) },
            selectedIndex = options.indexOf(selectedSeconds),
            minSegmentHeightDp = VitaBridgeSegmentedControl.RADIO_SEGMENT_MIN_HEIGHT_DP,
            allowVerticalOnLargeFont = true,
            fillWidth = true,
        ) { index -> onSelect(options[index]) }
        track.root.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(8) }
        if (selectedSeconds !in options) {
            field.addView(deviceCaption(ctx, getString(R.string.vb_devices_scale_delay_seconds, selectedSeconds)))
        }
        field.addView(track.root)
        addSheetItem(rows, field)
    }

    private fun wakeModeLabel(mode: ScalePowerMode): Int = when (mode) {
        ScalePowerMode.ALWAYS_LISTEN -> R.string.vb_devices_scale_mode_auto
        ScalePowerMode.SCHEDULED_WINDOWS -> R.string.vb_devices_scale_mode_scheduled
        ScalePowerMode.MANUAL_WAKE -> R.string.vb_devices_scale_mode_manual
    }

    private fun addCollapsibleMaintenanceCard(
        root: LinearLayout,
        dialog: BottomSheetDialog,
        device: GBDevice,
        canPair: Boolean,
        diagnosticsPhase: VitaBridgeDiagnostics.Phase,
        hidden: Boolean,
        expanded: Boolean,
        onToggleExpanded: () -> Unit,
    ) {
        val ctx = root.context
        val prefs = VitaBridgePrefs(ctx)
        val (card, rows) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.NESTED, topMarginDp = 12)
        rows.clipChildren = true
        rows.clipToPadding = true
        root.addView(card)
        val arrow = VitaBridgeRows.chevron(ctx, marginStartDp = 6).apply {
            rotation = if (expanded) 270f else 90f
        }
        addSheetRow(
            rows,
            getString(R.string.vb_devices_drawer_maintenance),
            subtitle = getString(R.string.vb_devices_drawer_maint_collapsed),
            accessory = arrow,
            chevron = false,
            onClick = onToggleExpanded,
        )
        if (!expanded) return
        addSheetRow(
            rows, getString(R.string.vb_devices_drawer_details),
            getString(R.string.vb_devices_drawer_details_hint), chevron = true,
        ) {
            dialog.dismiss()
            showDeviceDetailsDialog(ctx, device)
        }
        if (canPair) {
            addSheetRow(rows, getString(R.string.vb_devices_bluetooth_pair)) {
                dialog.dismiss()
                requestSystemBond(ctx, device)
            }
        }
        addSheetRow(
            rows,
            getString(if (hidden) R.string.vb_devices_show_device else R.string.vb_devices_hide_device),
            getString(R.string.vb_devices_hide_hint),
        ) {
            dialog.dismiss()
            if (hidden) prefs.unhideDevice(device.address) else prefs.hideDevice(device.address)
            renderAll()
        }
        val diagnosticsSubtitle = when (diagnosticsPhase) {
            VitaBridgeDiagnostics.Phase.RECORDING -> ctx.getString(R.string.vb_diagnostics_sheet_recording)
            VitaBridgeDiagnostics.Phase.READY -> ctx.getString(R.string.vb_diagnostics_sheet_ready)
            VitaBridgeDiagnostics.Phase.IDLE -> null
        }
        addSheetRow(
            rows,
            ctx.getString(R.string.vb_diagnostics_title),
            subtitle = diagnosticsSubtitle,
            chevron = true,
        ) {
            dialog.dismiss()
            VitaBridgeDiagnosticsActivity.open(
                ctx,
                false,
                device.address,
                device.model ?: ctx.getString(device.deviceCoordinator.deviceNameResource),
                device.firmwareVersion,
            )
        }
    }

    private fun requestSystemBond(ctx: Context, device: GBDevice) {
        val messageRes = when (VitaBridgeBluetoothBondHelper.requestSystemBondManually(ctx, device)) {
            VitaBridgeBluetoothBondHelper.BondTriggerResult.ALREADY_BONDED -> R.string.vb_ui_s_23df1523
            VitaBridgeBluetoothBondHelper.BondTriggerResult.STARTED -> R.string.vb_ui_s_55b5f8f0
            VitaBridgeBluetoothBondHelper.BondTriggerResult.MISSING_PERMISSION -> R.string.vb_ui_s_a3d5088a
            else -> R.string.vb_ui_s_f6e8a13a
        }
        GB.toast(ctx, getString(messageRes), Toast.LENGTH_LONG, GB.INFO)
    }

    private fun addSheetCard(root: LinearLayout, title: Int): LinearLayout {
        val ctx = root.context
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        root.addView(TextView(ctx).apply {
            text = getString(title)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
            setPadding(dp(2), dp(14), dp(2), dp(6))
            ViewCompat.setAccessibilityHeading(this, true)
        })
        // Level.NESTED: this section card lives inside the device bottom sheet.
        val (card, rows) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.NESTED)
        rows.clipChildren = true
        rows.clipToPadding = true
        root.addView(card)
        return rows
    }

    /**
     * Thin adapter over [VitaBridgeRows.row]: the shared row geometry plus the sheet-specific
     * `value` column, `chevron` opt-in and divider-between-items behaviour.
     */
    private fun addSheetRow(
        rows: LinearLayout,
        title: String,
        subtitle: String? = null,
        value: String? = null,
        accessory: View? = null,
        chevron: Boolean = false,
        enabled: Boolean = true,
        onClick: (() -> Unit)? = null,
    ): View = VitaBridgeRows.row(
        rows.context,
        title,
        subtitle = subtitle,
        value = value,
        trailing = accessory,
        showChevron = chevron,
        enabled = enabled,
        onClick = onClick,
    ).root.also { addSheetItem(rows, it) }

    private fun addSheetItem(rows: LinearLayout, item: View) {
        if (rows.childCount > 0) rows.addView(VitaBridgeSurfaces.divider(rows.context))
        rows.addView(item)
    }

    internal fun showDeviceDetailsDialog(ctx: Context, device: GBDevice) {
        VitaBridgeDeviceDetailsDialog.show(ctx, device)
    }

    private fun showDeviceRenameDialog(ctx: Context, device: GBDevice) {
        VitaBridgeDialogs.showTextInput(
            ctx, getText(R.string.vb_devices_rename),
            field = VitaBridgeDialogs.InputFieldSpec(
                label = getText(R.string.vb_ui_s_0fd1d392),
                initialText = device.alias.orEmpty(),
            ),
        ) { raw ->
            val newAlias = raw.trim()
            val appCtx = ctx.applicationContext ?: ctx
            val okMsg = ctx.getString(R.string.vb_ui_s_0fdde09c)
            val failMsg = ctx.getString(R.string.vb_devices_rename_failed)
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        GBApplication.acquireDB().use { dbHandler ->
                            val session = dbHandler.daoSession
                            val dbDevice = DBHelper.getDevice(device, session)
                            dbDevice.alias = newAlias
                            dbDevice.update()
                        }
                    }
                    device.alias = newAlias
                    GB.toast(appCtx, okMsg, Toast.LENGTH_SHORT, GB.INFO)
                } catch (ex: kotlinx.coroutines.CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    GB.toast(appCtx, failMsg, Toast.LENGTH_LONG, GB.ERROR, ex)
                } finally {
                    LocalBroadcastManager.getInstance(appCtx)
                        .sendBroadcast(Intent(DeviceManager.ACTION_REFRESH_DEVICELIST))
                    if (isAdded && _binding != null) {
                        renderAll()
                    }
                }
            }
            true
        }
    }

    private fun confirmRemoveDevice(ctx: Context, device: GBDevice) {
        val subtitle = if (isDeviceConnectable(device)) {
            getString(R.string.vb_devices_remove_choice_subtitle_yield_tip)
        } else {
            getString(R.string.vb_devices_remove_choice_subtitle)
        }
        VitaBridgeDialogs.showSingleChoice(
            context = ctx,
            title = getString(R.string.vb_devices_remove_choice_title, device.aliasOrName),
            subtitle = subtitle,
            items = listOf(
                VitaBridgeDialogs.ChoiceItem(
                    title = getString(R.string.vb_devices_remove_opt_keep_title),
                    subtitle = getString(R.string.vb_devices_remove_opt_keep_desc),
                ),
                VitaBridgeDialogs.ChoiceItem(
                    title = getString(R.string.vb_devices_remove_opt_delete_title),
                    subtitle = getString(R.string.vb_devices_remove_opt_delete_desc),
                ),
            ),
            selectedIndex = 0,
            positiveLabel = getString(R.string.vb_devices_remove_choice_continue),
        ) { selected ->
            if (selected == 0) {
                tileEditState.discard(device.address)
                if (editingTileAddress == device.address) {
                    dismissTilePicker()
                    editingTileAddress = null
                    updateTileEditBar()
                }
                VitaBridgeDeviceArchiveManager.archiveAndUnpair(ctx, device)
                GB.toast(ctx, getString(R.string.vb_devices_archived_toast, device.aliasOrName), Toast.LENGTH_SHORT, GB.INFO)
                renderAll()
            } else {
                confirmPermanentDeleteDevice(ctx, device)
            }
        }
    }

    private fun confirmPermanentDeleteDevice(ctx: Context, device: GBDevice) {
        VitaBridgeDialogs.showConfirm(
            ctx,
            getString(R.string.vb_devices_permanent_delete_title, device.aliasOrName),
            getString(R.string.vb_devices_permanent_delete_message, device.aliasOrName),
            getText(R.string.vb_devices_permanent_delete_confirm),
            destructive = true,
        ) {
            tileEditState.discard(device.address)
            if (editingTileAddress == device.address) {
                dismissTilePicker()
                editingTileAddress = null
                updateTileEditBar()
            }
            val intent = Intent(ctx, DeviceDeleteActivity::class.java).apply {
                putExtra(DeviceDeleteActivity.EXTRA_DEVICE, device)
                putExtra(DeviceDeleteActivity.EXTRA_DELETE_FILES, false)
            }
            startActivity(intent)
        }
    }

    /** Smooth-scrolls to the pipeline destination and briefly pulses its card. */
    private fun scrollToSectionAndPulse(header: View, card: MaterialCardView) {
        val binding = _binding ?: return
        val ctx = context ?: return
        binding.vbDevicesScroll.post {
            if (_binding !== binding) return@post
            val target = (header.top - VitaBridgeUiMode.dp(ctx, 8))
                .coerceAtLeast(0)
            binding.vbDevicesScroll.smoothScrollTo(0, target)
            card.animate().cancel()
            card.alpha = 0.6f
            card.animate().alpha(1f).setDuration(480L).start()
        }
    }

    private fun invokeDebugSandboxHook(methodName: String, paramType: Class<*>, arg: Any): Any? =
        runCatching {
            val clazz = Class.forName(DEBUG_SANDBOX_ENTRY_CLASS)
            clazz.getMethod(methodName, paramType).invoke(null, arg)
        }.getOrNull()

    companion object {
        /** Optional debug-only action interceptor for virtual devices; always null in release builds. */
        @Volatile
        internal var debugActionHandler: ((Context, GBDevice, String) -> Boolean)? = null

        private const val DEBUG_SANDBOX_ENTRY_CLASS =
            "nodomain.freeyourgadget.gadgetbridge.vitabridge.debug.VitaBridgeDevicesDebugEntry"
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")
        private const val TILE_GRID_TAG_PREFIX = "vb_tile_grid_"
        private const val KEY_EDITING_TILE_ADDRESS = "vb_tile_editing_address"
        private const val KEY_DRAFT_ADDRESSES = "vb_tile_draft_addresses"
        private const val KEY_DRAFT_IDS_PREFIX = "vb_tile_draft_ids_"
        private const val KEY_DRAFT_USES_DEFAULTS_PREFIX = "vb_tile_draft_defaults_"
        private const val KEY_DRAFT_DIRTY_PREFIX = "vb_tile_draft_dirty_"
    }
}

internal fun applyContrastingCardStrokes(root: View) {
    val ctx = root.context
    val contrasting = VitaBridgeUiMode.isContrastingSurfaces(ctx)
    val sheetColor = ContextCompat.getColor(ctx, R.color.vb_sheet)
    val strokeWidth = if (contrasting) VitaBridgeUiMode.dp(ctx, 1) else 0
    val strokeColor = if (contrasting) ContextCompat.getColor(ctx, R.color.vb_hair) else Color.TRANSPARENT
    applyContrastingCardStrokesWalk(root, sheetColor, strokeWidth, strokeColor)
}

private fun applyContrastingCardStrokesWalk(
    view: View,
    sheetColor: Int,
    strokeWidth: Int,
    strokeColor: Int,
) {
    if (view is MaterialCardView && view.cardBackgroundColor?.defaultColor == sheetColor) {
        view.strokeWidth = strokeWidth
        view.strokeColor = strokeColor
    }
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
            applyContrastingCardStrokesWalk(view.getChildAt(i), sheetColor, strokeWidth, strokeColor)
        }
    }
}

/**
 * Direction A empty state for the Devices tab, extracted from [VitaBridgeDevicesFragment] so it
 * can be exercised in isolation. Copy is brand-neutral: every Gadgetbridge wearable and scale
 * is covered by the pair / browse actions.
 */
internal object VitaBridgeDevicesEmptyState {
    const val BADGE_DP = 44
    const val ICON_DP = 22
    const val TITLE_SP = 15f
    const val SUBTITLE_SP = 13f

    fun build(ctx: Context, onAddDevice: () -> Unit, onSupportedDevices: () -> Unit): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }

        // 44dp teal-tint circle with the devices tab glyph in teal ink.
        val badge = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(BADGE_DP), dp(BADGE_DP))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(ctx, R.color.vb_teal_tint))
            }
        }
        badge.addView(
            ImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP), Gravity.CENTER)
                setImageResource(R.drawable.ic_vb_tab_devices)
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        )
        root.addView(badge)

        root.addView(
            TextView(ctx).apply {
                tag = "vb_devices_empty_title"
                text = ctx.getString(R.string.vb_devices_empty_title)
                textSize = TITLE_SP
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(16) }
            }
        )
        root.addView(
            TextView(ctx).apply {
                tag = "vb_devices_empty_subtitle"
                text = ctx.getString(R.string.vb_devices_empty_subtitle)
                textSize = SUBTITLE_SP
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6) }
            }
        )

        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(18) }
        }
        actions.addView(
            VitaBridgeButtons.rowCapsule(
                ctx,
                ctx.getText(R.string.vb_cd_add_device),
                tone = VitaBridgeButtons.Tone.PRIMARY,
                horizontalPaddingDp = 16,
                onClick = onAddDevice,
            )
        )
        actions.addView(
            VitaBridgeButtons.rowCapsule(
                ctx,
                ctx.getText(R.string.vb_devices_supported),
                tone = VitaBridgeButtons.Tone.SECONDARY,
                horizontalPaddingDp = 16,
                onClick = onSupportedDevices,
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(8) }
        )
        root.addView(actions)
        return root
    }
}
