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
import java.util.Locale

/**
 * Owns the Direction A live heart rate strip and its binding to [VitaBridgeLiveHeartRateController].
 *
 * The activity only decides *whether* to show the card; all view/state wiring stays here so the
 * protocol layer and the metric detail screen remain brand-neutral and slim.
 */
class VitaBridgeLiveHrCardBinder(private val context: Context) {
    private val controller = VitaBridgeLiveHeartRateController(
        nowMs = { System.currentTimeMillis() },
        transport = object : VitaBridgeLiveHeartRateController.Transport {
            override fun setRealtimeEnabled(enabled: Boolean) {
                GBApplication.deviceService().onEnableRealtimeHeartRateMeasurement(enabled)
            }
        },
    )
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
    private var actionMode: ActionMode = ActionMode.START

    /** The card view to insert at the top of the metric detail cards column. */
    val view: View get() = root

    /** Currently bound device, or null when the card is hidden. */
    var device: GBDevice? = null
        private set

    companion object {
        private const val TICK_INTERVAL_MS = 1_000L

        /** Picks the first connected device that supports live heart rate, by mode priority. */
        @JvmStatic
        fun selectDevice(devices: List<GBDevice>): GBDevice? = devices
            .asSequence()
            .filter { it.state == GBDevice.State.CONNECTED }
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

    /** Hides the card and tears down the active session. */
    fun hide() {
        root.visibility = View.GONE
        device = null
        stopTicker()
        controller.stop()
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
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        rows.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            lamp = VitaBridgeStatusLampView(context).also { addView(it) }
            addView(TextView(context).apply {
                text = "实时心率"
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = VitaBridgeUiMode.dp(context, 8)
            })
        })
        bpmText = TextView(context).apply {
            text = "--"
            textSize = 36f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            typeface = numberFont
            includeFontPadding = false
        }
        rows.addView(bpmText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = VitaBridgeUiMode.dp(context, 10)
        })
        statsText = TextView(context).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
        }
        rows.addView(statsText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = VitaBridgeUiMode.dp(context, 4)
        })
        action = VitaBridgeButtons.rowCapsule(context, "开始测量", onClick = { onActionClick() })
        rows.addView(action, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = VitaBridgeUiMode.dp(context, 12)
        })
        renderState()
        return rows
    }

    private fun renderAction() {
        when (actionMode) {
            ActionMode.DEVICE_CONTROLLED -> {
                VitaBridgeButtons.updateRowCapsule(
                    action, "由设备端控制", VitaBridgeButtons.Tone.SECONDARY, enabled = false,
                )
            }
            ActionMode.STOP -> VitaBridgeButtons.updateRowCapsule(action, "停止", VitaBridgeButtons.Tone.TONAL)
            ActionMode.START -> VitaBridgeButtons.updateRowCapsule(action, "开始测量", VitaBridgeButtons.Tone.TONAL)
        }
    }

    private fun renderState() {
        if (!::lamp.isInitialized) return
        val state = controller.state
        val (lampKind, lampText) = when (state) {
            is LiveHrState.UNSUPPORTED -> VitaBridgeStatusLampView.Kind.OFF to "不支持"
            is LiveHrState.IDLE -> VitaBridgeStatusLampView.Kind.IDLE to "待命"
            is LiveHrState.CONNECTING -> VitaBridgeStatusLampView.Kind.ACTIVE to "等待采样…"
            is LiveHrState.STREAMING -> VitaBridgeStatusLampView.Kind.ACTIVE to "实时监测中"
            is LiveHrState.ONE_SHOT_DONE -> VitaBridgeStatusLampView.Kind.OK to "测量完成"
            is LiveHrState.DEVICE_MANAGED -> VitaBridgeStatusLampView.Kind.ACTIVE to "实时监测中"
            is LiveHrState.TIMED_OUT -> VitaBridgeStatusLampView.Kind.WARN to "15s 超时"
            is LiveHrState.DISCONNECTED -> VitaBridgeStatusLampView.Kind.OFF to "已断开"
        }
        lamp.setLamp(lampKind, lampText)

        val newActionMode = when (state) {
            is LiveHrState.DEVICE_MANAGED -> ActionMode.DEVICE_CONTROLLED
            is LiveHrState.CONNECTING, is LiveHrState.STREAMING -> ActionMode.STOP
            else -> ActionMode.START
        }
        actionMode = newActionMode
        renderAction()

        val stats = when (state) {
            is LiveHrState.STREAMING -> state.stats
            is LiveHrState.ONE_SHOT_DONE -> state.stats
            is LiveHrState.DEVICE_MANAGED -> state.stats
            else -> null
        }
        bpmText.text = stats?.currentBpm?.takeIf { it > 0 }?.toString() ?: "--"
        statsText.text = if (stats != null && stats.sampleCount > 0) {
            String.format(
                Locale.ROOT, "最小 %d · 最大 %d · 平均 %d",
                stats.minBpm, stats.maxBpm, stats.avgBpm,
            )
        } else {
            ""
        }
    }
}
