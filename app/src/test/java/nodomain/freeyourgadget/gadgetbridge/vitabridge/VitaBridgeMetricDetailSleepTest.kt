package nodomain.freeyourgadget.gadgetbridge.vitabridge

import org.junit.Assert.assertEquals
import org.junit.Test

class VitaBridgeMetricDetailSleepTest {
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

    private fun session(start: Long, end: Long, source: String) =
        MetricSleepNap(start * 60_000, end * 60_000, (end - start).toInt(), source)
}
