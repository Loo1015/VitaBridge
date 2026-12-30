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
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.floatingactionbutton.FloatingActionButton
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.internet.InternetFirewallActivity
import nodomain.freeyourgadget.gadgetbridge.activities.musicmanager.MusicManagerActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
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
import java.io.File

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeDialogsAndTealPolishTest : TestBase() {

    private val repoRoot: File = locateRepoRoot()

    @Test
    fun noVitabridgeLayoutUsesLegacyTealControlToken() {
        val layoutsDir = File(repoRoot, "app/src/main/res/layout")
        val regex = Regex("""@color/vb_teal\b""")
        val offenders = layoutsDir.walkTopDown()
            .filter { it.isFile && it.name in VitaBridgeMigratedLayouts.names }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { idx, line ->
                    if (regex.containsMatchIn(line)) "${file.name}:${idx + 1}: ${line.trim()}" else null
                }
            }
            .toList()
        assertTrue(
            "Found leftover @color/vb_teal in migrated layouts under app/src/main/res/layout/:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun refactoredScreensPairPrimaryFabTokensAndRouteDialogsThroughVitaBridgeDialogs() {
        val targetSources = listOf(
            "activities/musicmanager/MusicManagerActivity.java",
            "activities/workouts/templates/WorkoutTemplateListActivity.kt",
            "activities/audiorecordings/AudioRecordingsAdapter.java",
            "activities/internet/InternetFirewallActivity.kt",
            "activities/multipoint/MultipointPairingActivity.kt",
            "activities/files/FtpFileBrowserActivity.kt",
            "activities/heartratezones/HeartRateSettingsFragment.java",
        )
        val javaRoot = File(repoRoot, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge")
        for (rel in targetSources) {
            val file = File(javaRoot, rel)
            assertTrue("Missing source file: ${file.path}", file.isFile)
            val text = file.readText()
            assertTrue("$rel must route VitaBridge popups through VitaBridgeDialogs", text.contains("VitaBridgeDialogs"))
            assertTrue("$rel must guard fallback dialogs with VitaBridgeUiMode.isEnabled()", text.contains("VitaBridgeUiMode.isEnabled()"))
        }
    }

    @Test
    fun alarmsFabAndNotificationCheckboxUseGraphitePrimaryTokens() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val ctx = ContextThemeWrapper(app, R.style.GadgetbridgeTheme)
        val inflater = LayoutInflater.from(ctx)
        val expectedBg = ContextCompat.getColor(ctx, R.color.vb_button_primary_bg)
        val expectedInk = ContextCompat.getColor(ctx, R.color.vb_button_primary_ink)

        val alarmsRoot = inflater.inflate(R.layout.activity_configure_alarms, null)
        val fab = alarmsRoot.findViewById<FloatingActionButton>(R.id.fab)
        assertNotNull(fab)
        assertEquals(expectedBg, fab.backgroundTintList?.defaultColor)
        assertEquals(expectedInk, fab.imageTintList?.defaultColor)

        val notifRow = inflater.inflate(R.layout.item_notification_app, null)
        val checkbox = notifRow.findViewById<MaterialCheckBox>(R.id.notification_app_checkbox)
        assertNotNull(checkbox)
        assertEquals(
            expectedBg,
            checkbox.buttonTintList?.getColorForState(intArrayOf(android.R.attr.state_checked), 0),
        )
        assertEquals(expectedInk, checkbox.buttonIconTintList?.defaultColor)
    }

    @Test
    fun internetFirewallAddActionOpensDirectionADialog() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val controller = Robolectric.buildActivity(InternetFirewallActivity::class.java).setup()
        try {
            val activity = controller.get()
            val addPill = findTextViewByText(activity.window.decorView, activity.getString(R.string.vb_v2_action_add))
            assertNotNull("Expected top-right Add pill in VitaBridgeSubPageChrome", addPill)
            var clickable: View? = addPill
            while (clickable != null && !clickable.isClickable) {
                clickable = clickable.parent as? View
            }
            assertNotNull("Expected clickable Add pill target", clickable)
            clickable!!.performClick()

            val dialog = ShadowDialog.getLatestDialog()
            assertNotNull(dialog)
            assertTrue(dialog.isShowing)
            val bg = dialog.window?.decorView?.background
            assertTrue("Expected Direction A transparent dialog window", bg is ColorDrawable && bg.color == Color.TRANSPARENT)
            dialog.dismiss()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun musicManagerNewPlaylistChipOpensDirectionADialog() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:61", "Amazfit Balance", null, null, DeviceType.AMAZFITBALANCE).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        val intent = Intent(app, MusicManagerActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device)
        val controller = Robolectric.buildActivity(MusicManagerActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val lbm = LocalBroadcastManager.getInstance(app)
            lbm.sendBroadcastSync(
                Intent(MusicManagerActivity.ACTION_MUSIC_DATA)
                    .putExtra("type", 1)
                    .putExtra("maxMusicCount", 100)
                    .putExtra("maxPlaylistCount", 3),
            )
            lbm.sendBroadcastSync(Intent(MusicManagerActivity.ACTION_MUSIC_DATA).putExtra("type", 10))
            val chips = activity.findViewById<LinearLayout>(R.id.vb_music_playlist_chips)
            assertTrue("Expected + New chip", chips.childCount >= 2)
            chips.getChildAt(chips.childCount - 1).performClick()

            val dialog = ShadowDialog.getLatestDialog()
            assertNotNull(dialog)
            assertTrue(dialog.isShowing)
            val bg = dialog.window?.decorView?.background
            assertTrue("Expected Direction A transparent dialog window", bg is ColorDrawable && bg.color == Color.TRANSPARENT)
            dialog.dismiss()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun findTextViewByText(root: View, target: String): TextView? {
        if (root is TextView && root.text?.toString() == target) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findTextViewByText(root.getChildAt(i), target)?.let { return it }
            }
        }
        return null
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
