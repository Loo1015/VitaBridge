package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.util.function.Supplier

@Config(sdk = [28], application = GBTestApplication::class)
class VitaBridgeWorkoutSourceAndVirtualDevicesTest : TestBase() {

    @After
    fun clearDebugProvider() {
        DeviceManager.debugVirtualDevicesProvider = null
    }

    @Test
    fun deviceManagerVirtualProviderExposesFourDevicesAndCaseInsensitiveLookup() {
        assertTrue(app.deviceManager.devices.isEmpty())
        val mockDevices = listOf(
            GBDevice("00:DB:00:00:00:10", "HONOR Band 10", "HONOR Band 10", null, DeviceType.HONORBAND10),
            GBDevice("00:DB:00:00:00:22", "Galaxy Buds Pro", "Galaxy Buds Pro", null, DeviceType.GALAXY_BUDS_PRO),
            GBDevice("00:DB:00:00:00:12", "Amazfit Balance", "Amazfit Balance", null, DeviceType.AMAZFITBALANCE),
            GBDevice("00:DB:00:00:00:30", "MI SCALE2", "MI SCALE2", null, DeviceType.MICOMPOSITIONSCALE),
        )
        DeviceManager.debugVirtualDevicesProvider = Supplier { mockDevices }

        assertEquals(4, app.deviceManager.devices.size)
        assertNotNull(app.deviceManager.getDeviceByAddress("00:db:00:00:00:22"))
        assertEquals("Galaxy Buds Pro", app.deviceManager.getDeviceByAddress("00:db:00:00:00:22")?.aliasOrName)

        // Verify virtual devices override colliding addresses even when real deviceList is non-empty
        val field = DeviceManager::class.java.getDeclaredField("deviceList").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val realList = field.get(app.deviceManager) as MutableList<GBDevice>
        val staleMock = GBDevice("00:DB:00:00:00:10", "Battery Latch Test Band", "Battery Latch Test Band", null, DeviceType.HONORBAND10)
        val otherReal = GBDevice("AA:BB:CC:DD:EE:FF", "Real Watch", "Real Watch", null, DeviceType.AMAZFITBALANCE)
        realList.add(staleMock)
        realList.add(otherReal)
        try {
            val merged = app.deviceManager.devices
            assertEquals(5, merged.size)
            assertEquals("HONOR Band 10", app.deviceManager.getDeviceByAddress("00:db:00:00:00:10")?.aliasOrName)
            assertNotNull(app.deviceManager.getDeviceByAddress("aa:bb:cc:dd:ee:ff"))
        } finally {
            realList.remove(staleMock)
            realList.remove(otherReal)
        }

        DeviceManager.debugVirtualDevicesProvider = null
        assertTrue(app.deviceManager.devices.isEmpty())
        assertNull(app.deviceManager.getDeviceByAddress("00:db:00:00:00:22"))
    }

    @Test
    fun workoutDetailSourceRowHasNoPillBackgroundForImportedWorkout() {
        val workout = UnifiedWorkout(
            id = "imported_mi_fitness_1",
            title = "Outdoor Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = 1_700_000_000_000L,
            endTimeMs = 1_700_001_800_000L,
            durationMinutes = 30,
            activeCaloriesKcal = 320,
            distanceMeters = 5_000.0,
            avgHeartRate = 148,
            maxHeartRate = 168,
            sourcePackage = "${VitaBridgeWorkoutAssembler.VENDOR_MIGRATION_SOURCE_PREFIX}mi_fitness",
            sourceLabel = "小米运动健康",
            isLocalDb = false,
            mergedSourceCount = 1,
            hrLinkedByTimeWindow = false,
            hrSourceLabel = null,
            localSummaryId = null,
            localDeviceAddress = null,
            hrSeries = emptyList(),
            avgSpeedMps = null,
            elevationGainMeters = null,
        )
        val intent = VitaBridgeWorkoutDetailActivity.createIntent(app, workout)
        val controller = Robolectric.buildActivity(VitaBridgeWorkoutDetailActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val row = activity.findViewById<ViewGroup>(R.id.vb_detail_sources)
            assertNotNull(row)
            assertTrue("Expected source row child", row.childCount > 0)

            val allTexts = mutableListOf<String>()
            fun inspect(v: View) {
                assertNull("Source metadata view must not render pill background", v.background)
                if (v is TextView) allTexts.add(v.text.toString())
                if (v is ViewGroup) {
                    for (i in 0 until v.childCount) inspect(v.getChildAt(i))
                }
            }
            inspect(row)
            assertTrue(
                "Expected imported source label in $allTexts",
                allTexts.any { it.contains("小米运动健康") },
            )
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
