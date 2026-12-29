package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@Config(sdk = [24], application = GBTestApplication::class)
class VitaBridgeDevicesTileEditBackTest : TestBase() {
    private class TestHostActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.GadgetbridgeTheme)
            super.onCreate(savedInstanceState)
        }
    }

    @Test
    fun backPressExitsTileEditModeWithoutFinishingHostActivity() {
        val controller = Robolectric.buildActivity(TestHostActivity::class.java).setup()
        val activity = controller.get()
        val fragment = VitaBridgeDevicesFragment()

        activity.supportFragmentManager.beginTransaction()
            .add(android.R.id.content, fragment)
            .commitNow()

        val callbackField = VitaBridgeDevicesFragment::class.java.getDeclaredField("tileEditBackCallback")
        callbackField.isAccessible = true
        val addressField = VitaBridgeDevicesFragment::class.java.getDeclaredField("editingTileAddress")
        addressField.isAccessible = true

        val callback = callbackField.get(fragment) as? OnBackPressedCallback
        assertNotNull("tileEditBackCallback must be registered in onViewCreated", callback)
        assertFalse("Callback must be disabled when not editing tiles", callback!!.isEnabled)

        addressField.set(fragment, "AA:BB:CC:DD:EE:FF")
        callback.isEnabled = true
        assertTrue(callback.isEnabled)

        activity.onBackPressedDispatcher.onBackPressed()

        assertNull("Back press must clear editingTileAddress", addressField.get(fragment))
        assertFalse("Callback must be disabled after exiting edit mode", callback.isEnabled)
        assertFalse("Host activity must stay open when Back exits edit mode", activity.isFinishing)

        controller.destroy()
    }

    @Test
    fun pausingFragmentDisablesBackCallbackSoOffscreenTabDoesNotHijackBack() {
        val controller = Robolectric.buildActivity(TestHostActivity::class.java).setup()
        val activity = controller.get()
        val fragment = VitaBridgeDevicesFragment()

        activity.supportFragmentManager.beginTransaction()
            .add(android.R.id.content, fragment)
            .commitNow()

        val callbackField = VitaBridgeDevicesFragment::class.java.getDeclaredField("tileEditBackCallback")
        callbackField.isAccessible = true
        val addressField = VitaBridgeDevicesFragment::class.java.getDeclaredField("editingTileAddress")
        addressField.isAccessible = true

        val callback = callbackField.get(fragment) as OnBackPressedCallback
        addressField.set(fragment, "AA:BB:CC:DD:EE:FF")
        callback.isEnabled = true
        assertTrue(callback.isEnabled)

        controller.pause()

        assertFalse("Callback must be disabled when Devices tab is paused/offscreen", callback.isEnabled)
        assertEquals("Editing state must remain intact while paused", "AA:BB:CC:DD:EE:FF", addressField.get(fragment))

        controller.destroy()
    }
}
