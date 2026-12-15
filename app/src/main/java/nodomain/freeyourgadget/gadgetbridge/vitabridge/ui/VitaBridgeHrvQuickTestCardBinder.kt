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
import android.graphics.Typeface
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
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHrvQuickTestEngine
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHrvQuickTestEngine.FailureReason
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHrvQuickTestEngine.HrvQuickTestResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHrvQuickTestEngine.HrvTestState
import kotlin.math.roundToInt

/**
 * Direction A card binder for the brand-neutral 60-second HRV Quick Test.
 *
 * Always starts cleanly in [HrvTestState.IDLE] when bound (never auto-starts PPG sensors on page
 * open) and gates strictly on [DeviceCoordinator.supportsRealtimeRri].
 */
class VitaBridgeHrvQuickTestCardBinder(
    private val context: Context,
    private val onResultCompleted: (GBDevice, HrvQuickTestResult) -> Unit = { _, _ -> },
) {
    private val engine = VitaBridgeHrvQuickTestEngine(
        nowMs = { System.currentTimeMillis() },
        transport = object : VitaBridgeHrvQuickTestEngine.Transport {
            override fun setRriEnabled(enabled: Boolean) {
                serviceForBoundDevice().onEnableRealtimeRriMeasurement(enabled)
            }
        },
    )

    private fun serviceForBoundDevice() = device?.let { GBApplication.deviceService(it) }
        ?: GBApplication.deviceService()

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            val prevState = engine.state
            engine.onTick()
            val nextState = engine.state
            if (prevState is HrvTestState.MEASURING && nextState is HrvTestState.COMPLETED) {
                notifyCompletedOnce(nextState.result)
            }
            renderState()
            if (nextState is HrvTestState.WAITING_SIGNAL || nextState is HrvTestState.MEASURING) {
                handler.postDelayed(this, TICK_INTERVAL_MS)
            }
        }
    }

    private val numberFont by lazy {
        runCatching { ResourcesCompat.getFont(context, R.font.vb_num_bold) }.getOrNull()
    }
    private val root: LinearLayout = buildView()
    private lateinit var lamp: VitaBridgeStatusLampView
    private lateinit var primaryText: TextView
    private lateinit var subtitleText: TextView
    private lateinit var progressBar: VitaBridgeSegmentedBarView
    private lateinit var action: FrameLayout

    private var savedNoteVisible: Boolean = false
    private var lastReportedMeasuredAtMs: Long? = null

    /** The card body view to place inside a Direction A surface container. */
    val view: View get() = root

    /** Currently bound device, or null when hidden/disposed. */
    var device: GBDevice? = null
        private set

    /** True when the card is currently displaying a disconnect failure for the bound device. */
    val isDisconnected: Boolean
        get() = (engine.state as? HrvTestState.FAILED)?.reason == FailureReason.DISCONNECTED

    companion object {
        private const val TICK_INTERVAL_MS = 1_000L

        /** Picks the first connected/initialized device that supports realtime RRI streaming. */
        @JvmStatic
        fun selectDevice(devices: List<GBDevice>): GBDevice? = devices.firstOrNull { device ->
            (device.state == GBDevice.State.INITIALIZED || device.state == GBDevice.State.CONNECTED) &&
                device.deviceCoordinator.supportsRealtimeRri(device)
        }
    }

    /** Binds [device] and displays the card in IDLE without auto-starting measurement. */
    fun bind(device: GBDevice) {
        val changingDevice = this.device?.address != device.address
        this.device = device
        root.visibility = View.VISIBLE
        if (changingDevice || isDisconnected) {
            stopTicker()
            engine.stop()
            savedNoteVisible = false
            lastReportedMeasuredAtMs = null
        }
        renderState()
    }

    /** Hides the card and tears down any active RRI stream while [device] is still bound. */
    fun hide() {
        stopTicker()
        engine.stop()
        root.visibility = View.GONE
        device = null
        savedNoteVisible = false
        renderState()
    }

    /** Marks a transport disconnect without writing BLE stop packets to a dead link. */
    fun onDeviceDisconnected() {
        stopTicker()
        engine.onConnectionChanged(false)
        renderState()
    }

    /** Feeds incoming beat-to-beat RR intervals into the quick-test engine. */
    fun onRriSamples(rriMs: IntArray, sqi: IntArray? = null, timestampMs: Long = System.currentTimeMillis()) {
        engine.onRriSamples(rriMs, sqi, timestampMs)
        renderState()
    }

    /** Updates the persisted status note after background IO finishes. */
    fun markSaved(saved: Boolean) {
        savedNoteVisible = saved
        renderState()
    }

    /** Starts or stops the 60-second test from the action capsule. */
    fun onActionClick() {
        val current = engine.state
        if (current is HrvTestState.WAITING_SIGNAL || current is HrvTestState.MEASURING) {
            stopTicker()
            engine.stop()
            renderState()
            return
        }
        val target = device
        val liveConnected = target != null &&
            (target.state == GBDevice.State.INITIALIZED || target.state == GBDevice.State.CONNECTED)
        if (!liveConnected) {
            stopTicker()
            engine.start(isConnected = false)
            renderState()
            return
        }
        savedNoteVisible = false
        lastReportedMeasuredAtMs = null
        engine.start(isConnected = true)
        startTickerIfNeeded()
        renderState()
    }

    /** Stops an active RRI stream when the host activity backgrounds. */
    fun onPause() {
        stopTicker()
        engine.onBackgrounded()
        renderState()
    }

    /** Final cleanup when the host activity is destroyed. */
    fun dispose() {
        stopTicker()
        engine.stop()
        root.visibility = View.GONE
        device = null
    }

    private fun notifyCompletedOnce(result: HrvQuickTestResult) {
        val boundDevice = device ?: return
        if (lastReportedMeasuredAtMs == result.measuredAtMs) return
        lastReportedMeasuredAtMs = result.measuredAtMs
        onResultCompleted(boundDevice, result)
    }

    private fun startTickerIfNeeded() {
        val st = engine.state
        if (st is HrvTestState.WAITING_SIGNAL || st is HrvTestState.MEASURING) {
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
                text = context.getString(R.string.vb_r2_dtl_hrv_test_title)
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
                setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            })
        })
        primaryText = TextView(context).apply {
            text = "--"
            textSize = 36f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            typeface = numberFont
            fontFeatureSettings = "tnum"
            includeFontPadding = false
        }
        rows.addView(primaryText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dp(10)
        })
        subtitleText = TextView(context).apply {
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
        }
        rows.addView(subtitleText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dp(4)
        })
        progressBar = VitaBridgeSegmentedBarView(context).apply {
            setProgress(0f, R.color.vb_sunk)
        }
        rows.addView(progressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(5),
        ).apply {
            topMargin = dp(10)
        })
        action = VitaBridgeButtons.rowCapsule(
            context,
            context.getString(R.string.vb_r2_dtl_hrv_test_start),
            tone = VitaBridgeButtons.Tone.TONAL,
            onClick = { onActionClick() },
        )
        rows.addView(action, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dp(12)
        })
        renderState()
        return rows
    }

    private fun renderState() {
        if (!::lamp.isInitialized) return
        when (val st = engine.state) {
            is HrvTestState.IDLE -> {
                val last = st.lastResult
                if (last != null) {
                    val rmssd = last.rmssdMs.roundToInt()
                    lamp.setLamp(
                        VitaBridgeStatusLampView.Kind.OK,
                        context.getString(R.string.vb_r2_dtl_hrv_test_lamp_done, rmssd),
                    )
                    primaryText.text = "$rmssd ms"
                    subtitleText.text = formatResultSubtitle(last)
                    progressBar.setProgress(1f, R.color.vb_leaf)
                } else {
                    lamp.setLamp(
                        VitaBridgeStatusLampView.Kind.IDLE,
                        context.getString(R.string.vb_r2_dtl_hrv_test_lamp_idle),
                    )
                    primaryText.text = "--"
                    subtitleText.text = context.getString(R.string.vb_r2_dtl_hrv_test_idle_hint)
                    progressBar.setProgress(0f, R.color.vb_sunk)
                }
                VitaBridgeButtons.updateRowCapsule(
                    action,
                    context.getString(R.string.vb_r2_dtl_hrv_test_start),
                    VitaBridgeButtons.Tone.TONAL,
                )
            }
            is HrvTestState.WAITING_SIGNAL -> {
                lamp.setLamp(
                    VitaBridgeStatusLampView.Kind.ACTIVE,
                    context.getString(R.string.vb_r2_dtl_hrv_test_lamp_waiting),
                )
                primaryText.text = "${st.remainingSec} s"
                subtitleText.text = context.getString(R.string.vb_r2_dtl_hrv_test_waiting_sub)
                progressBar.setProgress(0.05f, R.color.vb_teal)
                VitaBridgeButtons.updateRowCapsule(
                    action,
                    context.getString(R.string.vb_r2_dtl_hrv_test_stop),
                    VitaBridgeButtons.Tone.TONAL,
                )
            }
            is HrvTestState.MEASURING -> {
                lamp.setLamp(
                    VitaBridgeStatusLampView.Kind.ACTIVE,
                    context.getString(R.string.vb_r2_dtl_hrv_test_lamp_measuring, st.remainingSec),
                )
                primaryText.text = "${st.remainingSec} s"
                subtitleText.text = context.getString(
                    R.string.vb_r2_dtl_hrv_test_measuring_sub,
                    st.liveBpm,
                    st.validBeats,
                    st.signalQualityPct,
                )
                val fraction = ((VitaBridgeHrvQuickTestEngine.TEST_DURATION_SECONDS - st.remainingSec) /
                    VitaBridgeHrvQuickTestEngine.TEST_DURATION_SECONDS.toFloat()).coerceIn(0.05f, 1f)
                progressBar.setProgress(fraction, R.color.vb_leaf)
                VitaBridgeButtons.updateRowCapsule(
                    action,
                    context.getString(R.string.vb_r2_dtl_hrv_test_stop),
                    VitaBridgeButtons.Tone.TONAL,
                )
            }
            is HrvTestState.COMPLETED -> {
                val rmssd = st.result.rmssdMs.roundToInt()
                lamp.setLamp(
                    VitaBridgeStatusLampView.Kind.OK,
                    context.getString(R.string.vb_r2_dtl_hrv_test_lamp_done, rmssd),
                )
                primaryText.text = "$rmssd ms"
                subtitleText.text = formatResultSubtitle(st.result)
                progressBar.setProgress(1f, R.color.vb_leaf)
                VitaBridgeButtons.updateRowCapsule(
                    action,
                    context.getString(R.string.vb_r2_dtl_hrv_test_retry),
                    VitaBridgeButtons.Tone.TONAL,
                )
            }
            is HrvTestState.FAILED -> {
                val kind = if (st.reason == FailureReason.DISCONNECTED) {
                    VitaBridgeStatusLampView.Kind.OFF
                } else {
                    VitaBridgeStatusLampView.Kind.WARN
                }
                lamp.setLamp(kind, context.getString(R.string.vb_r2_dtl_hrv_test_lamp_failed))
                primaryText.text = "--"
                subtitleText.text = context.getString(
                    when (st.reason) {
                        FailureReason.NO_SIGNAL_TIMEOUT -> R.string.vb_r2_dtl_hrv_test_err_timeout
                        FailureReason.INSUFFICIENT_SIGNAL -> R.string.vb_r2_dtl_hrv_test_err_insufficient
                        FailureReason.DISCONNECTED -> R.string.vb_r2_dtl_hrv_test_err_disconnected
                    },
                )
                progressBar.setProgress(0f, R.color.vb_sunk)
                VitaBridgeButtons.updateRowCapsule(
                    action,
                    context.getString(R.string.vb_r2_dtl_hrv_test_retry),
                    VitaBridgeButtons.Tone.TONAL,
                )
            }
        }
    }

    private fun formatResultSubtitle(result: HrvQuickTestResult): String {
        val metrics = context.getString(
            R.string.vb_r2_dtl_hrv_test_result_sub,
            result.sdnnMs.roundToInt(),
            result.pnn50Pct.roundToInt(),
            result.meanHrBpm,
        )
        return if (savedNoteVisible) {
            "$metrics · ${context.getString(R.string.vb_r2_dtl_hrv_test_saved_note)}"
        } else {
            metrics
        }
    }
}
