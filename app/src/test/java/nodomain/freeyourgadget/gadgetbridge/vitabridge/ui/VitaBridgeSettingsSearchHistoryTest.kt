package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = GBTestApplication::class)
class VitaBridgeSettingsSearchHistoryTest {

    @Test
    fun recordsDeduplicatesCapsAndClearsHistory() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
        prefs.edit().clear().commit()
        val history = VitaBridgeSettingsSearchHistory(prefs)

        assertTrue(history.load().isEmpty())
        history.record("   ")
        history.record("x".repeat(VitaBridgeSettingsSearchHistory.MAX_QUERY_LENGTH + 1))
        assertTrue(history.load().isEmpty())

        history.record("Health Connect")
        history.record("心率")
        history.record("health connect")
        assertEquals(listOf("health connect", "心率"), history.load())

        for (i in 1..10) {
            history.record("query_$i")
        }
        val loaded = history.load()
        assertEquals(VitaBridgeSettingsSearchHistory.MAX_ITEMS, loaded.size)
        assertEquals("query_10", loaded.first())

        history.clear()
        assertTrue(history.load().isEmpty())
    }
}
