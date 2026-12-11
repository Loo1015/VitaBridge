package nodomain.freeyourgadget.gadgetbridge.util.permissions

import android.Manifest
import android.app.Activity
import android.os.Looper
import android.provider.Settings
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@Config(sdk = [33])
class PermissionRequestQueueTest : TestBase() {

    @Test
    fun orderedTwoWaveQueueReturnsTrueWhenDispatchingFinalWaveAndFalseOnlyWhenIdle() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.GadgetbridgeTheme)
        val queue = PermissionRequestQueue(ordered = true)

        // Wave 1: runtime BLUETOOTH permission (leaves BATTERY_OPTIMIZATION pending)
        queue.start(activity, listOf(GBPermission.BLUETOOTH, GBPermission.BATTERY_OPTIMIZATION))
        val runtimeRequest = shadowOf(activity).lastRequestedPermission
        assertNotNull("Expected runtime Bluetooth permission request", runtimeRequest)
        assertFalse(queue.isIdle)

        // Grant Wave 1 permissions and simulate returning to onResume()
        shadowOf(app).grantPermissions(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )

        // 1st resume() dispatches Wave 2 (BATTERY_OPTIMIZATION, isRequestedAlone = true).
        // Even though pending is now empty, resume() MUST return true so callers do not jump ahead.
        assertTrue(queue.resume(activity))
        assertTrue(queue.isIdle)
        val batteryIntent = shadowOf(activity).nextStartedActivity
        assertNotNull("Expected battery optimization intent in wave 2", batteryIntent)
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, batteryIntent.action)

        // 2nd resume() after Wave 2 finishes dispatches nothing and returns false.
        assertFalse(queue.resume(activity))
    }

    @Test
    fun cancellingSpecialPermissionWaveInvokesOnAbandonAndClearsQueue() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.GadgetbridgeTheme)
        var abandons = 0
        val queue = PermissionRequestQueue(ordered = true, onAbandon = { abandons++ })

        queue.start(activity, listOf(GBPermission.NOTIFICATION_ACCESS, GBPermission.BATTERY_OPTIMIZATION))
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("Expected notification access guide dialog", dialog)
        dialog.cancel()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, abandons)
        assertTrue(queue.isIdle)
        assertFalse(queue.resume(activity))
    }
}
