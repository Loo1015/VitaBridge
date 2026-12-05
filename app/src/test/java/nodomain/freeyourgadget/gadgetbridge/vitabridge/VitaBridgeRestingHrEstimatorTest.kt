package nodomain.freeyourgadget.gadgetbridge.vitabridge

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VitaBridgeRestingHrEstimatorTest {
    @Test
    fun deviceValueSkipsHealthConnect() = runBlocking {
        assertEquals(58, VitaBridgeRestingHrEstimator.resolve(58, { error("Health Connect queried") }, listOf(66)))
    }

    @Test
    fun healthConnectTakesPriorityOverLocalEstimate() = runBlocking {
        assertEquals(62, VitaBridgeRestingHrEstimator.resolve(0, { 62 }, listOf(66)))
    }

    @Test
    fun fallbackInterpolatesP10AndIgnoresMissingAndOutOfRangeValues() = runBlocking {
        val samples = listOf(0, -1, 301, 120, 110, 60, 100, 115, 95, 90, 105, 70, 85)
        assertEquals(69, VitaBridgeRestingHrEstimator.resolve(null, { null }, samples))
    }

    @Test
    fun sparseOrMissingReadings() {
        assertEquals(64, VitaBridgeRestingHrEstimator.estimate(listOf(64)))
        assertNull(VitaBridgeRestingHrEstimator.estimate(listOf(0, 301)))
    }
}
