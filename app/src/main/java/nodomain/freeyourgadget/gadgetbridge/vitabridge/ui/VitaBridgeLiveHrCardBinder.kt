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

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.RealtimeHeartRateMode
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeLiveHeartRateController
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeLiveHeartRateController.LiveHrState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeThrottledLiveHrTransport
import java.util.Locale

/**
 * Owns the Direction A live heart rate strip and its binding to [VitaBridgeLiveHeartRateController].
 *
 * The activity only decides *whether* to show the card; all view/state wiring stays here so the
 * protocol layer and the metric detail screen remain brand-neutral and slim.
 */
class VitaBridgeLiveHrCardBinder(
    private val context: Context,
    private val onOpenHrvQuickTest: (() -> Unit)? = null,
) {
    private val controller = VitaBridgeLiveHeartRateController(
        nowMs = { System.currentTimeMillis() },
        transport = VitaBridgeThrottledLiveHrTransport(
            nowMs = { System.currentTimeMillis() },
            onSetRealtimeEnabled = { enabled ->
                serviceForBoundDevice().onEnableRealtimeHeartRateMeasurement(enabled)
            },
            onRequestOneShot = {
                serviceForBoundDevice().onHeartRateTest()
            },
        ),
    )

    private fun serviceForBoundDevice() = device?.let { GBApplication.deviceService(it) }
        ?: GBApplication.deviceService()
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            controller.onTick()
            renderState()
            if (controller.state is LiveHrState.CONNECTING || controller.state is LiveHrState.STREAMING) {
                handler.postDelayed(this, TICK_INTERVAL_MS)
            }
        }
    }

    private val numberFont by lazy {
        runCatching { ResourcesCompat.getFont(context, R.font.vb_num_bold) }.getOrNull()
    }
    private val root: LinearLayout = buildView()
    private lateinit var lamp: VitaBridgeStatusLampView
    private lateinit var bpmText: TextView
    private lateinit var statsText: TextView
    private lateinit var action: FrameLayout
    private lateinit var hrvAction: FrameLayout
    private var actionMode: ActionMode = ActionMode.START

    /** The compact live-sampling strip view placed below the day preview card. */
    val view: View get() = root

    /** Currently bound device, or null when the card is hidden. */
    var device: GBDevice? = null
        private set

    /** True when the live HR card is currently in a disconnected state. */
    val isDisconnected: Boolean
        get() = controller.state is LiveHrState.DISCONNECTED

    companion object {
        private const val TICK_INTERVAL_MS = 1_000L
        internal const val BPM_VIEW_TAG = "vb_live_hr_bpm"

        /** Picks the first connected/initialized device that supports live heart rate, by mode priority. */
        @JvmStatic
        fun selectDevice(devices: List<GBDevice>): GBDevice? = devices
            .asSequence()
            .filter { it.state == GBDevice.State.INITIALIZED || it.state == GBDevice.State.CONNECTED }
            .mapNotNull { device -> modeOf(device).takeIf { it != RealtimeHeartRateMode.UNSUPPORTED }?.let { device to it } }
            .sortedByDescending { it.second.priority() }
            .firstOrNull()
            ?.first

        private fun RealtimeHeartRateMode.priority(): Int = when (this) {
            RealtimeHeartRateMode.CONTINUOUS_STREAM -> 3
            RealtimeHeartRateMode.ONE_SHOT -> 2
            RealtimeHeartRateMode.DEVICE_MANAGED -> 1
            RealtimeHeartRateMode.UNSUPPORTED -> 0
        }

        private fun modeOf(device: GBDevice): RealtimeHeartRateMode =
            device.deviceCoordinator.getRealtimeHeartRateMode(device)
    }

    private enum class ActionMode { START, STOP, DEVICE_CONTROLLED }

    /** Binds a device and its mode; starts the controller session. */
    fun bind(device: GBDevice, mode: RealtimeHeartRateMode = modeOf(device)) {
        root.visibility = View.VISIBLE
        this.device = device
        controller.bindDevice(mode, isConnected = true)
        renderState()
        controller.start()
        renderState()
        startTickerIfNeeded()
    }

    /** Hides the card and tears down the active session while [device] is still bound. */
    fun hide() {
        stopTicker()
        controller.stop()
        root.visibility = View.GONE
        device = null
        renderState()
    }

    /** Transitions to disconnected state without sending BLE commands over a dropped link. */
    fun onDeviceDisconnected() {
        stopTicker()
        controller.onConnectionChanged(false)
        renderState()
    }

    /** Shows the card view. */
    fun show() {
        root.visibility = View.VISIBLE
    }

    /** Feeds a realtime sample into the controller. */
    fun onHeartRateSample(bpm: Int, timestampMs: Long = System.currentTimeMillis()) {
        controller.onHeartRateSample(bpm, timestampMs)
        renderState()
    }

    /** Starts or stops a measurement from the action capsule. */
    fun onActionClick() {
        if (controller.state is LiveHrState.CONNECTING || controller.state is LiveHrState.STREAMING) {
            controller.stop()
            stopTicker()
        } else {
            controller.start()
            startTickerIfNeeded()
        }
        renderState()
    }

    /** Pauses the session, e.g. when the host activity goes to the background. */
    fun onPause() {
        stopTicker()
        controller.onBackgrounded()
        renderState()
    }

    /** Final cleanup when the host is destroyed. */
    fun dispose() {
        stopTicker()
        controller.stop()
        root.visibility = View.GONE
        device = null
    }

    private fun startTickerIfNeeded() {
        val state = controller.state
        if (state is LiveHrState.CONNECTING || state is LiveHrState.STREAMING) {
            handler.removeCallbacks(ticker)
            handler.postDelayed(ticker, TICK_INTERVAL_MS)
        }
    }

    private fun stopTicker() {
        handler.removeCallbacks(ticker)
    }

    private fun buildView(): LinearLayout {
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        rows.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            lamp = VitaBridgeStatusLampView(context).also { addView(it) }
            addView(TextView(context).apply {
                text = context.getString(R.string.vb_r2_dtl_live_hr_title)
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            })
        })

        // Compact single-band body: live BPM on the left, Start/Stop (+ optional 60s HRV)
        // capsules right-aligned on the same row. Session min/max/avg appears full-width below
        // only once samples arrive (GONE when idle/waiting so no blank line wastes height).
        val bodyRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bpmRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        bpmText = TextView(context).apply {
            tag = BPM_VIEW_TAG
            text = "--"
            textSize = 30f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            typeface = numberFont
            fontFeatureSettings = "tnum"
            includeFontPadding = false
        }
        bpmRow.addView(bpmText)
        bpmRow.addView(TextView(context).apply {
            text = "bpm"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            includeFontPadding = false
            setPadding(0, 0, 0, dp(3))
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = dp(4)
        })
        bodyRow.addView(bpmRow, LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f,
        ))

        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        action = VitaBridgeButtons.rowCapsule(
            context, context.getString(R.string.vb_r2_dtl_live_hr_start), onClick = { onActionClick() },
        )
        actionsRow.addView(
            action,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        // Optional 60s HRV quick test shortcut strictly AFTER the Start/Stop capsule so
        // root.findViewById<TextView?>(R.id.vb_button_pill) always resolves to Start/Stop.
        hrvAction = VitaBridgeButtons.rowCapsule(
            context,
            context.getString(R.string.vb_r2_dtl_live_hr_open_hrv),
            tone = VitaBridgeButtons.Tone.TONAL,
            onClick = {
                onPause()
                onOpenHrvQuickTest?.invoke()
            },
        ).apply {
            visibility = View.GONE
        }
        actionsRow.addView(
            hrvAction,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(6)
            },
        )
        bodyRow.addView(actionsRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = dp(10)
        })
        rows.addView(
            bodyRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8)
            },
        )
        statsText = TextView(context).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            visibility = View.GONE
        }
        rows.addView(
            statsText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4)
            },
        )
        renderState()
        return rows
    }

    private fun renderAction() {
        when (actionMode) {
            ActionMode.DEVICE_CONTROLLED -> {
                VitaBridgeButtons.updateRowCapsule(
                    action,
                    context.getString(R.string.vb_r2_dtl_live_hr_device_controlled),
                    VitaBridgeButtons.Tone.SECONDARY,
                    enabled = false,
                )
            }
            ActionMode.STOP -> VitaBridgeButtons.updateRowCapsule(
                action, context.getString(R.string.vb_r2_dtl_live_hr_stop), VitaBridgeButtons.Tone.TONAL,
            )
            ActionMode.START -> VitaBridgeButtons.updateRowCapsule(
                action, context.getString(R.string.vb_r2_dtl_live_hr_start), VitaBridgeButtons.Tone.TONAL,
            )
        }
    }

    private fun renderState() {
        if (!::lamp.isInitialized) return
        val state = controller.state
        val (lampKind, lampTextRes) = when (state) {
            is LiveHrState.UNSUPPORTED -> VitaBridgeStatusLampView.Kind.OFF to R.string.vb_r2_dtl_live_hr_unsupported
            is LiveHrState.IDLE -> VitaBridgeStatusLampView.Kind.IDLE to R.string.vb_r2_dtl_live_hr_idle
            is LiveHrState.CONNECTING -> VitaBridgeStatusLampView.Kind.ACTIVE to R.string.vb_r2_dtl_live_hr_connecting
            is LiveHrState.STREAMING -> VitaBridgeStatusLampView.Kind.ACTIVE to R.string.vb_r2_dtl_live_hr_streaming
            is LiveHrState.ONE_SHOT_DONE -> VitaBridgeStatusLampView.Kind.OK to R.string.vb_r2_dtl_live_hr_done
            is LiveHrState.DEVICE_MANAGED -> VitaBridgeStatusLampView.Kind.ACTIVE to R.string.vb_r2_dtl_live_hr_streaming
            is LiveHrState.TIMED_OUT -> VitaBridgeStatusLampView.Kind.WARN to R.string.vb_r2_dtl_live_hr_timeout
            is LiveHrState.DISCONNECTED -> VitaBridgeStatusLampView.Kind.OFF to R.string.vb_r2_dtl_live_hr_disconnected
        }
        lamp.setLamp(lampKind, context.getString(lampTextRes))

        val newActionMode = when (state) {
            is LiveHrState.DEVICE_MANAGED -> ActionMode.DEVICE_CONTROLLED
            is LiveHrState.CONNECTING, is LiveHrState.STREAMING -> ActionMode.STOP
            else -> ActionMode.START
        }
        actionMode = newActionMode
        renderAction()

        if (::hrvAction.isInitialized) {
            val showHrvShortcut = onOpenHrvQuickTest != null &&
                state !is LiveHrState.DISCONNECTED &&
                device?.let { it.deviceCoordinator.supportsRealtimeRri(it) } == true
            hrvAction.visibility = if (showHrvShortcut) View.VISIBLE else View.GONE
        }

        val stats = when (state) {
            is LiveHrState.STREAMING -> state.stats
            is LiveHrState.ONE_SHOT_DONE -> state.stats
            is LiveHrState.DEVICE_MANAGED -> state.stats
            else -> null
        }
        bpmText.text = stats?.currentBpm?.takeIf { it > 0 }?.toString() ?: "--"
        if (stats != null && stats.sampleCount > 0) {
            statsText.text = context.getString(
                R.string.vb_r2_dtl_live_hr_stats,
                stats.minBpm, stats.maxBpm, stats.avgBpm,
            )
            statsText.visibility = View.VISIBLE
        } else {
            statsText.text = ""
            statsText.visibility = View.GONE
        }
    }
}
