package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeWorkoutSearchTest {
    private fun workout(
        title: String = "Morning Run",
        sourceLabel: String = "Band",
        notes: String? = null
    ) = UnifiedWorkout(
        id = "test",
        title = title,
        category = WorkoutCategory.RUNNING,
        startTimeMs = 0L,
        endTimeMs = 0L,
        durationMinutes = 0,
        sourcePackage = null,
        sourceLabel = sourceLabel,
        isLocalDb = true,
        localSummaryId = null,
        localDeviceAddress = null,
        mergedSourceCount = 1,
        avgHeartRate = null,
        maxHeartRate = null,
        hrSeries = emptyList(),
        hrSourceLabel = null,
        hrLinkedByTimeWindow = false,
        activeCaloriesKcal = null,
        distanceMeters = null,
        avgSpeedMps = null,
        elevationGainMeters = null,
        notes = notes
    )

    @Test
    fun blankQueryMatchesEverything() {
        val w = workout()
        assertTrue(matchesWorkoutSearchQuery(w, ""))
        assertTrue(matchesWorkoutSearchQuery(w, "   "))
    }

    @Test
    fun matchesTitleCaseInsensitively() {
        assertTrue(matchesWorkoutSearchQuery(workout(title = "Evening Ride"), "RIDE"))
        assertTrue(matchesWorkoutSearchQuery(workout(title = "Evening Ride"), "evening"))
    }

    @Test
    fun matchesSourceLabelCaseInsensitively() {
        assertTrue(matchesWorkoutSearchQuery(workout(sourceLabel = "Strava"), "strava"))
    }

    @Test
    fun matchesStrengthExerciseNameInNotes() {
        val strength = workout(
            title = "Gym Session",
            notes = "Bench Press\n60×8, 60×8\n\n引体向上 (Pull-Up)\n8, 8"
        )
        assertTrue(matchesWorkoutSearchQuery(strength, "bench"))
        assertTrue(matchesWorkoutSearchQuery(strength, "PULL-UP"))
        assertTrue(matchesWorkoutSearchQuery(strength, "引体向上"))
    }

    @Test
    fun nonMatchingQueryDoesNotMatch() {
        val w = workout(title = "Morning Run", sourceLabel = "Band", notes = "Bench Press\n60×8")
        assertFalse(matchesWorkoutSearchQuery(w, "Cycling"))
        assertFalse(matchesWorkoutSearchQuery(w, "Squat"))
    }
}
