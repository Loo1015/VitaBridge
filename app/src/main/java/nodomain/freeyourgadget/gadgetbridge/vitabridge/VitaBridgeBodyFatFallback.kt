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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

object VitaBridgeBodyFatFallback {

    private const val PREF_DELETED_WEIGHT_TOMBSTONES = "vitabridge_deleted_weight_tombstones_v1"
    private const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L
    private val SHORT_DATE_FMT = DateTimeFormatter.ofPattern("MM/dd", Locale.US)

    data class Entry(
        val timestampMs: Long,
        val weightKg: Float,
        val composition: BodyCompositionCalculator.BodyComposition?
    )

    data class Summary(
        val latestWeightKg: Float,
        val latestTimestampMs: Long,
        val effectiveComposition: BodyCompositionCalculator.BodyComposition?,
        val effectiveBodyFatPercent: Float?,
        val isBodyFatFallback: Boolean,
        val bodyFatSourceDateLabel: String?,
        val sevenDayAvgBodyFatPercent: Float?,
        val sevenDayValidCount: Int
    )

    @JvmStatic
    @JvmOverloads
    fun resolve(
        entriesNewestFirst: List<Entry>,
        zone: ZoneId = ZoneId.systemDefault(),
        context: Context? = null,
    ): Summary? {
        val latest = entriesNewestFirst.firstOrNull { it.weightKg > 0f } ?: return null
        val latestComp = latest.composition?.takeIf { it.bodyFatPercent > 0f }
        val fallbackEntry = if (latestComp != null) {
            latest
        } else {
            entriesNewestFirst.firstOrNull { (it.composition?.bodyFatPercent ?: 0f) > 0f }
        }

        val effectiveComp = latestComp ?: fallbackEntry?.composition
        val isFallback = latestComp == null && fallbackEntry != null
        val sourceLabel = if (isFallback && fallbackEntry != null) {
            val md = Instant.ofEpochMilli(fallbackEntry.timestampMs).atZone(zone).toLocalDate().format(SHORT_DATE_FMT)
            context?.getString(R.string.vb_r2_dtl_fat_carried_date, md) ?: "沿用 $md"
        } else {
            null
        }

        val cutoffMs = latest.timestampMs - SEVEN_DAYS_MS
        val validIn7d = entriesNewestFirst.filter {
            it.timestampMs >= cutoffMs && (it.composition?.bodyFatPercent ?: 0f) > 0f
        }
        val avg7d = if (validIn7d.isNotEmpty()) {
            validIn7d.map { it.composition!!.bodyFatPercent }.average().toFloat()
        } else {
            null
        }

        return Summary(
            latestWeightKg = latest.weightKg,
            latestTimestampMs = latest.timestampMs,
            effectiveComposition = effectiveComp,
            effectiveBodyFatPercent = effectiveComp?.bodyFatPercent,
            isBodyFatFallback = isFallback,
            bodyFatSourceDateLabel = sourceLabel,
            sevenDayAvgBodyFatPercent = avg7d,
            sevenDayValidCount = validIn7d.size
        )
    }

    @JvmStatic
    fun tombstoneKey(timestampMs: Long, weightKg: Float): String {
        val bucketSec = timestampMs / 1000L
        val tenthsKg = (weightKg * 10f).roundToInt()
        return "$bucketSec:$tenthsKg"
    }

    @JvmStatic
    fun markDeleted(context: Context, timestampMs: Long, weightKg: Float) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        val current = prefs.getStringSet(PREF_DELETED_WEIGHT_TOMBSTONES, emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(tombstoneKey(timestampMs, weightKg))
        prefs.edit().putStringSet(PREF_DELETED_WEIGHT_TOMBSTONES, current).apply()
    }

    @JvmStatic
    fun isDeleted(context: Context, timestampMs: Long, weightKg: Float): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        val set = prefs.getStringSet(PREF_DELETED_WEIGHT_TOMBSTONES, emptySet()) ?: return false
        return tombstoneKey(timestampMs, weightKg) in set
    }
}
