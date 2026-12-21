/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey

import android.bluetooth.BluetoothManager
import android.net.Uri
import android.os.Looper
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.Button
import android.widget.TextView
import androidx.core.view.allViews
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.flow.MutableStateFlow
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AuthKeyActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel.AuthSubMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel.UiState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.nio.charset.StandardCharsets

@Config(sdk = [24], application = GBTestApplication::class)
class VitaBridgeVendorAuthKeyUiTest : TestBase() {

    private fun candidate(mac: String): GBDeviceCandidate {
        val bt = app.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(mac)
        return GBDeviceCandidate(bt, (-55).toShort(), null, null)
    }

    @Test
    fun authKeyActivityShowsFetchButtonAndRoutesDefaultProvidersForWearablesAndScales() {
        // 1. Xiaomi Mi Band 8 -> visible, default MI_FITNESS
        val miBandIntent = AuthKeyActivity.newIntent(app, candidate("AA:BB:CC:DD:EE:01"), DeviceType.MIBAND8)
        val miBandActivity = Robolectric.buildActivity(AuthKeyActivity::class.java, miBandIntent).setup().get()
        val miBandBtn = miBandActivity.findViewById<Button>(R.id.vb_auth_key_cloud_fetch_button)
        assertNotNull(miBandBtn)
        assertEquals(View.VISIBLE, miBandBtn.visibility)
        miBandBtn.performClick()
        val miBandLaunched = Shadows.shadowOf(miBandActivity).nextStartedActivity
        assertEquals(VitaBridgeVendorAuthKeyFetchActivity::class.java.name, miBandLaunched.component?.className)
        assertEquals(AuthKeyProvider.MI_FITNESS.id, miBandLaunched.getStringExtra(VitaBridgeVendorAuthKeyFetchActivity.EXTRA_DEFAULT_PROVIDER))
        miBandActivity.finish()

        // 2. Amazfit GTR -> visible, default ZEPP
        val amazfitIntent = AuthKeyActivity.newIntent(app, candidate("AA:BB:CC:DD:EE:02"), DeviceType.AMAZFITGTR)
        val amazfitActivity = Robolectric.buildActivity(AuthKeyActivity::class.java, amazfitIntent).setup().get()
        val amazfitBtn = amazfitActivity.findViewById<Button>(R.id.vb_auth_key_cloud_fetch_button)
        assertEquals(View.VISIBLE, amazfitBtn.visibility)
        amazfitBtn.performClick()
        val amazfitLaunched = Shadows.shadowOf(amazfitActivity).nextStartedActivity
        assertEquals(AuthKeyProvider.ZEPP.id, amazfitLaunched.getStringExtra(VitaBridgeVendorAuthKeyFetchActivity.EXTRA_DEFAULT_PROVIDER))
        amazfitActivity.finish()

        // 3. Xiaomi Scale S400 -> visible, default MI_HOME
        val scaleIntent = AuthKeyActivity.newIntent(app, candidate("AA:BB:CC:DD:EE:03"), DeviceType.XIAOMI_SCALE_S400)
        val scaleActivity = Robolectric.buildActivity(AuthKeyActivity::class.java, scaleIntent).setup().get()
        val scaleBtn = scaleActivity.findViewById<Button>(R.id.vb_auth_key_cloud_fetch_button)
        assertEquals(View.VISIBLE, scaleBtn.visibility)
        assertEquals(app.getString(R.string.vb_ak_fetch_entry_button_scale), scaleBtn.text.toString())
        scaleBtn.performClick()
        val scaleLaunched = Shadows.shadowOf(scaleActivity).nextStartedActivity
        assertEquals(AuthKeyProvider.MI_HOME.id, scaleLaunched.getStringExtra(VitaBridgeVendorAuthKeyFetchActivity.EXTRA_DEFAULT_PROVIDER))
        scaleActivity.finish()
    }

    @Test
    fun authKeyActivityHidesFetchButtonForNon32HexAndUpstreamSpecializedDevices() {
        val hiddenTypes = listOf(
            DeviceType.TEST,
            DeviceType.ROIDMI_F8,
            DeviceType.XIAOMI_SCOOTER_5_MAX,
            DeviceType.NOTHING_CMF_WATCH_PRO,
        )
        hiddenTypes.forEachIndexed { idx, deviceType ->
            val mac = String.format("AA:BB:CC:DD:EE:%02X", 0x10 + idx)
            val intent = AuthKeyActivity.newIntent(app, candidate(mac), deviceType)
            val activity = Robolectric.buildActivity(AuthKeyActivity::class.java, intent).setup().get()
            val btn = activity.findViewById<Button>(R.id.vb_auth_key_cloud_fetch_button)
            assertEquals("Fetch button must be GONE for $deviceType", View.GONE, btn.visibility)
            activity.finish()
        }
    }

    @Test
    fun qrRendererGeneratesNonNullBitmapWithWhiteQuietZoneOnApi24() {
        val bitmap = VendorQrCodeRenderer.render("https://account.xiaomi.com/fe/service/login/qrcode?t=test", 256)
        assertNotNull(bitmap)
        assertEquals(256, bitmap.width)
        assertEquals(256, bitmap.height)
        assertEquals(0xFFFFFFFF.toInt(), bitmap.getPixel(0, 0))
    }

    @Test
    fun vendorAuthKeyFetchActivityRunsOnApi24DisablesPasswordSavingAndSwitchesModesCleanly() {
        // Verify okio.ByteString Base64 works on API 24 without NoClassDefFoundError.
        val sample = "api24-okio-base64-check".toByteArray(StandardCharsets.UTF_8)
        assertArrayEquals(sample, XiaomiCloudCrypto.decodeBase64(XiaomiCloudCrypto.encodeBase64(sample)))

        val intent = VitaBridgeVendorAuthKeyFetchActivity.newIntent(
            context = app,
            targetMac = "AA:BB:CC:DD:EE:FF",
            targetName = "Mi Band 8",
            defaultProvider = AuthKeyProvider.MI_FITNESS,
        )
        val activity = Robolectric.buildActivity(VitaBridgeVendorAuthKeyFetchActivity::class.java, intent).setup().get()
        assertFalse(activity.isFinishing)

        // Switch to Xiaomi password mode and verify password EditText disables state saving.
        activity.selectSubModeForTest(AuthSubMode.PASSWORD)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val xiaomiPwd = activity.passwordField
        assertNotNull("Password field must exist in Xiaomi password mode", xiaomiPwd)
        assertFalse("Password EditText must set isSaveEnabled=false", xiaomiPwd!!.edit.isSaveEnabled)

        // Switch to Zepp channel and verify password EditText disables state saving.
        activity.selectProviderForTest(AuthKeyProvider.ZEPP)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val zeppPwd = activity.passwordField
        assertNotNull("Password field must exist in Zepp mode", zeppPwd)
        assertFalse("Zepp password EditText must set isSaveEnabled=false", zeppPwd!!.edit.isSaveEnabled)

        // Mi Home always offers the official page, even after switching from password mode.
        activity.selectProviderForTest(AuthKeyProvider.MI_HOME)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.passwordField == null)
        val labels = activity.window.decorView.allViews.filterIsInstance<Button>().map { it.text.toString() }.toList()
        assertTrue(activity.getString(R.string.vb_ak_fetch_qr_open_browser) in labels)
        assertFalse(activity.getString(R.string.vb_ak_fetch_qr_generate) in labels)
        activity.selectSubModeForTest(AuthSubMode.QR)
        assertFalse(activity.isFinishing)

        activity.finish()
    }

    @Test
    fun phoneConfirmationWaitsForApprovalAndHonorsALateRateLimit() {
        // Switch to Mi Home without auto-starting a network login, then supply a local challenge.
        val intent = VitaBridgeVendorAuthKeyFetchActivity.newIntent(
            app, "AA:BB:CC:DD:EE:FF", "S400", AuthKeyProvider.MI_FITNESS,
        )
        val controller = Robolectric.buildActivity(VitaBridgeVendorAuthKeyFetchActivity::class.java, intent).setup()
        val activity = controller.get()
        activity.selectProviderForTest(AuthKeyProvider.MI_HOME)
        val vm = ViewModelProvider(activity)[VitaBridgeVendorAuthKeyFetchViewModel::class.java]
        val state = ReflectionHelpers.getField<MutableStateFlow<UiState>>(vm, "_uiState")
        val page = "https://account.xiaomi.com/fe/service/verifyPhone"
        state.value = UiState.WebLogin(QrChallenge(page, "https://lp.account.xiaomi.com/lp/s", 120), 1)
        val main = Shadows.shadowOf(Looper.getMainLooper())
        main.idle()
        val root = activity.window.decorView
        fun visible(id: Int) = root.allViews.filterIsInstance<TextView>().any {
            it.isShown && it.text.toString() == activity.getString(id)
        }
        val web = root.allViews.filterIsInstance<WebView>().single()
        val client = Shadows.shadowOf(web).webViewClient
        assertTrue(web.isShown)
        client.doUpdateVisitedHistory(web, "$page#closewebview", false)
        main.idle()
        assertFalse(web.isShown)
        assertTrue(visible(R.string.vb_ak_fetch_status_waiting_approval))

        val request = object : WebResourceRequest {
            override fun getUrl() = Uri.parse(page)
            override fun isForMainFrame() = false
            override fun isRedirect() = false
            override fun hasGesture() = false
            override fun getMethod() = "POST"
            override fun getRequestHeaders() = mutableMapOf<String, String>()
        }
        client.onReceivedHttpError(web, request, WebResourceResponse("text/plain", "utf-8", 429, "Too Many Requests", null, null))
        main.idle()
        assertFalse(activity.isFinishing)
        assertTrue(root.allViews.none { it is WebView })
        assertTrue(visible(R.string.vb_ak_fetch_err_xiaomi_limit))
        assertFalse(visible(R.string.vb_ak_fetch_qr_open_browser))
        assertTrue(visible(R.string.vb_ak_fetch_manual_button))
        controller.pause().stop().destroy()
    }

    @Test
    fun fetchActivityIsRegisteredOnlyInVitabridgeManifestWithAdjustResize() {
        val repoRoot = locateRepoRoot()
        val mainManifest = File(repoRoot, "app/src/main/AndroidManifest.xml").readText()
        val vitaManifest = File(repoRoot, "app/src/vitabridge/AndroidManifest.xml").readText()
        assertFalse(mainManifest.contains("VitaBridgeVendorAuthKeyFetchActivity"))
        assertTrue(vitaManifest.contains("VitaBridgeVendorAuthKeyFetchActivity"))
        assertTrue(vitaManifest.contains("adjustResize"))
    }

    private fun locateRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        throw IllegalStateException("Could not locate repo root from ${System.getProperty("user.dir")}")
    }
}
