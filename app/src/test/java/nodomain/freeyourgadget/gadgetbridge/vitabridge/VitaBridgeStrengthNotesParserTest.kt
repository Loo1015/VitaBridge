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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VitaBridgeStrengthNotesParserTest {

    @Test
    fun `parses real OpenGym Health Connect notes format into exercises, sets, failure tags, and tonnage`() {
        val rawNotes = """
            引体向上 (Pull-Up)
            8, 8, 8 F, 6

            绳索颈后下拉 (Cable Rear Pulldown)
            40×8, 40×8, 40×8, 40×8

            绳索坐姿背阔肌划船 (Cable Seated Lats Focused Row)
            40×12, 40×12, 40×12, 40×12
        """.trimIndent()

        val parsed = VitaBridgeStrengthNotesParser.parse(rawNotes)
        assertNotNull(parsed)
        val workout = parsed!!
        assertEquals(3, workout.exercises.size)
        assertEquals(12, workout.totalSets)
        assertEquals(30 + 32 + 48, workout.totalReps)
        // Volume: 40*32 (1280) + 40*48 (1920) = 3200 kg
        assertEquals(3200.0, workout.totalVolumeKg, 0.01)

        val pullUp = workout.exercises[0]
        assertEquals("引体向上 (Pull-Up)", pullUp.name)
        assertNull(pullUp.sets[0].weightKg)
        assertEquals(8, pullUp.sets[0].reps)
        assertEquals("F", pullUp.sets[2].tag)

        val pulldown = workout.exercises[1]
        assertEquals(40.0, pulldown.sets[0].weightKg ?: 0.0, 0.01)
        assertEquals(8, pulldown.sets[0].reps)
        assertEquals(1280.0, pulldown.totalVolumeKg, 0.01)
    }

    @Test
    fun `returns null for plain freeform text without set lines`() {
        assertNull(VitaBridgeStrengthNotesParser.parse("Morning jog around the park, felt great!"))
    }
}
