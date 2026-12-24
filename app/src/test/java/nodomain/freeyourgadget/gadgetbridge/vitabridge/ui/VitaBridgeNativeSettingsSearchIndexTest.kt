package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartsPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = GBTestApplication::class)
class VitaBridgeNativeSettingsSearchIndexTest {

    @Test
    fun parsesNativeXmlAndExcludesWeatherAndLegacyMainSubtrees() {
        val ctx = RuntimeEnvironment.getApplication()
        val items = VitaBridgeNativeSettingsSearchIndex.items(ctx)
        assertTrue("Expected native preference items to be indexed", items.isNotEmpty())

        val keys = items.map { it.key }.toSet()
        assertFalse("Legacy weather must stay excluded", "weather_city" in keys)
        assertFalse("Legacy bottom nav toggle must stay excluded", "display_bottom_navigation_bar" in keys)
        assertFalse("Curated theme key must not duplicate", "pref_key_theme" in keys)
        assertFalse("Legacy charts preference key must stay excluded", "pref_charts" in keys)
        assertTrue(
            "ChartsPreferencesActivity must not be indexed",
            items.none { it.targetActivity == ChartsPreferencesActivity::class.java },
        )

        assertTrue(VitaBridgeNativeSettingsSearchIndex.search(ctx, "   ").isEmpty())
        assertTrue(VitaBridgeNativeSettingsSearchIndex.search(ctx, "weather_city").isEmpty())
        assertTrue(VitaBridgeNativeSettingsSearchIndex.search(ctx, "log_to_file").isNotEmpty() || VitaBridgeNativeSettingsSearchIndex.search(ctx, "log").isNotEmpty())
    }
}
