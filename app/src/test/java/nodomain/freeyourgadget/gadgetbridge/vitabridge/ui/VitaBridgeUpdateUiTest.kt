package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.widget.Button
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeAppUpdater
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VitaBridgeUpdateUiTest {

    @After
    fun tearDown() {
        VitaBridgeUpdateUi.resetForTest()
    }

    private fun sampleRelease(tag: String = "v9.9.9", sizeBytes: Long = 0L) =
        VitaBridgeAppUpdater.UpdateRelease(
            tagName = tag,
            version = VitaBridgeAppUpdater.AppVersion.parse(tag)!!,
            title = "VitaBridge $tag",
            notes = "Test notes",
            htmlUrl = "https://github.com/Loo1015/VitaBridge/releases/tag/$tag",
            apkUrl = "https://github.com/Loo1015/VitaBridge/releases/download/$tag/VitaBridge-$tag-release.apk",
            apkName = "VitaBridge-$tag-release.apk",
            apkSizeBytes = sizeBytes,
            sha256Url = null,
            isPrerelease = false,
            publishedAt = null,
        )

    @Test
    fun destroyingHostDuringStalledManualCheckAllowsFreshActivityToCheckAgain() {
        assumeTrue(BuildConfig.INTERNET_ACCESS)
        VitaBridgeUpdateUi.resetForTest()

        val stalled = CompletableDeferred<VitaBridgeAppUpdater.CheckResult>()
        var calls = 0
        VitaBridgeUpdateUi.checkForUpdateRunner = { _, _ ->
            calls++
            if (calls == 1) stalled.await() else VitaBridgeAppUpdater.CheckResult.UpToDate
        }

        val first = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        first.get().setTheme(R.style.GadgetbridgeTheme)
        VitaBridgeUpdateUi.checkManually(first.get())
        ShadowLooper.idleMainLooper()
        assertEquals(1, calls)

        // User accidentally exits the screen while the check is still in flight.
        first.pause().stop().destroy()

        // Re-opening and tapping check again must cancel the stale check and start a new one.
        val second = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        second.get().setTheme(R.style.GadgetbridgeTheme)
        try {
            VitaBridgeUpdateUi.checkManually(second.get())
            ShadowLooper.idleMainLooper()
            assertEquals(2, calls)
        } finally {
            second.pause().stop().destroy()
        }
    }

    @Test
    fun dismissingOrDestroyingDialogClearsActiveRefSoItCanReopen() {
        assumeTrue(BuildConfig.INTERNET_ACCESS)
        VitaBridgeUpdateUi.resetForTest()

        val release = sampleRelease()
        val first = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        first.get().setTheme(R.style.GadgetbridgeTheme)
        assertTrue(VitaBridgeUpdateUi.showUpdateDialog(first.get(), release, allowSkip = false))
        assertFalse(VitaBridgeUpdateUi.showUpdateDialog(first.get(), release, allowSkip = false))

        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        dialog.cancel()
        assertTrue(VitaBridgeUpdateUi.showUpdateDialog(first.get(), release, allowSkip = false))

        // Destroying host dismisses dialog and clears reference.
        first.pause().stop().destroy()

        val second = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        second.get().setTheme(R.style.GadgetbridgeTheme)
        try {
            assertTrue(VitaBridgeUpdateUi.showUpdateDialog(second.get(), release, allowSkip = false))
        } finally {
            second.pause().stop().destroy()
        }
    }

    @Test
    fun preCachedVerifiedApkShowsInstallLabelImmediately() {
        assumeTrue(BuildConfig.INTERNET_ACCESS)
        VitaBridgeUpdateUi.resetForTest()

        val controller = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        val activity = controller.get()
        activity.setTheme(R.style.GadgetbridgeTheme)
        val cacheDir = File(activity.cacheDir, "updates").apply { mkdirs() }
        val zipBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "cached-apk".toByteArray()
        val apkFile = File(cacheDir, "VitaBridge-v9.9.9-release.apk").apply { writeBytes(zipBytes) }
        val sha = VitaBridgeAppUpdater.computeSha256(apkFile)
        VitaBridgeAppUpdater.writeVerifiedSidecar(apkFile, "v9.9.9", sha)

        try {
            val release = sampleRelease(tag = "v9.9.9", sizeBytes = zipBytes.size.toLong())
            assertTrue(VitaBridgeUpdateUi.showUpdateDialog(activity, release, allowSkip = false))
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val positiveBtn: Button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            assertEquals(activity.getString(R.string.vb_update_action_install), positiveBtn.text.toString())
        } finally {
            controller.pause().stop().destroy()
            cacheDir.deleteRecursively()
        }
    }
}
