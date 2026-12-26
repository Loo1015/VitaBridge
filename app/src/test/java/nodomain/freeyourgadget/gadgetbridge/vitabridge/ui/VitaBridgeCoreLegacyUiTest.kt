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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.tabs.TabLayout
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.HeartRateDialog
import nodomain.freeyourgadget.gadgetbridge.activities.appmanager.AppManagerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.install.FwAppInstallerActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityMapsTrackBinding
import nodomain.freeyourgadget.gadgetbridge.devices.cards.DefaultDeviceCardItems
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Watchface
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.HeartRateSample
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mapsforge.map.android.view.MapView
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.w3c.dom.Element
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeCoreLegacyUiTest : TestBase() {

    private val repoRoot: File = locateRepoRoot()
    private val vitaLayouts = File(repoRoot, "app/src/vitabridge/res/layout")

    private val targetLayouts = listOf(
        "heart_rate_dialog.xml",
        "activity_maps_track.xml",
        "activity_appinstaller.xml",
        "activity_fragmentappmanager.xml",
        "activity_appmanager.xml",
        "item_appmanager_watchapp.xml",
        "activity_fragmentappmanager_uptodate.xml",
    )

    private fun themedContext(): Context =
        ContextThemeWrapper(app, R.style.GadgetbridgeTheme)

    @Test
    fun xmlLayoutsEnforceClippingTokensAndNoLegacyMinWidthHack() {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val scrollTags = setOf("ScrollView", "NestedScrollView", "RecyclerView", "CoordinatorLayout")
        val offenders = mutableListOf<String>()

        for (name in targetLayouts) {
            val file = File(vitaLayouts, name)
            assertTrue("Missing layout override: ${file.path}", file.isFile)
            val text = file.readText()
            if (name == "heart_rate_dialog.xml" && text.contains("minWidth=\"1000dp\"")) {
                offenders += "$name: legacy minWidth=\"1000dp\" hack must be removed"
            }
            if (text.contains("@color/vb_teal") || text.contains("@color/apple_blue_light")) {
                offenders += "$name: must not use cyan button/FAB/tab accent tokens"
            }

            val doc = DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(file)
            val allNodes = doc.getElementsByTagName("*")
            for (i in 0 until allNodes.length) {
                val el = allNodes.item(i) as? Element ?: continue
                val shortTag = el.tagName.substringAfterLast('.')
                if (shortTag in scrollTags && el.getAttributeNS(androidNs, "clipChildren") == "false") {
                    offenders += "$name: $shortTag must not set android:clipChildren=\"false\""
                }
            }
        }
        assertTrue("XML guard violations:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun bilingualCoreLegacyStringFilesHaveMatchingKeysAndNoCjkInEnglish() {
        val enFile = File(repoRoot, "app/src/main/res/values/vb_core_legacy_ui_strings.xml")
        val zhFile = File(repoRoot, "app/src/main/res/values-zh-rCN/vb_core_legacy_ui_strings.xml")
        assertTrue("Missing EN strings file", enFile.isFile)
        assertTrue("Missing ZH strings file", zhFile.isFile)

        val hanRegex = Regex("""\p{IsHan}""")
        val enDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(enFile)
        val zhDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(zhFile)

        val enKeys = linkedMapOf<String, String>()
        val enStrings = enDoc.getElementsByTagName("string")
        for (i in 0 until enStrings.length) {
            val el = enStrings.item(i) as Element
            val key = el.getAttribute("name")
            val value = el.textContent.orEmpty()
            assertFalse("English string '$key' must not contain Han characters: $value", hanRegex.containsMatchIn(value))
            enKeys[key] = value
        }

        val zhKeys = linkedMapOf<String, String>()
        val zhStrings = zhDoc.getElementsByTagName("string")
        for (i in 0 until zhStrings.length) {
            val el = zhStrings.item(i) as Element
            zhKeys[el.getAttribute("name")] = el.textContent.orEmpty()
        }

        assertEquals("EN and ZH string keys must match exactly", enKeys.keys, zhKeys.keys)
    }

    @Test
    fun allRefactoredLayoutsInflateWithRequiredIdsAndDirectionATokens() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val ctx = themedContext()
        val inflater = LayoutInflater.from(ctx)

        // HeartRateDialog layout
        val hrRoot = inflater.inflate(R.layout.heart_rate_dialog, null)
        val hrCard = hrRoot.findViewById<MaterialCardView>(R.id.vb_hr_dialog_card)
        assertNotNull(hrCard)
        assertEquals(VitaBridgeUiMode.dp(ctx, 20).toFloat(), hrCard.radius, 0.5f)
        assertNotNull(hrRoot.findViewById<TextView>(R.id.heart_rate_dialog_title))
        assertNotNull(hrRoot.findViewById<RelativeLayout>(R.id.heart_rate_dialog_loading_layout))
        assertNotNull(hrRoot.findViewById<LinearLayout>(R.id.heart_rate_dialog_results_layout))
        for (id in listOf(R.id.heart_rate_measurements1, R.id.heart_rate_measurements2, R.id.heart_rate_measurements3)) {
            val tile = hrRoot.findViewById<LinearLayout>(id)
            assertNotNull(tile)
            assertNotNull(tile.findViewById<ImageView>(R.id.generic_widget_icon))
            assertNotNull(tile.findViewById<TextView>(R.id.generic_widget_title))
            assertNotNull(tile.findViewById<TextView>(R.id.generic_widget_value))
        }
        val hrClose = hrRoot.findViewById<MaterialButton>(R.id.vb_hr_dialog_close_btn)
        assertEquals(ctx.getString(R.string.vb_v2_hr_cancel), hrClose.text.toString())
        assertEquals(
            ContextCompat.getColor(ctx, R.color.vb_button_tonal_bg),
            hrClose.backgroundTintList?.defaultColor,
        )
        assertNotNull(hrRoot.findViewById<View>(R.id.vb_hr_pulse_stage))

        // MapsTrackActivity layout via ViewBinding
        val mapsBinding = ActivityMapsTrackBinding.inflate(inflater)
        assertTrue(mapsBinding.mapView is MapView)
        assertNotNull(mapsBinding.root.findViewById<View>(R.id.vb_maps_top_bar))
        assertNotNull(mapsBinding.root.findViewById<View>(R.id.vb_maps_back))
        assertNotNull(mapsBinding.root.findViewById<TextView>(R.id.vb_maps_title))
        assertNotNull(mapsBinding.root.findViewById<View>(R.id.vb_maps_settings))
        assertNotNull(mapsBinding.root.findViewById<View>(R.id.vb_maps_loading))
        assertNotNull(mapsBinding.root.findViewById<View>(R.id.vb_maps_summary_card))

        // FwAppInstallerActivity layout
        val installerRoot = inflater.inflate(R.layout.activity_appinstaller, null)
        val scroll = installerRoot.findViewById<ScrollView>(R.id.vb_installer_scroll)
        assertTrue("Installer ScrollView must keep clipChildren=true", scroll.clipChildren)
        assertNotNull(installerRoot.findViewById<ImageView>(R.id.previewImage))
        assertNotNull(installerRoot.findViewById<ListView>(R.id.itemListView))
        assertNotNull(installerRoot.findViewById<TextView>(R.id.infoTextView))
        assertNotNull(installerRoot.findViewById<CheckBox>(R.id.installConfirmationCheckBox))
        assertNotNull(installerRoot.findViewById<ProgressBar>(R.id.installProgressBar))
        assertNotNull(installerRoot.findViewById<TextView>(R.id.installProgressText))
        assertNotNull(installerRoot.findViewById<ListView>(R.id.detailsListView))
        val installBtn = installerRoot.findViewById<MaterialButton>(R.id.installButton)
        val closeBtn = installerRoot.findViewById<MaterialButton>(R.id.closeButton)
        assertEquals(
            ContextCompat.getColor(ctx, R.color.vb_button_primary_bg),
            installBtn.backgroundTintList?.defaultColor,
        )
        assertEquals(
            ContextCompat.getColor(ctx, R.color.vb_button_tonal_bg),
            closeBtn.backgroundTintList?.defaultColor,
        )
        for (cardId in listOf(R.id.vb_installer_preview_card, R.id.vb_installer_info_card, R.id.vb_installer_progress_card)) {
            assertEquals(
                VitaBridgeUiMode.dp(ctx, 20).toFloat(),
                installerRoot.findViewById<MaterialCardView>(cardId).radius,
                0.5f,
            )
        }

        // AppManager layouts
        val amRoot = inflater.inflate(R.layout.activity_fragmentappmanager, null)
        assertNotNull(amRoot.findViewById<View>(R.id.appmanager_main_layout))
        assertNotNull(amRoot.findViewById<View>(R.id.appmanager_tab_bar))
        assertNotNull(amRoot.findViewById<View>(R.id.appmanager_tab_shade))
        assertNotNull(amRoot.findViewById<TabLayout>(R.id.charts_pagerTabStrip))
        assertNotNull(amRoot.findViewById<ViewPager2>(R.id.appmanager_pager))
        val fab = amRoot.findViewById<FloatingActionButton>(R.id.fab)
        assertEquals(View.GONE, fab.visibility)
        assertEquals(
            ContextCompat.getColor(ctx, R.color.vb_button_primary_bg),
            fab.backgroundTintList?.defaultColor,
        )
        assertEquals(
            ContextCompat.getColor(ctx, R.color.vb_button_primary_ink),
            fab.imageTintList?.defaultColor,
        )
        val installPill = amRoot.findViewById<TextView>(R.id.vb_appmanager_install_pill)
        assertNotNull(installPill)
        assertEquals(View.VISIBLE, installPill.visibility)
        assertNotNull(amRoot.findViewById<FloatingActionButton>(R.id.fab_new))
        assertNotNull(amRoot.findViewById<FloatingActionButton>(R.id.fab_store))

        val amFrag = inflater.inflate(R.layout.activity_appmanager, null)
        val appList = amFrag.findViewById<RecyclerView>(R.id.appListView)
        assertTrue("AppManager RecyclerView must keep clipChildren=true", appList.clipChildren)
        assertNotNull(amFrag.findViewById<View>(R.id.appListLoading))

        val itemCard = inflater.inflate(R.layout.item_appmanager_watchapp, null) as MaterialCardView
        assertEquals(VitaBridgeUiMode.dp(ctx, 20).toFloat(), itemCard.radius, 0.5f)
        assertNotNull(itemCard.findViewById<ImageView>(R.id.item_preview_image))
        assertNotNull(itemCard.findViewById<ImageView>(R.id.item_image))
        assertNotNull(itemCard.findViewById<TextView>(R.id.item_name))
        assertNotNull(itemCard.findViewById<TextView>(R.id.item_details))
        assertNotNull(itemCard.findViewById<TextView>(R.id.item_watchapp_outdated))
        assertNotNull(itemCard.findViewById<ImageView>(R.id.drag_handle))

        val upToDate = inflater.inflate(R.layout.activity_fragmentappmanager_uptodate, null)
        assertNotNull(upToDate.findViewById<View>(R.id.up_to_date))
    }

    @Test
    fun heartRateDialogShowsMeasurementAndDismissesCleanly() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val ctx = ContextThemeWrapper(controller.get(), R.style.GadgetbridgeTheme)
        val device = GBDevice("AA:BB:CC:DD:EE:11", "Honor Band 10", null, null, DeviceType.HONORBAND10).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        val dialog = HeartRateDialog(device, ctx)
        try {
            dialog.show()
            assertTrue(dialog.isShowing)
            val bg = dialog.window?.decorView?.background
            assertTrue("HeartRateDialog window background must be transparent", bg is ColorDrawable && bg.color == Color.TRANSPARENT)

            assertEquals(View.VISIBLE, dialog.findViewById<View>(R.id.heart_rate_dialog_loading_layout).visibility)
            assertEquals(View.GONE, dialog.findViewById<View>(R.id.heart_rate_dialog_results_layout).visibility)
            val actionBtn = dialog.findViewById<MaterialButton>(R.id.vb_hr_dialog_close_btn)
            assertEquals(ctx.getString(R.string.vb_v2_hr_cancel), actionBtn.text.toString())
            assertEquals(
                ContextCompat.getColor(ctx, R.color.vb_button_tonal_bg),
                actionBtn.backgroundTintList?.defaultColor,
            )

            val sampleIntent = Intent(DeviceService.ACTION_REALTIME_SAMPLES).apply {
                putExtra(GBDevice.EXTRA_DEVICE, device)
                putExtra(DeviceService.EXTRA_REALTIME_SAMPLE, TestHeartRateSample(72))
            }
            LocalBroadcastManager.getInstance(ctx).sendBroadcastSync(sampleIntent)

            assertEquals(View.GONE, dialog.findViewById<View>(R.id.heart_rate_dialog_loading_layout).visibility)
            assertEquals(View.VISIBLE, dialog.findViewById<View>(R.id.heart_rate_dialog_results_layout).visibility)
            val hrValue = dialog.findViewById<View>(R.id.heart_rate_measurements1).findViewById<TextView>(R.id.generic_widget_value)
            assertEquals("72", hrValue.text.toString())
            assertEquals(ctx.getString(R.string.vb_core_ui_close), actionBtn.text.toString())
            assertEquals(
                ContextCompat.getColor(ctx, R.color.vb_button_primary_bg),
                actionBtn.backgroundTintList?.defaultColor,
            )

            actionBtn.performClick()
            assertFalse(dialog.isShowing)
        } finally {
            if (dialog.isShowing) dialog.dismiss()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun showFindDeviceDialogUsesDirectionADialogAndStopsOnClickOrDismiss() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val ctx = ContextThemeWrapper(controller.get(), R.style.GadgetbridgeTheme)
        val device = GBDevice("AA:BB:CC:DD:EE:22", "Test Band", null, null, DeviceType.HONORBAND10).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        try {
            DefaultDeviceCardItems.showFindDeviceDialog(ctx, device)
            val startIntent = drainFindDeviceIntents().lastOrNull()
            assertNotNull("Expected ACTION_FIND_DEVICE start intent", startIntent)
            assertTrue(startIntent!!.getBooleanExtra(DeviceService.EXTRA_FIND_START, false))

            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(dialog.isShowing)
            val stopButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            assertEquals(ctx.getString(R.string.vb_core_ui_find_stop), stopButton.text.toString())

            stopButton.performClick()
            assertFalse(dialog.isShowing)
            val stopIntents = drainFindDeviceIntents()
            assertEquals(1, stopIntents.size)
            assertFalse(stopIntents[0].getBooleanExtra(DeviceService.EXTRA_FIND_START, true))

            // Direct dismiss must also emit stop exactly once
            DefaultDeviceCardItems.showFindDeviceDialog(ctx, device)
            val secondStart = drainFindDeviceIntents()
            assertEquals(1, secondStart.size)
            assertTrue(secondStart[0].getBooleanExtra(DeviceService.EXTRA_FIND_START, false))
            val secondDialog = ShadowDialog.getLatestDialog() as AlertDialog
            secondDialog.dismiss()
            shadowOf(Looper.getMainLooper()).idle()
            val secondStop = drainFindDeviceIntents()
            assertEquals(1, secondStop.size)
            assertFalse(secondStop[0].getBooleanExtra(DeviceService.EXTRA_FIND_START, true))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun fwAppInstallerActivityRendersDirectionAChromeAndTransitionsToFinished() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val hnt = File(app.cacheDir, "test-core-ui.hnt")
        ZipOutputStream(FileOutputStream(hnt)).use { zip ->
            zip.putNextEntry(ZipEntry("com.honor.watchface"))
            zip.write(byteArrayOf(1, 2, 3, 4))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("description.xml"))
            zip.write(
                "<HnTheme><title>CoreUiTest</title><screen>HNHD05</screen><version>1.0.0</version></HnTheme>"
                    .toByteArray(StandardCharsets.UTF_8),
            )
            zip.closeEntry()
        }

        val device = GBDevice("10:00:00:00:00:88", "HONOR Band 10", "HONOR Band 10", null, DeviceType.HONORBAND10).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        val params = Watchface.WatchfaceDeviceParams().apply {
            width = 256
            height = 402
        }
        HuaweiDeviceStateManager.get(device).setWatchfaceDeviceParams(params)

        val intent = Intent(app, FwAppInstallerActivity::class.java)
            .setData(Uri.fromFile(hnt))
            .putExtra(GBDevice.EXTRA_DEVICE, device)

        val controller = Robolectric.buildActivity(FwAppInstallerActivity::class.java, intent)
        val activity = controller.create().start().resume().get()
        try {
            assertFalse(activity.supportActionBar?.isShowing == true)
            assertTrue(activity.findViewById<ScrollView>(R.id.vb_installer_scroll).clipChildren)
            assertEquals("HONOR Band 10", activity.findViewById<TextView>(R.id.vb_installer_subtitle).text.toString())

            val broadcasts = LocalBroadcastManager.getInstance(app)
            broadcasts.sendBroadcastSync(
                Intent(GB.ACTION_SET_PROGRESS_TEXT).putExtra(GB.DISPLAY_MESSAGE_MESSAGE, "Uploading..."),
            )
            broadcasts.sendBroadcastSync(Intent(GB.ACTION_SET_FINISHED))

            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.vb_installer_progress_card).visibility)
            val closeBtn = activity.findViewById<Button>(R.id.closeButton)
            assertEquals(View.VISIBLE, closeBtn.visibility)
            assertTrue(closeBtn.isEnabled)

            activity.findViewById<View>(R.id.vb_installer_back).performClick()
            assertTrue(activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun appManagerActivityRendersGraphiteTabsAndFab() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:33", "Pebble Time", null, null, DeviceType.PEBBLE).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        val intent = Intent(app, AppManagerActivity::class.java)
            .putExtra(GBDevice.EXTRA_DEVICE, device)

        val controller = Robolectric.buildActivity(AppManagerActivity::class.java, intent)
        val activity = controller.create().start().resume().get()
        try {
            assertFalse(activity.supportActionBar?.isShowing == true)
            val tabs = activity.findViewById<TabLayout>(R.id.charts_pagerTabStrip)
            assertTrue("Expected at least 2 AppManager tabs for Pebble, got ${tabs.tabCount}", tabs.tabCount >= 2)
            assertNotNull(activity.findViewById<ViewPager2>(R.id.appmanager_pager).adapter)

            val fab = activity.findViewById<FloatingActionButton>(R.id.fab)
            assertEquals(View.GONE, fab.visibility)
            val installPill = activity.findViewById<TextView>(R.id.vb_appmanager_install_pill)
            assertNotNull(installPill)
            assertEquals(View.VISIBLE, installPill.visibility)
            assertEquals(activity.getString(R.string.vb_v2_appmgr_install), installPill.text.toString())

            activity.findViewById<View>(R.id.vb_appmanager_back).performClick()
            assertTrue(activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun showFindDeviceDialogForEarbudsUsesSingleStepReadyStartStopFlow() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val ctx = ContextThemeWrapper(controller.get(), R.style.GadgetbridgeTheme)
        val earbuds = GBDevice("AA:BB:CC:DD:EE:44", "Soundpeats Q3 Pro", null, null, DeviceType.SOUNDPEATS_Q3_PRO).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        try {
            DefaultDeviceCardItems.showFindDeviceDialog(ctx, earbuds)
            assertTrue("Earbuds must wait for explicit Start before ringing", drainFindDeviceIntents().isEmpty())

            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(dialog.isShowing)
            val actionBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            assertEquals(ctx.getString(R.string.vb_core_ui_find_start), actionBtn.text.toString())

            actionBtn.performClick()
            val startIntents = drainFindDeviceIntents()
            assertEquals(1, startIntents.size)
            assertTrue(startIntents[0].getBooleanExtra(DeviceService.EXTRA_FIND_START, false))
            assertEquals(ctx.getString(R.string.vb_core_ui_find_stop), actionBtn.text.toString())

            actionBtn.performClick()
            assertFalse(dialog.isShowing)
            val stopIntents = drainFindDeviceIntents()
            assertEquals(1, stopIntents.size)
            assertFalse(stopIntents[0].getBooleanExtra(DeviceService.EXTRA_FIND_START, true))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun drainFindDeviceIntents(): List<Intent> {
        val shadowApp = shadowOf(app)
        val matched = mutableListOf<Intent>()
        while (true) {
            val next = shadowApp.nextStartedService ?: break
            if (next.action == DeviceService.ACTION_FIND_DEVICE) {
                matched += next
            }
        }
        return matched
    }

    private class TestHeartRateSample(private val bpm: Int) : HeartRateSample, java.io.Serializable {
        override fun getHeartRate(): Int = bpm
        override fun getTimestamp(): Long = 0L
    }

    private companion object {
        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            throw IllegalStateException("Could not locate VitaBridge repo root from ${System.getProperty("user.dir")}")
        }
    }
}
