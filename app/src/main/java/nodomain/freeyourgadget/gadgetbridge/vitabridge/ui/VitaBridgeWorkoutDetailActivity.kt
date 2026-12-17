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
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.health.connect.client.contracts.ExerciseRouteRequestContract
import androidx.health.connect.client.records.ExerciseRoute
import androidx.lifecycle.lifecycleScope
import com.google.android.flexbox.FlexDirection
import com.google.android.flexbox.FlexWrap
import com.google.android.flexbox.FlexboxLayout
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.maps.MapsTrackActivity
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.WorkoutDetailsActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityVbWorkoutDetailBinding
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getSerializableCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCalorieEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.VitaBridgeImportedWorkoutStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.ParsedStrengthWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.StrengthExerciseProgression
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.VitaBridgeStrengthNotesParser
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.VitaBridgeStrengthProgressionEngine
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.KmSplit
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackLoadResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeTrackAnalytics
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeWorkoutTrackLoader
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * VitaBridge unified workout detail screen:
 * - Visualizes running/cycling mileage, pace/speed, elevation, active calories, HR curve & 5 HR zones
 * - Automatically parses OpenGym / Health Connect notes into structured exercise & set chips,
 *   per-exercise volume bars, failure tags, and total tonnage
 */
class VitaBridgeWorkoutDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVbWorkoutDetailBinding

    /** Per-exercise chip rows, re-bound when the async 45-day history lookup completes. */
    private val progressionChipRows = mutableMapOf<String, LinearLayout>()

    private var currentWorkout: UnifiedWorkout? = null
    private var currentParsedStrength: ParsedStrengthWorkout? = null
    private var currentTrackSummary: TrackSummary? = null

    private val exerciseRouteLauncher = registerForActivityResult(ExerciseRouteRequestContract()) { route ->
        handleConsentedExerciseRoute(route)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val workout = intent.extras?.getSerializableCompat<UnifiedWorkout>(EXTRA_WORKOUT)
        if (workout == null) {
            finish()
            return
        }

        val zone = ZoneId.systemDefault()
        val dateTimeFmt = DateTimeFormatter.ofPattern(getString(R.string.vb_workout_detail_date_time_pattern))
        val startStr = dateTimeFmt.format(Instant.ofEpochMilli(workout.startTimeMs).atZone(zone))
        val endStr = TIME_FMT.format(Instant.ofEpochMilli(workout.endTimeMs).atZone(zone))
        val subtitle = getString(
            R.string.vb_workout_detail_duration,
            "$startStr – $endStr",
            workout.durationMinutes,
        )

        val scaffold = VitaBridgePageScaffold.attach(
            activity = this,
            title = workout.title,
            subtitle = subtitle,
        )
        binding = ActivityVbWorkoutDetailBinding.inflate(layoutInflater, scaffold.content, true)
        applyContrastingSurfaceStrokes()
        renderWorkout(workout)
    }

    private fun applyContrastingSurfaceStrokes() {
        val strokePx = if (VitaBridgeUiMode.isContrastingSurfaces(this)) VitaBridgeUiMode.dp(this, 1) else 0
        val strokeColor = ContextCompat.getColor(this, R.color.vb_hair)
        listOf(
            binding.vbDetailHeroCard,
            binding.vbDetailRouteCard,
            binding.vbDetailSplitsCard,
            binding.vbDetailHrCard,
            binding.vbDetailStrengthCard,
            binding.vbDetailNotesCard,
        ).forEach { card ->
            card.strokeWidth = strokePx
            card.setStrokeColor(strokeColor)
        }
    }

    private fun renderWorkout(workout: UnifiedWorkout) {
        currentWorkout = workout
        val parsedStrength = VitaBridgeStrengthNotesParser.parse(workout.notes, workout.notesSourcePackage)
        currentParsedStrength = parsedStrength
        currentTrackSummary = null

        renderSourceBadges(workout)
        renderHeroMetrics(workout, parsedStrength, trackSummary = null)
        renderHeartRateCard(workout)
        renderStrengthOrNotes(workout, parsedStrength)
        renderNativeButton(workout)
        renderDeleteImportedButton(workout)
        loadWorkoutTrack(workout)
    }

    private fun loadWorkoutTrack(workout: UnifiedWorkout) {
        lifecycleScope.launch {
            val result = VitaBridgeWorkoutTrackLoader.loadTrack(this@VitaBridgeWorkoutDetailActivity, workout)
            if (!isFinishing && !isDestroyed && currentWorkout?.id == workout.id) {
                applyTrackLoadResult(workout, result)
            }
        }
    }

    internal fun handleConsentedExerciseRoute(route: ExerciseRoute?) {
        if (route == null) return
        val workout = currentWorkout ?: return
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.Default) {
                VitaBridgeWorkoutTrackLoader.analyzeExerciseRoute(route, workout.category)
            }
            if (!isFinishing && !isDestroyed && currentWorkout?.id == workout.id) {
                if (summary != null) {
                    applyTrackLoadResult(workout, TrackLoadResult.Loaded(summary))
                } else {
                    applyTrackLoadResult(workout, TrackLoadResult.Unavailable)
                }
            }
        }
    }

    internal fun applyTrackLoadResult(workout: UnifiedWorkout, result: TrackLoadResult) {
        when (result) {
            is TrackLoadResult.Loaded -> {
                val summary = result.summary
                currentTrackSummary = summary
                binding.vbDetailRouteCard.isVisible = true
                binding.vbDetailRouteConsentContainer.isVisible = false
                binding.vbDetailRouteCanvas.isVisible = true

                bindRouteElevationHeader(summary)
                binding.vbDetailRouteCanvas.setTrackSummary(summary)
                loadOptionalBasemapAsync(summary)
                bindInteractiveMapFooter(workout, summary)
                renderSplitsCard(summary)
                renderHeroMetrics(workout, currentParsedStrength, summary)
            }
            is TrackLoadResult.ConsentRequired -> {
                currentTrackSummary = null
                binding.vbDetailRouteCard.isVisible = true
                binding.vbDetailRouteElevation.isVisible = false
                binding.vbDetailRouteCanvas.isVisible = false
                binding.vbDetailRouteMapAction.isVisible = false
                binding.vbDetailRouteConsentContainer.isVisible = true
                binding.vbDetailRouteConsentBtnHost.removeAllViews()
                binding.vbDetailRouteConsentBtnHost.addView(
                    VitaBridgeButtons.rowCapsule(
                        context = this,
                        text = getString(R.string.vb_workout_route_consent_btn),
                        tone = VitaBridgeButtons.Tone.TONAL,
                        onClick = {
                            exerciseRouteLauncher.launch(result.hcSessionId)
                        },
                    ),
                )
                binding.vbDetailSplitsCard.isVisible = false
            }
            TrackLoadResult.Unavailable -> {
                currentTrackSummary = null
                binding.vbDetailRouteCard.isVisible = false
                binding.vbDetailSplitsCard.isVisible = false
            }
        }
    }

    private fun bindRouteElevationHeader(summary: TrackSummary) {
        val gain = summary.elevationGainMeters.roundToInt()
        val loss = summary.elevationLossMeters.roundToInt()
        val label = when {
            gain >= 1 && loss >= 1 -> getString(R.string.vb_workout_route_elevation_summary, gain, loss)
            gain >= 1 -> getString(R.string.vb_workout_route_elevation_gain, gain)
            loss >= 1 -> getString(R.string.vb_workout_route_elevation_loss, loss)
            else -> null
        }
        binding.vbDetailRouteElevation.text = label.orEmpty()
        binding.vbDetailRouteElevation.isVisible = label != null
    }

    private fun loadOptionalBasemapAsync(summary: TrackSummary) {
        if (!VitaBridgeRouteCanvasView.hasOfflineMaps(this)) return
        val canvasView = binding.vbDetailRouteCanvas
        canvasView.doOnLayout { view ->
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) return@doOnLayout
            lifecycleScope.launch {
                val basemap = VitaBridgeRouteCanvasView.renderOptionalBasemap(
                    context = this@VitaBridgeWorkoutDetailActivity,
                    summary = summary,
                    widthPx = w,
                    heightPx = h,
                )
                if (basemap != null && !isFinishing && !isDestroyed && currentTrackSummary === summary) {
                    canvasView.setTrackSummary(summary, basemap)
                }
            }
        }
    }

    private fun bindInteractiveMapFooter(workout: UnifiedWorkout, summary: TrackSummary) {
        binding.vbDetailRouteMapAction.removeAllViews()
        binding.vbDetailRouteMapAction.isVisible = false
        val summaryId = workout.localSummaryId
        if (!workout.isLocalDb || summaryId == null) return

        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                if (!VitaBridgeRouteCanvasView.hasOfflineMaps(this@VitaBridgeWorkoutDetailActivity)) {
                    return@withContext null
                }
                val devices = GBApplication.appOrNull()?.deviceManager?.devices.orEmpty()
                val decision = VitaBridgeWorkoutDeviceResolver.resolve(
                    isLocalDb = workout.isLocalDb,
                    localSummaryId = summaryId,
                    localDeviceAddress = workout.localDeviceAddress,
                    devices = devices,
                    addressOf = { it.address },
                )
                if (decision !is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_FOUND) {
                    return@withContext null
                }
                val localSummary = runCatching {
                    GBApplication.acquireDbReadOnly().use { db ->
                        db.daoSession.baseActivitySummaryDao.load(summaryId)
                    }
                }.getOrNull() ?: return@withContext null
                localSummary to decision.device
            }
            if (resolved != null && !isFinishing && !isDestroyed && currentTrackSummary === summary) {
                val (localSummary, device) = resolved
                binding.vbDetailRouteMapAction.removeAllViews()
                binding.vbDetailRouteMapAction.addView(
                    VitaBridgeButtons.rowCapsule(
                        context = this@VitaBridgeWorkoutDetailActivity,
                        text = getString(R.string.vb_workout_route_open_map),
                        tone = VitaBridgeButtons.Tone.TONAL,
                        onClick = {
                            val intent = Intent(this@VitaBridgeWorkoutDetailActivity, MapsTrackActivity::class.java).apply {
                                putExtra("summary", localSummary)
                                putExtra(GBDevice.EXTRA_DEVICE, device)
                            }
                            startActivity(intent)
                        },
                    ),
                )
                binding.vbDetailRouteMapAction.isVisible = true
            }
        }
    }

    private fun loadNumFont(): Typeface? =
        runCatching { ResourcesCompat.getFont(this, R.font.vb_num) }.getOrNull()

    private fun renderSplitsCard(summary: TrackSummary) {
        val splits = summary.splits
        if (splits.isEmpty()) {
            binding.vbDetailSplitsCard.isVisible = false
            return
        }
        binding.vbDetailSplitsCard.isVisible = true
        val bestPace = summary.bestKmPaceSecPerKm?.takeIf { it > 0 }
        if (bestPace != null) {
            binding.vbDetailSplitsBestBadge.text = getString(
                R.string.vb_workout_splits_fastest,
                VitaBridgeTrackAnalytics.formatPace(bestPace),
            )
            binding.vbDetailSplitsBestBadge.isVisible = true
        } else {
            binding.vbDetailSplitsBestBadge.isVisible = false
        }

        val hasHr = splits.any { it.avgHeartRateBpm != null }
        val hasElev = splits.any { it.elevationDeltaMeters != null }
        binding.vbDetailSplitsColHr.isVisible = hasHr
        binding.vbDetailSplitsColElev.isVisible = hasElev

        val rowsBox = binding.vbDetailSplitsRows
        rowsBox.removeAllViews()

        val validPaces = splits.mapNotNull { it.paceSecPerKm.takeIf { p -> p > 0 } }
        val fastestPace = validPaces.minOrNull()
        val slowestPace = validPaces.maxOrNull()
        val numFont = loadNumFont()
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        splits.forEachIndexed { idx, split ->
            if (idx > 0) {
                rowsBox.addView(VitaBridgeSurfaces.divider(this, horizontalInsetDp = 0))
            }
            rowsBox.addView(
                buildSplitRow(
                    split = split,
                    bestFullPace = bestPace,
                    fastestPace = fastestPace,
                    slowestPace = slowestPace,
                    hasHr = hasHr,
                    hasElev = hasElev,
                    numFont = numFont,
                    dp = dp,
                )
            )
        }
    }

    private fun buildSplitRow(
        split: KmSplit,
        bestFullPace: Int?,
        fastestPace: Int?,
        slowestPace: Int?,
        hasHr: Boolean,
        hasElev: Boolean,
        numFont: Typeface?,
        dp: (Int) -> Int,
    ): LinearLayout {
        val isFastest = !split.isPartial && bestFullPace != null && split.paceSecPerKm == bestFullPace
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
        }

        val kmLabel = if (split.isPartial) {
            getString(R.string.vb_workout_splits_partial_km, split.distanceMeters / 1000.0)
        } else {
            split.index.toString()
        }
        row.addView(
            TextView(this).apply {
                text = kmLabel
                textSize = 12.5f
                typeface = Typeface.create(numFont, if (isFastest) Typeface.BOLD else Typeface.NORMAL)
                fontFeatureSettings = "tnum"
                setTextColor(
                    ContextCompat.getColor(
                        this@VitaBridgeWorkoutDetailActivity,
                        if (isFastest) R.color.vb_teal_ink else R.color.vb_ink2,
                    )
                )
                layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        )

        val paceContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
        }

        val barFraction = computeSplitBarFraction(split.paceSecPerKm, fastestPace, slowestPace)
        val barTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, dp(8), 1f)
            setBackgroundResource(R.drawable.vb_bg_pill_sunk)
        }
        if (barFraction > 0f) {
            barTrack.addView(
                View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, barFraction)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(4).toFloat()
                        setColor(
                            ContextCompat.getColor(
                                this@VitaBridgeWorkoutDetailActivity,
                                if (isFastest) R.color.vb_teal else R.color.vb_sky,
                            )
                        )
                    }
                }
            )
            if (barFraction < 1f) {
                barTrack.addView(
                    View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - barFraction)
                    }
                )
            }
        }
        paceContainer.addView(barTrack)

        paceContainer.addView(
            TextView(this).apply {
                text = VitaBridgeTrackAnalytics.formatPace(split.paceSecPerKm)
                textSize = 13f
                gravity = Gravity.END
                typeface = Typeface.create(numFont, if (isFastest) Typeface.BOLD else Typeface.NORMAL)
                fontFeatureSettings = "tnum"
                setTextColor(
                    ContextCompat.getColor(
                        this@VitaBridgeWorkoutDetailActivity,
                        if (isFastest) R.color.vb_teal_ink else R.color.vb_ink,
                    )
                )
                layoutParams = LinearLayout.LayoutParams(dp(50), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                }
            }
        )
        row.addView(paceContainer)

        if (hasHr) {
            row.addView(
                TextView(this).apply {
                    text = split.avgHeartRateBpm?.let { "$it bpm" } ?: "--"
                    textSize = 12.5f
                    gravity = Gravity.END
                    maxLines = 1
                    typeface = numFont
                    fontFeatureSettings = "tnum"
                    setTextColor(
                        ContextCompat.getColor(
                            this@VitaBridgeWorkoutDetailActivity,
                            if (split.avgHeartRateBpm != null) R.color.vb_ink2 else R.color.vb_ink3,
                        )
                    )
                    layoutParams = LinearLayout.LayoutParams(dp(58), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )
        }

        if (hasElev) {
            val elevText = split.elevationDeltaMeters?.let { delta ->
                val rounded = delta.roundToInt()
                when {
                    rounded > 0 -> "+$rounded m"
                    rounded < 0 -> "$rounded m"
                    else -> "0 m"
                }
            } ?: "--"
            row.addView(
                TextView(this).apply {
                    text = elevText
                    textSize = 12.5f
                    gravity = Gravity.END
                    maxLines = 1
                    typeface = numFont
                    fontFeatureSettings = "tnum"
                    setTextColor(
                        ContextCompat.getColor(
                            this@VitaBridgeWorkoutDetailActivity,
                            if (split.elevationDeltaMeters != null) R.color.vb_ink2 else R.color.vb_ink3,
                        )
                    )
                    layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )
        }

        return row
    }

    private fun computeSplitBarFraction(paceSecPerKm: Int, fastestPace: Int?, slowestPace: Int?): Float {
        if (paceSecPerKm <= 0 || fastestPace == null || slowestPace == null || fastestPace <= 0) return 0f
        val maxSpeed = 1.0 / fastestPace
        val minSpeed = 1.0 / slowestPace
        if (maxSpeed <= minSpeed) return 0.82f
        val speed = 1.0 / paceSecPerKm
        return (0.35 + 0.65 * ((speed - minSpeed) / (maxSpeed - minSpeed))).toFloat().coerceIn(0.35f, 1f)
    }

    private fun renderSourceBadges(workout: UnifiedWorkout) {
        val row = binding.vbDetailSources
        row.removeAllViews()
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        val isVendorMigration = workout.sourcePackage?.startsWith(
            VitaBridgeWorkoutAssembler.VENDOR_MIGRATION_SOURCE_PREFIX
        ) == true
        row.addView(
            buildPlate(
                when {
                    workout.isLocalDb -> R.drawable.ic_vb_tab_devices
                    isVendorMigration -> R.drawable.ic_vb_file
                    else -> R.drawable.ic_vb_cloud
                },
                if (workout.isLocalDb) workout.sourceLabel else getString(R.string.vb_workouts_from_source, workout.sourceLabel),
                if (workout.isLocalDb || isVendorMigration) R.color.vb_teal_ink else R.color.vb_cloud,
                if (workout.isLocalDb || isVendorMigration) R.drawable.vb_bg_pill_teal_tint else R.drawable.vb_bg_pill_cloud_tint
            )
        )

        if (workout.hrLinkedByTimeWindow && !workout.hrSourceLabel.isNullOrBlank()) {
            row.addView(
                ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                        marginStart = dp(6)
                        marginEnd = dp(6)
                    }
                    setImageResource(R.drawable.ic_vb_link)
                    setColorFilter(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink3))
                }
            )
            row.addView(
                buildPlate(
                    R.drawable.ic_vb_tab_devices,
                    getString(R.string.vb_workouts_hr_source, workout.hrSourceLabel),
                    R.color.vb_teal_ink,
                    R.drawable.vb_bg_pill_teal_tint
                )
            )
        }

        if (workout.mergedSourceCount > 1) {
            row.addView(
                TextView(this).apply {
                    text = getString(R.string.vb_workouts_merged, workout.mergedSourceCount)
                    textSize = 12f
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink2))
                    setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(8) }
                }
            )
        }
    }

    private fun renderHeroMetrics(
        workout: UnifiedWorkout,
        strength: ParsedStrengthWorkout?,
        trackSummary: TrackSummary? = null,
    ) {
        val container = binding.vbDetailHeroMetrics
        container.removeAllViews()
        val numFmt = NumberFormat.getIntegerInstance(Locale.US)

        val metrics = mutableListOf<Triple<String, String, String>>()
        val secondaryMetrics = mutableListOf<Triple<String, String, String>>()
        if (strength != null && strength.totalSets > 0) {
            metrics.add(Triple(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_f03c0d58), workout.durationMinutes.toString(), this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_5b0acd18)))
            workout.activeCaloriesKcal?.let { metrics.add(Triple(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_f5eec974), numFmt.format(it), " kcal")) }
            val setsLabel = if (strength.incomplete) R.string.vb_strength_recognized_sets else R.string.vb_ui_s_3f155ff4
            metrics.add(Triple(getString(setsLabel), strength.totalSets.toString(), getString(R.string.vb_ui_s_672ec38a)))
            if (strength.totalVolume > 0.0) {
                val volumeLabel = if (strength.incomplete) R.string.vb_strength_recognized_volume else R.string.vb_ui_s_f1e9ffc2
                // OpenGym's Health Connect export omits the heading that holds the weight unit.
                val unit = strength.weightUnit ?: "kg"
                metrics.add(Triple(getString(volumeLabel), numFmt.format(strength.totalVolume.roundToInt()), unit))
            } else {
                val repsLabel = if (strength.incomplete) R.string.vb_strength_recognized_reps else R.string.vb_ui_s_f8065947
                metrics.add(Triple(getString(repsLabel), strength.totalReps.toString(), getString(R.string.vb_ui_s_793578ec)))
            }
        } else {
            val effectiveDistanceMeters = workout.distanceMeters?.takeIf { it > 0.0 }
                ?: trackSummary?.totalDistanceMeters?.takeIf { it > 0.0 }
            effectiveDistanceMeters?.let {
                metrics.add(Triple(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_9f5c1f37), String.format(Locale.US, "%.2f", it / 1000.0), " km"))
            }
            if (workout.category == WorkoutCategory.RUNNING) {
                val avgPaceSec = workout.avgSpeedMps?.takeIf { it > 0.3 }?.let { (1000.0 / it).roundToInt() }
                    ?: trackSummary?.avgPaceSecPerKm?.takeIf { it > 0 }
                avgPaceSec?.let { secPerKm ->
                    metrics.add(Triple(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_2a2ae04f), VitaBridgeTrackAnalytics.formatPace(secPerKm), " /km"))
                }
            } else {
                val effectiveSpeedMps = workout.avgSpeedMps?.takeIf { it > 0.3 }
                    ?: trackSummary?.avgPaceSecPerKm?.takeIf { it > 0 }?.let { 1000.0 / it }
                effectiveSpeedMps?.let { speed ->
                    metrics.add(Triple(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_f95a9ad4), String.format(Locale.US, "%.1f", speed * 3.6), " km/h"))
                }
            }
            workout.activeCaloriesKcal?.let { metrics.add(Triple(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_f5eec974), numFmt.format(it), " kcal")) }
            workout.avgHeartRate?.let { metrics.add(Triple(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_87c943d5), it.toString(), " bpm")) }
            val effectiveElevGain = workout.elevationGainMeters?.takeIf { it >= 1.0 }
                ?: trackSummary?.elevationGainMeters?.takeIf { it >= 1.0 }
            effectiveElevGain?.let {
                metrics.add(Triple(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_9450765e), it.roundToInt().toString(), " m"))
            }
            if (metrics.size < 4) {
                metrics.add(Triple(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_f03c0d58), workout.durationMinutes.toString(), this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_5b0acd18)))
            }

            if (workout.category == WorkoutCategory.RUNNING || workout.category == WorkoutCategory.WALKING) {
                trackSummary?.bestKmPaceSecPerKm?.takeIf { it > 0 }?.let { bestPace ->
                    secondaryMetrics.add(
                        Triple(
                            getString(R.string.vb_workout_detail_best_pace),
                            VitaBridgeTrackAnalytics.formatPace(bestPace),
                            " /km",
                        )
                    )
                }
            }
            val effectiveCadence = workout.avgCadenceSpm?.takeIf { it > 0 }
                ?: trackSummary?.avgCadenceSpm?.takeIf { it > 0 }
            effectiveCadence?.let { cadence ->
                secondaryMetrics.add(
                    Triple(
                        getString(R.string.vb_workout_detail_avg_cadence),
                        cadence.toString(),
                        " " + getString(R.string.vb_workout_detail_cadence_unit),
                    )
                )
            }
        }

        val display = metrics.take(4)
        val numFont = loadNumFont()
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        for (rowIdx in 0..1) {
            val start = rowIdx * 2
            if (start >= display.size) break
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIdx > 0) topMargin = dp(14)
                }
            }
            for (c in 0..1) {
                val item = display.getOrNull(start + c) ?: continue
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                cell.addView(
                    TextView(this).apply {
                        text = item.first
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink3))
                    }
                )
                cell.addView(
                    TextView(this).apply {
                        text = buildValueWithUnit(item.second, item.third)
                        textSize = 28f
                        typeface = Typeface.create(numFont, Typeface.BOLD)
                        fontFeatureSettings = "tnum"
                        includeFontPadding = false
                        setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink))
                        setPadding(0, dp(3), 0, 0)
                    }
                )
                row.addView(cell)
            }
            container.addView(row)
        }

        if (secondaryMetrics.isNotEmpty()) {
            container.addView(
                View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        topMargin = dp(14)
                        bottomMargin = dp(12)
                    }
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_hair))
                }
            )
            val secRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            for (item in secondaryMetrics.take(2)) {
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                cell.addView(
                    TextView(this).apply {
                        text = item.first
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink3))
                    }
                )
                cell.addView(
                    TextView(this).apply {
                        text = buildValueWithUnit(item.second, item.third)
                        textSize = 18f
                        typeface = Typeface.create(numFont, Typeface.BOLD)
                        fontFeatureSettings = "tnum"
                        includeFontPadding = false
                        setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink))
                        setPadding(0, dp(2), 0, 0)
                    }
                )
                secRow.addView(cell)
            }
            container.addView(secRow)
        }
    }

    private fun renderHeartRateCard(workout: UnifiedWorkout) {
        val summary = formatWorkoutHeartRateSummary(this, workout.avgHeartRate, workout.maxHeartRate)
        if (summary.isEmpty() && workout.hrSeries.size < 2) {
            binding.vbDetailHrCard.isVisible = false
            return
        }
        binding.vbDetailHrCard.isVisible = true
        binding.vbDetailHrSummary.isVisible = summary.isNotEmpty()
        binding.vbDetailHrSummary.text = summary

        if (workout.hrSeries.size >= 2) {
            binding.vbDetailHrCurve.isVisible = true
            binding.vbDetailHrCurve.setSamples(workout.hrSeries)
            renderHrZones(workout.hrSeries)
        } else {
            binding.vbDetailHrCurve.isVisible = false
            binding.vbDetailHrZones.removeAllViews()
        }
    }

    private fun renderHrZones(series: List<Float>) {
        val zonesBox = binding.vbDetailHrZones
        zonesBox.removeAllViews()
        val profile = VitaBridgeCalorieEstimator.loadUserProfile(this)
        val maxHr = VitaBridgeCalorieEstimator.estimateMaxHr(profile.ageYears).toFloat()
        val counts = IntArray(5)
        for (bpm in series) {
            val pct = bpm / maxHr
            val idx = when {
                pct < 0.60f -> 0
                pct < 0.70f -> 1
                pct < 0.80f -> 2
                pct < 0.90f -> 3
                else -> 4
            }
            counts[idx]++
        }
        val total = max(1, series.size)
        val labels = arrayOf(this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_89e31e1a), this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_5c939138), this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_c110bc98), this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_0ec1a363), this@VitaBridgeWorkoutDetailActivity.getString(R.string.vb_ui_s_a4618818))
        val colors = intArrayOf(R.color.vb_sky, R.color.vb_teal, R.color.vb_leaf, R.color.vb_amber, R.color.vb_orange)
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        for (i in 0..4) {
            val pctInt = ((counts[i] * 100f) / total).roundToInt()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
            row.addView(
                TextView(this).apply {
                    text = labels[i]
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink2))
                    layoutParams = LinearLayout.LayoutParams(dp(92), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )
            val barTrack = LinearLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(8), 1f).apply {
                    marginStart = dp(6)
                    marginEnd = dp(8)
                }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk)
            }
            if (pctInt > 0) {
                barTrack.addView(
                    View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, pctInt.toFloat())
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = dp(4).toFloat()
                            setColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, colors[i]))
                        }
                    }
                )
                if (pctInt < 100) {
                    barTrack.addView(
                        View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (100 - pctInt).toFloat())
                        }
                    )
                }
            }
            row.addView(barTrack)
            row.addView(
                TextView(this).apply {
                    text = "$pctInt%"
                    textSize = 12f
                    gravity = Gravity.END
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink3))
                    layoutParams = LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )
            zonesBox.addView(row)
        }

        // ActivityUser supplies a default birthday when the profile preference is absent.
        val hasProfileBirthday = GBApplication.getPrefs().getString(ActivityUser.PREF_USER_DATE_OF_BIRTH, null) != null
        val estimateHint = if (hasProfileBirthday) {
            R.string.vb_workout_detail_hr_estimate_profile
        } else {
            R.string.vb_workout_detail_hr_estimate_default
        }
        zonesBox.addView(
            TextView(this).apply {
                text = getString(estimateHint, profile.ageYears, maxHr.roundToInt())
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink3))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
        )
    }

    private fun renderStrengthOrNotes(workout: UnifiedWorkout, parsed: ParsedStrengthWorkout?) {
        binding.vbDetailNotesCard.isVisible = !workout.notes.isNullOrBlank() && (parsed == null || parsed.showRawNotes)
        binding.vbDetailNotesText.text = workout.notes
        if (parsed != null && parsed.exercises.isNotEmpty()) {
            binding.vbDetailStrengthCard.isVisible = true
            val box = binding.vbDetailStrengthContainer
            box.removeAllViews()

            val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
            val numFmt = NumberFormat.getIntegerInstance(Locale.US)
            val maxVol = max(1.0, parsed.exercises.maxOfOrNull { it.totalVolume } ?: 1.0)
            val weightUnit = parsed.weightUnit?.let { " $it" }.orEmpty()

            box.addView(
                TextView(this).apply {
                    val title = if (parsed.incomplete) R.string.vb_strength_detail_partial else R.string.vb_strength_detail
                    text = getString(title, parsed.exercises.size, parsed.totalSets)
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink))
                }
            )

            parsed.exercises.forEachIndexed { idx, ex ->
                if (idx > 0) {
                    box.addView(
                        View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                                topMargin = dp(14)
                                bottomMargin = dp(14)
                            }
                            setBackgroundColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_hair))
                        }
                    )
                }

                // Exercise title + volume right label
                val header = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = if (idx == 0) dp(12) else 0 }
                }
                header.addView(
                    TextView(this).apply {
                        text = ex.name
                        textSize = 14.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
                val rightSummary = when {
                    ex.hasUnparsedSets -> getString(R.string.vb_strength_unparsed_sets)
                    ex.totalVolume > 0.0 -> getString(
                        R.string.vb_r2_dtl_sets_volume,
                        ex.sets.size,
                        numFmt.format(ex.totalVolume.roundToInt()),
                        weightUnit,
                    )
                    else -> getString(R.string.vb_r2_dtl_sets_reps, ex.sets.size, ex.totalReps)
                }
                header.addView(
                    TextView(this).apply {
                        text = rightSummary
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_teal_ink))
                        setPadding(dp(8), 0, 0, 0)
                    }
                )
                box.addView(header)

                // Progression chips are populated when the 45-day history lookup completes.
                val chipRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(4) }
                }
                progressionChipRows[VitaBridgeStrengthProgressionEngine.normalizeExerciseName(ex.name)] = chipRow
                box.addView(chipRow)

                // Relative volume visual bar (for weighted exercises)
                if (!parsed.incomplete && ex.totalVolume > 0.0) {
                    val frac = (ex.totalVolume / maxVol).toFloat().coerceIn(0.08f, 1f)
                    val track = LinearLayout(this).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply {
                            topMargin = dp(6)
                        }
                        setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                    }
                    track.addView(
                        View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, frac)
                            background = android.graphics.drawable.GradientDrawable().apply {
                                cornerRadius = dp(3).toFloat()
                                setColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_orange))
                            }
                        }
                    )
                    if (frac < 1f) {
                        track.addView(
                            View(this).apply {
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - frac)
                            }
                        )
                    }
                    box.addView(track)
                }

                // Set chips wrapped cleanly via FlexboxLayout so long labels never clip
                val flexRow = FlexboxLayout(this).apply {
                    flexDirection = FlexDirection.ROW
                    flexWrap = FlexWrap.WRAP
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                }
                val setUnit = parsed.weightUnit ?: "kg"
                for (set in ex.sets) {
                    val isFailure = set.tag == "F"
                    val weightStr = set.parts.first().weight?.let { w ->
                        if (w % 1.0 == 0.0) "${w.toInt()} $setUnit × ${set.reps}" else "$w $setUnit × ${set.reps}"
                    } ?: getString(R.string.vb_r2_dtl_reps_count, set.reps)
                    val tagStr = VitaBridgeStrengthNotesParser.formatTagLabel(set.tag, this)?.let { " · $it" }.orEmpty()
                    flexRow.addView(
                        TextView(this).apply {
                            text = set.originalText ?: "$weightStr$tagStr"
                            textSize = 12f
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            setTextColor(
                                ContextCompat.getColor(
                                    this@VitaBridgeWorkoutDetailActivity,
                                    if (isFailure) R.color.vb_orange else R.color.vb_ink2
                                )
                            )
                            background = android.graphics.drawable.GradientDrawable().apply {
                                cornerRadius = dp(12).toFloat()
                                setColor(
                                    ContextCompat.getColor(
                                        this@VitaBridgeWorkoutDetailActivity,
                                        if (isFailure) R.color.vb_orange_tint else R.color.vb_sunk
                                    )
                                )
                            }
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                            layoutParams = FlexboxLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply {
                                marginEnd = dp(8)
                                bottomMargin = dp(8)
                            }
                        }
                    )
                }
                box.addView(flexRow)
            }
        }

        loadProgressionHistory(workout, parsed)
    }

    /**
     * Loads up to 45 days of earlier workouts off the main thread and re-binds progression chips.
     * Only sessions in [start - 45d, start - 1ms] with a compatible unit are compared.
     */
    private fun loadProgressionHistory(workout: UnifiedWorkout, parsed: ParsedStrengthWorkout?) {
        if (parsed == null) return
        lifecycleScope.launch {
            val progressions = withContext(Dispatchers.IO) {
                val zone = ZoneId.systemDefault()
                val cutoff = workout.startTimeMs - PROGRESSION_LOOKBACK_DAYS * 86_400_000L
                val assembled = runCatching {
                    VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                        context = applicationContext,
                        lookbackDays = PROGRESSION_LOOKBACK_DAYS,
                        zoneId = zone,
                        weekReferenceDate = Instant.ofEpochMilli(workout.startTimeMs).atZone(zone).toLocalDate()
                    )
                }.getOrNull() ?: return@withContext emptyList()
                val history = assembled.workouts.asSequence()
                    .filter { it.id != workout.id && it.startTimeMs in cutoff until workout.startTimeMs }
                    .sortedByDescending { it.startTimeMs }
                    .mapNotNull { VitaBridgeStrengthNotesParser.parse(it.notes, it.notesSourcePackage) }
                    .toList()
                VitaBridgeStrengthProgressionEngine.compareWorkout(parsed, history)
            }
            if (!isFinishing && !isDestroyed) {
                bindProgressionChips(progressions)
            }
        }
    }

    private fun bindProgressionChips(progressions: List<StrengthExerciseProgression>) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val numFont = loadNumFont()
        for (progression in progressions) {
            val row = progressionChipRows[progression.normalizedName] ?: continue
            row.removeAllViews()
            val deltaLabel = VitaBridgeStrengthProgressionEngine.formatDeltaVolumeChip(progression)
            if (deltaLabel != null) {
                val isPositive = (progression.deltaVolume ?: 0.0) > 0.0
                row.addView(
                    buildProgressionChip(
                        label = deltaLabel,
                        bgColor = if (isPositive) R.color.vb_leaf_tint else R.color.vb_sunk,
                        fgColor = if (isPositive) R.color.vb_leaf_ink else R.color.vb_ink3,
                        textSize = 12f,
                        typeface = numFont,
                        bold = false,
                        marginEnd = if (progression.isNewPr) dp(6) else 0,
                        dp = dp
                    )
                )
            }
            if (progression.isNewPr) {
                row.addView(
                    buildProgressionChip(
                        label = getString(R.string.vb_r3_ar_new_pr),
                        bgColor = R.color.vb_amber_tint,
                        fgColor = R.color.vb_amber_ink,
                        textSize = 12f,
                        typeface = null,
                        bold = true,
                        marginEnd = 0,
                        dp = dp
                    )
                )
            }
        }
    }

    private fun buildProgressionChip(
        label: String,
        bgColor: Int,
        fgColor: Int,
        textSize: Float,
        typeface: Typeface?,
        bold: Boolean,
        marginEnd: Int,
        dp: (Int) -> Int
    ): TextView = TextView(this).apply {
        text = label
        this.textSize = textSize
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, fgColor))
        if (typeface != null) setTypeface(typeface, if (bold) Typeface.BOLD else Typeface.NORMAL)
        else setTypeface(null, if (bold) Typeface.BOLD else Typeface.NORMAL)
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(99).toFloat()
            setColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, bgColor))
        }
        setPadding(dp(9), dp(4), dp(9), dp(4))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { this.marginEnd = marginEnd }
    }

    private fun renderNativeButton(workout: UnifiedWorkout) {
        val summaryId = workout.localSummaryId
        val decision = VitaBridgeWorkoutDeviceResolver.resolve(
            isLocalDb = workout.isLocalDb,
            localSummaryId = summaryId,
            localDeviceAddress = workout.localDeviceAddress,
            devices = GBApplication.appOrNull()?.deviceManager?.devices.orEmpty(),
            addressOf = { it.address },
        )
        if (decision !is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_FOUND) {
            binding.vbDetailNativeBtn.isVisible = false
            return
        }
        val device = decision.device
        binding.vbDetailNativeBtn.removeAllViews()
        binding.vbDetailNativeBtn.addView(
            VitaBridgeButtons.full(
                context = this,
                text = getString(R.string.vb_workout_detail_open_full),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ) {
                startActivity(WorkoutDetailsActivity.createSingleWorkoutIntent(this, summaryId!!, device))
            },
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        binding.vbDetailNativeBtn.isVisible = true
    }

    private fun renderDeleteImportedButton(workout: UnifiedWorkout) {
        val trackPath = workout.importedTrackPath?.takeIf { it.isNotBlank() }
        if (trackPath == null) {
            binding.vbDetailDeleteImportBtn.isVisible = false
            return
        }
        binding.vbDetailDeleteImportBtn.removeAllViews()
        binding.vbDetailDeleteImportBtn.addView(
            VitaBridgeButtons.full(
                context = this,
                text = getString(R.string.vb_import_delete_btn),
                tone = VitaBridgeButtons.Tone.DANGER_TONAL,
            ) {
                VitaBridgeDialogs.showConfirm(
                    context = this,
                    title = getString(R.string.vb_import_delete_confirm_title),
                    message = getString(R.string.vb_import_delete_confirm_message),
                    positiveLabel = getString(R.string.vb_import_delete_btn),
                    destructive = true,
                ) {
                    lifecycleScope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            VitaBridgeImportedWorkoutStore.deleteByIdOrTrackPath(
                                applicationContext,
                                workout.id,
                                trackPath,
                            )
                        }
                        if (!isFinishing && !isDestroyed && deleted) {
                            Toast.makeText(
                                this@VitaBridgeWorkoutDetailActivity,
                                getString(R.string.vb_import_delete_done_toast),
                                Toast.LENGTH_SHORT,
                            ).show()
                            finish()
                        }
                    }
                }
            },
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        binding.vbDetailDeleteImportBtn.isVisible = true
    }

    private fun buildPlate(iconRes: Int, label: String, iconColorRes: Int, bgRes: Int): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(bgRes)
            setPadding(dp(9), dp(5), dp(11), dp(5))
            addView(
                ImageView(this@VitaBridgeWorkoutDetailActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(13), dp(13))
                    setImageResource(iconRes)
                    setColorFilter(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, iconColorRes))
                }
            )
            addView(
                TextView(this@VitaBridgeWorkoutDetailActivity).apply {
                    text = label
                    textSize = 12f
                    gravity = Gravity.CENTER_VERTICAL
                    includeFontPadding = false
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutDetailActivity, R.color.vb_ink2))
                    setPadding(dp(5), 0, 0, 0)
                }
            )
        }
    }

    private fun buildValueWithUnit(value: String, unit: String): CharSequence {
        val sb = SpannableStringBuilder(value)
        if (unit.isNotEmpty()) {
            val s = sb.length
            sb.append(unit)
            sb.setSpan(AbsoluteSizeSpan(12, true), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(
                ForegroundColorSpan(ContextCompat.getColor(this, R.color.vb_ink3)),
                s,
                sb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return sb
    }

    companion object {
        private const val EXTRA_WORKOUT = "vb_extra_workout"
        private const val PROGRESSION_LOOKBACK_DAYS = 45
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

        fun createIntent(context: Context, workout: UnifiedWorkout): Intent =
            Intent(context, VitaBridgeWorkoutDetailActivity::class.java).apply {
                putExtra(EXTRA_WORKOUT, workout)
            }
    }
}

