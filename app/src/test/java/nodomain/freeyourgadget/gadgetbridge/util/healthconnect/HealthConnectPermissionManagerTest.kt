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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectPermissionManagerTest : TestBase() {

    @Test
    fun unifiedPermissionsIncludeWriteAndReadInVitabridgeFlavor() {
        val perms = HealthConnectPermissionManager.getRequiredHealthConnectPermissions(getContext())
        assertTrue(perms.contains(HealthPermission.getWritePermission(WeightRecord::class)))
        assertTrue(perms.contains(HealthPermission.getWritePermission(BodyFatRecord::class)))

        if (BuildConfig.FLAVOR == "vitabridge") {
            assertTrue(perms.contains(HealthPermission.getReadPermission(WeightRecord::class)))
            assertTrue(perms.contains(HealthPermission.getReadPermission(SleepSessionRecord::class)))
            assertTrue(perms.contains(HealthPermission.getReadPermission(ExerciseSessionRecord::class)))
            assertTrue(perms.contains(HealthPermission.getReadPermission(BloodPressureRecord::class)))
            assertTrue(perms.contains(HealthPermission.getReadPermission(BloodGlucoseRecord::class)))
            assertTrue(perms.contains(HealthPermission.getReadPermission(BodyTemperatureRecord::class)))
            assertTrue(perms.contains(HealthPermission.getReadPermission(Vo2MaxRecord::class)))
            assertTrue(perms.contains(HealthPermission.getReadPermission(ElevationGainedRecord::class)))
        }
    }
}
