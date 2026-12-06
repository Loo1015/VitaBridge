package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDataOutletsActivity.Outlet
import org.junit.Assert.assertEquals
import org.junit.Test

class VitaBridgeDataOutletTest {
    @Test
    fun legacyCallersSelectTheMatchingOutlet() {
        assertEquals(Outlet.WEBHOOK, Outlet.fromSection(VitaBridgeDataOutletsActivity.SECTION_WEBHOOK))
        assertEquals(Outlet.FILE, Outlet.fromSection(VitaBridgeDataOutletsActivity.SECTION_FILE))
        assertEquals(Outlet.SETUP, Outlet.fromSection(null))
        assertEquals(Outlet.SETUP, Outlet.fromSection("unknown"))
    }

    @Test
    fun outletsAreOrderedCloudFirstLocalSecondWebhookThird() {
        assertEquals(listOf(Outlet.SETUP, Outlet.FILE, Outlet.WEBHOOK), Outlet.entries.toList())
    }
}
