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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.entities.MiScaleWeightSample
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class BodyCompositionSyncerTest {

    private val offset = ZoneOffset.ofHours(8)
    private val deviceName = "MIBCS"

    private val allPermissions = setOf(
        HealthPermission.getWritePermission(BodyFatRecord::class),
        HealthPermission.getWritePermission(BodyWaterMassRecord::class),
        HealthPermission.getWritePermission(LeanBodyMassRecord::class),
        HealthPermission.getWritePermission(BoneMassRecord::class),
        HealthPermission.getWritePermission(BasalMetabolicRateRecord::class)
    )

    private fun metadata(): Metadata = Metadata.activelyRecorded(
        Device(
            manufacturer = "Xiaomi",
            model = "Mi Body Composition Scale",
            type = Device.TYPE_SCALE
        )
    )

    private fun sample(weightKg: Float = 75.0f, impedanceOhm: Int? = 500, ts: Long = 1_700_000_000_000L) =
        MiScaleWeightSample().apply {
            this.weightKg = weightKg
            this.impedanceOhm = impedanceOhm
            this.timestamp = ts
        }

    @Test
    fun nullComposition_returnsEmptyList() {
        val records = BodyCompositionSyncer.convertSample(
            sample = sample(impedanceOhm = null),
            composition = null,
            offset = offset,
            metadata = metadata(),
            deviceName = deviceName,
            grantedPermissions = allPermissions
        )
        assertTrue(records.isEmpty())
    }

    @Test
    fun fullComposition_producesAllFiveRecordsWithExpectedUnitsAndIds() {
        val weightKg = 75.0f
        val composition = BodyCompositionCalculator.compute(
            ActivityUser.GENDER_MALE,
            28,
            178,
            weightKg,
            490f
        )
        assertNotNull(composition)

        val records = BodyCompositionSyncer.convertSample(
            sample = sample(weightKg = weightKg, impedanceOhm = 490),
            composition = composition,
            offset = offset,
            metadata = metadata(),
            deviceName = deviceName,
            grantedPermissions = allPermissions
        )

        assertEquals(5, records.size)

        val bodyFat = records.filterIsInstance<BodyFatRecord>().single()
        val water = records.filterIsInstance<BodyWaterMassRecord>().single()
        val lean = records.filterIsInstance<LeanBodyMassRecord>().single()
        val bone = records.filterIsInstance<BoneMassRecord>().single()
        val bmr = records.filterIsInstance<BasalMetabolicRateRecord>().single()

        assertEquals(Instant.ofEpochMilli(1_700_000_000_000L), bodyFat.time)
        assertEquals(offset, bodyFat.zoneOffset)
        assertEquals(composition!!.bodyFatPercent.toDouble(), bodyFat.percentage.value, 1e-4)
        assertEquals(
            "gb-body_fat-Xiaomi-Mi Body Composition Scale-1700000000000",
            bodyFat.metadata.clientRecordId
        )

        val expectedWaterKg = weightKg.toDouble() * (composition.bodyWaterPercent.toDouble() / 100.0)
        assertEquals(expectedWaterKg, water.mass.inKilograms, 1e-4)

        val expectedLeanKg = weightKg.toDouble() * (1.0 - composition.bodyFatPercent.toDouble() / 100.0)
        assertEquals(expectedLeanKg, lean.mass.inKilograms, 1e-4)

        assertEquals(composition.boneMassKg.toDouble(), bone.mass.inKilograms, 1e-4)
        assertEquals(composition.basalMetabolicRate.toDouble(), bmr.basalMetabolicRate.inKilocaloriesPerDay, 1e-4)
    }

    @Test
    fun partialPermissions_onlyEmitAuthorizedRecords() {
        val composition = BodyCompositionCalculator.compute(
            ActivityUser.GENDER_MALE,
            28,
            178,
            75.0f,
            490f
        )
        val records = BodyCompositionSyncer.convertSample(
            sample = sample(),
            composition = composition,
            offset = offset,
            metadata = metadata(),
            deviceName = deviceName,
            grantedPermissions = setOf(HealthPermission.getWritePermission(BodyFatRecord::class))
        )

        assertEquals(1, records.size)
        assertTrue(records.single() is BodyFatRecord)
    }
}
