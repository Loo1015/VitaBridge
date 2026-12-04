package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM coverage for the Watchface Center empty/error state mapping.
 *
 * Guards that every state carries a concrete status value (a number or a real cause, never
 * subjective words like 良好/正常), a non-empty brand-neutral subtitle and action label, and that
 * an error always wins over stale connectivity/cache inputs.
 */
class VitaBridgeWatchfaceCenterStateTest {

    private val subjectiveWords = listOf("良好", "正常", "很好", "优秀")

    private fun assertBrandNeutralAndConcrete(state: WatchfaceCenterState) {
        assertTrue("status must be non-empty", state.statusValue.isNotBlank())
        assertTrue("subtitle must be non-empty", state.subtitle.isNotBlank())
        assertTrue("action label must be non-empty", state.actionLabel.isNotBlank())
        subjectiveWords.forEach { word ->
            assertFalse("status must not use subjective word '$word'", state.statusValue.contains(word))
            assertFalse("subtitle must not use subjective word '$word'", state.subtitle.contains(word))
        }
        // No single-brand names or brand-specific file extensions in user-visible copies.
        listOf("荣耀", "华为", "小米", "Amazfit", "Garmin", ".hnt", ".hwt").forEach { brand ->
            assertFalse("copy must stay brand-neutral (found '$brand')", state.subtitle.contains(brand))
        }
    }

    @Test
    fun errorStateWinsOverConnectedAndCachedFaces() {
        val state = WatchfaceCenterState.resolve(
            isConnected = true,
            hasWatchfaces = true,
            errorMessage = "同步失败：连接中断",
        )
        assertTrue(state is WatchfaceCenterState.Error)
        assertEquals("同步失败：连接中断", state.statusValue)
        assertEquals("重试", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun disconnectedStateWhenNoConnectionAndNoError() {
        val state = WatchfaceCenterState.resolve(isConnected = false, hasWatchfaces = false, errorMessage = null)
        assertTrue(state is WatchfaceCenterState.Disconnected)
        assertEquals("0", state.statusValue)
        assertEquals("去连接设备", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun emptyStateWhenConnectedWithoutWatchfaces() {
        val state = WatchfaceCenterState.resolve(isConnected = true, hasWatchfaces = false, errorMessage = "")
        assertTrue(state is WatchfaceCenterState.Empty)
        assertEquals("0", state.statusValue)
        assertEquals("去连接设备", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun readyStateCarriesConcreteFaceCount() {
        val state = WatchfaceCenterState.resolve(isConnected = true, hasWatchfaces = true, errorMessage = null, faceCount = 3)
        assertTrue(state is WatchfaceCenterState.Ready)
        assertEquals("3", state.statusValue)
        assertEquals("管理表盘", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun blankErrorFallsBackToConcreteCauseWithoutSubjectiveWords() {
        val state = WatchfaceCenterState.resolve(isConnected = true, hasWatchfaces = false, errorMessage = "   ")
        assertTrue(state is WatchfaceCenterState.Empty)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun errorCopyWithBlankCauseStillHasConcreteFallback() {
        val state = WatchfaceCenterState.Error("")
        assertEquals("同步失败", state.statusValue)
        assertEquals("重试", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun everySealedVariantIsBrandNeutralAndNonEmpty() {
        val states = listOf(
            WatchfaceCenterState.Ready(3),
            WatchfaceCenterState.Empty,
            WatchfaceCenterState.Error("读取表盘失败"),
            WatchfaceCenterState.Disconnected,
        )
        assertEquals(4, states.size)
        states.forEach(::assertBrandNeutralAndConcrete)
    }
}
