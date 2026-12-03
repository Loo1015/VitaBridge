package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.opengym

import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.VitaBridgeStrengthNotesParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenGymStrengthNotesParserTest {
    private val sourcePackage = "ch.duartesantos.opengym"

    @Test
    fun `reads all six exercises with RIR RPE and drop sets`() {
        val notes = """
            Bench Press
            40×8 (RIR 1), 40×7 (RIR 0.5)

            Shoulder Press
            15×12 (RPE 9), 15×10

            Incline Press
            30×10 (RIR 2)

            Lateral Raise
            6×12 ↘ 3×8

            Pushdown
            22×10

            Sit-Up
            12, 10
        """.trimIndent()

        val parsed = checkNotNull(VitaBridgeStrengthNotesParser.parse(notes, sourcePackage))
        assertEquals(6, parsed.exercises.size)
        assertEquals(9, parsed.totalSets)
        assertEquals(99, parsed.totalReps)
        assertEquals(1546.0, parsed.totalVolume, 0.01)
        assertEquals("40×7 (RIR 0.5)", parsed.exercises.first().sets.last().originalText)
        assertEquals(96.0, parsed.exercises[3].sets.single().volume, 0.01)
        assertNull(parsed.weightUnit)
        assertFalse(parsed.incomplete)
        assertFalse(parsed.showRawNotes)
    }

    @Test
    fun `keeps recognized groups and neighboring exercises when groups change format`() {
        val notes = """
            Press
            20×8, 20×8 (new marker), 18×10

            Carry
            40 m · 32

            Curl
            9×10
        """.trimIndent()
        val parsed = checkNotNull(VitaBridgeStrengthNotesParser.parse(notes, sourcePackage))

        assertEquals(listOf("Press", "Carry", "Curl"), parsed.exercises.map { it.name })
        assertEquals(listOf(2, 0, 1), parsed.exercises.map { it.sets.size })
        assertEquals(listOf(true, true, false), parsed.exercises.map { it.hasUnparsedSets })
        assertTrue(parsed.incomplete)
        assertTrue(parsed.showRawNotes)
    }

    @Test
    fun `finds both names in localized supersets and reads decimal commas and rest pause reps`() {
        val notes = """
            超级组
            Press
            12,5×10+4+2 F (RIR 0,5)
            Fly
            9×10
        """.trimIndent()
        val parsed = checkNotNull(VitaBridgeStrengthNotesParser.parse(notes, sourcePackage))

        assertEquals(listOf("Press", "Fly"), parsed.exercises.map { it.name })
        assertEquals(2, parsed.totalSets)
        assertEquals(26, parsed.totalReps)
        assertEquals(290.0, parsed.totalVolume, 0.01)
        assertEquals("F", parsed.exercises.first().sets.single().tag)
        assertFalse(parsed.incomplete)
        assertFalse(parsed.showRawNotes)
    }

    @Test
    fun `marks totals partial when a superset contains unidentified exercise lines`() {
        val notes = """
            Superset
            Press
            20×8
            Curl
            new format
        """.trimIndent()
        val parsed = checkNotNull(VitaBridgeStrengthNotesParser.parse(notes, sourcePackage))
        assertEquals(listOf("Press"), parsed.exercises.map { it.name })
        assertTrue(parsed.incomplete)
        assertTrue(parsed.showRawNotes)
    }

    @Test
    fun `retains raw notes for free text and truncated data`() {
        val withNote = checkNotNull(VitaBridgeStrengthNotesParser.parse("Press\n20×8\nGood tempo", sourcePackage))
        assertTrue(withNote.showRawNotes)
        assertFalse(withNote.incomplete)

        val clipped = checkNotNull(VitaBridgeStrengthNotesParser.parse("Press\n20×8, 20×…", sourcePackage))
        assertTrue(clipped.incomplete)
        assertTrue(clipped.showRawNotes)
        assertEquals(1, clipped.totalSets)

        assertNull(VitaBridgeStrengthNotesParser.parse("Workout note\nFelt strong", sourcePackage))
    }
}
