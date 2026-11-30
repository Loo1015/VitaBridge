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
import android.graphics.Color
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.charts.CaloriesDailyFragment
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.vitabridge.BmrMethod
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCalorieEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.widgets.GaugeSpec
import nodomain.freeyourgadget.gadgetbridge.widgets.MiniChart
import nodomain.freeyourgadget.gadgetbridge.widgets.Stat
import nodomain.freeyourgadget.gadgetbridge.widgets.StatusLine
import nodomain.freeyourgadget.gadgetbridge.widgets.TileAxis
import nodomain.freeyourgadget.gadgetbridge.widgets.TileModel
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetConfig
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetDataScope
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetHistory
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetVariant
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.CaloriesWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.MetricWidget
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * Optional VitaBridge P1 widget showing branched daily energy expenditure:
 * Katch-McArdle / Mifflin BMR + non-exercise band NEAT + Health Connect / local workouts (zero double-counting).
 */
object VitaBridgeDailyEnergyWidget : MetricWidget<VitaBridgeDailyEnergyWidget.Data>() {
    override val id = "vitabridge_daily_energy"
    override val label = R.string.vb_widget_daily_energy
    override val icon = R.drawable.ic_calories
    override val chartTab = "calories"

    override val variants = listOf(
        CaloriesWidget.SEGMENTED,
        WidgetVariant.NUMBER,
        WidgetVariant.TALL,
        WidgetVariant.WIDE,
        WidgetVariant.METRIC_LARGE,
    )

    override fun isSupportedBy(device: GBDevice): Boolean = VitaBridgeUiMode.isEnabled()

    override fun onClick(view: android.view.View, variant: WidgetVariant, config: WidgetConfig, timestamp: Int) {
        view.context.startActivity(VitaBridgeEnergyDetailActivity.createIntent(view.context, timestamp))
    }

    override fun chartMode(variant: WidgetVariant): String =
        CaloriesDailyFragment.GaugeViewMode.TOTAL_CALORIES_SEGMENT.toString()

    override suspend fun loadData(scope: WidgetDataScope, config: WidgetConfig): Data {
        val ctx = GBApplication.getContext()
        val profile = VitaBridgeCalorieEstimator.loadUserProfile(ctx)
        val hourlyBand = runCatching { CaloriesWidget.hourlyKcal(scope) }.getOrElse { FloatArray(24) }

        val daysAgo = ChronoUnit.DAYS.between(scope.day, java.time.LocalDate.now(scope.zone))
            .toInt()
            .coerceIn(0, 60)
        val lookback = (daysAgo + 7).coerceIn(7, 90)
        val assembled = runCatching {
            VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                context = ctx,
                lookbackDays = lookback,
                zoneId = scope.zone,
                weekReferenceDate = scope.day
            )
        }.getOrNull()

        val dayWorkouts = assembled?.workouts?.filter { w ->
            Instant.ofEpochMilli(w.startTimeMs).atZone(scope.zone).toLocalDate() == scope.day
        }.orEmpty()

        val elapsedMinutes = if (scope.isToday) {
            val now = LocalTime.now(scope.zone)
            now.hour * 60 + now.minute
        } else {
            1440
        }

        val est = VitaBridgeCalorieEstimator.estimateDailyEnergy(
            date = scope.day,
            profile = profile,
            elapsedMinutesOfDay = elapsedMinutes,
            hourlyBandActiveKcal = hourlyBand,
            dayWorkouts = dayWorkouts,
            zoneId = scope.zone
        )

        return Data(
            totalKcal = est.totalKcal,
            restingKcal = est.restingKcal,
            neatKcal = est.neatKcal,
            workoutKcal = est.workoutKcal,
            hourlyActive = if (config.isLarge) est.hourlyActive else null,
            hoursStarted = scope.hoursStarted,
            bmrMethod = est.bmrMethod
        )
    }

    override fun previewData(): Data {
        val hourly = floatArrayOf(
            0f, 0f, 0f, 0f, 0f, 0f, 6f, 22f, 34f, 18f, 16f, 24f,
            30f, 14f, 16f, 20f, 18f, 140f, 180f, 20f, 12f, 0f, 0f, 0f,
        )
        return Data(
            totalKcal = 1986,
            restingKcal = 1416,
            neatKcal = 248,
            workoutKcal = 322,
            hourlyActive = hourly,
            hoursStarted = 20,
            bmrMethod = BmrMethod.KATCH_MCARDLE
        )
    }

    override fun model(context: Context, config: WidgetConfig, data: Data): TileModel {
        val number = NumberFormat.getInstance()
        val colors = intArrayOf(
            ContextCompat.getColor(context, R.color.vb_sky),
            ContextCompat.getColor(context, R.color.vb_teal),
            ContextCompat.getColor(context, R.color.vb_orange),
        )
        val values = floatArrayOf(
            data.restingKcal.coerceAtLeast(0).toFloat(),
            data.neatKcal.coerceAtLeast(0).toFloat(),
            data.workoutKcal.coerceAtLeast(0).toFloat(),
        )
        val sum = values.sum()
        val gauge = if (sum > 0f) {
            GaugeSpec.Zones(colors, FloatArray(3) { values[it] / sum }, gapBetweenSegments = false)
        } else {
            GaugeSpec.Zones(intArrayOf(Color.argb(25, 128, 128, 128)), floatArrayOf(1f), gapBetweenSegments = false)
        }
        val kcal = { v: Int -> context.getString(R.string.widget_value_kcal, number.format(v)) }
        val activeTotal = data.neatKcal + data.workoutKcal
        val hourly = data.hourlyActive

        return TileModel(
            value = number.format(data.totalKcal),
            gauge = gauge,
            status = if (config.isLargeStyle) {
                null
            } else {
                StatusLine.Text("${context.getString(R.string.vb_energy_neat)} ${number.format(data.neatKcal)} · ${context.getString(R.string.vb_energy_workout)} ${number.format(data.workoutKcal)}")
            },
            chart = if (config.isLargeStyle || config.isTall) null else MiniChart.Composition(colors, values),
            miniStats = if (config.isLargeStyle) {
                listOf(
                    Stat(kcal(data.restingKcal), context.getString(R.string.vb_energy_resting)),
                    Stat(kcal(activeTotal), "${context.getString(R.string.vb_energy_neat)}+${context.getString(R.string.vb_energy_workout)}"),
                )
            } else {
                emptyList()
            },
            largeChart = hourly?.let {
                CaloriesWidget.hourlyBars(
                    it,
                    values[0],
                    data.hoursStarted,
                    intArrayOf(colors[0], colors[2])
                )
            },
            axis = if (hourly != null) TileAxis.HOURS else emptyList(),
        )
    }

    class Data(
        val totalKcal: Int,
        val restingKcal: Int,
        val neatKcal: Int,
        val workoutKcal: Int,
        val hourlyActive: FloatArray? = null,
        val hoursStarted: Int = WidgetHistory.HOURS_PER_DAY,
        val bmrMethod: BmrMethod = BmrMethod.MIFFLIN_ST_JEOR,
    )
}
