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

/** Pure JVM tests for the workout-detail "view full track" device decision. */
class VitaBridgeWorkoutDeviceResolverTest {

    private val resolver = VitaBridgeWorkoutDeviceResolver
    private val known = VitaBridgeWorkoutDeviceResolver.Candidate("AA:BB:CC:DD:EE:FF")

    @Test
    fun nonLocalWorkoutIsHidden() {
        val result = resolver.resolve(
            isLocalDb = false,
            localSummaryId = 42L,
            localDeviceAddress = known.address,
            devices = listOf(known),
        )
        assertTrue(result is VitaBridgeWorkoutDeviceResolver.Decision.HIDDEN)
    }

    @Test
    fun missingSummaryIdIsHidden() {
        val result = resolver.resolve(
            isLocalDb = true,
            localSummaryId = null,
            localDeviceAddress = known.address,
            devices = listOf(known),
        )
        assertTrue(result is VitaBridgeWorkoutDeviceResolver.Decision.HIDDEN)
    }

    @Test
    fun exactAddressMatchFindsDevice() {
        val result = resolver.resolve(
            isLocalDb = true,
            localSummaryId = 1L,
            localDeviceAddress = "AA:BB:CC:DD:EE:FF",
            devices = listOf(known),
        )
        assertEquals(VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_FOUND(known), result)
    }

    @Test
    fun caseInsensitiveAndWhitespaceMatchFindsDevice() {
        val result = resolver.resolve(
            isLocalDb = true,
            localSummaryId = 1L,
            localDeviceAddress = "  aa:bb:cc:dd:ee:ff  ",
            devices = listOf(VitaBridgeWorkoutDeviceResolver.Candidate("  aa:BB:cc:DD:ee:FF ")),
        )
        assertTrue(result is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_FOUND)
    }

    @Test
    fun nullAddressIsUnavailable() {
        val result = resolver.resolve(
            isLocalDb = true,
            localSummaryId = 1L,
            localDeviceAddress = null,
            devices = listOf(known),
        )
        assertTrue(result is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_UNAVAILABLE)
    }

    @Test
    fun blankAddressIsUnavailable() {
        val result = resolver.resolve(
            isLocalDb = true,
            localSummaryId = 1L,
            localDeviceAddress = "   ",
            devices = listOf(known),
        )
        assertTrue(result is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_UNAVAILABLE)
    }

    @Test
    fun unpairedAddressIsUnavailable() {
        val result = resolver.resolve(
            isLocalDb = true,
            localSummaryId = 1L,
            localDeviceAddress = "11:22:33:44:55:66",
            devices = listOf(known),
        )
        assertTrue(result is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_UNAVAILABLE)
    }

    @Test
    fun emptyDeviceListIsUnavailable() {
        val result = resolver.resolve<VitaBridgeWorkoutDeviceResolver.Candidate>(
            isLocalDb = true,
            localSummaryId = 1L,
            localDeviceAddress = known.address,
            devices = emptyList(),
        )
        assertTrue(result is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_UNAVAILABLE)
    }

    @Test
    fun noFallbackToFirstDevice() {
        val first = VitaBridgeWorkoutDeviceResolver.Candidate("11:22:33:44:55:66")
        val result = resolver.resolve(
            isLocalDb = true,
            localSummaryId = 7L,
            localDeviceAddress = known.address,
            devices = listOf(first, VitaBridgeWorkoutDeviceResolver.Candidate("99:88:77:66:55:44")),
        )
        assertTrue(result is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_UNAVAILABLE)
    }

    @Test
    fun genericCallerCanResolveRealDeviceType() {
        data class RealDevice(val mac: String)
        val device = RealDevice("AA:BB:CC:DD:EE:FF")
        val result = resolver.resolve<RealDevice>(
            isLocalDb = true,
            localSummaryId = 9L,
            localDeviceAddress = "aa:bb:cc:dd:ee:ff",
            devices = listOf(device),
            addressOf = { it.mac },
        )
        assertEquals(VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_FOUND(device), result)
    }
}
