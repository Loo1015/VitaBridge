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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeSettingsGrouperTest {

    @Test
    fun dependentChildStaysInSameBucketAsParentWithParentFirst() {
        val items = listOf(
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("spo_low_alert", "spo_automatic_enable", 1),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("trusleep", null, 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("spo_automatic_enable", null, 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("misc_option", null, 2)
        )

        val buckets = VitaBridgeDeviceSpecificSettingsGrouper.partitionPreservingDependencies(items)
        val healthKeys = buckets[0].orEmpty().map { it.key }
        val otherKeys = buckets[2].orEmpty().map { it.key }

        assertTrue("spo_low_alert should follow parent spo_automatic_enable into bucket 0", "spo_low_alert" in healthKeys)
        assertTrue(
            "parent should appear before dependent child",
            healthKeys.indexOf("spo_automatic_enable") < healthKeys.indexOf("spo_low_alert")
        )
        assertEquals(listOf("misc_option"), otherKeys)
    }

    @Test
    fun allIndependentSiblingsArePreservedWithoutLoss() {
        val items = listOf(
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("trusleep", null, 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("sleep_breath", "trusleep", 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("heartrate_auto", null, 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("dnd_alert", null, 1),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("country_code", null, 2)
        )

        val buckets = VitaBridgeDeviceSpecificSettingsGrouper.partitionPreservingDependencies(items)
        val total = buckets.values.sumOf { it.size }
        assertEquals(items.size, total)
        assertEquals(listOf("trusleep", "sleep_breath", "heartrate_auto"), buckets[0].orEmpty().map { it.key })
        assertEquals(listOf("dnd_alert"), buckets[1].orEmpty().map { it.key })
        assertEquals(listOf("country_code"), buckets[2].orEmpty().map { it.key })
    }
}
