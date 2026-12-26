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

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.Spinner
import android.widget.TextView
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.musicmanager.MusicManagerActivity
import nodomain.freeyourgadget.gadgetbridge.devices.lenovo.watch9.Watch9CalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.devices.lenovo.watchxplus.LenovoWatchCalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.devices.qhybrid.CalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceMusic
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceMusicPlaylist
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeRedesignV2UiTest : TestBase() {

    @Test
    fun watch9CalibrationDialAndSteppersSyncHiddenPickers() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:51", "Lenovo Watch 9", null, null, DeviceType.WATCH9).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        val intent = Intent(app, Watch9CalibrationActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device)
        val controller = Robolectric.buildActivity(Watch9CalibrationActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            assertNotNull(activity.findViewById<VitaBridgeAnalogDialView>(R.id.vb_cal_dial_view))
            val hourPicker = activity.findViewById<NumberPicker>(R.id.np_hour)
            val minutePicker = activity.findViewById<NumberPicker>(R.id.np_minute)
            val secondPicker = activity.findViewById<NumberPicker>(R.id.np_second)
            val readout = activity.findViewById<TextView>(R.id.vb_cal_readout)

            activity.findViewById<View>(R.id.vb_cal_step_p1).performClick()
            assertEquals(1, hourPicker.value)
            activity.findViewById<View>(R.id.vb_cal_hand_m).performClick()
            activity.findViewById<View>(R.id.vb_cal_step_p10).performClick()
            assertEquals(10, minutePicker.value)
            activity.findViewById<View>(R.id.vb_cal_hand_s).performClick()
            activity.findViewById<View>(R.id.vb_cal_step_p1).performClick()
            assertEquals(1, secondPicker.value)
            assertEquals(activity.getString(R.string.vb_v2_cal_readout, 1, 10, 1), readout.text.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun lenovoWatchXPlusCalibrationDialAndSteppersSyncHiddenPickers() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:52", "Lenovo Watch X Plus", null, null, DeviceType.WATCHXPLUS).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        val intent = Intent(app, LenovoWatchCalibrationActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device)
        val controller = Robolectric.buildActivity(LenovoWatchCalibrationActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            assertNotNull(activity.findViewById<VitaBridgeAnalogDialView>(R.id.vb_cal_dial_view))
            val minutePicker = activity.findViewById<NumberPicker>(R.id.np_minute)
            activity.findViewById<View>(R.id.vb_cal_hand_m).performClick()
            activity.findViewById<View>(R.id.vb_cal_step_p10).performClick()
            assertEquals(10, minutePicker.value)
            activity.findViewById<View>(R.id.vb_cal_step_m1).performClick()
            assertEquals(9, minutePicker.value)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun qhybridCalibrationSegmentedTrackSyncsSpinnerAndRotatesDial() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:53", "Fossil Q Hybrid", null, null, DeviceType.FOSSILQHYBRID).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        val intent = Intent(app, CalibrationActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device)
        val controller = Robolectric.buildActivity(CalibrationActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val dial = activity.findViewById<VitaBridgeAnalogDialView>(R.id.vb_cal_dial_view)
            val spinner = activity.findViewById<Spinner>(R.id.qhybrid_calibration_hand_spinner)
            assertNotNull(dial)
            assertEquals(0, spinner.selectedItemPosition)

            activity.findViewById<View>(R.id.vb_qhybrid_hand_hr).performClick()
            assertEquals(1, spinner.selectedItemPosition)
            assertEquals(0f, dial.getSingleHandAngle(), 0.01f)

            activity.findViewById<View>(R.id.qhybrid_calibration_clockwise_10).performClick()
            assertEquals(30f, dial.getSingleHandAngle(), 0.01f)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun musicManagerRendersPlaylistChipsEmptyCardAndPlaylistActionSheet() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:54", "Amazfit Balance", null, null, DeviceType.AMAZFITBALANCE).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        val intent = Intent(app, MusicManagerActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device)
        val controller = Robolectric.buildActivity(MusicManagerActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val lbm = LocalBroadcastManager.getInstance(app)
            val emptyCard = activity.findViewById<View>(R.id.vb_music_empty_card)
            val chips = activity.findViewById<LinearLayout>(R.id.vb_music_playlist_chips)

            // Empty payload completes loading and shows empty card.
            lbm.sendBroadcastSync(
                Intent(MusicManagerActivity.ACTION_MUSIC_DATA)
                    .putExtra("type", 1)
                    .putExtra("maxMusicCount", 100)
                    .putExtra("maxPlaylistCount", 3),
            )
            lbm.sendBroadcastSync(Intent(MusicManagerActivity.ACTION_MUSIC_DATA).putExtra("type", 10))
            assertEquals(View.VISIBLE, emptyCard.visibility)

            // Populated payload renders playlist chips and hides empty card.
            val songs = arrayListOf(
                GBDeviceMusic(1, "Track 1", "Artist A", "t1.mp3"),
                GBDeviceMusic(2, "Track 2", "Artist B", "t2.mp3"),
            )
            val playlists = arrayListOf(
                GBDeviceMusicPlaylist(1, "Running", arrayListOf(1)),
            )
            lbm.sendBroadcastSync(
                Intent(MusicManagerActivity.ACTION_MUSIC_DATA)
                    .putExtra("type", 2)
                    .putExtra("musicList", songs)
                    .putExtra("musicPlaylist", playlists),
            )
            lbm.sendBroadcastSync(Intent(MusicManagerActivity.ACTION_MUSIC_DATA).putExtra("type", 10))
            assertEquals(View.GONE, emptyCard.visibility)
            // All + Running + "+ New"
            assertEquals(3, chips.childCount)

            // Long-pressing non-default playlist chip opens Rename/Delete action sheet.
            chips.getChildAt(1).performLongClick()
            val dialog = ShadowDialog.getLatestDialog()
            assertNotNull(dialog)
            assertTrue(dialog.isShowing)
            dialog.dismiss()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun heartRateSpectrumViewMeasuresAndDrawsWithoutMaxLabelForLthr() {
        val spectrum = VitaBridgeHeartRateSpectrumView(
            android.view.ContextThemeWrapper(app, R.style.GadgetbridgeTheme),
        )
        spectrum.setThresholds(130, 145, 155, 165, 175, 172, showMaxLabel = false)
        spectrum.measure(
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        assertTrue(spectrum.measuredHeight > 0)
        spectrum.layout(0, 0, 320, spectrum.measuredHeight)
        val bitmap = android.graphics.Bitmap.createBitmap(320, spectrum.measuredHeight, android.graphics.Bitmap.Config.ARGB_8888)
        spectrum.draw(android.graphics.Canvas(bitmap))
    }

    @Test
    fun multipointPairPillUpdatesLabelAndClickabilityViaRowCapsule() {
        val ctx = android.view.ContextThemeWrapper(app, R.style.GadgetbridgeTheme)
        val pill = VitaBridgeSubPageChrome.actionPill(ctx, ctx.getString(R.string.bluetooth_multipoint_pair_new)) {}
        VitaBridgeButtons.updateRowCapsule(
            wrapper = pill,
            text = ctx.getString(R.string.bluetooth_multipoint_pair_stop),
            tone = VitaBridgeButtons.Tone.PRIMARY,
            enabled = false,
        )
        assertEquals(ctx.getString(R.string.bluetooth_multipoint_pair_stop), pill.contentDescription.toString())
        assertEquals(false, pill.isEnabled)
        assertEquals(false, pill.isClickable)
        val label = pill.findViewById<TextView>(R.id.vb_button_pill)
        assertEquals(ctx.getString(R.string.bluetooth_multipoint_pair_stop), label.text.toString())
    }

    @Test
    fun auditFixInvariantsHoldAcrossHrMusicAndInstaller() {
        var dir: java.io.File? = java.io.File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !java.io.File(dir, "settings.gradle.kts").isFile) dir = dir.parentFile
        val root = checkNotNull(dir)

        val hrFrag = java.io.File(root, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/heartratezones/HeartRateSettingsFragment.java").readText()
        assertTrue(hrFrag.contains(Regex("""calculationMethodSpinner\.setSelection\(index\);\s+updateZones\(\);""")))
        assertTrue(hrFrag.contains("vb_hr_reset_all_btn"))

        val music = java.io.File(root, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/musicmanager/MusicManagerActivity.java").readText()
        assertTrue(music.contains("updateCurrentMusicList();"))
        assertTrue(music.contains("startLoading(VitaBridgeUiMode.isEnabled() ? 8000 : 0);"))

        val appInstallerXml = java.io.File(root, "app/src/vitabridge/res/layout/activity_appinstaller.xml").readText()
        assertTrue(appInstallerXml.contains("?android:attr/windowBackground"))
        assertTrue(!appInstallerXml.contains("@color/vb_paper"))
    }
}
