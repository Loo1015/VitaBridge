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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VitaBridgeWatchfacePreviewResolverTest {

    @Test
    fun recognizesMultiVendorWatchfaceExtensions() {
        assertTrue(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("honor_band10.hwt"))
        assertTrue(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("AMAZFIT.ZPK"))
        assertTrue(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("miband9.bin"))
        assertTrue(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("fossil.wfb"))
        assertTrue(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("garmin.prg"))
        assertTrue(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("pebble.pbw"))

        assertFalse(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("notes.txt"))
        assertFalse(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("workout.fit"))
        assertFalse(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("no_extension"))
    }

    @Test
    fun cacheKeyIncludesPathTimestampAndLength() {
        val tmp1 = File.createTempFile("vb_wf_test_", ".hwt")
        val tmp2 = File.createTempFile("vb_wf_test_", ".hwt")
        try {
            tmp1.writeBytes(byteArrayOf(1, 2, 3))
            tmp2.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertNotEquals(
                VitaBridgeWatchfacePreviewResolver.cacheKeyFor(tmp1),
                VitaBridgeWatchfacePreviewResolver.cacheKeyFor(tmp2)
            )
            assertEquals("hwt", VitaBridgeWatchfacePreviewResolver.extensionOf(tmp1.name))
        } finally {
            tmp1.delete()
            tmp2.delete()
        }
    }
}
