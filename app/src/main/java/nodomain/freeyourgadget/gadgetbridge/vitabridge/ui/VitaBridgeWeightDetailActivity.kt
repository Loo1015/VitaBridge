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
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionEstimates
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatFallback
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatStabilizer
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeImportedHistorySync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightPeriodMath
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedWeightRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryArbiter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Universal Template-A 2nd-level Weight screen + 3rd-level Single-Measurement Body Composition sheet.
 *
 * - Orders content latest measurement -> selected period summary and trends -> period history.
 * - Falls back to the most recent valid body fat with "沿用 MM/dd" badge + 7-day valid average.
 * - Supports deleting individual records: deletes from local DB, best-effort deletes VitaBridge-owned
 *   Health Connect records, and records a local tombstone so third-party HC records never re-import.
 */
class VitaBridgeWeightDetailActivity : AppCompatActivity() {

    internal data class WeightItem(
        val device: GBDevice?,
        val sample: WeightSample?,
        val composition: BodyCompositionCalculator.BodyComposition?,
        val rawComposition: BodyCompositionCalculator.BodyComposition? = composition,
        val wasStabilized: Boolean = false,
        val importedRecord: ImportedWeightRecord? = null,
    ) {
        val timestampMs: Long get() = sample?.timestamp ?: importedRecord?.timestampMs ?: 0L
        val weightKg: Float get() = sample?.weightKg ?: importedRecord?.weightKg ?: 0f
        val impedanceOhm: Int? get() = sample?.impedanceOhm
        val isImported: Boolean get() = importedRecord != null
    }

    internal lateinit var contentRoot: LinearLayout
    internal lateinit var latestContainer: LinearLayout
    internal lateinit var calibrationContainer: LinearLayout
    internal lateinit var periodControlView: View
    internal lateinit var periodContainer: LinearLayout
    private var items: List<WeightItem> = emptyList()
    private var cachedEntries: List<VitaBridgeBodyFatFallback.Entry> = emptyList()
    private val zone = ZoneId.systemDefault()
    private var hasLoaded = false
    private var lastCalibrationRevision = -1L
    private var endDate = LocalDate.now(zone)
    private var range = MetricDetailRange.WEEK
    private var loadJob: Job? = null
    private val dtFmt = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        // Page skeleton (collapsing 20sp header + clipped scroll viewport) comes from the scaffold.
        range = MetricDetailRange.entries.getOrNull(
            savedInstanceState?.getInt(STATE_RANGE, range.ordinal) ?: range.ordinal
        ) ?: range
        val page = VitaBridgePageScaffold.attach(this, getString(R.string.vb_r2_dtl_weight_title)).content
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        contentRoot = VitaBridgeSurfaces.cardColumn(this)
        latestContainer = VitaBridgeSurfaces.cardColumn(this)
        calibrationContainer = VitaBridgeSurfaces.cardColumn(this)
        periodControlView = VitaBridgeSegmentedControl.build(
            this, vitaBridgePeriodLabels(this), range.ordinal,
            allowVerticalOnLargeFont = true, fillWidth = true,
        ) { index ->
            val next = MetricDetailRange.entries[index]
            if (range != next) {
                range = next
                renderPeriodContent()
            }
        }.root
        periodContainer = VitaBridgeSurfaces.cardColumn(this)

        contentRoot.addView(latestContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        contentRoot.addView(calibrationContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        contentRoot.addView(periodControlView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(14) })
        contentRoot.addView(periodContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        page.addView(contentRoot, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))

        reloadData()
    }

    override fun onResume() {
        super.onResume()
        if (hasLoaded && VitaBridgeBodyCalibration.revision(this) != lastCalibrationRevision) {
            reloadData()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_RANGE, range.ordinal)
        super.onSaveInstanceState(outState)
    }

    private fun reloadData() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            val now = Instant.now()
            val date = now.atZone(zone).toLocalDate()
            val loaded = withContext(Dispatchers.IO) {
                val nowMs = now.toEpochMilli()
                val fromMs = VitaBridgeWeightPeriodMath.window(date, zone, MetricDetailRange.YEAR).first
                val queryFromMs = fromMs - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS
                val rawItems = mutableListOf<Triple<GBDevice, WeightSample, BodyCompositionCalculator.BodyComposition?>>()
                val devices = GBApplication.app().deviceManager.devices
                    .filter { it.deviceCoordinator.supportsWeightMeasurement(it) }

                if (devices.isNotEmpty()) {
                    runCatching {
                        GBApplication.acquireDbReadOnly().use { db ->
                            for (dev in devices) {
                                val provider = dev.deviceCoordinator.getWeightSampleProvider(dev, db.daoSession) ?: continue
                                val samples = provider.getAllSamples(queryFromMs, nowMs)
                                for (s in samples) {
                                    if (!s.weightKg.isFinite() || s.weightKg <= 0f) continue
                                    if (VitaBridgeBodyFatFallback.isDeleted(applicationContext, s.timestamp, s.weightKg)) continue
                                    val comp = BodyCompositionEstimates.composition(db.daoSession, s)
                                    rawItems.add(Triple(dev, s, comp))
                                }
                            }
                        }
                    }
                }
                // Stabilizer strictly sees ONLY local hardware samples (never imported records).
                val stabilized = if (rawItems.isNotEmpty()) {
                    VitaBridgeBodyFatStabilizer.stabilize(
                        rawItems.map { (dev, s, comp) ->
                            VitaBridgeBodyFatStabilizer.Input(
                                timestampMs = s.timestamp,
                                weightKg = s.weightKg,
                                impedanceOhm = s.impedanceOhm,
                                rawComposition = comp,
                                supportsStandardImpedanceCalibration =
                                    dev.deviceCoordinator.supportsStandardImpedanceCalibration(dev),
                            )
                        }
                    )
                } else {
                    emptyList()
                }
                val hwItems = rawItems.indices.mapNotNull { idx ->
                    val (dev, s, _) = rawItems[idx]
                    if (s.timestamp < fromMs) return@mapNotNull null
                    val out = stabilized[idx]
                    WeightItem(
                        device = dev,
                        sample = s,
                        composition = out.effectiveComposition,
                        rawComposition = out.rawComposition,
                        wasStabilized = out.wasStabilized,
                    )
                }

                val historyDb = VitaBridgeImportedHistoryDb.getInstance(applicationContext)
                val importedRecords = if (runCatching { historyDb.hasAnyData() }.getOrDefault(false)) {
                    runCatching { historyDb.queryWeights(fromMs, nowMs) }.getOrDefault(emptyList())
                        .filter { rec ->
                            rec.weightKg.isFinite() &&
                                rec.weightKg > 0f &&
                                !VitaBridgeBodyFatFallback.isDeleted(applicationContext, rec.timestampMs, rec.weightKg)
                        }
                } else {
                    emptyList()
                }

                val merged = VitaBridgeImportedHistoryArbiter.mergeWeights(
                    hardwareWeights = hwItems,
                    hardwareTimestampOf = { it.timestampMs },
                    importedRecords = importedRecords,
                )
                merged.map { item ->
                    when (item) {
                        is VitaBridgeImportedHistoryArbiter.ArbitratedWeight.Hardware -> item.value
                        is VitaBridgeImportedHistoryArbiter.ArbitratedWeight.Imported -> {
                            val comp = importedCompositionOrNull(item.record)
                            WeightItem(
                                device = null,
                                sample = null,
                                composition = comp,
                                rawComposition = comp,
                                wasStabilized = false,
                                importedRecord = item.record,
                            )
                        }
                    }
                }.sortedByDescending { it.timestampMs }
            }
            ensureActive()
            endDate = date
            items = loaded
            hasLoaded = true
            lastCalibrationRevision = VitaBridgeBodyCalibration.revision(this@VitaBridgeWeightDetailActivity)
            renderContent()
        }
    }

    private fun renderContent() {
        latestContainer.removeAllViews()
        calibrationContainer.removeAllViews()
        periodContainer.removeAllViews()

        if (!hasLoaded) return

        val entries = items.map { VitaBridgeBodyFatFallback.Entry(it.timestampMs, it.weightKg, it.composition) }
        cachedEntries = entries
        val summary = VitaBridgeBodyFatFallback.resolve(entries, zone, this)
        val latest = items.firstOrNull()
        if (latest != null) {
            val heightCm = ActivityUser().heightCm
            val bmi = latest.importedRecord?.bmi?.takeIf { it.isFinite() && it > 0f }
                ?: if (heightCm > 0) latest.weightKg / ((heightCm / 100f) * (heightCm / 100f)) else 0f

            // 1. Latest single measurement — W5 精读卡 (B1 VitaBridgeDetailCardView)
            val latestTimeStr = Instant.ofEpochMilli(latest.timestampMs).atZone(zone).format(dtFmt)
            val delta = if (items.size > 1) latest.weightKg - items[1].weightKg else 0f
            val deltaText = if (items.size > 1) {
                getString(
                    R.string.vb_r2_dtl_weight_delta_prev,
                    if (delta <= 0f) "↓" else "↑",
                    kotlin.math.abs(delta),
                )
            } else {
                getString(R.string.vb_r2_dtl_weight_first_record)
            }
            val sevenDayText = summary?.sevenDayAvgBodyFatPercent?.let {
                getString(R.string.vb_r2_dtl_weight_7d_fat_value, it, summary.sevenDayValidCount)
            } ?: "--"

            val todayCard = VitaBridgeDetailCardView(this).apply {
                setContent(
                    label = getString(R.string.vb_r2_dtl_weight_latest_label),
                    meta = getString(R.string.vb_r2_dtl_weight_meta_fmt, latestTimeStr),
                    heroValue = String.format(Locale.US, "%.1f", latest.weightKg),
                    heroUnit = "kg",
                    deltaText = deltaText,
                    deltaPositive = delta <= 0f,
                    lampState = heroLampState(latest.weightKg, bmi, summary, this@VitaBridgeWeightDetailActivity),
                    tags = emptyList(),
                    stats = listOf(
                        VitaBridgeDetailCardView.Stat(
                            if (bmi > 0f) String.format(Locale.US, "%.1f", bmi) else "--", "BMI", weight = 0.72f,
                        ),
                        VitaBridgeDetailCardView.Stat(
                            sevenDayText, getString(R.string.vb_r2_dtl_weight_stat_7d_fat), weight = 1.44f,
                        ),
                        VitaBridgeDetailCardView.Stat(
                            latest.composition?.muscleMassKg?.let { String.format(Locale.US, "%.1f", it) } ?: "--",
                            getString(R.string.vb_r2_dtl_weight_stat_muscle),
                            weight = 0.96f,
                        ),
                        VitaBridgeDetailCardView.Stat(
                            latest.composition?.boneMassKg?.let { String.format(Locale.US, "%.1f", it) } ?: "--",
                            getString(R.string.vb_r2_dtl_weight_stat_bone),
                            weight = 0.88f,
                        ),
                    ),
                )
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this, cornerRadiusDp = 20)
                setOnClickListener { showSingleMeasurementSheet(latest, summary) }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            latestContainer.addView(todayCard)
        }
        renderCalibrationCard()
        val hasTopBlock = latest != null || calibrationContainer.childCount > 0
        (periodControlView.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin =
            VitaBridgeUiMode.dp(this, if (hasTopBlock) 14 else 0)

        renderPeriodContent()
    }

    /** Rebuilds only the period summary/calibration/history container so [latestContainer] stays untouched. */
    internal fun renderPeriodContent() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        periodContainer.removeAllViews()
        if (!hasLoaded) return

        val entries = cachedEntries
        val window = VitaBridgeWeightPeriodMath.window(endDate, zone, range)
        val periodItems = items.takeWhile { it.timestampMs in window }

        if (periodItems.isEmpty()) {
            val emptyCard = makeCard(topMarginDp = 12)
            emptyCard.addView(
                TextView(this).apply {
                    text = getString(R.string.vb_r2_dtl_weight_period_empty)
                    textSize = 13.5f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    setPadding(dp(18), dp(22), dp(18), dp(22))
                }
            )
            periodContainer.addView(emptyCard)
            return
        }

        val trendReadings = buildTrendReadings(periodItems.size)
        val periodSummary = VitaBridgeWeightPeriodMath.summarize(trendReadings)
        if (periodSummary != null) {
            val trendCard = makeCard(topMarginDp = 12)
            val trendBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            val daysLabel = when (range) {
                MetricDetailRange.WEEK -> getString(R.string.vb_r2_dtl_span_7d)
                MetricDetailRange.MONTH -> getString(R.string.vb_r2_dtl_span_30d)
                MetricDetailRange.YEAR -> getString(R.string.vb_r2_dtl_span_365d)
            }
            val deltaText = periodSummary.deltaKg?.let { String.format(Locale.US, "%+.1f kg", it) }
            fun value(number: Number?, unit: String): String =
                number?.let { String.format(Locale.US, "%.1f%s", it.toDouble(), unit) } ?: "—"

            trendBox.addView(TextView(this).apply {
                text = getString(R.string.vb_r2_dtl_weight_period_header, daysLabel, periodItems.size)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            })
            trendBox.addPeriodRow(getString(R.string.vb_r2_dtl_weight_row_change), deltaText ?: "—")
            trendBox.addPeriodRow(getString(R.string.vb_r2_dtl_weight_row_avg), value(periodSummary.averageKg, " kg"))
            trendBox.addPeriodRow(getString(R.string.vb_r2_dtl_weight_row_minmax),
                "${value(periodSummary.maxKg, " kg")} / ${value(periodSummary.minKg, " kg")}")
            trendBox.addPeriodRow(getString(R.string.vb_r2_dtl_weight_row_avg_fat), value(periodSummary.averageFat, "%"))
            trendBox.addPeriodRow(getString(R.string.vb_r2_dtl_weight_row_minmax_fat),
                "${value(periodSummary.maxFat, "%")} / ${value(periodSummary.minFat, "%")}")
            trendBox.addView(VitaBridgeWeightTrendChartView(this).apply {
                setReadings(trendReadings, window)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) }
            })
            trendCard.addView(trendBox)
            periodContainer.addView(trendCard)
        }

        // 2. History List Card (tap row -> 3rd-level detail & delete)
        val listCard = makeCard(topMarginDp = 12)
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(8))
        }
        listBox.addView(
            TextView(this).apply {
                text = getString(R.string.vb_r2_dtl_weight_history_header)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                setPadding(0, 0, 0, dp(8))
            }
        )
        periodItems.forEachIndexed { idx, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(2), dp(11), dp(2), dp(11))
                VitaBridgeUiMode.applyRippleForeground(this)
                setOnClickListener {
                    val recordSummary = VitaBridgeBodyFatFallback.resolve(entries.subList(idx, entries.size), zone, this@VitaBridgeWeightDetailActivity)
                    showSingleMeasurementSheet(item, recordSummary)
                }
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val fatStr = item.composition?.bodyFatPercent?.takeIf { it > 0f }
                ?.let { getString(R.string.vb_r2_dtl_weight_fat_pct, it) }
                ?: getString(R.string.vb_r2_dtl_weight_fat_none)
            textCol.addView(
                TextView(this).apply {
                    text = String.format(Locale.US, "%.1f kg · %s", item.weightKg, fatStr)
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                }
            )
            val tsStr = Instant.ofEpochMilli(item.timestampMs).atZone(zone).format(dtFmt)
            textCol.addView(
                TextView(this).apply {
                    text = "$tsStr · ${sourceLabel(item)}"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    setPadding(0, dp(2), 0, 0)
                }
            )
            row.addView(textCol)
            row.addView(VitaBridgeRows.chevron(this, tintRes = R.color.vb_ink4))
            listBox.addView(row)
            if (idx < periodItems.lastIndex) {
                listBox.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_hair))
                })
            }
        }
        listCard.addView(listBox)
        periodContainer.addView(listCard)
    }

    internal fun selectRangeForTest(newRange: MetricDetailRange) {
        if (range != newRange) {
            range = newRange
            renderPeriodContent()
        }
    }

    internal fun hasCalibrationEligibleSample(): Boolean = items.any {
        !it.isImported &&
            it.device != null &&
            it.sample != null &&
            it.sample.impedanceOhm != null &&
            it.device.deviceCoordinator.supportsStandardImpedanceCalibration(it.device)
    }

    internal fun setItemsForTest(
        testItems: List<WeightItem>,
        testEndDate: LocalDate = LocalDate.now(zone),
        testRange: MetricDetailRange = range,
    ) {
        items = testItems.sortedByDescending { it.timestampMs }
        endDate = testEndDate
        range = testRange
        hasLoaded = true
        renderContent()
    }

    private fun renderCalibrationCard() {
        val calStored = VitaBridgeBodyCalibration.load(this)
        if (!hasCalibrationEligibleSample() && !calStored.enabled && calStored.records.isEmpty()) return
        val topMargin = if (latestContainer.childCount > 0) 12 else 0
        val calCard = makeCard(topMarginDp = topMargin)
        val cardBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val switchRow = VitaBridgeRows.switchRow(
            context = this,
            title = getString(R.string.vb_body_cal_title),
            checked = calStored.enabled,
            subtitle = getString(R.string.vb_body_cal_strength_hint),
        ) { checked ->
            val updated = VitaBridgeBodyCalibration.setEnabled(this, checked)
            if (updated.records.isNotEmpty()) {
                nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibrationResync.onCalibrationChanged(this)
            }
            reloadData()
        }
        cardBox.addView(switchRow.root)

        if (calStored.enabled) {
            VitaBridgeSurfaces.addDivider(cardBox)
            val latestRec = calStored.latestRecord
            val summaryText = if (latestRec != null) {
                val dateLabel = latestRec.localDate.ifBlank { getString(R.string.vb_body_cal_legacy_baseline_label) }
                getString(
                    R.string.vb_body_cal_records_summary_fmt,
                    dateLabel,
                    VitaBridgeBodyCalibrationDialog.formatCm(latestRec.waistCm),
                    calStored.records.size,
                )
            } else {
                getString(R.string.vb_body_cal_records_empty_summary)
            }
            val trailingText = getString(
                if (latestRec != null) R.string.vb_body_cal_manage_records else R.string.vb_body_cal_add_action
            )
            val manageRow = VitaBridgeRows.choiceRow(
                context = this,
                title = getString(R.string.vb_body_cal_history_title),
                value = trailingText,
                subtitle = summaryText,
            ) {
                if (latestRec == null) {
                    VitaBridgeBodyCalibrationDialog.showRecordEditor(
                        context = this,
                        scope = lifecycleScope,
                        existingRecord = null,
                        initialDate = LocalDate.now(zone),
                    ) {
                        reloadData()
                    }
                } else {
                    startActivity(VitaBridgeCircumferenceHistoryActivity.createIntent(this))
                }
            }
            cardBox.addView(manageRow.root)
        }

        calCard.addView(cardBox)
        calibrationContainer.addView(calCard)
    }

    private fun buildTrendReadings(count: Int): List<VitaBridgeWeightTrendMath.Reading> {
        var carriedFat: Float? = null
        return buildList {
            for (index in items.indices.reversed()) {
                val item = items[index]
                val measuredFat = item.composition?.bodyFatPercent?.takeIf { it.isFinite() && it > 0f }
                if (measuredFat != null) carriedFat = measuredFat
                if (index >= count) continue
                val weight = VitaBridgeWeightTrendMath.Point(item.timestampMs, item.weightKg)
                val fat = carriedFat?.let {
                    VitaBridgeWeightTrendMath.BodyFatPoint(weight.copy(value = it), measuredFat != null)
                }
                add(VitaBridgeWeightTrendMath.Reading(weight, fat))
            }
        }
    }

    private fun showSingleMeasurementSheet(
        item: WeightItem,
        summary: VitaBridgeBodyFatFallback.Summary?
    ) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val zone = ZoneId.systemDefault()
        val tsStr = Instant.ofEpochMilli(item.timestampMs).atZone(zone).format(dtFmt)
        val comp = item.composition
        val effFat = comp?.bodyFatPercent?.takeIf { it > 0f } ?: summary?.effectiveBodyFatPercent
        val leanKg = effFat?.let { item.weightKg * (1f - it / 100f) }
        val heightCm = ActivityUser().heightCm
        val bmi = item.importedRecord?.bmi?.takeIf { it.isFinite() && it > 0f }
            ?: if (heightCm > 0) item.weightKg / ((heightCm / 100f) * (heightCm / 100f)) else 0f

        val deletePill = VitaBridgeButtons.rowCapsule(
            this, getString(R.string.vb_r2_dtl_delete_record), tone = VitaBridgeButtons.Tone.DANGER_TONAL,
        )
        // Shared sheet shell: one drag handle, one 20sp heading block and one EXPANDED behavior.
        val sheet = VitaBridgeBottomSheet.create(
            this,
            title = getString(R.string.vb_r2_dtl_weight_sheet_title, item.weightKg),
            subtitle = "$tsStr · ${sourceLabel(item)}",
            headerTrailing = deletePill,
            scrollable = true,
        )
        val dialog = sheet.dialog
        val root = sheet.body
        deletePill.setOnClickListener { confirmDeleteItem(item, dialog) }

        val metrics = buildList {
            add(
                getString(R.string.vb_r2_dtl_comp_body_fat) to (
                    comp?.bodyFatPercent?.takeIf { it > 0f }?.let {
                        getString(R.string.vb_r2_dtl_comp_fat_measured, it)
                    } ?: effFat?.let {
                        getString(
                            R.string.vb_r2_dtl_comp_fat_fallback,
                            it,
                            summary?.bodyFatSourceDateLabel ?: getString(R.string.vb_r2_dtl_comp_carried),
                        )
                    } ?: "--"
                )
            )
            add(getString(R.string.vb_r2_dtl_comp_lean_mass) to (leanKg?.let { String.format(Locale.US, "%.1f kg", it) } ?: "--"))
            add("BMI" to (if (bmi > 0f) String.format(Locale.US, "%.1f", bmi) else "--"))
            add(getString(R.string.vb_r2_dtl_comp_muscle_mass) to (comp?.muscleMassKg?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f kg", it) } ?: "--"))
            add(getString(R.string.vb_r2_dtl_comp_body_water) to (comp?.bodyWaterPercent?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--"))
            add(getString(R.string.vb_r2_dtl_comp_bone_mass) to (comp?.boneMassKg?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.2f kg", it) } ?: "--"))
            add(getString(R.string.vb_r2_dtl_comp_bmr) to (comp?.basalMetabolicRate?.takeIf { it > 0 }?.let { getString(R.string.vb_r2_dtl_comp_bmr_val, it) } ?: "--"))
            item.importedRecord?.visceralFat?.takeIf { it.isFinite() && it > 0f }?.let { vf ->
                val vfText = if (vf % 1f == 0f) vf.toInt().toString() else String.format(Locale.US, "%.1f", vf)
                add(getString(R.string.vb_migration_weight_visceral_fat) to vfText)
            }
            item.impedanceOhm?.takeIf { it > 0 }?.let { ohm ->
                add(getString(R.string.vb_r2_dtl_comp_impedance) to "$ohm Ω")
            }
        }
        val detailCard = makeCard()
        val detailBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        metrics.forEachIndexed { idx, (k, v) ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(9), 0, dp(9))
                addView(TextView(this@VitaBridgeWeightDetailActivity).apply {
                    text = k; textSize = 13.5f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink2))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(TextView(this@VitaBridgeWeightDetailActivity).apply {
                    text = v; textSize = 14f; setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                })
            }
            detailBox.addView(r)
            if (idx < metrics.lastIndex) {
                detailBox.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_hair))
                })
            }
        }
        detailCard.addView(detailBox)
        root.addView(detailCard)

        if (item.wasStabilized && item.rawComposition != null) {
            root.addView(
                TextView(this).apply {
                    text = getString(
                        R.string.vb_r2_dtl_weight_stabilized_note,
                        item.rawComposition.bodyFatPercent,
                    )
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    setPadding(dp(4), dp(10), dp(4), 0)
                }
            )
        }

        // The shared shell already wired applyVitaBridgeBottomSheet.
        sheet.show()
    }

    private fun confirmDeleteItem(item: WeightItem, parentSheet: BottomSheetDialog) {
        val titleRes = if (item.isImported) R.string.vb_migration_weight_delete_title else R.string.vb_r2_dtl_weight_delete_title
        val msgRes = if (item.isImported) R.string.vb_migration_weight_delete_msg else R.string.vb_r2_dtl_weight_delete_msg
        val confirmRes = if (item.isImported) R.string.vb_migration_weight_delete_confirm else R.string.vb_r2_dtl_weight_delete_confirm
        VitaBridgeDialogs.showConfirm(
            this,
            getString(titleRes),
            getString(msgRes),
            getString(confirmRes),
            destructive = true,
        ) {
            parentSheet.dismiss()
            deleteItemEverywhere(item)
        }
    }

    private fun deleteItemEverywhere(item: WeightItem) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO + NonCancellable) {
                // 1. Mark tombstone so imported records stay hidden and third-party HC records never bounce back
                VitaBridgeBodyFatFallback.markDeleted(applicationContext, item.timestampMs, item.weightKg)

                if (!item.isImported && item.sample != null) {
                    // 2. Delete from local GreenDAO database
                    runCatching {
                        GBApplication.acquireDB().use { db ->
                            db.daoSession.delete(item.sample)
                        }
                    }

                    // 3. Best-effort delete VitaBridge-owned records in Health Connect within ±1s window
                    runCatching {
                        val client = HealthConnectClientProvider.healthConnectInit(applicationContext) ?: return@runCatching
                        val granted = client.permissionController.getGrantedPermissions()
                        val filter = TimeRangeFilter.between(
                            Instant.ofEpochMilli(item.sample.timestamp - 1000L),
                            Instant.ofEpochMilli(item.sample.timestamp + 1000L)
                        )
                        if (HealthPermission.getWritePermission(WeightRecord::class) in granted) {
                            client.deleteRecords(WeightRecord::class, filter)
                        }
                        if (HealthPermission.getWritePermission(BodyFatRecord::class) in granted) {
                            client.deleteRecords(BodyFatRecord::class, filter)
                        }
                    }
                }

                // 4. Keep Today / MetricDetail / Calendar / Week strip caches synchronized
                VitaBridgeImportedHistorySync.invalidateAllCaches(applicationContext)
            }
            Toast.makeText(this@VitaBridgeWeightDetailActivity, R.string.vb_r2_dtl_weight_delete_toast, Toast.LENGTH_SHORT).show()
            reloadData()
        }
    }

    private fun sourceLabel(item: WeightItem): String {
        val imp = item.importedRecord
        if (imp != null) {
            return getString(
                R.string.vb_migration_weight_source_fmt,
                VitaBridgeImportedHistorySync.vendorDisplayName(this, imp.sourceVendor),
            )
        }
        return item.device?.aliasOrName.orEmpty()
    }

    private fun importedCompositionOrNull(rec: ImportedWeightRecord): BodyCompositionCalculator.BodyComposition? {
        val bf = rec.bodyFatPct?.takeIf { it.isFinite() && it > 0f } ?: 0f
        val water = rec.waterPct?.takeIf { it.isFinite() && it > 0f } ?: 0f
        val muscle = rec.muscleMassKg?.takeIf { it.isFinite() && it > 0f } ?: 0f
        val bone = rec.boneMassKg?.takeIf { it.isFinite() && it > 0f } ?: 0f
        val bmr = rec.bmrKcal?.takeIf { it > 0 } ?: 0
        return if (bf > 0f || water > 0f || muscle > 0f || bone > 0f || bmr > 0) {
            BodyCompositionCalculator.BodyComposition(bf, water, muscle, bone, bmr)
        } else {
            null
        }
    }

    private fun makeCard(topMarginDp: Int = 0): MaterialCardView =
        VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE, topMarginDp = topMarginDp)

    companion object {
        private const val STATE_RANGE = "weight_range"

        internal fun heroLampState(
            weightKg: Float,
            bmi: Float,
            summary: VitaBridgeBodyFatFallback.Summary?,
            context: Context? = null,
        ): Pair<VitaBridgeStatusLampView.Kind, String> {
            val fat = summary?.effectiveBodyFatPercent
            val text = when {
                fat != null && summary.bodyFatSourceDateLabel == null ->
                    context?.getString(R.string.vb_r2_dtl_weight_lamp_measured, fat)
                        ?: String.format(Locale.US, "体脂 %.1f%% · 实测", fat)
                fat != null ->
                    context?.getString(R.string.vb_r2_dtl_weight_lamp_fallback, fat, summary.bodyFatSourceDateLabel)
                        ?: String.format(Locale.US, "体脂 %.1f%% · %s", fat, summary.bodyFatSourceDateLabel)
                bmi > 0f ->
                    String.format(Locale.US, "BMI %.1f", bmi)
                else ->
                    String.format(Locale.US, "%.1f kg", weightKg)
            }
            return VitaBridgeStatusLampView.Kind.OK to text
        }

        @JvmStatic
        fun createIntent(context: Context): Intent =
            Intent(context, VitaBridgeWeightDetailActivity::class.java)
    }
}
