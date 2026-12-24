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

import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.DialogInterface
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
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
import org.robolectric.shadows.ShadowDialog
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
        val scaleIntent = AuthKeyActivity.newIntent(app, candidate("AA:BB:CC:DD:EE:03"), DeviceType.XIAOMI_SCALE_S400, allowSaveForLater = true)
        val scaleActivity = Robolectric.buildActivity(AuthKeyActivity::class.java, scaleIntent).setup().get()
        val scaleBtn = scaleActivity.findViewById<Button>(R.id.vb_auth_key_cloud_fetch_button)
        assertEquals(View.VISIBLE, scaleBtn.visibility)
        assertEquals(View.VISIBLE, scaleActivity.findViewById<View>(R.id.vb_auth_key_step1_container).visibility)
        assertEquals(View.VISIBLE, scaleActivity.findViewById<View>(R.id.vb_auth_key_step2_header).visibility)
        assertEquals(View.VISIBLE, scaleActivity.findViewById<View>(R.id.vb_auth_key_save_later_button).visibility)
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
            assertEquals(View.GONE, activity.findViewById<View>(R.id.vb_auth_key_step1_container).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.vb_auth_key_step2_header).visibility)
            activity.finish()
        }
    }

    @Test
    fun structuredGuideDialogRendersStepsAndWarningForScaleAndWearable() {
        val intent = AuthKeyActivity.newIntent(app, candidate("AA:BB:CC:DD:EE:03"), DeviceType.XIAOMI_SCALE_S400)
        val activity = Robolectric.buildActivity(AuthKeyActivity::class.java, intent).setup().get()
        for (kind in listOf(
            nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper.KeyFormatKind.HEX_32_SCALE,
            nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper.KeyFormatKind.HEX_32_WEARABLE,
        )) {
            val view = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper
                .buildStructuredGuideView(activity, kind)
            val texts = view.allViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue("Expected step 1 badge", "1" in texts)
            assertTrue("Expected step 2 badge", "2" in texts)
            assertTrue("Expected step 3 badge", "3" in texts)
            assertTrue(
                "Expected manual script mention",
                texts.any { it.contains("Xiaomi-cloud-tokens-extractor") },
            )
            val dlg = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper.showInAppGuideDialog(
                activity,
                nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper.AuthKeyGuidance(
                    formatKind = kind,
                    helpUrl = "https://vitabridge.org/docs/pairing-key/",
                    usesVitaBridgeDocs = true,
                ),
            ) {}
            assertTrue(dlg.isShowing)
            dlg.dismiss()
        }
        activity.finish()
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

        // Mi Fitness stays Idle without password form or WebView, matching Mi Home's anti-risk flow.
        assertTrue(activity.passwordField == null)
        assertTrue(activity.window.decorView.allViews.none { it is WebView })
        val miFitnessButtons = activity.window.decorView.allViews.filterIsInstance<Button>().map { it.text.toString() }.toList()
        val miFitnessTexts = activity.window.decorView.allViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(activity.getString(R.string.vb_ak_fetch_qr_generate) in miFitnessButtons)
        assertTrue(activity.getString(R.string.vb_ak_fetch_qr_open_browser) in miFitnessButtons)
        assertTrue(activity.getString(R.string.vb_ak_fetch_manual_button) in miFitnessTexts)
        assertTrue(activity.getString(R.string.vb_ak_fetch_manual_guide_button) in miFitnessTexts)

        // Even if subMode is toggled programmatically, Xiaomi channels stay on browser/QR login.
        activity.selectSubModeForTest(AuthSubMode.PASSWORD)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Password field must stay hidden on MI_FITNESS", activity.passwordField == null)

        // Switch to Zepp channel and verify password EditText disables state saving.
        activity.selectProviderForTest(AuthKeyProvider.ZEPP)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val zeppPwd = activity.passwordField
        assertNotNull("Password field must exist in Zepp mode", zeppPwd)
        assertFalse("Zepp password EditText must set isSaveEnabled=false", zeppPwd!!.edit.isSaveEnabled)

        // Mi Home stays Idle until the user clicks, offering browser-first, QR fallback, and manual guidance rows.
        activity.selectProviderForTest(AuthKeyProvider.MI_HOME)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.passwordField == null)
        val labels = activity.window.decorView.allViews.filterIsInstance<Button>().map { it.text.toString() }.toList()
        val texts = activity.window.decorView.allViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(activity.getString(R.string.vb_ak_fetch_qr_generate) in labels)
        assertTrue(activity.getString(R.string.vb_ak_fetch_qr_open_browser) in labels)
        assertTrue(activity.getString(R.string.vb_ak_fetch_manual_button) in texts)
        assertTrue(activity.getString(R.string.vb_ak_fetch_manual_guide_button) in texts)
        assertTrue(activity.window.decorView.allViews.none { it is WebView })

        // Verify manual guide remains available when Xiaomi rate-limits the flow.
        val vm = ViewModelProvider(activity)[VitaBridgeVendorAuthKeyFetchViewModel::class.java]
        val state = ReflectionHelpers.getField<MutableStateFlow<UiState>>(vm, "_uiState")
        state.value = UiState.Error(VendorAuthException.ErrorKind.RATE_LIMITED)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val rateLimitTexts = activity.window.decorView.allViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(activity.getString(R.string.vb_ak_fetch_manual_button) in rateLimitTexts)
        assertTrue(activity.getString(R.string.vb_ak_fetch_manual_guide_button) in rateLimitTexts)

        // Manual 32-hex normalization strips 0x, spaces, colons, hyphens, and lowercases.
        assertEquals(
            "0123456789abcdef0123456789abcdef",
            VitaBridgeVendorAuthKeyFetchActivity.normalizeManual32HexKey("0x0123 4567:89AB-CDEF 0123456789abcdef"),
        )
        assertEquals(
            "0123456789abcdef0123456789abcdef",
            VitaBridgeVendorAuthKeyFetchActivity.normalizeManual32HexKey("0X0123456789ABCDEF0123456789ABCDEF"),
        )
        assertEquals(null, VitaBridgeVendorAuthKeyFetchActivity.normalizeManual32HexKey("not-a-key"))
        assertEquals(null, VitaBridgeVendorAuthKeyFetchActivity.normalizeManual32HexKey("012345"))
        activity.selectSubModeForTest(AuthSubMode.QR)
        assertFalse(activity.isFinishing)

        activity.finish()
    }

    @Test
    fun miHomeStartsIdleWithoutAutoWebViewAndRendersQrSaveControls() {
        val intent = VitaBridgeVendorAuthKeyFetchActivity.newIntent(
            app, "AA:BB:CC:DD:EE:FF", "S400", AuthKeyProvider.MI_HOME,
        )
        val controller = Robolectric.buildActivity(VitaBridgeVendorAuthKeyFetchActivity::class.java, intent).setup()
        val activity = controller.get()
        val vm = ViewModelProvider(activity)[VitaBridgeVendorAuthKeyFetchViewModel::class.java]
        assertEquals(UiState.Idle, vm.uiState.value)
        assertTrue(activity.window.decorView.allViews.none { it is WebView })

        val qrBitmap = VendorQrCodeRenderer.render("https://account.xiaomi.com/fe/service/login/qrcode?t=test", 256)
        val state = ReflectionHelpers.getField<MutableStateFlow<UiState>>(vm, "_uiState")
        state.value = UiState.QrReady(
            QrChallenge("https://account.xiaomi.com/fe/service/login/qrcode?t=test", "https://lp.account.xiaomi.com/lp/s", 120),
            qrBitmap,
            1L,
            autoOpenBrowser = false,
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val labels = activity.window.decorView.allViews.filterIsInstance<Button>().map { it.text.toString() }.toList()
        assertTrue(activity.getString(R.string.vb_ak_fetch_qr_save) in labels)
        assertTrue(activity.getString(R.string.vb_ak_fetch_browser_reopen_fresh) in labels)
        assertTrue(activity.window.decorView.allViews.none { it is WebView })

        state.value = UiState.QrReady(
            QrChallenge("https://account.xiaomi.com/fe/service/login/qrcode?t=test2", "https://lp.account.xiaomi.com/lp/s", 120),
            qrBitmap,
            2L,
            autoOpenBrowser = true,
            expiresAtMs = System.currentTimeMillis() + 180_000L,
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val browserLabels = activity.window.decorView.allViews.filterIsInstance<Button>().map { it.text.toString() }.toList()
        assertTrue(activity.getString(R.string.vb_ak_fetch_browser_reopen_fresh) in browserLabels)
        assertTrue(activity.getString(R.string.vb_ak_fetch_browser_switch_to_qr) in browserLabels)
        assertFalse(activity.getString(R.string.vb_ak_fetch_qr_save) in browserLabels)
        controller.pause().stop().destroy()
    }

    @Test
    fun manualKeyDialogUsesDirectionADialogAndValidates32HexKey() {
        val intent = VitaBridgeVendorAuthKeyFetchActivity.newIntent(
            app, "AA:BB:CC:DD:EE:FF", "S400", AuthKeyProvider.MI_HOME,
        )
        val activity = Robolectric.buildActivity(VitaBridgeVendorAuthKeyFetchActivity::class.java, intent).setup().get()
        val manualRow = activity.window.decorView.allViews.first { view ->
            view.isClickable && view.allViews.filterIsInstance<TextView>().any {
                it.text.toString() == activity.getString(R.string.vb_ak_fetch_manual_button)
            }
        }
        manualRow.performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(dialog.isShowing)
        val positive = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        val negative = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
        assertEquals(activity.getString(R.string.vb_ak_fetch_manual_save), positive.text.toString())
        assertEquals(0f, negative.elevation, 0f)

        val decor = dialog.window!!.decorView
        val input = decor.allViews.filterIsInstance<EditText>().first()
        assertFalse("Manual key EditText must disable state saving", input.isSaveEnabled)
        assertTrue(
            decor.allViews.filterIsInstance<TextView>().any {
                it.text.toString() == activity.getString(R.string.vb_ak_fetch_manual_guide_button)
            },
        )

        input.setText("123")
        positive.performClick()
        assertTrue("Dialog must stay open on invalid key", dialog.isShowing)
        assertTrue(
            decor.allViews.filterIsInstance<TextView>().any {
                it.isShown && it.text.toString() == activity.getString(R.string.vb_ak_fetch_manual_invalid)
            },
        )

        input.setText("0x0123 4567:89AB-CDEF 0123456789abcdef")
        positive.performClick()
        assertFalse("Dialog must dismiss on valid key", dialog.isShowing)
        assertTrue(activity.isFinishing)
        val shadowActivity = Shadows.shadowOf(activity)
        assertEquals(Activity.RESULT_OK, shadowActivity.resultCode)
        assertEquals(
            "0123456789abcdef0123456789abcdef",
            shadowActivity.resultIntent.getStringExtra(VitaBridgeVendorAuthKeyFetchActivity.EXTRA_FETCHED_AUTH_KEY),
        )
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
