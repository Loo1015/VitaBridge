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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.debug

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryInfoActivity
import nodomain.freeyourgadget.gadgetbridge.activities.debug.DebugActivityV2
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeBottomSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeFilterChips
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePageScaffold
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.BatterySegmentUiModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceSurfaceCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.HeaderRightAccessory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.StitchedHeaderUiModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.StitchedMultiBatteryUiModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.StitchedQuickControlUiModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.StitchedQuickOptionUiModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.StitchedTileGridCallbacks
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.StitchedTileUiModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceSurfaceTheme
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTileEditBar
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeStitchedGeometry
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeStitchedModuleViews
import java.util.Locale

/**
 * Interactive debug-only showcase for the Devices tab stitched micro-seam modules.
 *
 * Uses the exact production Layer 1 views and surface themes so developers can verify
 * Light / Dark / AMOLED / high-contrast borders, `上 2 下 1` tile geometry, drag reorder,
 * quick controls, multi-battery breakdowns, and header edge states without pairing hardware.
 */
class VitaBridgeDevicesSandboxActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private lateinit var bodyContainer: LinearLayout
    private lateinit var presetChips: VitaBridgeFilterChips.Handle
    private lateinit var editBar: VitaBridgeDeviceTileEditBar.Handle

    private var currentPreset: String = PRESET_ALL
    private var editingTiles: Boolean = false
    private var scaleWakeSecondsLeft: Int = 0
    private var disconnectedState: Boolean = true
    private var yieldState: Boolean = true

    // Audio quick control interactive state
    private var listeningMode: String = "anc"
    private var gamingMode: Boolean = false
    private var eqProfile: String = "balanced"
    private var transparencyLevel: Int = 3

    // Interactive wearable tiles (key list)
    private var wearableTileKeys: MutableList<String> = DEFAULT_WEARABLE_KEYS.toMutableList()
    private var alarmStateCycleIndex: Int = 2
    private val countdownJobs = mutableListOf<Job>()
    private var isDragging: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        currentPreset = intent?.getStringExtra(EXTRA_PRESET)
            ?.takeIf { it in ALL_PRESETS }
            ?: PRESET_ALL

        val themeBtn = VitaBridgeButtons.rowCapsule(
            this,
            getString(R.string.vb_dev_sandbox_appearance_btn),
            tone = VitaBridgeButtons.Tone.TONAL,
            horizontalPaddingDp = 12,
            onClick = {
                startActivity(
                    VitaBridgeSettingsGroupActivity.createIntent(
                        this,
                        VitaBridgeSettingsGroupActivity.MODE_APPEARANCE,
                    ),
                )
            },
        )

        val scaffold = VitaBridgePageScaffold.attach(
            activity = this,
            title = getString(R.string.vb_dev_sandbox_title),
            subtitle = getString(R.string.vb_dev_sandbox_subtitle),
            trailing = themeBtn,
        )
        content = scaffold.content
        content.setPadding(0, dp(4), 0, dp(96))

        val presetLabels = listOf(
            getString(R.string.vb_dev_sandbox_preset_all),
            getString(R.string.vb_dev_sandbox_preset_tiles),
            getString(R.string.vb_dev_sandbox_preset_audio),
            getString(R.string.vb_dev_sandbox_preset_edges),
        )
        presetChips = VitaBridgeFilterChips.build(
            context = this,
            labels = presetLabels,
            selectedIndex = ALL_PRESETS.indexOf(currentPreset).coerceAtLeast(0),
        ) { index ->
            currentPreset = ALL_PRESETS.getOrElse(index) { PRESET_ALL }
            editingTiles = false
            renderPreset()
        }
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = true
            setPadding(dp(16), dp(4), dp(16), dp(10))
            addView(presetChips.root)
        }
        content.addView(
            chipScroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        content.addView(bodyContainer)

        editBar = VitaBridgeDeviceTileEditBar.create(
            context = this,
            onReset = {
                wearableTileKeys = DEFAULT_WEARABLE_KEYS.toMutableList()
                Toast.makeText(this, R.string.vb_dev_sandbox_reset_hint, Toast.LENGTH_SHORT).show()
                renderPreset()
            },
            onDone = {
                editingTiles = false
                Toast.makeText(this, R.string.vb_dev_sandbox_saved_hint, Toast.LENGTH_SHORT).show()
                renderPreset()
            },
        )
        val decorContent = findViewById<FrameLayout>(android.R.id.content)
        val barLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        ).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
            bottomMargin = dp(16)
        }
        decorContent.addView(editBar.root, barLp)
        ViewCompat.setOnApplyWindowInsetsListener(editBar.root) { v, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val lp = v.layoutParams as? FrameLayout.LayoutParams
            if (lp != null && lp.bottomMargin != dp(16) + navBottom) {
                lp.bottomMargin = dp(16) + navBottom
                v.layoutParams = lp
            }
            insets
        }

        renderPreset()
    }

    override fun onResume() {
        super.onResume()
        renderPreset()
    }

    override fun onDestroy() {
        cancelCountdowns()
        super.onDestroy()
    }

    private fun cancelCountdowns() {
        countdownJobs.forEach { it.cancel() }
        countdownJobs.clear()
    }

    private fun renderPreset() {
        cancelCountdowns()
        bodyContainer.removeAllViews()
        presetChips.setSelectedIndex(ALL_PRESETS.indexOf(currentPreset).coerceAtLeast(0))

        when (currentPreset) {
            PRESET_ALL -> renderAllEcosystem()
            PRESET_TILES -> renderTilesAndEdit()
            PRESET_AUDIO -> renderAudioMatrix()
            PRESET_EDGES -> renderEdgeStates()
        }

        bodyContainer.addView(buildQuickToolsCard())
        VitaBridgeDeviceTileEditBar.update(
            editBar,
            visible = editingTiles,
            deviceName = "Smart Band Pro",
        )
    }

    private fun renderAllEcosystem() {
        bodyContainer.addView(
            buildWearableInteractiveModule(
                topMarginDp = 4,
                title = "Smart Band Pro",
                batteryPercent = 82,
            ),
        )
        bodyContainer.addView(buildDisconnectedWearableModule(topMarginDp = 16))
        bodyContainer.addView(
            buildAudioModule(
                topMarginDp = 16,
                title = "Open ANC Earbuds Pro",
                batteryPercent = 83,
                includeAllControls = false,
                segments = listOf(
                    BatterySegmentUiModel("L", 90),
                    BatterySegmentUiModel("R", 100),
                    BatterySegmentUiModel("Case", 82),
                ),
                tiles = listOf(
                    sandboxTile("settings"),
                    sandboxTile("find"),
                ),
            ),
        )
        bodyContainer.addView(
            buildScaleModule(
                topMarginDp = 16,
                title = "Smart Body Scale S400",
                caption = "Last weigh-in: Today, 07:45",
                forceCountdownSeconds = null,
            ),
        )
        bodyContainer.addView(buildSectionLabel(getString(R.string.vb_dev_sandbox_alarm_states_header)))
        bodyContainer.addView(buildAlarmCountStatesPreview(topMarginDp = 4))
    }

    private fun renderTilesAndEdit() {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val counts = listOf(6, 5, 4, 3, 2, 1, 0)
        counts.forEachIndexed { idx, count ->
            val label = when (count) {
                5 -> getString(R.string.vb_dev_sandbox_count_chip_5)
                3 -> getString(R.string.vb_dev_sandbox_count_chip_3)
                else -> getString(R.string.vb_dev_sandbox_count_chip, count)
            }
            val active = wearableTileKeys.size == count
            bar.addView(
                VitaBridgeButtons.rowCapsule(
                    this,
                    label,
                    tone = if (active) VitaBridgeButtons.Tone.PRIMARY else VitaBridgeButtons.Tone.SECONDARY,
                    horizontalPaddingDp = 12,
                    onClick = {
                        wearableTileKeys = ALL_SANDBOX_TILE_KEYS.take(count).toMutableList()
                        renderPreset()
                    },
                ).apply {
                    if (idx > 0) {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { marginStart = dp(6) }
                    }
                },
            )
        }
        bar.addView(
            VitaBridgeButtons.rowCapsule(
                this,
                getString(if (editingTiles) R.string.vb_dev_sandbox_exit_edit else R.string.vb_dev_sandbox_enter_edit),
                tone = VitaBridgeButtons.Tone.TONAL,
                horizontalPaddingDp = 12,
                onClick = {
                    editingTiles = !editingTiles
                    renderPreset()
                },
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = dp(8) }
            },
        )
        bodyContainer.addView(
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                clipChildren = true
                setPadding(dp(16), dp(2), dp(16), dp(10))
                addView(bar)
            },
        )

        bodyContainer.addView(
            buildWearableInteractiveModule(
                topMarginDp = 4,
                title = "Smart Band Pro",
                batteryPercent = 82,
            ),
        )

        bodyContainer.addView(buildSectionLabel(getString(R.string.vb_dev_sandbox_ref_header)))
        bodyContainer.addView(
            buildStaticPreviewModule(
                topMarginDp = 4,
                category = DeviceSurfaceCategory.WEARABLE,
                iconRes = R.drawable.ic_vb_tab_devices,
                title = "Preview · 3 tiles (2+1)",
                caption = "Last sync: Today, 12:32",
                batteryPercent = 76,
                tiles = listOf(sandboxTile("alarms"), sandboxTile("watchfaces"), sandboxTile("find")),
            ),
        )
        bodyContainer.addView(
            buildStaticPreviewModule(
                topMarginDp = 16,
                category = DeviceSurfaceCategory.SCALE,
                iconRes = R.drawable.ic_vb_scale,
                title = "Preview · 1 tile (full width)",
                caption = "Last weigh-in: Today, 07:45",
                batteryPercent = 94,
                tiles = listOf(sandboxTile("battery")),
            ),
        )
        bodyContainer.addView(buildSectionLabel(getString(R.string.vb_dev_sandbox_alarm_states_header)))
        bodyContainer.addView(buildAlarmCountStatesPreview(topMarginDp = 4))
    }

    private fun renderAudioMatrix() {
        bodyContainer.addView(
            buildAudioModule(
                topMarginDp = 4,
                title = "Open ANC Earbuds Pro",
                batteryPercent = 83,
                includeAllControls = true,
                segments = listOf(
                    BatterySegmentUiModel("L", 90),
                    BatterySegmentUiModel("R", 100),
                    BatterySegmentUiModel("Case", 82),
                ),
                tiles = listOf(sandboxTile("settings"), sandboxTile("find")),
            ),
        )
        bodyContainer.addView(
            buildAudioModule(
                topMarginDp = 16,
                title = "Sport Open-Ear Buds (2-way)",
                batteryPercent = 51,
                includeAllControls = false,
                segments = listOf(
                    BatterySegmentUiModel("L", 14),
                    BatterySegmentUiModel("R", 88),
                ),
                tiles = listOf(sandboxTile("alarms"), sandboxTile("settings"), sandboxTile("find")),
            ),
        )
    }

    private fun renderEdgeStates() {
        // 1. Long device name + 12% low battery + 3 tiles (2+1)
        bodyContainer.addView(
            buildStaticPreviewModule(
                topMarginDp = 4,
                category = DeviceSurfaceCategory.WEARABLE,
                iconRes = R.drawable.ic_vb_tab_devices,
                title = "Ultra-Long Multi-Word Smart Watch Pro Titanium Edition 47mm",
                caption = "Last sync: Yesterday, 23:58",
                batteryPercent = 12,
                tiles = listOf(sandboxTile("alarms"), sandboxTile("watchfaces"), sandboxTile("battery")),
            ),
        )

        // 2. Connecting spinner + 0 tiles (solo 22dp corners)
        val connectingColors = VitaBridgeDeviceSurfaceTheme.resolve(this, DeviceSurfaceCategory.WEARABLE)
        val connectingModule = VitaBridgeStitchedModuleViews.buildModuleContainer(this, topMarginDp = 16)
        connectingModule.addView(
            VitaBridgeStitchedModuleViews.buildStitchedHeader(
                context = this,
                model = StitchedHeaderUiModel(
                    title = "Health Ring Gen 3",
                    iconRes = R.drawable.ic_vb_tab_devices,
                    showSpinner = true,
                    lampKind = VitaBridgeStatusLampView.Kind.IDLE,
                    lampText = "Connecting…",
                    caption = "Waiting for Bluetooth handshake",
                    rightAccessory = HeaderRightAccessory.ChevronOnly,
                    onClick = { showTap("Health Ring Gen 3") },
                ),
                colors = connectingColors,
                corners = VitaBridgeStitchedGeometry.headerCorners(hasContentBelow = false),
            ),
        )
        bodyContainer.addView(connectingModule)

        // 3. Disconnected wearable with interactive Connect pill
        bodyContainer.addView(buildDisconnectedWearableModule(topMarginDp = 16))

        // 4. Bluetooth Yield state with interactive Resume pill + 1 tile
        val yieldColors = VitaBridgeDeviceSurfaceTheme.resolve(this, DeviceSurfaceCategory.AUDIO)
        val yieldModule = VitaBridgeStitchedModuleViews.buildModuleContainer(this, topMarginDp = 16)
        val yieldTiles = listOf(sandboxTile("details"))
        yieldModule.addView(
            VitaBridgeStitchedModuleViews.buildStitchedHeader(
                context = this,
                model = StitchedHeaderUiModel(
                    title = "Studio Headphones",
                    iconRes = R.drawable.ic_vb_headphones,
                    showSpinner = false,
                    lampKind = if (yieldState) VitaBridgeStatusLampView.Kind.WARN else VitaBridgeStatusLampView.Kind.OK,
                    lampText = if (yieldState) "BT Yielded" else "Connected",
                    caption = if (yieldState) "Paused for vendor app" else "Last sync: Just now",
                    rightAccessory = if (yieldState) {
                        HeaderRightAccessory.ActionPill(
                            label = "Resume",
                            tone = VitaBridgeButtons.Tone.PRIMARY,
                            onClick = {
                                yieldState = false
                                renderPreset()
                            },
                        )
                    } else {
                        HeaderRightAccessory.BatteryIndicator(74, onClick = { openPreviewBattery(earbuds = true, batteryPercent = 74) })
                    },
                    onClick = {
                        yieldState = !yieldState
                        renderPreset()
                    },
                ),
                colors = yieldColors,
                corners = VitaBridgeStitchedGeometry.headerCorners(hasContentBelow = true),
            ),
        )
        VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = this,
            tiles = yieldTiles,
            editing = false,
            maxSlots = VitaBridgeStitchedGeometry.MAX_TILE_SLOTS,
            isLastSection = true,
            colors = yieldColors,
            callbacks = simpleTileCallbacks(),
        )?.let(yieldModule::addView)
        bodyContainer.addView(yieldModule)

        // 5. Scale active listening countdown
        bodyContainer.addView(
            buildScaleModule(
                topMarginDp = 16,
                title = "Smart Body Scale S400",
                caption = "Listening for weigh-in broadcast",
                forceCountdownSeconds = 278,
            ),
        )
    }

    private fun buildWearableInteractiveModule(
        topMarginDp: Int,
        title: String,
        batteryPercent: Int,
    ): View {
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(this, DeviceSurfaceCategory.WEARABLE)
        val module = VitaBridgeStitchedModuleViews.buildModuleContainer(this, topMarginDp)
        val tiles = wearableTileKeys.map(::sandboxTile)
        val hasTiles = editingTiles || tiles.isNotEmpty()
        module.addView(
            VitaBridgeStitchedModuleViews.buildStitchedHeader(
                context = this,
                model = StitchedHeaderUiModel(
                    title = title,
                    iconRes = R.drawable.ic_vb_tab_devices,
                    showSpinner = false,
                    lampKind = VitaBridgeStatusLampView.Kind.OK,
                    lampText = "Connected",
                    caption = "Last sync: Today, 12:32",
                    rightAccessory = HeaderRightAccessory.BatteryIndicator(batteryPercent, onClick = { openPreviewBattery(earbuds = false, batteryPercent = batteryPercent) }),
                    onClick = { showTap(title) },
                ),
                colors = colors,
                corners = VitaBridgeStitchedGeometry.headerCorners(hasContentBelow = hasTiles),
            ),
        )
        VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = this,
            tiles = tiles,
            editing = editingTiles,
            maxSlots = VitaBridgeStitchedGeometry.MAX_TILE_SLOTS,
            isLastSection = true,
            colors = colors,
            callbacks = StitchedTileGridCallbacks(
                onClick = { key ->
                    if (key == "alarms") {
                        alarmStateCycleIndex = (alarmStateCycleIndex + 1) % 3
                        renderPreset()
                    } else {
                        showTap(sandboxTile(key).title)
                    }
                },
                onRemove = { key ->
                    wearableTileKeys.remove(key)
                    renderPreset()
                },
                onAdd = { showAddTileSheet() },
                onMove = { from, to ->
                    if (from !in wearableTileKeys.indices || to !in wearableTileKeys.indices || from == to) {
                        false
                    } else {
                        val moved = wearableTileKeys.removeAt(from)
                        wearableTileKeys.add(to, moved)
                        true
                    }
                },
                onLongPressEdit = {
                    if (!editingTiles) {
                        editingTiles = true
                        renderPreset()
                    }
                },
                onDragStateChanged = { dragging ->
                    isDragging = dragging
                },
            ),
        )?.let(module::addView)
        return module
    }

    private fun buildAudioModule(
        topMarginDp: Int,
        title: String,
        batteryPercent: Int,
        includeAllControls: Boolean,
        segments: List<BatterySegmentUiModel>,
        tiles: List<StitchedTileUiModel>,
    ): View {
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(this, DeviceSurfaceCategory.AUDIO)
        val module = VitaBridgeStitchedModuleViews.buildModuleContainer(this, topMarginDp)
        module.addView(
            VitaBridgeStitchedModuleViews.buildStitchedHeader(
                context = this,
                model = StitchedHeaderUiModel(
                    title = title,
                    iconRes = R.drawable.ic_vb_earbuds,
                    showSpinner = false,
                    lampKind = VitaBridgeStatusLampView.Kind.OK,
                    lampText = "Connected",
                    caption = "Last sync: Today, 12:30",
                    rightAccessory = HeaderRightAccessory.BatteryIndicator(batteryPercent, onClick = { openPreviewBattery(earbuds = true, batteryPercent = batteryPercent) }),
                    onClick = { showTap(title) },
                ),
                colors = colors,
                corners = VitaBridgeStitchedGeometry.headerCorners(hasContentBelow = true),
            ),
        )

        val modeLabel = when (listeningMode) {
            "anc" -> "Adaptive ANC"
            "transparency" -> "Transparency"
            else -> "Normal"
        }
        val controls = buildList<StitchedQuickControlUiModel> {
            add(
                StitchedQuickControlUiModel.ToggleGroup(
                    id = "listening_mode",
                    title = "Listening mode",
                    iconRes = R.drawable.ic_vb_headphones,
                    options = listOf(
                        StitchedQuickOptionUiModel("anc", "ANC", R.drawable.ic_vb_headphones),
                        StitchedQuickOptionUiModel("normal", "Normal", R.drawable.ic_vb_person),
                        StitchedQuickOptionUiModel("transparency", "Aware", R.drawable.ic_vb_bell),
                    ),
                    selectedValue = listeningMode,
                    currentLabel = modeLabel,
                    onSelect = { selected ->
                        listeningMode = selected
                        renderPreset()
                    },
                ),
            )
            if (includeAllControls) {
                add(
                    StitchedQuickControlUiModel.SwitchControl(
                        id = "gaming_mode",
                        title = "Low-latency gaming mode",
                        iconRes = R.drawable.ic_vb_bolt,
                        checked = gamingMode,
                        onChange = { checked ->
                            gamingMode = checked
                            showTap("Gaming mode: $checked")
                        },
                    ),
                )
                val eqOptions = listOf(
                    StitchedQuickOptionUiModel("balanced", "Balanced"),
                    StitchedQuickOptionUiModel("bass", "Bass Boost"),
                    StitchedQuickOptionUiModel("vocal", "Vocal"),
                    StitchedQuickOptionUiModel("acoustic", "Acoustic"),
                )
                val currentEqLabel = eqOptions.firstOrNull { it.value == eqProfile }?.label ?: "Balanced"
                add(
                    StitchedQuickControlUiModel.PickerControl(
                        id = "eq_profile",
                        title = "EQ sound profile",
                        iconRes = R.drawable.ic_vb_sliders,
                        options = eqOptions,
                        selectedValue = eqProfile,
                        currentLabel = currentEqLabel,
                        onSelect = { picked ->
                            eqProfile = picked
                            renderPreset()
                        },
                    ),
                )
                add(
                    StitchedQuickControlUiModel.SliderControl(
                        id = "transparency_level",
                        title = "Transparency level",
                        iconRes = R.drawable.ic_vb_bell,
                        min = 1,
                        max = 5,
                        step = 1,
                        value = transparencyLevel,
                        formattedValue = "$transparencyLevel / 5",
                        formatValue = { "$it / 5" },
                        onChange = { v -> transparencyLevel = v },
                    ),
                )
            }
        }
        controls.forEach { qc ->
            module.addView(
                VitaBridgeStitchedModuleViews.buildStitchedQuickControl(
                    context = this,
                    model = qc,
                    colors = colors,
                    corners = VitaBridgeStitchedGeometry.fullWidthBlockCorners(isLastInGroup = false),
                ),
            )
        }

        val hasTiles = tiles.isNotEmpty()
        module.addView(
            VitaBridgeStitchedModuleViews.buildStitchedMultiBattery(
                context = this,
                model = StitchedMultiBatteryUiModel(
                    title = "Battery",
                    segments = segments,
                    onClick = { showTap("$title Battery") },
                ),
                colors = colors,
                corners = VitaBridgeStitchedGeometry.fullWidthBlockCorners(isLastInGroup = !hasTiles),
            ),
        )
        VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = this,
            tiles = tiles,
            editing = false,
            maxSlots = VitaBridgeStitchedGeometry.MAX_TILE_SLOTS,
            isLastSection = true,
            colors = colors,
            callbacks = simpleTileCallbacks(),
        )?.let(module::addView)
        return module
    }

    private fun buildScaleModule(
        topMarginDp: Int,
        title: String,
        caption: String,
        forceCountdownSeconds: Int?,
    ): View {
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(this, DeviceSurfaceCategory.SCALE)
        val module = VitaBridgeStitchedModuleViews.buildModuleContainer(this, topMarginDp)
        val activeSeconds = forceCountdownSeconds ?: scaleWakeSecondsLeft
        val listening = activeSeconds > 0
        val rightAccessory = if (listening) {
            HeaderRightAccessory.CountdownPill(
                initialText = formatCountdown(activeSeconds),
                onClick = {
                    if (forceCountdownSeconds == null) {
                        scaleWakeSecondsLeft = 0
                        renderPreset()
                    } else {
                        showTap("Scale listening")
                    }
                },
                onBindLamp = { lamp ->
                    lamp.setLamp(VitaBridgeStatusLampView.Kind.ACTIVE, formatCountdown(activeSeconds))
                    val job = lifecycleScope.launch {
                        var left = activeSeconds
                        while (left > 0) {
                            delay(1_000L)
                            left--
                            if (forceCountdownSeconds == null) {
                                scaleWakeSecondsLeft = left
                            }
                            if (left > 0) {
                                lamp.setLamp(VitaBridgeStatusLampView.Kind.ACTIVE, formatCountdown(left))
                            } else if (forceCountdownSeconds == null) {
                                renderPreset()
                            }
                        }
                    }
                    countdownJobs += job
                },
            )
        } else {
            HeaderRightAccessory.ActionPill(
                label = "Wake",
                tone = VitaBridgeButtons.Tone.TONAL,
                onClick = {
                    scaleWakeSecondsLeft = 300
                    renderPreset()
                },
            )
        }
        module.addView(
            VitaBridgeStitchedModuleViews.buildStitchedHeader(
                context = this,
                model = StitchedHeaderUiModel(
                    title = title,
                    iconRes = R.drawable.ic_vb_scale,
                    showSpinner = false,
                    lampKind = if (listening) VitaBridgeStatusLampView.Kind.ACTIVE else VitaBridgeStatusLampView.Kind.IDLE,
                    lampText = if (listening) "Listening" else "Stand-by",
                    caption = caption,
                    rightAccessory = rightAccessory,
                    onClick = { showTap(title) },
                ),
                colors = colors,
                corners = VitaBridgeStitchedGeometry.headerCorners(hasContentBelow = true),
            ),
        )
        VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = this,
            tiles = listOf(sandboxTile("power"), sandboxTile("details")),
            editing = false,
            maxSlots = VitaBridgeStitchedGeometry.MAX_TILE_SLOTS,
            isLastSection = true,
            colors = colors,
            callbacks = simpleTileCallbacks(),
        )?.let(module::addView)
        return module
    }

    private fun buildDisconnectedWearableModule(topMarginDp: Int): View {
        val discColors = VitaBridgeDeviceSurfaceTheme.resolve(this, DeviceSurfaceCategory.WEARABLE)
        val discModule = VitaBridgeStitchedModuleViews.buildModuleContainer(this, topMarginDp = topMarginDp)
        val discTiles = listOf(sandboxTile("details"), sandboxTile("settings"))
        discModule.addView(
            VitaBridgeStitchedModuleViews.buildStitchedHeader(
                context = this,
                model = StitchedHeaderUiModel(
                    title = "Classic Watch GT",
                    iconRes = R.drawable.ic_vb_tab_devices,
                    showSpinner = false,
                    lampKind = if (disconnectedState) VitaBridgeStatusLampView.Kind.OFF else VitaBridgeStatusLampView.Kind.OK,
                    lampText = if (disconnectedState) "Disconnected" else "Connected",
                    caption = "Last sync: 2 days ago",
                    rightAccessory = if (disconnectedState) {
                        HeaderRightAccessory.ActionPill(
                            label = getString(R.string.vb_devices_action_connect),
                            iconRes = R.drawable.ic_vb_link,
                            tone = VitaBridgeButtons.Tone.PRIMARY,
                            onClick = {
                                disconnectedState = false
                                renderPreset()
                            },
                        )
                    } else {
                        HeaderRightAccessory.BatteryIndicator(
                            percent = 68,
                            onClick = { openPreviewBattery(earbuds = false, batteryPercent = 68) },
                        )
                    },
                    onClick = {
                        disconnectedState = !disconnectedState
                        renderPreset()
                    },
                ),
                colors = discColors,
                corners = VitaBridgeStitchedGeometry.headerCorners(hasContentBelow = true),
            ),
        )
        VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = this,
            tiles = discTiles,
            editing = false,
            maxSlots = VitaBridgeStitchedGeometry.MAX_TILE_SLOTS,
            isLastSection = true,
            colors = discColors,
            callbacks = simpleTileCallbacks(),
        )?.let(discModule::addView)
        return discModule
    }

    private fun openPreviewBattery(earbuds: Boolean, batteryPercent: Int) {
        VitaBridgeDebugPreviewData.attachMemoryHooks()
        val dev = if (earbuds) {
            GBDevice(
                "00:DB:00:00:00:22",
                "Galaxy Buds Pro",
                "Galaxy Buds Pro (Mock)",
                null,
                DeviceType.GALAXY_BUDS_PRO,
            ).apply {
                state = GBDevice.State.INITIALIZED
                firmwareVersion = "R190XXU0AWA5"
                model = "SM-R190"
                setBatteryLevel(batteryPercent, 0)
                setBatteryVoltage(4.10f, 0)
                setBatteryState(BatteryState.BATTERY_NORMAL, 0)
                setBatteryLevel(90, 1)
                setBatteryState(BatteryState.BATTERY_NORMAL, 1)
                setBatteryVoltage(4.15f, 1)
                setBatteryLevel(96, 2)
                setBatteryState(BatteryState.BATTERY_NORMAL, 2)
                setBatteryVoltage(4.18f, 2)
            }
        } else {
            GBDevice(
                "00:DB:00:00:00:10",
                "HONOR Band 10",
                "HONOR Band 10 (Mock)",
                null,
                DeviceType.HONORBAND10,
            ).apply {
                state = GBDevice.State.INITIALIZED
                firmwareVersion = "19.0.0.96"
                model = "Venice-B39S"
                setBatteryLevel(batteryPercent, 0)
                setBatteryVoltage(4.02f, 0)
                setBatteryState(BatteryState.BATTERY_NORMAL, 0)
            }
        }
        startActivity(
            Intent(this, BatteryInfoActivity::class.java)
                .putExtra(GBDevice.EXTRA_DEVICE, dev)
                .putExtra(GBDevice.BATTERY_INDEX, 0),
        )
    }

    private fun buildAlarmCountStatesPreview(topMarginDp: Int): View =
        buildStaticPreviewModule(
            topMarginDp = topMarginDp,
            category = DeviceSurfaceCategory.WEARABLE,
            iconRes = R.drawable.ic_vb_bell,
            title = getString(R.string.vb_dev_sandbox_alarm_states_title),
            caption = "Last sync: Today, 12:32",
            batteryPercent = 82,
            tiles = listOf(
                StitchedTileUiModel(
                    key = "alarms_none",
                    title = getString(R.string.vb_devices_alarm),
                    subtitle = getString(R.string.vb_dev_sandbox_alarm_none),
                    iconRes = R.drawable.ic_vb_bell,
                ),
                StitchedTileUiModel(
                    key = "alarms_all_off",
                    title = getString(R.string.vb_devices_alarm),
                    subtitle = getString(R.string.vb_dev_sandbox_alarm_all_off),
                    iconRes = R.drawable.ic_vb_bell,
                ),
                StitchedTileUiModel(
                    key = "alarms_partial",
                    title = getString(R.string.vb_devices_alarm),
                    subtitle = getString(R.string.vb_dev_sandbox_alarm_partial),
                    expandedSubtitle = getString(R.string.vb_dev_sandbox_alarm_partial_expanded),
                    iconRes = R.drawable.ic_vb_bell,
                ),
            ),
        )

    private fun buildStaticPreviewModule(
        topMarginDp: Int,
        category: DeviceSurfaceCategory,
        iconRes: Int,
        title: String,
        caption: String,
        batteryPercent: Int,
        tiles: List<StitchedTileUiModel>,
    ): View {
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(this, category)
        val module = VitaBridgeStitchedModuleViews.buildModuleContainer(this, topMarginDp)
        module.addView(
            VitaBridgeStitchedModuleViews.buildStitchedHeader(
                context = this,
                model = StitchedHeaderUiModel(
                    title = title,
                    iconRes = iconRes,
                    showSpinner = false,
                    lampKind = VitaBridgeStatusLampView.Kind.OK,
                    lampText = "Connected",
                    caption = caption,
                    rightAccessory = HeaderRightAccessory.BatteryIndicator(batteryPercent, onClick = { openPreviewBattery(earbuds = false, batteryPercent = batteryPercent) }),
                    onClick = { showTap(title) },
                ),
                colors = colors,
                corners = VitaBridgeStitchedGeometry.headerCorners(hasContentBelow = tiles.isNotEmpty()),
            ),
        )
        VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = this,
            tiles = tiles,
            editing = false,
            maxSlots = VitaBridgeStitchedGeometry.MAX_TILE_SLOTS,
            isLastSection = true,
            colors = colors,
            callbacks = simpleTileCallbacks(),
        )?.let(module::addView)
        return module
    }

    private fun buildQuickToolsCard(): View {
        val (card, rows) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.SURFACE)
        card.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
            topMargin = dp(20)
        }
        rows.addView(
            TextView(this).apply {
                text = getString(R.string.vb_dev_sandbox_tools_header)
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeDevicesSandboxActivity, R.color.vb_ink3))
                setPadding(dp(16), dp(14), dp(16), dp(4))
            },
        )
        rows.addView(
            VitaBridgeRows.row(
                context = this,
                title = getString(R.string.vb_dev_sandbox_appearance),
                subtitle = getString(R.string.vb_dev_sandbox_appearance_sub),
                badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_sliders, R.color.vb_teal_ink, R.color.vb_teal_tint),
                showChevron = true,
                onClick = {
                    startActivity(
                        VitaBridgeSettingsGroupActivity.createIntent(
                            this,
                            VitaBridgeSettingsGroupActivity.MODE_APPEARANCE,
                        ),
                    )
                },
            ).root,
        )
        rows.addView(VitaBridgeSurfaces.divider(this))
        rows.addView(
            VitaBridgeRows.row(
                context = this,
                title = getString(R.string.vb_dev_sandbox_upstream_debug),
                subtitle = getString(R.string.vb_dev_sandbox_upstream_debug_sub),
                badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_code, R.color.vb_ink2, R.color.vb_sunk),
                showChevron = true,
                onClick = { startActivity(Intent(this, DebugActivityV2::class.java)) },
            ).root,
        )
        return card
    }

    private fun buildSectionLabel(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@VitaBridgeDevicesSandboxActivity, R.color.vb_ink3))
            setPadding(dp(20), dp(18), dp(20), dp(6))
        }

    private fun showAddTileSheet() {
        val sheet = VitaBridgeBottomSheet.create(
            context = this,
            title = getString(R.string.vb_dev_sandbox_pick_tile_title),
            subtitle = getString(R.string.vb_dev_sandbox_pick_tile_sub),
            scrollable = true,
        )
        val (card, rows) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.NESTED)
        val selected = wearableTileKeys.toSet()
        val full = selected.size >= VitaBridgeStitchedGeometry.MAX_TILE_SLOTS
        ALL_SANDBOX_TILE_KEYS.forEachIndexed { index, key ->
            if (index > 0) rows.addView(VitaBridgeSurfaces.divider(this))
            val tile = sandboxTile(key)
            val already = key in selected
            rows.addView(
                VitaBridgeRows.row(
                    context = this,
                    title = tile.title,
                    subtitle = tile.subtitle,
                    badge = VitaBridgeRows.IconBadge(
                        iconRes = tile.iconRes,
                        iconColorRes = if (already) R.color.vb_ink3 else R.color.vb_teal_ink,
                        bgColorRes = if (already) R.color.vb_sunk else R.color.vb_teal_tint,
                    ),
                    showChevron = false,
                    enabled = !already && !full,
                    onClick = {
                        wearableTileKeys.add(key)
                        sheet.dialog.dismiss()
                        renderPreset()
                    },
                ).root,
            )
        }
        sheet.body.addView(card)
        sheet.show()
    }

    private fun sandboxTile(key: String): StitchedTileUiModel = when (key) {
        "alarms" -> {
            val subtitle = when (alarmStateCycleIndex) {
                0 -> getString(R.string.vb_dev_sandbox_alarm_none)
                1 -> getString(R.string.vb_dev_sandbox_alarm_all_off)
                else -> getString(R.string.vb_dev_sandbox_alarm_partial)
            }
            val expanded = if (alarmStateCycleIndex == 2) {
                getString(R.string.vb_dev_sandbox_alarm_partial_expanded)
            } else {
                null
            }
            StitchedTileUiModel(
                key = "alarms",
                title = getString(R.string.vb_devices_alarm),
                subtitle = subtitle,
                expandedSubtitle = expanded,
                iconRes = R.drawable.ic_vb_bell,
            )
        }
        "watchfaces" -> StitchedTileUiModel(
            key = "watchfaces",
            title = getString(R.string.vb_devices_watchface_center),
            subtitle = "Customise watch face",
            iconRes = R.drawable.ic_vb_watchface,
        )
        "find" -> StitchedTileUiModel(
            key = "find",
            title = getString(R.string.vb_devices_find),
            subtitle = "Ring or vibrate",
            iconRes = R.drawable.ic_vb_find,
        )
        "battery" -> StitchedTileUiModel(
            key = "battery",
            title = getString(R.string.vb_devices_tiles_battery),
            subtitle = "82% · ~12d",
            expandedSubtitle = "82% · Last charged 4d ago",
            iconRes = R.drawable.ic_vb_battery,
            progressFraction = 0.82f,
        )
        "widgets" -> StitchedTileUiModel(
            key = "widgets",
            title = getString(R.string.vb_devices_tiles_widgets),
            subtitle = getString(R.string.vb_devices_tiles_widgets_sub),
            iconRes = R.drawable.ic_dashboard,
        )
        "display_items" -> StitchedTileUiModel(
            key = "display_items",
            title = getString(R.string.vb_devices_tiles_display_items),
            subtitle = getString(R.string.vb_devices_tiles_display_items_sub),
            iconRes = R.drawable.ic_vb_edit,
        )
        "calendar" -> StitchedTileUiModel(
            key = "calendar",
            title = getString(R.string.vb_devices_tiles_calendar),
            subtitle = getString(R.string.vb_devices_tiles_calendar_sub),
            iconRes = R.drawable.ic_vb_cal,
        )
        "notifications" -> StitchedTileUiModel(
            key = "notifications",
            title = getString(R.string.vb_devices_tiles_device_notifications),
            subtitle = getString(R.string.vb_devices_tiles_device_notifications_sub),
            iconRes = R.drawable.ic_notifications,
        )
        "settings" -> StitchedTileUiModel(
            key = "settings",
            title = getString(R.string.vb_devices_tiles_reminders),
            subtitle = "Vibration & alerts",
            iconRes = R.drawable.ic_vb_sliders,
        )
        "power" -> StitchedTileUiModel(
            key = "power",
            title = getString(R.string.vb_devices_tiles_wake_scale),
            subtitle = "On-demand wake",
            iconRes = R.drawable.ic_vb_bolt,
        )
        else -> StitchedTileUiModel(
            key = "details",
            title = getString(R.string.vb_devices_tiles_sync_now),
            subtitle = "Manual sync",
            iconRes = R.drawable.ic_vb_sync,
        )
    }

    private fun simpleTileCallbacks() = StitchedTileGridCallbacks(
        onClick = { key -> showTap(sandboxTile(key).title) },
        onRemove = {},
        onAdd = {},
        onMove = { _, _ -> false },
    )

    private fun showTap(label: String) {
        Toast.makeText(
            this,
            getString(R.string.vb_dev_sandbox_clicked_toast, label),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun formatCountdown(seconds: Int): String =
        String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)

    private fun dp(value: Int): Int = VitaBridgeUiMode.dp(this, value)

    companion object {
        const val EXTRA_PRESET = "vb_dev_sandbox_preset"
        const val PRESET_ALL = "all"
        const val PRESET_TILES = "tiles"
        const val PRESET_AUDIO = "audio"
        const val PRESET_EDGES = "edges"
        private val ALL_PRESETS = listOf(PRESET_ALL, PRESET_TILES, PRESET_AUDIO, PRESET_EDGES)
        private val DEFAULT_WEARABLE_KEYS = listOf("alarms", "watchfaces", "find", "battery")
        private val ALL_SANDBOX_TILE_KEYS = listOf(
            "alarms",
            "watchfaces",
            "find",
            "battery",
            "widgets",
            "display_items",
            "calendar",
            "notifications",
            "settings",
            "details",
        )

        fun createIntent(context: Context, preset: String = PRESET_ALL): Intent =
            Intent(context, VitaBridgeDevicesSandboxActivity::class.java).apply {
                putExtra(EXTRA_PRESET, preset)
            }
    }
}
