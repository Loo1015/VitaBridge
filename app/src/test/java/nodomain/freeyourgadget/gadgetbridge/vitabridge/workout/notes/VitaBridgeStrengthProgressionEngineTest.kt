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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeStrengthProgressionEngineTest {

    private fun weightedExercise(name: String, vararg weightReps: Pair<Double, Int>) =
        ParsedStrengthExercise(
            name = name,
            sets = weightReps.map { (weight, reps) ->
                ParsedStrengthSet(listOf(StrengthSetPart(weight, reps)))
            }
        )

    private fun bodyweightExercise(name: String, vararg reps: Int) = ParsedStrengthExercise(
        name = name,
        sets = reps.map { ParsedStrengthSet(listOf(StrengthSetPart(null, it))) }
    )

    private fun workout(vararg exercises: ParsedStrengthExercise, unit: String? = "kg") =
        ParsedStrengthWorkout(exercises = exercises.toList(), weightUnit = unit)

    @Test
    fun `normalizes casing extra whitespace and trailing punctuation`() {
        assertEquals("bench press", VitaBridgeStrengthProgressionEngine.normalizeExerciseName("  BENCH   PRESS  "))
        assertEquals("cable, row", VitaBridgeStrengthProgressionEngine.normalizeExerciseName("Cable, Row...!!"))
        assertEquals("引体向上 (pull-up)", VitaBridgeStrengthProgressionEngine.normalizeExerciseName(" 引体向上   (Pull-Up) "))
    }

    @Test
    fun `estimates epley 1rm and rejects invalid inputs`() {
        assertNull(VitaBridgeStrengthProgressionEngine.estimateEpley1Rm(0.0, 5))
        assertNull(VitaBridgeStrengthProgressionEngine.estimateEpley1Rm(50.0, 0))
        assertEquals(100.0, checkNotNull(VitaBridgeStrengthProgressionEngine.estimateEpley1Rm(100.0, 1)), 0.001)
        assertEquals(60.0, checkNotNull(VitaBridgeStrengthProgressionEngine.estimateEpley1Rm(50.0, 6)), 0.001)
    }

    @Test
    fun `uses most recent matching session for positive and negative volume delta`() {
        val current = weightedExercise("Bench Press", 60.0 to 10, 60.0 to 10) // 1200
        val history = listOf(
            workout(weightedExercise("  BENCH   PRESS ", 50.0 to 10, 50.0 to 10)), // 1000, most recent
            workout(weightedExercise("Bench Press", 40.0 to 10)), // 400, older
            workout(weightedExercise("Squat", 100.0 to 10))
        )

        val progression = VitaBridgeStrengthProgressionEngine.compareExercise(current, "kg", history)
        assertEquals("bench press", progression.normalizedName)
        assertEquals(1200.0, progression.currentVolume, 0.001)
        assertEquals(1000.0, progression.previousVolume ?: 0.0, 0.001)
        assertEquals(200.0, progression.deltaVolume ?: 0.0, 0.001)
        assertEquals("kg", progression.unit)
        assertTrue(progression.isNewPr) // 80 vs 66.67

        val lighter = weightedExercise("Bench Press", 40.0 to 10) // 400
        val decline = VitaBridgeStrengthProgressionEngine.compareExercise(lighter, "kg", history)
        assertEquals(-600.0, decline.deltaVolume ?: 0.0, 0.001)
        assertFalse(decline.isNewPr)
    }

    @Test
    fun `detects new pr tie and no previous history`() {
        val history = listOf(workout(weightedExercise("Squat", 80.0 to 10))) // Epley 106.67
        val current = weightedExercise("Squat", 90.0 to 10) // Epley 120

        val improved = VitaBridgeStrengthProgressionEngine.compareExercise(current, "kg", history)
        assertTrue(improved.isNewPr)
        assertEquals(120.0, improved.currentBestEpley1Rm ?: 0.0, 0.001)
        assertEquals(80.0 * (1.0 + 10 / 30.0), improved.previousBestEpley1Rm ?: 0.0, 0.001)

        val tie = VitaBridgeStrengthProgressionEngine.compareExercise(
            weightedExercise("Squat", 80.0 to 10), "kg", history
        )
        assertFalse(tie.isNewPr)

        val noHistory = VitaBridgeStrengthProgressionEngine.compareExercise(current, "kg", emptyList())
        assertNull(noHistory.previousVolume)
        assertNull(noHistory.deltaVolume)
        assertNull(noHistory.previousBestEpley1Rm)
        assertFalse(noHistory.isNewPr)
    }

    @Test
    fun `keeps kg and lb history strictly isolated`() {
        val current = weightedExercise("Overhead Press", 40.0 to 8)
        val history = listOf(
            workout(weightedExercise("Overhead Press", 35.0 to 8), unit = " lb "),
            workout(weightedExercise("Overhead Press", 30.0 to 8), unit = null)
        )

        val progression = VitaBridgeStrengthProgressionEngine.compareExercise(current, "KG", history)
        assertEquals("kg", progression.unit)
        assertEquals(320.0, progression.currentVolume, 0.001)
        assertEquals(240.0, progression.previousVolume ?: 0.0, 0.001) // only null-unit workout defaults to kg
        assertEquals(80.0, progression.deltaVolume ?: 0.0, 0.001)
        assertTrue(progression.isNewPr) // 52 vs 40 (only the null-unit kg history counts)
    }

    @Test
    fun `bodyweight exercise has no 1rm no pr and null delta`() {
        val current = bodyweightExercise("Pull-Up", 10, 10, 8)
        val history = listOf(workout(bodyweightExercise("Pull Up", 8, 8)))
        val progression = VitaBridgeStrengthProgressionEngine.compareExercise(current, null, history)

        assertEquals(0.0, progression.currentVolume, 0.001)
        assertEquals(0.0, progression.previousVolume ?: 0.0, 0.001)
        assertNull(progression.deltaVolume)
        assertNull(progression.currentBestEpley1Rm)
        assertNull(progression.previousBestEpley1Rm)
        assertFalse(progression.isNewPr)
    }

    @Test
    fun `formats delta volume chip with sign unit and threshold`() {
        val gain = VitaBridgeStrengthProgressionEngine.compareExercise(
            weightedExercise("Bench Press", 60.0 to 10, 60.0 to 10),
            "kg",
            listOf(workout(weightedExercise("Bench Press", 50.0 to 10, 50.0 to 10)))
        )
        assertEquals("+200 kg", VitaBridgeStrengthProgressionEngine.formatDeltaVolumeChip(gain))

        val loss = VitaBridgeStrengthProgressionEngine.compareExercise(
            weightedExercise("Bench Press", 40.0 to 10),
            "kg",
            listOf(workout(weightedExercise("Bench Press", 50.0 to 10)))
        )
        assertEquals("-100 kg", VitaBridgeStrengthProgressionEngine.formatDeltaVolumeChip(loss))

        val tiny = VitaBridgeStrengthProgressionEngine.compareExercise(
            weightedExercise("Bench Press", 50.0 to 10),
            "kg",
            listOf(workout(weightedExercise("Bench Press", 50.0 to 10)))
        )
        assertNull(VitaBridgeStrengthProgressionEngine.formatDeltaVolumeChip(tiny)) // below 0.5 threshold

        val historyLess = VitaBridgeStrengthProgressionEngine.compareExercise(
            weightedExercise("Bench Press", 50.0 to 10), "kg", emptyList()
        )
        assertNull(VitaBridgeStrengthProgressionEngine.formatDeltaVolumeChip(historyLess))
    }

    @Test
    fun `compareWorkout preserves exercise order and uses workout unit`() {
        val current = ParsedStrengthWorkout(
            exercises = listOf(
                weightedExercise("Bench Press", 60.0 to 5),
                weightedExercise("Squat", 80.0 to 5)
            ),
            weightUnit = " lb "
        )
        val history = listOf(
            ParsedStrengthWorkout(
                exercises = listOf(
                    weightedExercise("Bench Press", 50.0 to 5),
                    weightedExercise("Squat", 70.0 to 5)
                ),
                weightUnit = "LB"
            )
        )

        val progressions = VitaBridgeStrengthProgressionEngine.compareWorkout(current, history)
        assertEquals(2, progressions.size)
        assertEquals("bench press", progressions[0].normalizedName)
        assertEquals("squat", progressions[1].normalizedName)
        assertEquals("lb", progressions[0].unit)
        assertEquals(50.0, progressions[0].deltaVolume ?: 0.0, 0.001)
        assertEquals("+50 lb", VitaBridgeStrengthProgressionEngine.formatDeltaVolumeChip(progressions[0]))
    }
}
