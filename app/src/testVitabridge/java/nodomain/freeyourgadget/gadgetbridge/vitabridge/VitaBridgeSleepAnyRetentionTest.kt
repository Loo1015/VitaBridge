package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.res.Configuration
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.SleepSessionProvider
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.mockito.Mockito
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class VitaBridgeSleepAnyRetentionTest : TestBase() {

    private fun buildSleepSession(
        stages: List<SleepStage>,
    ): SleepSession = SleepSession(stages, false)

    @Test
    fun computeSleepAndCloudPayloadRetainSleepAnyOnlyNightWithoutFakingLightSleep() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.of(2026, 12, 8)
        val startMs = day.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val endMs = day.atTime(6, 0).atZone(zone).toInstant().toEpochMilli()

        val sleepAnySession = buildSleepSession(
            stages = listOf(SleepStage(ActivityKind.SLEEP_ANY, startMs, endMs)),
        )

        val device = Mockito.mock(GBDevice::class.java)
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val db = Mockito.mock(DBHandler::class.java)
        val dao = Mockito.mock(DaoSession::class.java)
        val sessionProvider = Mockito.mock(SleepSessionProvider::class.java)

        Mockito.`when`(device.aliasOrName).thenReturn("Generic Band")
        Mockito.`when`(device.type).thenReturn(DeviceType.TEST)
        Mockito.`when`(device.deviceCoordinator).thenReturn(coordinator)
        Mockito.`when`(db.daoSession).thenReturn(dao)
        Mockito.`when`(coordinator.supportsSleepMeasurement(device)).thenReturn(true)
        Mockito.`when`(coordinator.supportsSleepScore(device)).thenReturn(false)
        Mockito.`when`(coordinator.getSleepSessionProvider(device, dao)).thenReturn(sessionProvider)

        val range = intArrayOf((startMs / 1000L - 3600).toInt(), (endMs / 1000L + 3600).toInt())
        Mockito.`when`(sessionProvider.getSleepSessionsEndingIn(range[0], range[1]))
            .thenReturn(listOf(sleepAnySession))

        val localSleep = VitaBridgeMetricDetailRepository.LocalSleepSessions()
        val result = VitaBridgeTodaySnapshotLoader.computeSleep(
            devices = listOf(device),
            db = db,
            range = range,
            localSleep = localSleep,
            dayStartMs = day.atStartOfDay(zone).toInstant().toEpochMilli(),
            dayEndMs = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
        )

        assertNotNull("SLEEP_ANY-only night must not be dropped by Today loader", result)
        assertEquals(420, result!!.totalMinutes)
        assertEquals(420, result.mainTotalMinutes)
        assertEquals(0, result.deepMinutes)
        assertEquals(0, result.lightMinutes)
        assertEquals(0, result.remMinutes)
        assertEquals(0, result.awakeMinutes)

        val cloudRecord = VitaBridgeCloudPayloadBuilder.sleepFromSnapshot(day, result, zone)
        assertNotNull("SLEEP_ANY-only night must emit a Cloud sleep_session record", cloudRecord)
        assertEquals(420, cloudRecord!!.payload.getInt("total_sleep_minutes"))
        assertEquals(0, cloudRecord.payload.getInt("deep_minutes"))
        assertEquals(0, cloudRecord.payload.getInt("light_minutes"))
        assertEquals(0, cloudRecord.payload.getInt("rem_minutes"))
    }

    @Test
    fun zhCnStressCalibrationErrorOverridesUpstreamMistranslation() {
        val zhConfig = Configuration(app.resources.configuration)
        zhConfig.setLocale(Locale.SIMPLIFIED_CHINESE)
        val zhContext = app.createConfigurationContext(zhConfig)
        assertEquals("压力校准失败", zhContext.getString(R.string.huawei_stress_calibrate_error))
    }
}
