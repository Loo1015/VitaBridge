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

/**
 * Pure resolver for the "view full track" button on the workout detail screen.
 *
 * A native workout detail can only be opened when the workout came from the local
 * database, has a summary id, and its recorded device is still among the paired
 * devices. Never guesses an unrelated device: a workout whose device has been
 * unpaired is [Decision.DEVICE_UNAVAILABLE], not a fallback to the first device.
 *
 * Pure JVM object: no Android framework imports, no DB/network access.
 */
object VitaBridgeWorkoutDeviceResolver {

    /** Minimal device shape for pure-JVM tests; callers may use any type with [addressOf]. */
    data class Candidate(val address: String?)

    sealed class Decision<out T> {
        /** Non-local workout or missing summary id: the button must stay hidden. */
        object HIDDEN : Decision<Nothing>()

        data class DEVICE_FOUND<out T>(val device: T) : Decision<T>()

        /** Missing/blank recorded address or no paired device with that address. */
        object DEVICE_UNAVAILABLE : Decision<Nothing>()
    }

    /**
     * @param isLocalDb whether the workout was loaded from the local workout database.
     * @param localSummaryId local summary id, required to open the native detail screen.
     * @param localDeviceAddress address recorded with the local workout.
     * @param devices current paired devices (or [Candidate]s in tests).
     * @param addressOf extracts the address from a device; defaults to [Candidate.address].
     */
    fun <T> resolve(
        isLocalDb: Boolean,
        localSummaryId: Long?,
        localDeviceAddress: String?,
        devices: List<T>,
        addressOf: (T) -> String? = { (it as Candidate).address },
    ): Decision<T> {
        if (!isLocalDb || localSummaryId == null) return Decision.HIDDEN

        val wanted = localDeviceAddress?.trim().orEmpty()
        if (wanted.isEmpty()) return Decision.DEVICE_UNAVAILABLE

        val match = devices.firstOrNull { device ->
            addressOf(device)?.trim()?.equals(wanted, ignoreCase = true) == true
        }
        return match?.let { Decision.DEVICE_FOUND(it) } ?: Decision.DEVICE_UNAVAILABLE
    }
}
