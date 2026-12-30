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

import android.content.Context
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class VitaBridgeDeviceArchiveManagerTest {

    @Test
    fun archivesUnarchivesAndPersistsNormalizedAddresses() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        VitaBridgeDeviceArchiveManager.clearForTest(ctx)

        assertFalse(VitaBridgeDeviceArchiveManager.isArchived(ctx, "aa:bb:cc:dd:ee:ff"))
        VitaBridgeDeviceArchiveManager.archive(ctx, "  aa:bb:cc:dd:ee:ff ")
        assertTrue(VitaBridgeDeviceArchiveManager.isArchived(ctx, "AA:BB:CC:DD:EE:FF"))

        // Reload cache from SharedPreferences to verify persistence.
        VitaBridgeDeviceArchiveManager.reloadCacheForTest()
        assertTrue(VitaBridgeDeviceArchiveManager.isArchived(ctx, "aa:bb:cc:dd:ee:ff"))

        VitaBridgeDeviceArchiveManager.unarchive(ctx, "AA:BB:CC:DD:EE:FF")
        VitaBridgeDeviceArchiveManager.reloadCacheForTest()
        assertFalse(VitaBridgeDeviceArchiveManager.isArchived(ctx, "aa:bb:cc:dd:ee:ff"))
        assertEquals(emptySet<String>(), VitaBridgeDeviceArchiveManager.getArchivedAddresses(ctx))
    }

    @Test
    fun evaluateRebuildRiskFlagsOlderHealthConnectHistory() {
        val d10 = LocalDate.of(2026, 12, 10)
        val d20 = LocalDate.of(2026, 12, 20)
        val d21 = LocalDate.of(2026, 12, 21)

        // No HC data -> safe
        assertFalse(VitaBridgeHealthConnectMaintenance.evaluateRebuildRisk(null, d20).hasDataLossRisk)
        // HC newer or equal -> safe
        assertFalse(VitaBridgeHealthConnectMaintenance.evaluateRebuildRisk(d21, d20).hasDataLossRisk)
        assertFalse(VitaBridgeHealthConnectMaintenance.evaluateRebuildRisk(d20, d20).hasDataLossRisk)
        // 1 day tolerance (timezone/sleep edge) -> safe
        assertFalse(VitaBridgeHealthConnectMaintenance.evaluateRebuildRisk(d20, d21).hasDataLossRisk)
        // >= 2 days older in HC -> data loss risk!
        val risk = VitaBridgeHealthConnectMaintenance.evaluateRebuildRisk(d10, d20)
        assertTrue(risk.hasDataLossRisk)
        assertEquals(10L, risk.olderDaysInHc)
        // Empty local DB while HC has history -> data loss risk!
        assertTrue(VitaBridgeHealthConnectMaintenance.evaluateRebuildRisk(d10, null).hasDataLossRisk)
    }
}
