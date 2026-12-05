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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes

import java.util.Locale
import kotlin.math.abs

/** Volume and estimated-1RM progression of one exercise against the most recent comparable session. */
data class StrengthExerciseProgression(
    val exerciseName: String,
    val normalizedName: String,
    val currentVolume: Double,
    val previousVolume: Double?,
    val deltaVolume: Double?,
    val currentBestEpley1Rm: Double?,
    val previousBestEpley1Rm: Double?,
    val isNewPr: Boolean,
    val unit: String
)

/** Pure-Kotlin, brand-neutral strength progression calculations over parsed workout notes. */
internal object VitaBridgeStrengthProgressionEngine {

    private const val DEFAULT_UNIT = "kg"
    private const val PR_EPSILON = 1e-6

    /** Trims, lowercases, collapses whitespace and strips trailing punctuation from an exercise name. */
    fun normalizeExerciseName(name: String): String = name.trim()
        .lowercase()
        .replace(Regex("""\s+"""), " ")
        .trimEnd { it.isWhitespace() || it in ".!?\"'“”‘’—–-[]{}" }

    /** Epley 1RM estimate; null for non-positive weight or reps, exact weight for a single rep. */
    fun estimateEpley1Rm(weight: Double, reps: Int): Double? = when {
        weight <= 0.0 || reps <= 0 -> null
        reps == 1 -> weight
        else -> weight * (1.0 + reps / 30.0)
    }

    /**
     * Compares [current] with history ordered most-recent-first: the first matching exercise
     * in a compatible-unit workout provides [StrengthExerciseProgression.previousVolume],
     * while all matching exercises provide the previous best 1RM. Historical workouts whose
     * normalized weight unit differs from [currentUnit] are ignored entirely.
     */
    fun compareExercise(
        current: ParsedStrengthExercise,
        currentUnit: String?,
        historyWorkouts: List<ParsedStrengthWorkout>
    ): StrengthExerciseProgression {
        val unit = currentUnit?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: DEFAULT_UNIT
        val normalizedName = normalizeExerciseName(current.name)

        val matchingHistory = historyWorkouts.asSequence()
            .filter { (it.weightUnit?.trim()?.lowercase()?.takeIf { u -> u.isNotEmpty() } ?: DEFAULT_UNIT) == unit }
            .flatMap { it.exercises.asSequence() }
            .filter { normalizeExerciseName(it.name) == normalizedName }
            .toList()

        val previousVolume = matchingHistory.firstOrNull()?.totalVolume
        val deltaVolume = previousVolume?.takeIf { current.totalVolume > 0.0 || it > 0.0 }
            ?.let { current.totalVolume - it }

        val currentBestEpley1Rm = current.bestEpley1Rm()
        val previousBestEpley1Rm = matchingHistory.asSequence()
            .mapNotNull { it.bestEpley1Rm() }
            .maxOrNull()

        return StrengthExerciseProgression(
            exerciseName = current.name,
            normalizedName = normalizedName,
            currentVolume = current.totalVolume,
            previousVolume = previousVolume,
            deltaVolume = deltaVolume,
            currentBestEpley1Rm = currentBestEpley1Rm,
            previousBestEpley1Rm = previousBestEpley1Rm,
            isNewPr = currentBestEpley1Rm != null && previousBestEpley1Rm != null &&
                currentBestEpley1Rm > previousBestEpley1Rm + PR_EPSILON,
            unit = unit
        )
    }

    private fun ParsedStrengthExercise.bestEpley1Rm(): Double? = sets.asSequence()
        .flatMap { it.parts.asSequence() }
        .filter { (it.weight ?: 0.0) > 0.0 }
        .mapNotNull { estimateEpley1Rm(it.weight!!, it.reps) }
        .maxOrNull()

    /**
     * Compares every exercise of [current] against matching exercises in [historyWorkouts]
     * (most-recent-first). The list follows [current] exercise order; names without a match
     * still get a progression with null deltas for a clean initial render.
     */
    fun compareWorkout(
        current: ParsedStrengthWorkout,
        historyWorkouts: List<ParsedStrengthWorkout>
    ): List<StrengthExerciseProgression> = current.exercises.map { exercise ->
        compareExercise(exercise, current.weightUnit, historyWorkouts)
    }

    /** Compact label for a delta-volume chip; null when the change is below the 0.5 display threshold. */
    fun formatDeltaVolumeChip(progression: StrengthExerciseProgression): String? {
        val delta = progression.deltaVolume ?: return null
        if (abs(delta) < 0.5) return null
        val rounded = delta.roundToInt()
        val sign = if (delta > 0.0) "+" else ""
        return String.format(Locale.US, "%s%d %s", sign, rounded, progression.unit)
    }

    private fun Double.roundToInt(): Int = Math.round(this).toInt()
}
