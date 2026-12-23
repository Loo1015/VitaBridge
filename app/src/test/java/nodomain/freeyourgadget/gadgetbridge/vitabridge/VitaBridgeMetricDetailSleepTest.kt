package nodomain.freeyourgadget.gadgetbridge.vitabridge

import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import org.junit.Assert.assertEquals
import org.junit.Test

class VitaBridgeMetricDetailSleepTest {
    @Test
    fun keepsFlaggedAndSecondaryLocalNapsAndDeduplicatesSources() {
        val firstNap = deviceSession(460, 480)
        val flaggedNap = deviceSession(510, 535, nap = true)
        val local = VitaBridgeMetricDetailRepository.LocalSleepSessions()
        local.addDeviceSessions(listOf(flaggedNap, deviceSession(0, 420), firstNap), "Watch")
        local.addDeviceSessions(listOf(firstNap, deviceSession(5, 415)), "Second watch")

        val naps = local.mergedNaps(listOf(session(2, 417, "Export"), session(511, 534, "Export")))

        assertEquals(listOf(session(460, 480, "Watch"), session(510, 535, "Watch")), naps)
        assertEquals(45, naps.sumOf { it.durationMinutes })
    }

    @Test
    fun fillsMissingNapsFromHealthConnectWithoutRepeatingLocalRecords() {
        val main = session(0, 420, "Watch")
        val nap = session(500, 520, "Watch")
        val externalNap = session(630, 655, "Other app")
        val records = listOf(
            session(5, 415, "Watch export"),
            session(501, 519, "Watch export"),
            externalNap,
            session(631, 653, "Duplicate"),
        )

        assertEquals(listOf(externalNap), VitaBridgeMetricDetailRepository.healthConnectNaps(
            listOf(main), listOf(nap), records,
        ))
    }

    @Test
    fun healthConnectOnlyExcludesLongestSessionAndItsCopy() {
        val main = session(0, 420, "Sleep app")
        val nap = session(480, 485, "Sleep app")
        val records = listOf(nap, session(1, 419, "Duplicate"), main)

        assertEquals(listOf(nap), VitaBridgeMetricDetailRepository.healthConnectNaps(
            emptyList(), emptyList(), records,
        ))
    }

    @Test
    fun unflaggedEveningNapIsSeparatedFromOvernightMainSession() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val day = java.time.LocalDate.of(2026, 12, 18)
        val mainStart = day.atTime(0, 30).atZone(zone).toInstant().toEpochMilli()
        val mainEnd = day.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
        val eveningStart = day.atTime(17, 50).atZone(zone).toInstant().toEpochMilli()
        val eveningEnd = day.atTime(18, 25).atZone(zone).toInstant().toEpochMilli()

        val main = SleepSession(listOf(SleepStage(ActivityKind.LIGHT_SLEEP, mainStart, mainEnd)), false)
        val eveningNap = SleepSession(listOf(SleepStage(ActivityKind.LIGHT_SLEEP, eveningStart, eveningEnd)), false)

        val local = VitaBridgeMetricDetailRepository.LocalSleepSessions()
        local.addDeviceSessions(listOf(main, eveningNap), "Watch", zone)

        val naps = local.localOnlyNaps()
        assertEquals(1, naps.size)
        assertEquals(eveningStart, naps[0].startMillis)
        assertEquals(eveningEnd, naps[0].endMillis)
    }

    private fun session(start: Long, end: Long, source: String) =
        MetricSleepNap(start * 60_000, end * 60_000, (end - start).toInt(), source)

    private fun deviceSession(start: Long, end: Long, nap: Boolean = false) =
        SleepSession(listOf(SleepStage(ActivityKind.LIGHT_SLEEP, start * 60_000, end * 60_000)), nap)
}
