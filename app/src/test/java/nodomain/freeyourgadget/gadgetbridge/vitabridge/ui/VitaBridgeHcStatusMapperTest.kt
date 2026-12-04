package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM coverage of the Health Connect permission status mapping. */
class VitaBridgeHcStatusMapperTest {

    private val mapper = VitaBridgeHcStatusMapper

    @Test
    fun unavailableStateIsActionableAndNeverSilent() {
        val unavailable = mapper.map(grantedCount = -1, requiredCount = 4, available = false)
        assertEquals(VitaBridgeHcStatusMapper.LampKind.WARN, unavailable.kind)
        assertEquals(VitaBridgeHcStatusMapper.StatusKey.UNAVAILABLE, unavailable.statusKey)
        assertTrue(unavailable.lampValue.isNotBlank())
        assertFalse(unavailable.lampValue.equals("unavailable", ignoreCase = true))

        // A null permission read with a reachable API must be treated the same way.
        val nullRead = mapper.map(grantedCount = -1, requiredCount = 4, available = true)
        assertEquals(unavailable, nullRead)
    }

    @Test
    fun zeroOfNShowsConcreteCountAndMissingKey() {
        val result = mapper.map(grantedCount = 0, requiredCount = 4, available = true)
        assertEquals(VitaBridgeHcStatusMapper.LampKind.WARN, result.kind)
        assertEquals("0/4", result.lampValue)
        assertEquals(VitaBridgeHcStatusMapper.StatusKey.MISSING, result.statusKey)
        assertEquals(listOf(4), result.statusArgs)
    }

    @Test
    fun partialGrantKeepsWarnLampWithNumericProgress() {
        val result = mapper.map(grantedCount = 2, requiredCount = 4, available = true)
        assertEquals(VitaBridgeHcStatusMapper.LampKind.WARN, result.kind)
        assertEquals("2/4", result.lampValue)
        assertEquals(VitaBridgeHcStatusMapper.StatusKey.PARTIAL, result.statusKey)
        assertEquals(listOf(2, 4, 2), result.statusArgs)
    }

    @Test
    fun fullGrantIsTheOnlyOkState() {
        val result = mapper.map(grantedCount = 4, requiredCount = 4, available = true)
        assertEquals(VitaBridgeHcStatusMapper.LampKind.OK, result.kind)
        assertEquals("4/4", result.lampValue)
        assertEquals(VitaBridgeHcStatusMapper.StatusKey.READY, result.statusKey)
    }

    @Test
    fun everyCaseHasNonEmptyActionableKeyAndNumericLampWherePossible() {
        val cases = listOf(
            mapper.map(-1, 4, false),
            mapper.map(-1, 4, true),
            mapper.map(0, 4, true),
            mapper.map(1, 4, true),
            mapper.map(4, 4, true),
            mapper.map(0, 0, true),
        )
        cases.forEach { result ->
            assertTrue("status key must not be empty", result.statusKey.isNotBlank())
            assertTrue("lamp value must not be empty", result.lampValue.isNotBlank())
            assertFalse("lamp must not use a subjective word", result.lampValue.equals("normal", ignoreCase = true))
            // Real counts always produce a concrete N/M value.
            if (result.statusKey != VitaBridgeHcStatusMapper.StatusKey.UNAVAILABLE) {
                assertTrue(result.lampValue.matches(Regex("""\d+/\d+""")))
            }
        }
    }
}
