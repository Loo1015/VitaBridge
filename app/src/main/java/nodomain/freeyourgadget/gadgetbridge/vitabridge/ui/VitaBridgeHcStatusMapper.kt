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
 * Pure, Android-free mapping of Health Connect permission state to a lamp kind/value and a
 * concrete, actionable status line. Kept out of the Activity so all branches (including the
 * unavailable and zero-permission cases) can be verified on the JVM without a device.
 *
 * Copy is assembled from short, brand-neutral tokens that the Activity resolves through
 * string resources; no device brand, model or protocol detail is baked in here.
 */
object VitaBridgeHcStatusMapper {

    /** Mirrors [VitaBridgeStatusLampView.Kind] without importing the Android view into JVM tests. */
    enum class LampKind { OK, ACTIVE, WARN, OFF, IDLE }

    /** Stable keys for the status-line tokens; the Activity maps each to a translation. */
    object StatusKey {
        const val CHECKING = "checking"
        const val UNAVAILABLE = "unavailable"
        const val MISSING = "missing"
        const val READY = "ready"
        const val PARTIAL = "partial"
    }

    data class Result(
        val kind: LampKind,
        /** Always a concrete value (e.g. "0/4", "3/4") rather than a subjective word. */
        val lampValue: String,
        val statusKey: String,
        /** Format arguments for the status line, in the order declared by [statusKey]. */
        val statusArgs: List<Any> = emptyList(),
    )

    /**
     * @param grantedCount number of required permission groups fully granted; -1 means the
     *        Health Connect API reported no readable state.
     * @param requiredCount number of required permission groups; must be > 0 for a state claim.
     * @param available whether the Health Connect API could be reached and queried.
     */
    fun map(grantedCount: Int, requiredCount: Int, available: Boolean): Result = when {
        !available || grantedCount < 0 -> Result(
            kind = LampKind.WARN,
            lampValue = "—",
            statusKey = StatusKey.UNAVAILABLE,
        )
        requiredCount <= 0 -> Result(
            kind = LampKind.WARN,
            lampValue = "0/0",
            statusKey = StatusKey.UNAVAILABLE,
        )
        grantedCount == 0 -> Result(
            kind = LampKind.WARN,
            lampValue = "0/$requiredCount",
            statusKey = StatusKey.MISSING,
            statusArgs = listOf(requiredCount),
        )
        grantedCount >= requiredCount -> Result(
            kind = LampKind.OK,
            lampValue = "$grantedCount/$requiredCount",
            statusKey = StatusKey.READY,
            statusArgs = listOf(grantedCount, requiredCount),
        )
        else -> Result(
            kind = LampKind.WARN,
            lampValue = "$grantedCount/$requiredCount",
            statusKey = StatusKey.PARTIAL,
            statusArgs = listOf(grantedCount, requiredCount, requiredCount - grantedCount),
        )
    }
}
