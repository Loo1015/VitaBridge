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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class VitaBridgeSupportedDevicesOrderTest {

    @Test
    fun zhLocalePrioritizesDomesticCommonBrandsAndKeepsAllEntries() {
        val input = listOf(
            "AsteroidOS",
            "Generic",
            "Xiaomi",
            "其他品牌",
            "Advan",
            "Huawei",
            "Huami / Amazfit",
            "Honor",
            "Garmin",
            "Shokz",
            "Unknown",
        )
        val sorted = input.sortedWith(
            VitaBridgeSupportedDevicesActivity.brandSortComparator(
                pairedBrands = emptySet(),
                locale = Locale.SIMPLIFIED_CHINESE,
                otherLabel = "其他品牌",
            )
        )
        assertEquals(
            listOf(
                "Huawei",
                "Honor",
                "Xiaomi",
                "Huami / Amazfit",
                "Garmin",
                "Shokz",
                "Advan",
                "AsteroidOS",
                "Generic",
                "Unknown",
                "其他品牌",
            ),
            sorted,
        )
    }

    @Test
    fun pairedBrandsAlwaysComeFirstInZhAndEn() {
        val input = listOf("Huawei", "Zeblaze", "Advan", "Honor", "Xiaomi")
        val zhSorted = input.sortedWith(
            VitaBridgeSupportedDevicesActivity.brandSortComparator(
                pairedBrands = setOf("Zeblaze"),
                locale = Locale.SIMPLIFIED_CHINESE,
                otherLabel = "其他品牌",
            )
        )
        assertEquals("Zeblaze", zhSorted.first())
        assertEquals(listOf("Zeblaze", "Huawei", "Honor", "Xiaomi", "Advan"), zhSorted)

        val enSorted = input.sortedWith(
            VitaBridgeSupportedDevicesActivity.brandSortComparator(
                pairedBrands = setOf("Xiaomi"),
                locale = Locale.US,
                otherLabel = "Other",
            )
        )
        assertEquals(listOf("Xiaomi", "Advan", "Honor", "Huawei", "Zeblaze"), enSorted)
    }

    @Test
    fun enLocaleRemainsAlphabeticalWithTrailingGenerics() {
        val input = listOf("Xiaomi", "Other", "Generic", "Advan", "Huawei", "Brandless")
        val sorted = input.sortedWith(
            VitaBridgeSupportedDevicesActivity.brandSortComparator(
                pairedBrands = emptySet(),
                locale = Locale.US,
                otherLabel = "Other",
            )
        )
        assertEquals(listOf("Advan", "Huawei", "Xiaomi", "Brandless", "Generic", "Other"), sorted)
    }

    @Test
    fun displayBrandAndChineseAliasSearchWork() {
        assertEquals("华为 · Huawei", VitaBridgeSupportedDevicesActivity.displayBrandName("Huawei", Locale.SIMPLIFIED_CHINESE))
        assertEquals("Huawei", VitaBridgeSupportedDevicesActivity.displayBrandName("Huawei", Locale.US))
        assertEquals("Advan", VitaBridgeSupportedDevicesActivity.displayBrandName("Advan", Locale.SIMPLIFIED_CHINESE))

        assertTrue(
            VitaBridgeSupportedDevicesActivity.matchesQuery(
                brand = "Xiaomi",
                model = "Mi Band 9",
                categoryLabel = "手环",
                query = "红米",
                locale = Locale.SIMPLIFIED_CHINESE,
            )
        )
        assertTrue(
            VitaBridgeSupportedDevicesActivity.matchesQuery(
                brand = "Huawei",
                model = "Band 10",
                categoryLabel = "手环",
                query = "华为",
                locale = Locale.SIMPLIFIED_CHINESE,
            )
        )
        assertFalse(
            VitaBridgeSupportedDevicesActivity.matchesQuery(
                brand = "Xiaomi",
                model = "Mi Band 9",
                categoryLabel = "Band",
                query = "红米",
                locale = Locale.US,
            )
        )
    }
}
